package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.web.RecipeSourceCatalog
import ch.rezeptli.app.data.web.SampleEntry
import ch.rezeptli.app.data.web.SitemapEntry
import ch.rezeptli.app.data.web.SitemapParser
import ch.rezeptli.app.data.web.StructuredRecipeExtractor
import ch.rezeptli.app.data.web.WebFetchError
import ch.rezeptli.app.data.web.WebFetchException
import ch.rezeptli.app.data.web.WebRecipeSearcher
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.repository.WebImportError
import ch.rezeptli.app.domain.repository.WebRecipeResult
import ch.rezeptli.app.domain.timer.MonotonicClock
import ch.rezeptli.app.domain.translate.SourceLanguage
import ch.rezeptli.app.fake.FakePageFetcher
import ch.rezeptli.app.fake.FakePrebuiltIndex
import ch.rezeptli.app.fake.FakeWebIndexStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebRecipeRepositoryImplTest {
    private val roesti = "https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM1/roesti/"
    private val gratin = "https://www.cuisineaz.com/recettes/gratin-1.aspx"
    private val blog = "https://blog.example.ch/waehe"
    private val leer = "https://blog.example.ch/ueber-mich"

    private fun seite(titel: String) = """
        <html><head><meta property="og:image" content="/bild.jpg">
        <script type="application/ld+json">{"@type":"Recipe","name":"$titel","recipeIngredient":["1 Ei"]}</script>
        </head></html>
        """.trimIndent()

    private val fetcher = FakePageFetcher(
        mapOf(roesti to seite("Rösti"), gratin to seite("Gratin"), blog to seite("Wähe"), leer to "<h1>Hallo</h1>"),
    )
    private val prebuilt = FakePrebuiltIndex()
    private val store = FakeWebIndexStore()

    private fun TestScope.repository(): WebRecipeRepositoryImpl {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        return WebRecipeRepositoryImpl(
            searcher = WebRecipeSearcher(fetcher, SitemapParser(), store, prebuilt, scope),
            prebuiltIndex = prebuilt,
            fetcher = fetcher,
            extractor = StructuredRecipeExtractor(),
            ioDispatcher = dispatcher,
            scope = scope,
            clock = MonotonicClock { testScheduler.currentTime },
        )
    }

    private fun WebRecipeResult.recipe(): WebRecipe = (this as WebRecipeResult.Loaded).recipe

    @Nested
    inner class Seiten {
        @Test
        fun `Bild, Angaben und Import einer Karte kosten zusammen einen Abruf`() = runTest {
            val repository = repository()

            assertEquals("https://www.swissmilk.ch/bild.jpg", repository.cardImage(roesti))
            repository.loadRecipe(roesti)
            assertEquals("Rösti", repository.loadRecipe(roesti, byHand = true).recipe().title)

            assertEquals(listOf(roesti), fetcher.calls)
        }

        @Test
        fun `nach einer Viertelstunde wird neu geladen`() = runTest {
            val repository = repository()
            repository.loadRecipe(roesti)

            advanceTimeBy(15L * 60 * 1_000)
            repository.loadRecipe(roesti)

            assertEquals(2, fetcher.calls.size)
        }

        @Test
        fun `gleichzeitige Anfragen teilen sich den Abruf`() = runTest {
            fetcher.latencyMs = 1_000
            val repository = repository()

            List(3) { async { repository.loadRecipe(roesti) } }.awaitAll()

            assertEquals(1, fetcher.calls.size)
        }

        @Test
        fun `wartet niemand mehr, wird der Abruf abgebrochen`() = runTest {
            fetcher.latencyMs = 60_000
            val repository = repository()

            withTimeoutOrNull(12_000) { repository.loadRecipe(roesti) }
            advanceUntilIdle()

            assertEquals(listOf(roesti), fetcher.cancelled)
            assertEquals(12_000, currentTime)
        }

        @Test
        fun `ein Fehlschlag wird nicht behalten`() = runTest {
            val repository = repository()
            fetcher.errors = mapOf(roesti to WebFetchException(WebFetchError.NoConnection, "weg"))
            assertEquals(WebRecipeResult.Failed(WebImportError.NO_CONNECTION), repository.loadRecipe(roesti))
            assertEquals(null, repository.cardImage(roesti))

            fetcher.errors = emptyMap()

            assertEquals("Rösti", repository.loadRecipe(roesti).recipe().title)
        }

        @Test
        fun `eine Seite ohne Rezept auch nicht`() = runTest {
            val repository = repository()

            repeat(
                2,
            ) { assertEquals(WebRecipeResult.Failed(WebImportError.NO_RECIPE_FOUND), repository.loadRecipe(leer)) }

            assertEquals(2, fetcher.calls.size)
        }

        @Test
        fun `ein Kurzlink ergibt das Rezept der Seite, auf die er fuehrt`() = runTest {
            fetcher.redirects = mapOf("https://kurz.example/x" to gratin)

            val rezept = repository().loadRecipe("https://kurz.example/x").recipe()

            assertEquals(gratin, rezept.sourceUrl)
            assertEquals("CuisineAZ", rezept.sourceName)
            assertEquals(SourceLanguage.FRANZOESISCH, rezept.sourceLanguage, "Sonst bliebe es unuebersetzt")
        }

        @Test
        fun `eine bekannte Adresse bleibt, wie sie im Verzeichnis steht`() = runTest {
            fetcher.redirects = mapOf("https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM1/alt/" to roesti)

            val rezept = repository()
                .loadRecipe(
                    "https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM1/alt/",
                ).recipe()

            assertEquals("https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM1/alt/", rezept.sourceUrl)
        }

        @Test
        fun `am Rezept steht der Link ohne die Kennung dessen, der ihn geteilt hat`() = runTest {
            val rezept = repository().loadRecipe("http://blog.example.ch/waehe?fbclid=IwAR0", byHand = true).recipe()

            assertEquals(blog, rezept.sourceUrl)
            assertEquals("blog.example.ch", rezept.sourceName)
            assertEquals(listOf(blog), fetcher.byHandCalls)
        }
    }

    @Nested
    inner class Suche {
        private fun eintraege(vararg titel: String) = titel.map { SitemapEntry("https://a.ch/$it", it) }

        @Test
        fun `was am besten passt, steht oben - nicht, was am kuerzesten heisst`() = runTest {
            prebuilt.entries = eintraege("Eistee", "Eierlikoer", "Reis Mit Ei", "Ei Sandwich")

            val treffer = repository()
                .search("ei", setOf("swissmilk", "bettybossi"))
                .last()
                .results
                .map { it.title }

            assertEquals(8, treffer.size)
            assertEquals(listOf("Reis Mit Ei", "Ei Sandwich", "Eistee", "Eierlikoer"), treffer.distinct())
        }

        @Test
        fun `unterscheidet zwischen nichts gefunden und nicht erreichbar`() = runTest {
            fetcher.errors = RecipeSourceCatalog.SEARCHABLE.flatMap { it.sitemapUrls }.associateWith {
                WebFetchException(WebFetchError.NoConnection, "offline")
            }
            val ohneNetz = repository().search("ei", setOf("swissmilk", "bettybossi")).last()
            prebuilt.entries = eintraege("Gulasch")
            val ohneTreffer = repository().search("ei", setOf("swissmilk", "bettybossi")).last()

            assertEquals(2, ohneNetz.unreachableSources)
            assertEquals(0, ohneTreffer.unreachableSources)
            assertTrue(ohneNetz.isComplete && ohneTreffer.isComplete)
        }

        @Test
        fun `laedt fuer einen einzelnen Buchstaben nichts`() = runTest {
            repository().search("r", setOf("swissmilk")).last()

            assertEquals(0, prebuilt.calls)
        }
    }

    @Nested
    inner class Vorrat {
        @Test
        fun `rechnet die Stapeldatei nur einmal um`() = runTest {
            prebuilt.sample = listOf(
                SampleEntry("https://www.swissmilk.ch/1", "Rösti", null, "swissmilk"),
                SampleEntry("https://weg.example/1", "Weg", null, "gibtsnichtmehr"),
            )
            val repository = repository()

            val pool = repository.deckPool()

            assertEquals(listOf("swissmilk"), pool.entriesBySource.keys.toList())
            assertSame(pool, repository.deckPool())
        }

        @Test
        fun `ohne Stapeldatei genuegt, was in einer halben Minute da ist`() = runTest {
            prebuilt.entries = List(1_000) { SitemapEntry("https://a.ch/$it", "Rezept $it") }
            prebuilt.latencyMs = { if (it == "swissmilk") 500 else 120_000 }

            val pool = repository().deckPool()

            assertEquals(listOf("swissmilk"), pool.entriesBySource.keys.toList())
            assertEquals(400, pool.entriesBySource.getValue("swissmilk").size, "Mehr braucht kein Stapel")
            assertEquals(30_000, currentTime)
        }

        /** Ist unser Index einmal weg, klopften sonst alle Telefone zugleich bei allen Anbietern an. */
        @Test
        fun `fuer den Stapel geht die App nie die Sitemaps der Quellen durch`() = runTest {
            val pool = repository().deckPool()
            advanceUntilIdle()

            assertTrue(pool.isEmpty, "Dann steht da, dass das Verzeichnis nicht zu erreichen ist")
            assertEquals(emptyList<String>(), fetcher.calls)
            assertEquals(0, currentTime)
        }

        @Test
        fun `ein Verzeichnis von voriger Woche ist besser als kein Stapel`() = runTest {
            store.expired = listOf(SitemapEntry("https://a.ch/1", "Rösti"))

            val pool = repository().deckPool()

            assertEquals(RecipeSourceCatalog.SEARCHABLE.map { it.id }.toSet(), pool.entriesBySource.keys)
        }

        @Test
        fun `beim Aufwaermen stoert eine ausgefallene Quelle nicht`() = runTest {
            launch { repository().warmUp(setOf("swissmilk")) }
            advanceUntilIdle()

            assertEquals(1, prebuilt.calls)
        }
    }
}
