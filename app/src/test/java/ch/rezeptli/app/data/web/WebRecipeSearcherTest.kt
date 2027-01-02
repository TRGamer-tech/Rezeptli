package ch.rezeptli.app.data.web

import ch.rezeptli.app.fake.FakePageFetcher
import ch.rezeptli.app.fake.FakePrebuiltIndex
import ch.rezeptli.app.fake.FakeWebIndexStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val SITEMAP = """<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <url><loc>https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM01/aprikosen-blechkuchen/</loc></url>
  <url><loc>https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM02/aprikosen-galette/</loc></url>
  <url><loc>https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM03/kuerbis-risotto/</loc></url>
  <url><loc>https://www.swissmilk.ch/de/rezepte-kochideen/saisonkalender/kohl/</loc></url>
  <url><loc>https://www.swissmilk.ch/de/ueber-uns/</loc></url>
</urlset>"""

private const val SITEMAP_INDEX = """<?xml version="1.0" encoding="UTF-8"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <sitemap><loc>https://www.swissmilk.ch/de/sitemap-1.xml</loc></sitemap>
</sitemapindex>"""

@OptIn(ExperimentalCoroutinesApi::class)
class WebRecipeSearcherTest {
    private val source = RecipeSourceCatalog.SWISSMILK
    private val sitemapUrl = source.sitemapUrls.single()

    private fun TestScope.searcher(
        fetcher: PageFetcher,
        store: WebIndexStore = FakeWebIndexStore(),
        prebuilt: PrebuiltIndex = FakePrebuiltIndex(),
    ) = WebRecipeSearcher(
        fetcher,
        SitemapParser(),
        store,
        prebuilt,
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
    )

