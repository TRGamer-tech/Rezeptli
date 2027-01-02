package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.deck.DeckTitles
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.Diet
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.ranking.SourceOrigin
import ch.rezeptli.app.domain.repository.DeckPool
import ch.rezeptli.app.domain.repository.WebRecipeRepository
import ch.rezeptli.app.domain.repository.WebRecipeResult
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.fake.FakePlanMemory
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakePlanStock
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Wie lange jemand auf den Plan wartet, wenn die Rezeptseiten sich Zeit lassen.
 *
 * Gezaehlt wird in gedachter Zeit: Eine Seite braucht 0,3 bis 3 Sekunden, jede achte kommt gar
 * nicht, und jede zehnte ist ein Dessert. Acht Quellen, wie im Verzeichnis der App.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanLoadingTest {
    private val sorten = listOf(
        "Lauchpfanne" to listOf("500 g Lauch", "200 g Speck"),
        "Linseneintopf" to listOf("300 g Linsen", "2 Karotten"),
        "Kartoffelgratin" to listOf("800 g Kartoffeln", "2 dl Rahm"),
        "Gemüsecurry" to listOf("400 g Kichererbsen", "4 dl Kokosmilch"),
        "Tomatenrisotto" to listOf("300 g Risottoreis", "400 g Tomaten"),
        "Lachs mit Reis" to listOf("400 g Lachsfilet", "300 g Reis"),
        "Hörnli mit Ghacktem" to listOf("400 g Hörnli", "400 g Hackfleisch"),
        "Omelette" to listOf("6 Eier", "20 g Butter"),
        "Kürbissuppe" to listOf("800 g Kürbis", "2 dl Bouillon"),
        "Schokoladenkuchen" to listOf("200 g Mehl", "200 g Schokolade"),
    )
    private val quellen = (1..8).map { "quelle$it" }

    private fun adresse(quelle: String, nummer: Int) = "https://$quelle.example/rezept-$nummer"

    private val web = FakeWebRecipeRepository(
        pool = DeckPool(
            entriesBySource = quellen.associateWith { quelle ->
                (1..60).map { nummer ->
                    DeckEntry(
                        url = adresse(quelle, nummer),
                        // Dem Titel sieht man das Dessert nicht an - das steht erst auf der Seite.
                        title = "Rezept $nummer von $quelle",
                        imageUrl = null,
                        sourceId = quelle,
                        sourceName = quelle,
                    )
                }
            },
            origins = quellen.associateWith { SourceOrigin(it, Country.SCHWEIZ) },
        ),
        recipeByUrl = quellen
            .flatMap { quelle ->
                (1..60).map { nummer ->
                    val (titel, zutaten) = sorten[nummer % sorten.size]
                    WebRecipe(
                        title = "$titel $nummer ($quelle)",
                        ingredientLines = zutaten,
                        instructions = "Alles in der Pfanne zubereiten.",
                        servings = "4",
                        totalMinutes = 30,
                        sourceUrl = adresse(quelle, nummer),
                        sourceName = quelle,
                    )
                }
            }.associateBy { it.sourceUrl },
    ).also { netz ->
        netz.latencyMs = { url -> 300L + Random(url.hashCode()).nextLong(2_700L) }
        netz.unreachable = quellen.flatMap { q -> (1..60).filter { it % 8 == 0 }.map { adresse(q, it) } }.toSet()
    }

    private val plan = FakePlanRepository()
    private val recipes = FakeRecipeRepository().also { it.plan = plan }
    private val memory = FakePlanMemory()
    private val profile = FakeUserProfileRepository(
        UserProfile(country = Country.SCHWEIZ, householdSize = 2, weeklyBudget = 400),
    )
    private val vorrat = FakePlanStock()
    private val classifier = RecipeClassifier()
    private val generator = PlanGenerator(ShoppingListAggregator())
    private val persister = PlanPersister(recipes, plan, Dispatchers.Unconfined)

    /** Die App nach einem Neustart: dieselbe Datenbank und derselbe Vorrat, aber nichts im Arbeitsspeicher. */
    private inner class App(scope: TestScope, netz: WebRecipeRepository = web) {
        private val dispatcher = UnconfinedTestDispatcher(scope.testScheduler)
        private val quelle = PlanCandidateSource(
            buildDeck = BuildSwipeDeckUseCase(netz, profile, CuratedDeckBuilder(), DeckTitles(classifier), dispatcher),
            loadWebRecipe = LoadWebRecipeUseCase(netz, IngredientTextParser(), InstructionSplitter(), NoTranslation),
            recipeRepository = recipes,
            classifier = classifier,
            dispatcher = dispatcher,
            store = vorrat,
        )
        val bauen = GeneratePlanUseCase(profile, plan, recipes, quelle, generator, persister, memory)
        val ersetzen = ReplaceMealUseCase(profile, plan, recipes, quelle, classifier, generator, persister, memory)
    }

    private data class Messung(val seiten: Int, val ms: Long)

    private suspend fun TestScope.gemessen(aktion: suspend () -> Unit): Messung {
        web.loadCalls.clear()
        val beginn = currentTime
        aktion()
        return Messung(web.loadCalls.size, currentTime - beginn)
    }

    private fun antwortetNie(quelle: String) {
        val sonst = web.latencyMs
        web.latencyMs = { url -> if (quelle in url) 60_000L else sonst(url) }
    }

    @Test
    fun `der erste Plan steht, sobald genug beisammen ist - nicht erst mit der letzten Seite`() = runTest {
        val messung = gemessen { App(this).bauen() }

        assertEquals(10, plan.currentPlan().size)
        // Frueher wartete er auf die langsamste von vierzig Seiten: zwoelf Sekunden.
        assertTrue(messung.ms < 9_000, "$messung")
    }

    @Test
    fun `wer neu baut, laedt nur nach, was im Vorrat fehlt`() = runTest {
        val app = App(this)
        app.bauen()

        val messung = gemessen { app.bauen() }

        assertEquals(10, plan.currentPlan().size)
        assertTrue(messung.seiten < 40 && messung.ms < 6_000, "$messung")
    }

    @Test
    fun `liegt genug bereit, laedt der Neubau gar nichts - auch nach einem Neustart`() = runTest {
        App(this).bauen()
        // Ein Abendessen statt zehn Mahlzeiten: Dafuer ist mehr als genug da.
        profile.update { it.copy(cookDays = setOf(Weekday.MONTAG), mealSlots = setOf(MealSlot.ABEND)) }

        assertEquals(Messung(0, 0L), gemessen { App(this).bauen() })
        assertEquals(1, plan.currentPlan().size)
    }

    @Test
    fun `der erste Tausch nach einem Neustart laedt nichts`() = runTest {
        App(this).bauen()
        val vorher = plan.currentPlan().first()

        val messung = gemessen { assertTrue(App(this).ersetzen(vorher.day, vorher.slot)) }

        // Ohne den Vorrat auf der Platte waren es vierzig Seiten fuer eine einzige Mahlzeit.
        assertEquals(Messung(0, 0L), messung)
        assertNotEquals(vorher.recipeId, plan.currentPlan().first().recipeId)
    }

    @Test
    fun `ohne Vorrat laedt ein Tausch nur ein paar Seiten`() = runTest {
        App(this).bauen()
        vorrat.recipes = emptyList()

        val messung = gemessen { assertTrue(App(this).ersetzen(Weekday.MONTAG, MealSlot.ABEND)) }

        assertTrue(messung.seiten <= 24 && messung.ms < 3_000, "$messung")
    }

    @Test
    fun `eine Quelle, die nie antwortet, haelt nur ihre eigenen Seiten auf`() = runTest {
        antwortetNie("quelle8")

        val messung = gemessen { App(this).bauen() }

        assertEquals(10, plan.currentPlan().size)
        assertTrue(messung.ms < 12_000, "$messung")
    }

    @Test
    fun `je Quelle hoechstens zwei Seiten zugleich, und jede kommt dran`() = runTest {
        App(this).bauen()

        assertTrue(web.peakLoadsByHost.values.all { it <= 2 }, "${web.peakLoadsByHost}")
        assertTrue(web.peakLoads <= 12, "${web.peakLoads}")
        val jeQuelle = vorrat.recipes.groupingBy { it.sourceName }.eachCount()
        assertTrue(jeQuelle.size >= 6, "$jeQuelle")
        assertTrue(jeQuelle.values.all { it <= vorrat.recipes.size / 3 }, "$jeQuelle")
    }

    @Test
    fun `dauert es zu lange, genuegt eine volle Woche`() = runTest {
        web.latencyMs = { 9_000L }

        val messung = gemessen { App(this).bauen() }

        assertEquals(20_000L, messung.ms)
        assertEquals(10, plan.currentPlan().size)
    }

    @Test
    fun `passt fast nichts, ist nach dreissig Sekunden Schluss - auch wenn eine Quelle nie antwortet`() = runTest {
        profile.update { it.copy(diets = setOf(Diet.VEGAN)) }
        antwortetNie("quelle8")
        var gelesen = 0
        val fastNurRahm = object : WebRecipeRepository by web {
            override suspend fun loadRecipe(url: String, byHand: Boolean): WebRecipeResult {
                val seite = web.loadRecipe(url, byHand)
                if (seite !is WebRecipeResult.Loaded) return seite
                gelesen += 1
                val zutaten = if (gelesen <= 3) listOf("300 g Linsen", "2 Karotten") else listOf("1 l Rahm", "1 Lauch")
                return WebRecipeResult.Loaded(seite.recipe.copy(title = "Topf $gelesen", ingredientLines = zutaten))
            }
        }

        val messung = gemessen { App(this, fastNurRahm).bauen() }

        // Vorher wartete der Plan hier auf jede Seite der stummen Quelle: 48 Sekunden.
        assertEquals(30_000L, messung.ms)
        assertEquals(3, plan.currentPlan().size)
    }

    @Test
    fun `wer vorher geht, hat nicht umsonst gewartet - das Geladene bleibt im Vorrat`() = runTest {
        val bau = launch { App(this@runTest).bauen() }
        advanceTimeBy(2_500)
        bau.cancel()
        val beginn = currentTime
        bau.join()

        assertEquals(beginn, currentTime, "Weggehen dauert nicht laenger")
        val behalten = vorrat.recipes.map { it.sourceUrl }
        assertTrue(behalten.isNotEmpty())

        val messung = gemessen { App(this).bauen() }

        assertEquals(10, plan.currentPlan().size)
        assertTrue(web.loadCalls.none { it in behalten }, "$messung")
    }

    @Test
    fun `kommt gar nichts, ist nach zwanzig Sekunden Schluss`() = runTest {
        quellen.forEach(::antwortetNie)
        var ergebnis: PlanOutcome? = null

        val messung = gemessen { ergebnis = App(this).bauen() }

        assertEquals(PlanOutcome.Failed(PlanFailure.NO_RECIPES), ergebnis)
        assertEquals(20_000L, messung.ms)
    }

    @Test
    fun `eine kaputte Seite kostet nicht den ganzen Plan`() = runTest {
        val netz = object : WebRecipeRepository by web {
            override suspend fun loadRecipe(url: String, byHand: Boolean) =
                if (url.endsWith("3")) error("So etwas hat noch niemand gesehen") else web.loadRecipe(url, byHand)
        }

        App(this, netz).bauen()

        assertEquals(10, plan.currentPlan().size)
    }
}