    @Test
    fun `findet Rezepte ueber den sprechenden Teil der Adresse`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))

        val results = searcher(fetcher).search(source, "Aprikosen")

        assertEquals(2, results.size)
        assertEquals(listOf("Aprikosen Blechkuchen", "Aprikosen Galette"), results.map { it.title }.sorted())
        assertTrue(results.all { it.sourceId == "swissmilk" })
    }

    @Test
    fun `nimmt nur Adressen die zum Rezeptmuster der Quelle passen`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))

        val entries = searcher(fetcher).index(source)

        assertEquals(3, entries.size, "Saisonkalender und Über-uns sind keine Rezepte")
        assertTrue(entries.none { it.url.contains("saisonkalender") })
    }

    @Test
    fun `verlangt dass alle Suchwoerter vorkommen`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))

        val results = searcher(fetcher).search(source, "Aprikosen Risotto")

        assertTrue(results.isEmpty(), "Kein Rezept enthaelt beide Woerter")
    }

    @Test
    fun `laedt das Verzeichnis nur einmal und nutzt danach den Zwischenspeicher`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))
        val store = FakeWebIndexStore()
        val searcher = searcher(fetcher, store)

        searcher.search(source, "Aprikosen")
        searcher.search(source, "Risotto")

        assertEquals(1, fetcher.calls.size, "Beim zweiten Suchen darf nichts nachgeladen werden")
        assertEquals(1, store.writes)
    }

    @Test
    fun `folgt einem Sitemap-Index zu den Unterverzeichnissen`() = runTest {
        val fetcher = FakePageFetcher(
            mapOf(
                sitemapUrl to SITEMAP_INDEX,
                "https://www.swissmilk.ch/de/sitemap-1.xml" to SITEMAP,
            ),
        )

        val results = searcher(fetcher).search(source, "Kürbis")

        assertEquals(listOf("Kuerbis Risotto"), results.map { it.title })
    }

    @Test
    fun `findet auch mit Umlauten und abweichender Schreibweise`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))

        assertEquals(1, searcher(fetcher).search(source, "kuerbis").size)
    }

    @Test
    fun `liefert bei leerer Suche nichts`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))

        assertTrue(searcher(fetcher).search(source, "  ").isEmpty())
        assertEquals(0, fetcher.calls.size, "Ohne Suchbegriff wird gar nichts geladen")
    }

    @Test
    fun `bleibt still wenn eine Quelle nicht erreichbar ist`() = runTest {
        val fetcher = object : PageFetcher {
            override suspend fun fetch(url: String, source: RecipeSource?, byHand: Boolean): WebPage =
                throw WebFetchException(WebFetchError.NoConnection, "offline")
        }

        assertTrue(searcher(fetcher).search(source, "Aprikosen").isEmpty())
    }

    @Test
    fun `nutzt das fertige Verzeichnis und laesst die Sitemaps in Ruhe`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))
        val prebuilt = FakePrebuiltIndex(
            listOf(
                SitemapEntry("https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/x/", "Kuerbis Risotto"),
            ),
        )

        val results = searcher(fetcher, prebuilt = prebuilt).search(source, "Risotto")

        assertEquals(listOf("Kuerbis Risotto"), results.map { it.title })
        assertEquals(0, fetcher.calls.size, "Mit fertigem Verzeichnis wird keine Sitemap geladen")
    }

    @Test
    fun `faellt auf die Sitemaps zurueck, wenn das fertige Verzeichnis fehlt`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))
        val prebuilt = FakePrebuiltIndex(entries = null)

        val results = searcher(fetcher, prebuilt = prebuilt).search(source, "Aprikosen")

        assertEquals(1, prebuilt.calls, "Der schnelle Weg wird zuerst versucht")
        assertEquals(1, fetcher.calls.size, "Danach die Sitemap")
        assertTrue(results.isNotEmpty())
    }

    @Test
    fun `wer weitertippt, laedt das Verzeichnis nicht noch einmal`() = runTest {
        val prebuilt = FakePrebuiltIndex(listOf(SitemapEntry("https://a.ch/1", "Kuerbis Risotto"))).apply {
            latencyMs = { 3_000 }
        }
        val store = FakeWebIndexStore()
        val searcher = searcher(FakePageFetcher(), store, prebuilt)

        // Das Aufwaermen laeuft, und jede Tipp-Pause bricht die vorige Suche ab.
        launch { searcher.index(source) }
        listOf("ri", "riso", "risott").forEach { anfang ->
            val suche = launch { searcher.search(source, anfang) }
            delay(300)
            suche.cancel()
        }

        assertEquals(listOf("Kuerbis Risotto"), searcher.search(source, "risotto").map { it.title })
        assertEquals(1, prebuilt.calls)
        assertEquals(1, store.writes)
    }

    @Test
    fun `ein fast geladenes Verzeichnis wird fertig, auch wenn niemand mehr darauf wartet`() = runTest {
        val prebuilt = FakePrebuiltIndex(listOf(SitemapEntry("https://a.ch/1", "Roesti"))).apply {
            latencyMs = { 3_000 }
        }
        val store = FakeWebIndexStore()
        val searcher = searcher(FakePageFetcher(), store, prebuilt)

        val suche = launch { searcher.index(source) }
        delay(2_900)
        suche.cancel()
        advanceUntilIdle()

        assertEquals(1, store.writes, "Sonst waeren die Megabytes umsonst geladen")
    }

    @Test
    fun `ein altes Verzeichnis ist besser, als die Sitemaps der Quelle durchzugehen`() = runTest {
        val fetcher = FakePageFetcher(mapOf(sitemapUrl to SITEMAP))
        val store = FakeWebIndexStore().apply { expired = listOf(SitemapEntry("https://a.ch/1", "Roesti")) }

        val entries = searcher(fetcher, store).index(source)

        assertEquals(listOf("Roesti"), entries.map { it.title })
        assertEquals(emptyList<String>(), fetcher.calls)
    }

    @Test
    fun `ganze Woerter passen besser als Wortanfaenge, und die besser als Zufallstreffer`() = runTest {
        val titel = listOf("Preiselbeeren", "Reissalat", "Gemuese Mit Reis")

        val treffer = searcher(
            FakePageFetcher(),
        ).match(source, TitleIndex(titel.map { SitemapEntry("https://a.ch/$it", it) }), "Reis")

        assertEquals(titel.reversed(), treffer.map { it.title })
        assertTrue(treffer.zipWithNext().all { (besser, schlechter) -> besser.relevance > schlechter.relevance })
    }

    @Test
    fun `die zweite Suche liest das Verzeichnis nicht noch einmal`() = runTest {
        val store = FakeWebIndexStore()
        val searcher = searcher(FakePageFetcher(mapOf(sitemapUrl to SITEMAP)), store)

        searcher.titles(source)
        val gelesen = store.reads
        val results = searcher.search(source, "Aprikosen")
        searcher.search(source, "Risotto")

        assertEquals(2, results.size)
        assertEquals(gelesen, store.reads)
    }

    /** Alle zugleich passten nicht in den Speicher eines kleinen Telefons: Dann fehlte still das groesste. */
    @Test
    fun `liest und bereitet immer nur ein Verzeichnis auf`() = runTest {
        var offen = 0
        var hoechstens = 0
        val store = object : WebIndexStore by FakeWebIndexStore() {
            override suspend fun read(sourceId: String): List<SitemapEntry> {
                offen += 1
                hoechstens = maxOf(hoechstens, offen)
                delay(100)
                offen -= 1
                return listOf(SitemapEntry("https://a.ch/$sourceId", "Roesti"))
            }
        }
        val searcher = searcher(FakePageFetcher(), store)

        val groessen = RecipeSourceCatalog.SEARCHABLE.map { async { searcher.titles(it).size } }.awaitAll()

        assertEquals(RecipeSourceCatalog.SEARCHABLE.map { 1 }, groessen)
        assertEquals(1, hoechstens)
    }

    @Test
    fun `auf eine traege Quelle warten die anderen dabei nicht`() = runTest {
        val prebuilt = FakePrebuiltIndex(listOf(SitemapEntry("https://a.ch/1", "Roesti"))).apply {
            latencyMs = { if (it == source.id) 60_000 else 1_000 }
        }
        val searcher = searcher(FakePageFetcher(), prebuilt = prebuilt)

        launch { searcher.titles(source) }
        delay(1)
        searcher.titles(RecipeSourceCatalog.BETTY_BOSSI)

        assertEquals(1_001, currentTime)
    }

    @Test
    fun `war nichts zu holen, versucht es die naechste Suche wieder`() = runTest {
        val antworten = mutableMapOf<String, String>()
        val searcher = searcher(FakePageFetcher(antworten))

        assertTrue(searcher.search(source, "Aprikosen").isEmpty())
        antworten[sitemapUrl] = SITEMAP

        assertEquals(2, searcher.search(source, "Aprikosen").size)
    }
}
