package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.deck.DeckTitles
import ch.rezeptli.app.domain.deck.UrlKey
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.ProfileEdits
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.StoreChain
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.ranking.SourceOrigin
import ch.rezeptli.app.domain.repository.DeckPool
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.AddRecipesToShoppingListUseCase
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.ClearShoppingListUseCase
import ch.rezeptli.app.domain.usecase.DeleteRecipeUseCase
import ch.rezeptli.app.domain.usecase.KeepRecipeUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.MarkRecipeCookedUseCase
import ch.rezeptli.app.domain.usecase.RememberServingsUseCase
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.fake.FakePlanMemory
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakePlanStock
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeShoppingListRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.fake.adjustPlanFor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Der Wochenplan vom Verzeichnis bis in die Datenbank - mit den echten Bausteinen, nur das
 * Netz und die Datenbank sind ersetzt.
 *
 * Geprueft wird, was auf dem Geraet aufgefallen ist: Der Plan fuellte ungefragt "Meine
 * Rezepte", enthielt Getraenke und Desserts, hatte nur eine Mahlzeit pro Tag, und
 * "ersetzen" wechselte bloss zwischen denselben Rezepten hin und her.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanUseCasesTest {
    private val mahlzeiten = listOf(
        "Spaghetti Bolognese" to listOf("400 g Spaghetti", "300 g Rindshackfleisch"),
        "Linsensuppe" to listOf("300 g Linsen", "2 Karotten"),
        "Kartoffelgratin" to listOf("800 g Kartoffeln", "2 dl Rahm"),
        "Gemüsecurry" to listOf("400 g Kichererbsen", "4 dl Kokosmilch"),
        "Rösti mit Spiegelei" to listOf("800 g Kartoffeln", "4 Eier"),
        "Tomatenrisotto" to listOf("300 g Risottoreis", "400 g Tomaten"),
        "Lachs mit Reis" to listOf("400 g Lachsfilet", "300 g Reis"),
        "Poulet-Geschnetzeltes" to listOf("500 g Pouletbrust", "2 dl Rahm"),
        "Älplermagronen" to listOf("400 g Hörnli", "200 g Gruyère"),
        "Gulasch" to listOf("600 g Rindfleisch", "200 g Zwiebeln"),
        "Omelette" to listOf("6 Eier", "20 g Butter"),
        "Chili sin Carne" to listOf("400 g Kidneybohnen", "400 g Tomaten"),
        "Ofengemüse mit Feta" to listOf("500 g Zucchetti", "200 g Feta"),
        "Hörnli mit Ghacktem" to listOf("400 g Hörnli", "400 g Hackfleisch"),
        "Wirzeintopf" to listOf("500 g Wirz", "300 g Kartoffeln"),
        "Kürbissuppe" to listOf("800 g Kürbis", "2 dl Bouillon"),
    )
    private val keineMahlzeiten = listOf(
        "Erdbeer-Smoothie" to listOf("300 g Erdbeeren", "2 dl Joghurt"),
        "Schokoladenkuchen" to listOf("200 g Mehl", "200 g Schokolade"),
        "Tomatensauce" to listOf("800 g Tomaten", "1 Zwiebel"),
    )

    private fun adresse(titel: String) = "https://a.example/" + titel.lowercase().replace(' ', '-')

    private val web = (mahlzeiten + keineMahlzeiten).let { alle ->
        FakeWebRecipeRepository(
            pool = DeckPool(
                entriesBySource = mapOf(
                    "a" to alle.map { (titel, _) ->
                        DeckEntry(
                            url = adresse(titel),
                            title = titel,
                            imageUrl = adresse(titel) + ".jpg",
                            sourceId = "a",
                            sourceName = "A",
                        )
                    },
                ),
                origins = mapOf("a" to SourceOrigin("a", Country.SCHWEIZ)),
            ),
            recipeByUrl = alle.associate { (titel, zutaten) ->
                adresse(titel) to WebRecipe(
                    title = titel,
                    ingredientLines = zutaten,
                    instructions = "Alles in der Pfanne zubereiten.",
                    servings = "4",
                    totalMinutes = 30,
                    sourceUrl = adresse(titel),
                    sourceName = "A",
                )
            },
        )
    }

    private val eigenes = Recipe(
        id = 1L,
        title = "Omas Hackbraten",
        instructions = "Im Ofen backen.",
        ingredients = listOf(
            Ingredient(name = "Hackfleisch", amount = 800.0, unit = IngredientUnit.GRAMM),
            Ingredient(name = "Zwiebeln", amount = 200.0, unit = IngredientUnit.GRAMM),
        ),
        servings = 4,
    )

    private val shopping = FakeShoppingListRepository()
    private val planRepository = FakePlanRepository(shopping = shopping)
    private val recipes = FakeRecipeRepository(listOf(eigenes)).also { it.plan = planRepository }
    private val memory = FakePlanMemory()
    private val classifier = RecipeClassifier()
    private val generator = PlanGenerator(ShoppingListAggregator())
    private val persister = PlanPersister(recipes, planRepository, Dispatchers.Unconfined)

    private fun profil(block: (UserProfile) -> UserProfile = { it }) =
        FakeUserProfileRepository(block(UserProfile(country = Country.SCHWEIZ, householdSize = 2, weeklyBudget = 400)))

    /** Mit gedachter Zeit laedt die Quelle nur, wenn [dispatcher] an derselben Uhr haengt wie der Test. */
    private fun source(
        profile: FakeUserProfileRepository,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ) = PlanCandidateSource(
        buildDeck = BuildSwipeDeckUseCase(
            webRepository = web,
            profileRepository = profile,
            builder = CuratedDeckBuilder(),
            titles = DeckTitles(classifier),
            dispatcher = dispatcher,
        ),
        loadWebRecipe = LoadWebRecipeUseCase(web, IngredientTextParser(), InstructionSplitter(), NoTranslation),
        recipeRepository = recipes,
        classifier = classifier,
        dispatcher = dispatcher,
        store = FakePlanStock(),
    )

    private class Planer(val bauen: GeneratePlanUseCase, val ersetzen: ReplaceMealUseCase)

    private fun planer(
        profile: FakeUserProfileRepository = profil(),
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Planer {
        val quelle = source(profile, dispatcher)
        return Planer(
            bauen = GeneratePlanUseCase(profile, planRepository, recipes, quelle, generator, persister, memory),
            ersetzen = ReplaceMealUseCase(
                profile,
                planRepository,
                recipes,
                quelle,
                classifier,
                generator,
                persister,
                memory,
            ),
        )
    }

    private suspend fun titelImPlan(): List<String> =
        planRepository.currentPlan().mapNotNull { recipes.getRecipe(it.recipeId)?.title }

    @Test
    fun `der Plan hat an jedem Kochtag ein Mittag- und ein Abendessen`() = runTest {
        val ergebnis = planer().bauen()

        assertTrue(ergebnis is PlanOutcome.Built)
        val plan = planRepository.currentPlan()
        assertEquals(10, plan.size)
        Weekday.entries.take(5).forEach { tag ->
            assertEquals(
                listOf(MealSlot.MITTAG, MealSlot.ABEND),
                plan.filter { it.day == tag }.map { it.slot },
                tag.name,
            )
        }
        assertEquals(10, plan.map { it.recipeId }.toSet().size, "Zehn Mahlzeiten sind zehn verschiedene Rezepte")
    }

    @Test
    fun `wer nur das Abendessen plant, bekommt eine Mahlzeit pro Tag`() = runTest {
        planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) }).bauen()

        val plan = planRepository.currentPlan()
        assertEquals(5, plan.size)
        assertTrue(plan.all { it.slot == MealSlot.ABEND })
    }

    @Test
    fun `im Plan stehen nur Mahlzeiten - keine Getraenke, Desserts oder Saucen`() = runTest {
        // Sieben Tage mal zwei: Mit 17 Mahlzeiten im Vorrat ist die Woche voll, ohne dass ein
        // Smoothie oder Kuchen aushelfen muss.
        planer(profil { it.copy(cookDays = Weekday.entries.toSet()) }).bauen()

        val titel = titelImPlan()
        assertEquals(14, titel.size)
        assertTrue(titel.none { name -> keineMahlzeiten.any { it.first == name } }, titel.toString())
    }

    @Test
    fun `ein neuer Plan fuellt die eigene Sammlung nicht`() = runTest {
        planer().bauen()

        // In "Meine Rezepte" steht weiterhin nur, was ich selbst dort hingetan habe ...
        assertEquals(listOf("Omas Hackbraten"), recipes.visible(RecipeFilter()).map { it.title })
        // ... die Rezepte des Plans sind gespeichert, damit man sie kochen kann, aber nicht in der Sammlung.
        val nurImPlan = recipes.all().filterNot { it.inCollection }
        assertTrue(nurImPlan.size >= 9)
        assertTrue(planRepository.currentPlan().all { eintrag -> recipes.getRecipe(eintrag.recipeId) != null })
    }

    @Test
    fun `ein Rezept aus dem Plan laesst sich ausdruecklich behalten - und bleibt dann auch`() = runTest {
        val planer = planer()
        planer.bauen()
        val geplant = planRepository.currentPlan().first { recipes.getRecipe(it.recipeId)?.inCollection == false }

        KeepRecipeUseCase(recipes)(geplant.recipeId)
        val behalten = recipes.getRecipe(geplant.recipeId)!!

        assertTrue(behalten.title in recipes.visible(RecipeFilter()).map { it.title })

        // Auch wenn die naechste Woche ganz anders aussieht, ist es noch da.
        planRepository.savePlan(emptyList(), emptyList())
        recipes.deleteUnusedPlanRecipes()
        assertNotNull(recipes.getRecipe(geplant.recipeId))
    }

    @Test
    fun `was aus dem Plan faellt und nie behalten wurde, bleibt nicht als Karteileiche liegen`() = runTest {
        val planer = planer()
        planer.bauen()
        val vorher = planRepository.currentPlan().first { it.day == Weekday.MONTAG && it.slot == MealSlot.ABEND }
        val warNurImPlan = recipes.getRecipe(vorher.recipeId)?.inCollection == false

        assertTrue(planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND))

        if (warNurImPlan) assertNull(recipes.getRecipe(vorher.recipeId))
        // Das eigene Rezept wird dabei nie angefasst.
        assertNotNull(recipes.getRecipe(eigenes.id))
    }

    @Test
    fun `ersetzen bringt jedes Mal ein Rezept, das diese Woche noch nicht vorkam`() = runTest {
        val planer = planer()
        planer.bauen()
        val amAnfang = titelImPlan().toSet()

        suspend fun montagabend() = planRepository
            .currentPlan()
            .first { it.day == Weekday.MONTAG && it.slot == MealSlot.ABEND }
            .let { recipes.getRecipe(it.recipeId)!!.title }

        val ersterVorschlag = montagabend()
        val vorschlaege = mutableListOf<String>()
        repeat(5) {
            assertTrue(planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND))
            vorschlaege += montagabend()
        }

        // Fuenfmal getauscht, fuenf verschiedene Rezepte - und keines davon stand schon im Plan
        // oder wurde eben erst verworfen.
        assertEquals(5, vorschlaege.toSet().size, vorschlaege.toString())
        assertFalse(ersterVorschlag in vorschlaege)
        assertTrue(vorschlaege.none { it in amAnfang }, vorschlaege.toString())
        assertEquals(5, memory.rejected().size)
    }

    @Test
    fun `ersetzen tauscht nur die eine Mahlzeit und laesst den Rest der Woche stehen`() = runTest {
        val planer = planer()
        planer.bauen()
        val vorher = planRepository.currentPlan()

        planer.ersetzen(Weekday.DIENSTAG, MealSlot.MITTAG)

        val nachher = planRepository.currentPlan()
        val geaendert = vorher.zip(nachher).filter { (alt, neu) -> alt.recipeId != neu.recipeId }.map { it.first.place }
        assertEquals(listOf(PlanPlace(Weekday.DIENSTAG, MealSlot.MITTAG)), geaendert)
        assertEquals(10, nachher.size)
    }

    @Test
    fun `gibt es nichts anderes mehr, bleibt die Mahlzeit - statt Verworfenes zu wiederholen`() = runTest {
        // Wer nichts mit Rind, Poulet, Fisch, Schwein oder Zwiebeln will, hat wenig Auswahl.
        val heikel = profil {
            it.copy(
                cookDays = setOf(Weekday.MONTAG),
                mealSlots = setOf(MealSlot.ABEND),
                dislikes = Dislike.entries.toSet() - Dislike.SCHARF,
            )
        }
        val planer = planer(heikel)
        planer.bauen()

        var getauscht = 0
        repeat(30) { if (planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND)) getauscht += 1 }

        // Irgendwann ist der Vorrat durch. Dann sagt "ersetzen" nein, statt von vorn anzufangen.
        assertTrue(getauscht < 30)
        assertFalse(planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND))
        assertEquals(1, planRepository.currentPlan().size)
    }

    @Test
    fun `ein neuer Plan vergisst, was in der alten Woche verworfen wurde`() = runTest {
        val planer = planer()
        planer.bauen()
        planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND)
        assertEquals(1, memory.rejected().size)

        planer.bauen()

        assertTrue(memory.rejected().isEmpty())
    }

    @Test
    fun `was im Kochmodus fertig gekocht wurde, ist im Plan abgehakt - und laesst sich zuruecknehmen`() = runTest {
        planer().bauen()
        val mahlzeit = planRepository.currentPlan().first()
        val vermerken = MarkRecipeCookedUseCase(recipes, planRepository, memory)

        vermerken(mahlzeit.recipeId, cookedAt = 1_700_000_000_000L)

        assertEquals(1_700_000_000_000L, recipes.getRecipe(mahlzeit.recipeId)?.lastCookedAt)
        assertEquals(listOf(mahlzeit.place), planRepository.currentPlan().filter { it.isCooked }.map { it.place })

        vermerken(mahlzeit.recipeId, cookedAt = null)

        assertNull(recipes.getRecipe(mahlzeit.recipeId)?.lastCookedAt)
        assertTrue(planRepository.currentPlan().none { it.isCooked })
    }

    @Test
    fun `was gekocht wurde, kommt in den naechsten Plaenen nicht wieder - auch wenn das Rezept weg ist`() = runTest {
        val tag = 24L * 60 * 60 * 1_000
        val heute = 20_000 * tag
        val planer = planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) })
        planer.bauen(now = heute)
        // Ein Gericht, das nur fuer den Plan geholt wurde: Es verschwindet mit dem naechsten Plan.
        val gekocht = planRepository.currentPlan().first { recipes.getRecipe(it.recipeId)?.inCollection == false }
        val titel = recipes.getRecipe(gekocht.recipeId)!!.title
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(gekocht.recipeId, cookedAt = heute)

        repeat(6) { runde ->
            planer.bauen(now = heute + runde * tag)

            assertEquals(5, planRepository.currentPlan().size)
            assertFalse(titel in titelImPlan(), "Plan ${runde + 2}: ${titelImPlan()}")
        }
        // Der Vermerk am Rezept ist mit dem Rezept verschwunden - gemerkt hat es sich der Plan selbst.
        assertNull(recipes.getRecipe(gekocht.recipeId))
    }

    @Test
    fun `gekocht wird unter Adresse und Titel vermerkt - und der Vermerk laesst sich zuruecknehmen`() = runTest {
        planer().bauen()
        val mahlzeit = planRepository.currentPlan().first { recipes.getRecipe(it.recipeId)?.sourceUrl != null }
        val rezept = recipes.getRecipe(mahlzeit.recipeId)!!
        val vermerken = MarkRecipeCookedUseCase(recipes, planRepository, memory)

        vermerken(mahlzeit.recipeId, cookedAt = 1_700_000_000_000L)

        assertEquals(
            mapOf(UrlKey.of(rezept.sourceUrl!!) to 1_700_000_000_000L, rezept.title.lowercase() to 1_700_000_000_000L),
            memory.cooked(),
        )

        vermerken(mahlzeit.recipeId, cookedAt = null)

        assertTrue(memory.cooked().isEmpty())
    }

    @Test
    fun `ein neu gebauter Plan bringt andere Gerichte als der alte`() = runTest {
        val planer = planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) })
        planer.bauen()
        val vorher = titelImPlan()

        planer.bauen()

        // Fuenf Abendessen aus achtzehn Gerichten: Es gibt genug, um nichts zu wiederholen.
        assertEquals(5, titelImPlan().size)
        assertTrue(titelImPlan().none { it in vorher }, "Vorher $vorher, jetzt ${titelImPlan()}")
    }

    @Test
    fun `wer dreimal neu baut, sieht drei verschiedene Wochen - nicht die erste noch einmal`() = runTest {
        val planer = planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) })
        val wochen = mutableListOf<List<String>>()

        repeat(3) {
            planer.bauen()
            wochen += titelImPlan()
        }

        // Fuenfzehn Abendessen aus siebzehn Gerichten (sechzehn aus dem Netz, eines aus der
        // Sammlung): Es reicht fuer drei Wochen ohne Wiederholung.
        assertTrue(wochen.all { it.size == 5 }, "Wochen $wochen")
        assertEquals(15, wochen.flatten().toSet().size, "Wochen $wochen")
    }

    @Test
    fun `reicht Neues nicht mehr, kommt das Uebrige zuerst - und die Woche wird trotzdem voll`() = runTest {
        val planer = planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) })
        val gesehen = mutableSetOf<String>()
        repeat(3) {
            planer.bauen()
            gesehen += titelImPlan()
        }
        val uebrig = mahlzeiten.map { it.first } + eigenes.title - gesehen

        planer.bauen()

        // Nach drei Wochen sind nur noch zwei Gerichte neu: Die kommen sicher, der Rest ist
        // schon Gezeigtes - aber leer bleibt kein Abend.
        assertEquals(2, uebrig.size, "Uebrig $uebrig")
        assertTrue(titelImPlan().containsAll(uebrig), "Uebrig $uebrig, jetzt ${titelImPlan()}")
        assertEquals(5, titelImPlan().size)
    }

    @Test
    fun `was beim Ersetzen kam, gilt beim naechsten Neubau ebenfalls als gezeigt`() = runTest {
        val planer = planer(profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) })
        planer.bauen()
        planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND)
        val ersatz = planRepository
            .currentPlan()
            .first { it.day == Weekday.MONTAG }
            .let { recipes.getRecipe(it.recipeId) }

        assertNotNull(ersatz)
        assertTrue(PlanCandidate.keyOf(ersatz!!) in memory.planned())
    }

    // ------------------------------------------------------------ der Einkauf zum Plan

    @Test
    fun `was gekauft und von der Liste genommen ist, steht nach dem Tauschen nicht wieder offen da`() = runTest {
        val planer = planer(nurAbends(RecipeChoice.GEMISCHT))
        planer.bauen()
        shopping.getItems().forEach { shopping.setChecked(it.id, true) }
        ClearShoppingListUseCase(shopping).checkedOnly()
        assertTrue(shopping.getItems().isEmpty())

        assertTrue(planer.ersetzen(Weekday.FREITAG, MealSlot.ABEND))

        // Auf der Liste steht hoechstens, was das neue Gericht zusaetzlich braucht.
        val neu = planRepository.currentPlan().first { it.day == Weekday.FREITAG }.let {
            recipes.getRecipe(
                it.recipeId,
            )!!
        }
        val zutaten = neu.ingredients.map { it.matchKey }
        assertTrue(shopping.getItems().all { it.matchKey in zutaten }, "${shopping.getItems().map { it.name }}")
        assertTrue(shopping.getItems().none { it.isChecked })
    }

    @Test
    fun `braucht ein neues Gericht mehr von etwas Gekauftem, ist es wieder offen`() = runTest {
        inDenPlan()(listOf(eigenes))
        shopping.getItems().forEach { shopping.setChecked(it.id, true) }

        // Noch einmal 400 g Hackfleisch - aber keine Zwiebeln.
        inDenPlan()(listOf(gericht(1).copy(ingredients = eigenes.ingredients.take(1))))

        val liste = shopping.getItems().associateBy { it.name }
        assertEquals(800.0, liste.getValue("Hackfleisch").amount)
        assertFalse(liste.getValue("Hackfleisch").isChecked, "Gekauft sind erst 400 g")
        assertTrue(liste.getValue("Zwiebeln").isChecked)
    }

    @Test
    fun `was jemand selbst dazulegt, ueberlebt jede Aenderung am Plan`() = runTest {
        val profil = profil()
        inDenPlan(profil)(listOf(eigenes))
        recipes.saveRecipe(eigenes.copy(id = 2L, title = "Lasagne fuer Gaeste"))

        // Der Plan braucht 400 g Hackfleisch, die Lasagne noch einmal 800 g.
        AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())(listOf(2L), persons = 4)
        profil.update { it.copy(householdSize = 1) }
        anpassen(profil)()

        val hackfleisch = shopping.getItems().filter { it.name == "Hackfleisch" }
        assertEquals(mapOf(true to 200.0, false to 800.0), hackfleisch.associate { it.fromPlan to it.amount })
        assertEquals("400 g", hackfleisch.first { it.fromPlan }.packText)
    }

    // ------------------------------------------------------------ zwei Aenderungen zugleich

    /** Was auf der Liste stehen muss: der Einkauf genau der Gerichte, die jetzt im Plan stehen. */
    private suspend fun einkaufLautPlan(profile: FakeUserProfileRepository): Set<String> {
        val gerichte = planRepository.currentPlan().map { eintrag ->
            val rezept = recipes.getRecipe(eintrag.recipeId)!!
            PlanCandidate(rezept, classifier.classify(rezept)) to eintrag.cost
        }
        return posten(generator.basketFor(gerichte, profile.current.persons, profile.current))
    }

    private fun posten(liste: List<ShoppingItem>) = liste.mapTo(sortedSetOf()) { "${it.amount} ${it.unit} ${it.name}" }

    /** Nach einem Neustart ist der Vorrat leer: Tauschen muss erst laden, und das dauert. */
    private fun TestScope.langsamerPlaner(profile: FakeUserProfileRepository): Planer {
        web.latencyMs = { 1_000L }
        return planer(profile, UnconfinedTestDispatcher(testScheduler))
    }

    @Test
    fun `wird waehrend des Tauschens neu gebaut, gehoert der Einkauf der neuen Woche`() = runTest {
        sammle((1..6).map { "Hackbraten $it" })
        val profil = nurAbends(RecipeChoice.NEU)
        planer(profil).bauen()
        val planer = langsamerPlaner(profil)

        val tauschen = async { planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND) }
        advanceTimeBy(100)
        profil.update { it.copy(recipeChoice = RecipeChoice.GESPEICHERT) }
        planer.bauen()
        val neueWoche = planRepository.currentPlan()

        // Der Platz hat laengst ein anderes Gericht - das ist kein Grund fuer "nichts anderes gefunden".
        assertTrue(tauschen.await())
        assertEquals(neueWoche, planRepository.currentPlan())
        assertEquals(einkaufLautPlan(profil), posten(planRepository.savedBasket))
    }

    @Test
    fun `kommt waehrend des Tauschens jemand zum Essen dazu, wird fuer alle gerechnet`() = runTest {
        val profil = nurAbends(RecipeChoice.NEU)
        planer(profil).bauen()
        val planer = langsamerPlaner(profil)

        val tauschen = async { planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND) }
        advanceTimeBy(100)
        profil.update { it.copy(householdSize = 4) }
        anpassen(profil)()
        assertTrue(tauschen.await())

        assertEquals(listOf(4, 4, 4, 4, 4), planRepository.currentPlan().map { it.servings })
        assertEquals(einkaufLautPlan(profil), posten(planRepository.savedBasket))
    }

    @Test
    fun `was waehrend des Tauschens in den Plan kommt, steht auch auf der Liste`() = runTest {
        val profil = nurAbends(RecipeChoice.NEU)
        planer(profil).bauen()
        val planer = langsamerPlaner(profil)

        val tauschen = async { planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND) }
        advanceTimeBy(100)
        assertEquals(2, inDenPlan(profil)(listOf(gericht(1), gericht(2))).added)
        assertTrue(tauschen.await())

        assertEquals(7, planRepository.currentPlan().size)
        assertEquals(einkaufLautPlan(profil), posten(planRepository.savedBasket))
    }

    @Test
    fun `ein inzwischen geloeschtes Rezept wird fuer den Plan neu angelegt - statt ins Leere zu zeigen`() = runTest {
        // Zwischen Holen und Einplanen kann es verschwinden. Der Eintrag verwiese dann auf nichts,
        // und die Datenbank lehnte ihn mit einem Absturz ab.
        recipes.deleteRecipe(eigenes.id)

        inDenPlan()(listOf(eigenes))

        val rezept = recipes.getRecipe(planRepository.currentPlan().single().recipeId)
        assertEquals("Omas Hackbraten", rezept?.title)
        assertEquals(false, rezept?.inCollection, "Geloescht bleibt geloescht - es gehoert nur noch zum Plan")
    }

    // ------------------------------------------------------------ woraus der Plan entsteht

    /** Legt [titel] in die Sammlung - die ersten [gekocht] davon schon einmal gekocht. */
    private suspend fun sammle(titel: List<String>, gekocht: Int = 0) = titel.forEachIndexed { index, name ->
        recipes.saveRecipe(
            eigenes.copy(id = 0L, title = name, cookCount = if (index < gekocht) 1 else 0),
        )
    }

    private fun nurAbends(choice: RecipeChoice) =
        profil { it.copy(mealSlots = setOf(MealSlot.ABEND), recipeChoice = choice) }

    @Test
    fun `reicht die eigene Sammlung, wird nichts aus dem Netz geladen`() = runTest {
        sammle(listOf("Hackbraten eins", "Hackbraten zwei", "Hackbraten drei", "Hackbraten vier"))

        planer(nurAbends(RecipeChoice.GESPEICHERT)).bauen()

        assertEquals(5, titelImPlan().size)
        assertTrue(titelImPlan().all { "ackbraten" in it }, "${titelImPlan()}")
        assertTrue(web.loadCalls.isEmpty(), "Der Plan steht auch ohne Netz: ${web.loadCalls}")
        assertEquals(0, web.deckPoolCalls)
    }

    @Test
    fun `reicht sie nicht, wird mit Neuem aufgefuellt - die Woche bleibt voll`() = runTest {
        sammle(listOf("Hackbraten eins", "Hackbraten zwei"), gekocht = 1)

        planer(nurAbends(RecipeChoice.HAEUFIG_GEKOCHT)).bauen()

        val plan = titelImPlan()
        assertEquals(5, plan.size)
        assertEquals(3, plan.count { "ackbraten" in it }, "Alles Eigene ist dabei: $plan")
    }

    @Test
    fun `dasselbe Rezept zweimal in der Sammlung macht die Woche nicht voller`() = runTest {
        // Mit "Omas Hackbraten" fuenf Rezepte fuer fuenf Abende - aber nur vier Gerichte.
        sammle(listOf("Hackbraten eins", "Hackbraten eins", "Hackbraten zwei", "Hackbraten drei"))

        planer(nurAbends(RecipeChoice.GESPEICHERT)).bauen()

        assertEquals(5, titelImPlan().size)
        assertEquals(4, titelImPlan().count { "ackbraten" in it }, "${titelImPlan()}")
    }

    @Test
    fun `nur Neues laesst das Gespeicherte draussen - auch, was eben erst gespeichert wurde`() = runTest {
        val planer = planer(nurAbends(RecipeChoice.NEU))
        planer.bauen()
        assertTrue("Omas Hackbraten" !in titelImPlan())

        // Ein Gericht aus dem Plan kommt in die Sammlung: Ab jetzt ist es nicht mehr neu, auch
        // wenn es noch im geladenen Vorrat liegt.
        val behalten = planRepository.currentPlan().first()
        KeepRecipeUseCase(recipes)(behalten.recipeId)
        repeat(4) {
            planer.bauen()
            assertTrue(behalten.title !in titelImPlan(), "${behalten.title} in ${titelImPlan()}")
        }
    }

    @Test
    fun `nur Neues ohne Netz sagt, dass nichts geladen wurde - statt still Bekanntes zu nehmen`() = runTest {
        web.unreachable = mahlzeiten.map { adresse(it.first) }.toSet()

        val ergebnis = planer(nurAbends(RecipeChoice.NEU)).bauen()

        assertEquals(PlanOutcome.Failed(PlanFailure.NO_RECIPES), ergebnis)
    }

    @Test
    fun `tauschen bleibt in der eigenen Sammlung, bis sie ausgeschoepft ist`() = runTest {
        sammle((1..6).map { "Hackbraten $it" })
        val planer = planer(nurAbends(RecipeChoice.GESPEICHERT))
        planer.bauen()

        // Sieben eigene Gerichte, fuenf im Plan: Zwei sind noch frei.
        repeat(2) {
            assertTrue(planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND))
            assertTrue(titelImPlan().all { "ackbraten" in it }, "${titelImPlan()}")
        }
        assertTrue(web.loadCalls.isEmpty())

        assertTrue(planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND))
        assertEquals(4, titelImPlan().count { "ackbraten" in it }, "Jetzt kommt Neues dazu: ${titelImPlan()}")
    }

    @Test
    fun `was nur geplant und nicht gekocht wurde, kommt aus der eigenen Sammlung in zwei Wochen wieder`() = runTest {
        // Zwoelf Gerichte, unterschiedlich oft gekocht; geplant wird jede Woche, gekocht gerade nichts.
        val tag = 24L * 60 * 60 * 1_000
        (1..12).forEach { recipes.saveRecipe(eigenes.copy(id = 0L, title = "Hackbraten $it", cookCount = it)) }
        val planer = planer(nurAbends(RecipeChoice.HAEUFIG_GEKOCHT))

        suspend fun woche(nummer: Int): Set<String> {
            planer.bauen(now = (1_000 + 7 * nummer) * tag)
            return titelImPlan().toSet()
        }

        val erste = woche(0)
        val zweite = woche(1)
        val dritte = woche(2)

        assertEquals((8..12).map { "Hackbraten $it" }.toSet(), erste)
        assertEquals((3..7).map { "Hackbraten $it" }.toSet(), zweite, "Die Woche darauf bringt anderes")
        assertEquals(erste, dritte, "Danach sind die Lieblingsgerichte wieder dran")
    }

    @Test
    fun `wer in derselben Woche neu baut, sieht auch aus der eigenen Sammlung anderes`() = runTest {
        (1..15).forEach { recipes.saveRecipe(eigenes.copy(id = 0L, title = "Hackbraten $it")) }
        val planer = planer(nurAbends(RecipeChoice.GESPEICHERT))

        val wochen = List(3) {
            planer.bauen()
            titelImPlan()
        }

        assertEquals(15, wochen.flatten().toSet().size, "$wochen")
    }

    @Test
    fun `vor dem Bauen steht fest, wie weit jede Auswahl reicht`() = runTest {
        sammle(listOf("Hackbraten eins", "Hackbraten zwei", "Schokoladenkuchen"), gekocht = 1)
        val profile = nurAbends(RecipeChoice.GEMISCHT)

        val angebot = GetPlanOfferUseCase(profile, source(profile), generator)()

        // Der Kuchen ist kein Abendessen und zaehlt nicht.
        assertEquals(PlanOffer(meals = 5, saved = 3, cooked = 1), angebot)
        assertTrue(angebot.isShort(RecipeChoice.HAEUFIG_GEKOCHT))
        assertTrue(angebot.isShort(RecipeChoice.GESPEICHERT))
        assertFalse(angebot.isShort(RecipeChoice.GEMISCHT))
        assertFalse(angebot.copy(cooked = 0).isAvailable(RecipeChoice.HAEUFIG_GEKOCHT))
        assertTrue(angebot.isAvailable(RecipeChoice.NEU))
        assertFalse(angebot.copy(saved = 5).isShort(RecipeChoice.GESPEICHERT))
    }

    @Test
    fun `ein neuer Plan vergisst Verworfenes, aber nicht, was gekocht wurde`() = runTest {
        val planer = planer()
        planer.bauen()
        planer.ersetzen(Weekday.MONTAG, MealSlot.ABEND)
        val mahlzeit = planRepository.currentPlan().first()
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(mahlzeit.recipeId, cookedAt = 42L)

        planer.bauen()

        assertTrue(memory.rejected().isEmpty())
        assertTrue(memory.cooked().isNotEmpty())
    }

    @Test
    fun `der Vermerk gekocht ueberlebt das Tauschen einer anderen Mahlzeit`() = runTest {
        val planer = planer()
        planer.bauen()
        val gekocht = planRepository.currentPlan().first { it.day == Weekday.MONTAG && it.slot == MealSlot.MITTAG }
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(gekocht.recipeId, cookedAt = 42L)

        planer.ersetzen(Weekday.FREITAG, MealSlot.ABEND)

        assertEquals(42L, planRepository.currentPlan().first { it.place == gekocht.place }.cookedAt)
    }

    private fun inDenPlan(profile: FakeUserProfileRepository = profil()) =
        AddToPlanUseCase(profile, planRepository, recipes, classifier, generator, persister)

    private fun gericht(nummer: Int) = Recipe(
        title = "Treffer $nummer",
        instructions = "Kochen.",
        ingredients = listOf(Ingredient(name = "Kartoffeln", amount = 500.0, unit = IngredientUnit.GRAMM)),
        servings = 4,
        sourceUrl = "https://treffer.example/$nummer",
    )

    @Test
    fun `neue Gerichte kommen zuerst auf freie Kochtage, dann auf den Rest der Woche`() = runTest {
        // Fuenf Kochtage, nur abends: Montag bis Freitag sind die Plaetze, die zuerst gefuellt werden.
        val profil = profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) }

        val ergebnis = inDenPlan(profil)((1..6).map(::gericht), today = Weekday.MONTAG)

        assertEquals(PlanAddition(added = 6), ergebnis)
        val plan = planRepository.currentPlan()
        assertEquals(Weekday.entries.take(6), plan.map { it.day })
        assertTrue(plan.all { it.slot == MealSlot.ABEND && it.servings == 2 })
        // Wie beim Plan selbst: Die Rezepte stehen im Plan, nicht in der Sammlung.
        assertEquals(1, recipes.visible(RecipeFilter()).size)
    }

    @Test
    fun `freie Plaetze werden ab heute gefuellt - am Freitag nicht zuerst der Montag`() = runTest {
        val abends = profil { it.copy(mealSlots = setOf(MealSlot.ABEND)) }

        inDenPlan(abends)(listOf(gericht(1), gericht(2)), today = Weekday.FREITAG)

        // Kochtage sind Montag bis Freitag: heute, und dann der naechste - der Montag.
        assertEquals(
            listOf("Treffer 1" to Weekday.FREITAG, "Treffer 2" to Weekday.MONTAG),
            planRepository.currentPlan().map { recipes.getRecipe(it.recipeId)!!.title to it.day }.sortedBy { it.first },
        )
    }

    @Test
    fun `ist die Woche voll, bleibt draussen, was keinen Platz findet - ersetzt wird nur auf Wunsch`() = runTest {
        planer(profil { it.copy(cookDays = Weekday.entries.toSet()) }).bauen()
        val vorher = planRepository.currentPlan()
        assertEquals(14, vorher.size)

        val ergebnis = inDenPlan()(listOf(gericht(1), gericht(2)))

        assertEquals(0, ergebnis.placed)
        assertEquals(listOf("Treffer 1", "Treffer 2"), ergebnis.noRoom.map { it.title })
        assertEquals(vorher.map { it.recipeId }, planRepository.currentPlan().map { it.recipeId })
    }

    @Test
    fun `beim Ersetzen weichen zuerst die naechsten Tage - und nie, was schon gekocht ist`() = runTest {
        planer(profil { it.copy(cookDays = Weekday.entries.toSet()) }).bauen()
        val mittwochMittag = planRepository.currentPlan().first {
            it.day == Weekday.MITTWOCH &&
                it.slot == MealSlot.MITTAG
        }
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(mittwochMittag.recipeId, cookedAt = 42L)

        val ergebnis = inDenPlan()(
            listOf(gericht(1), gericht(2), gericht(3)),
            mode = PlanAddMode.REPLACE_UNCOOKED,
            today = Weekday.MITTWOCH,
        )

        assertEquals(PlanAddition(replaced = 3), ergebnis)
        val plan = planRepository.currentPlan()
        assertEquals(14, plan.size)
        val neu = plan.filter { recipes.getRecipe(it.recipeId)?.title?.startsWith("Treffer") == true }
        // Heute Mittag ist schon gekocht und bleibt; es weichen heute Abend und der Donnerstag.
        assertEquals(
            listOf(
                PlanPlace(Weekday.MITTWOCH, MealSlot.ABEND),
                PlanPlace(Weekday.DONNERSTAG, MealSlot.MITTAG),
                PlanPlace(Weekday.DONNERSTAG, MealSlot.ABEND),
            ),
            neu.map { it.place },
        )
        assertEquals(42L, plan.first { it.place == mittwochMittag.place }.cookedAt)
        assertEquals(mittwochMittag.recipeId, plan.first { it.place == mittwochMittag.place }.recipeId)
    }

    @Test
    fun `was schon im Plan steht, kommt kein zweites Mal hinein`() = runTest {
        inDenPlan()(listOf(gericht(1)))

        val ergebnis = inDenPlan()(listOf(gericht(1), gericht(2)))

        assertEquals(PlanAddition(added = 1, alreadyPlanned = 1), ergebnis)
        assertEquals(2, planRepository.currentPlan().size)
    }

    // ------------------------------------------------------------------ die Woche ueberschreiben

    private fun ueberschreiben(profile: FakeUserProfileRepository = profil()) =
        OverwritePlanUseCase(profile, planRepository, recipes, classifier, generator, persister)

    private fun auf(nummer: Int, tag: Weekday, slot: MealSlot = MealSlot.ABEND) =
        PlacedRecipe(gericht(nummer), PlanPlace(tag, slot))

    @Test
    fun `ueberschreiben ersetzt die ganze Woche - jedes Gericht steht am gewaehlten Tag`() = runTest {
        planer().bauen()
        assertEquals(10, planRepository.currentPlan().size)

        val gelegt = ueberschreiben()(
            listOf(auf(1, Weekday.FREITAG), auf(2, Weekday.MONTAG), auf(3, Weekday.SONNTAG, MealSlot.MITTAG)),
        )

        assertEquals(3, gelegt)
        val plan = planRepository.currentPlan()
        assertEquals(listOf("Treffer 2", "Treffer 1", "Treffer 3"), titelImPlan())
        assertEquals(
            listOf(
                PlanPlace(Weekday.MONTAG, MealSlot.ABEND),
                PlanPlace(Weekday.FREITAG, MealSlot.ABEND),
                PlanPlace(Weekday.SONNTAG, MealSlot.MITTAG),
            ),
            plan.map { it.place },
        )
        // Gerechnet fuer den Haushalt, nicht fuer die vier Portionen des Rezepts.
        assertTrue(plan.all { it.servings == 2 })
    }

    @Test
    fun `nach dem Ueberschreiben gehoert der Einkauf den neuen Gerichten - Eigenes bleibt unberuehrt`() = runTest {
        planer().bauen()
        val alterEinkauf = planRepository.savedBasket.map { it.name }
        assertTrue(alterEinkauf.isNotEmpty())

        ueberschreiben()(listOf(auf(1, Weekday.MONTAG), auf(2, Weekday.DIENSTAG)))

        // Zwei Gerichte mit je 500 g Kartoffeln fuer vier - fuer zwei Personen sind das zusammen 500 g.
        val einkauf = planRepository.savedBasket
        assertEquals(listOf("Kartoffeln"), einkauf.map { it.name })
        assertEquals(500.0, einkauf.single().amount)
        // Wie jeder Plan: Die Sammlung fuellt er nicht, und was der alte Plan geholt hatte, ist weggeraeumt.
        assertEquals(listOf("Omas Hackbraten"), recipes.visible(RecipeFilter()).map { it.title })
        assertEquals(
            setOf("Omas Hackbraten", "Treffer 1", "Treffer 2"),
            recipes.everything.mapTo(mutableSetOf()) { it.title },
        )
    }

    @Test
    fun `auch was schon gekocht ist, weicht - die Woche gehoert danach den neuen Gerichten`() = runTest {
        planer().bauen()
        val montag = planRepository.currentPlan().first { it.day == Weekday.MONTAG && it.slot == MealSlot.ABEND }
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(montag.recipeId, cookedAt = 42L)

        ueberschreiben()(listOf(auf(1, Weekday.MONTAG)))

        val plan = planRepository.currentPlan()
        assertEquals(listOf("Treffer 1"), titelImPlan())
        assertFalse(plan.single().isCooked)
        // Dass es gekocht wurde, weiss der Plan trotzdem noch - fuer die Abwechslung.
        assertTrue(memory.cooked().isNotEmpty())
    }

    @Test
    fun `der zweite Anlauf legt nur das Fehlende dazu - der Rest der Woche bleibt`() = runTest {
        ueberschreiben()(listOf(auf(1, Weekday.MONTAG), auf(2, Weekday.DIENSTAG)))

        val gelegt = ueberschreiben()(listOf(auf(3, Weekday.MITTWOCH)), keepOthers = true)

        assertEquals(1, gelegt)
        assertEquals(listOf("Treffer 1", "Treffer 2", "Treffer 3"), titelImPlan())
        assertEquals(750.0, planRepository.savedBasket.single().amount)
    }

    @Test
    fun `beim Ergaenzen weicht, was auf dem Platz steht - und ein Gericht zieht um statt doppelt`() = runTest {
        ueberschreiben()(listOf(auf(1, Weekday.MONTAG), auf(2, Weekday.DIENSTAG), auf(3, Weekday.MITTWOCH)))

        // Treffer 4 kommt auf den Dienstag, Treffer 1 zieht vom Montag auf den Freitag.
        ueberschreiben()(listOf(auf(4, Weekday.DIENSTAG), auf(1, Weekday.FREITAG)), keepOthers = true)

        val plan = planRepository.currentPlan()
        assertEquals(listOf("Treffer 4", "Treffer 3", "Treffer 1"), titelImPlan())
        assertEquals(listOf(Weekday.DIENSTAG, Weekday.MITTWOCH, Weekday.FREITAG), plan.map { it.day })
    }

    @Test
    fun `ein Platz traegt ein Gericht, und ein Gericht steht nur einmal in der Woche`() = runTest {
        val gelegt = ueberschreiben()(
            listOf(auf(1, Weekday.MONTAG), auf(2, Weekday.MONTAG), auf(1, Weekday.DIENSTAG), auf(3, Weekday.MITTWOCH)),
        )

        assertEquals(2, gelegt)
        assertEquals(listOf("Treffer 1", "Treffer 3"), titelImPlan())
        assertEquals(listOf(Weekday.MONTAG, Weekday.MITTWOCH), planRepository.currentPlan().map { it.day })
    }

    @Test
    fun `ohne ein einziges Gericht bleibt die Woche, wie sie ist`() = runTest {
        planer().bauen()
        val vorher = planRepository.currentPlan()

        assertEquals(0, ueberschreiben()(emptyList()))

        assertEquals(vorher, planRepository.currentPlan())
    }

    @Test
    fun `was schon eingekauft und wieder gebraucht wird, bleibt abgehakt`() = runTest {
        ueberschreiben()(listOf(auf(1, Weekday.MONTAG)))
        shopping.replaceAll(planRepository.savedBasket.map { it.copy(isChecked = true) })

        ueberschreiben()(listOf(auf(2, Weekday.FREITAG)))

        assertTrue(planRepository.savedBasket.single().isChecked)
    }

    @Test
    fun `was von der Liste genommen war, steht nach dem Ueberschreiben wieder offen da`() = runTest {
        val leeren = ClearShoppingListUseCase(shopping)

        suspend fun naechsteWoche(aufraeumen: suspend () -> Unit): ShoppingItem {
            ueberschreiben()(listOf(auf(1, Weekday.MONTAG)))
            aufraeumen()
            assertTrue(shopping.getItems().isEmpty())
            ueberschreiben()(listOf(auf(2, Weekday.FREITAG)))
            return shopping.getItems().single()
        }

        // Gekauft, abgehakt und weggeraeumt: Die Kartoffeln von letzter Woche sind gegessen.
        val nachDemEinkauf = naechsteWoche {
            shopping.getItems().forEach { shopping.setChecked(it.id, true) }
            leeren.checkedOnly()
        }
        // Und wer die Liste ganz geleert hat, hat vielleicht gar nichts gekauft.
        val nachDemLeeren = naechsteWoche { leeren.everything() }

        assertEquals("Kartoffeln" to false, nachDemEinkauf.name to nachDemEinkauf.isChecked)
        assertEquals("Kartoffeln" to false, nachDemLeeren.name to nachDemLeeren.isChecked)
    }

    @Test
    fun `der zweite Anlauf gehoert zur selben Woche - was seither weggenommen wurde, bleibt weg`() = runTest {
        ueberschreiben()(listOf(auf(1, Weekday.MONTAG)))
        shopping.deleteItem(shopping.getItems().single().id)

        ueberschreiben()(listOf(auf(2, Weekday.DIENSTAG)), keepOthers = true)

        assertTrue(shopping.getItems().isEmpty())
    }

    private fun anpassen(profile: FakeUserProfileRepository) =
        AdjustPlanUseCase(profile, planRepository, recipes, classifier, generator, persister)

    @Test
    fun `wer fuer mehr Personen kocht, bekommt Mengen und Kosten umgerechnet - die Gerichte bleiben`() = runTest {
        val profil = profil()
        planer(profil).bauen()
        val vorher = planRepository.currentPlan()
        val einkaufVorher = planRepository.savedBasket.sumOf { it.price ?: 0.0 }
        assertTrue(vorher.all { it.servings == 2 })

        profil.update { it.copy(householdSize = 6) }
        assertTrue(anpassen(profil)())

        val nachher = planRepository.currentPlan()
        assertEquals(vorher.map { it.place to it.recipeId }, nachher.map { it.place to it.recipeId })
        assertTrue(nachher.all { it.servings == 6 })
        // Dreimal so viele Esser kosten rund dreimal so viel - nicht aufs Komma, weil Mengen
        // beim Umrechnen auf brauchbare Werte gerundet werden.
        vorher.zip(nachher).forEach { (alt, neu) -> assertTrue(neu.cost > alt.cost * 2, alt.title) }
        val verhaeltnis = nachher.sumOf { it.cost } / vorher.sumOf { it.cost }
        assertTrue(verhaeltnis in 2.5..3.5, "Verhaeltnis $verhaeltnis")
        assertTrue(planRepository.savedBasket.sumOf { it.price ?: 0.0 } > einkaufVorher)
    }

    @Test
    fun `wechselt der Hauptladen, folgen die Preise - nicht die Gerichte`() = runTest {
        val profil = profil { it.copy(stores = listOf(StoreChain.COOP, StoreChain.ALDI)) }
        planer(profil).bauen()
        val vorher = planRepository.currentPlan()
        val einkaufVorher = planRepository.savedBasket.sumOf { it.price ?: 0.0 }

        profil.update { ProfileEdits.mainStore(it, StoreChain.ALDI) }
        assertTrue(anpassen(profil)())

        val nachher = planRepository.currentPlan()
        assertEquals(vorher.map { it.place to it.recipeId }, nachher.map { it.place to it.recipeId })
        val verhaeltnis = StoreChain.ALDI.priceFactor / StoreChain.COOP.priceFactor
        vorher.zip(nachher).forEach { (alt, neu) -> assertEquals(alt.cost * verhaeltnis, neu.cost, 0.01, alt.title) }
        assertTrue(planRepository.savedBasket.sumOf { it.price ?: 0.0 } < einkaufVorher)
    }

    @Test
    fun `beim Umrechnen bleibt gekocht, was gekocht ist`() = runTest {
        val profil = profil()
        planer(profil).bauen()
        val gekocht = planRepository.currentPlan().first()
        MarkRecipeCookedUseCase(recipes, planRepository, memory)(gekocht.recipeId, cookedAt = 42L)

        profil.update { it.copy(householdSize = 3) }
        anpassen(profil)()

        assertEquals(42L, planRepository.currentPlan().first { it.place == gekocht.place }.cookedAt)
        assertEquals(1, planRepository.currentPlan().count { it.isCooked })
    }

    @Test
    fun `ohne Plan gibt es nichts umzurechnen`() = runTest {
        assertFalse(anpassen(profil())())

        assertTrue(planRepository.currentPlan().isEmpty())
    }

    @Test
    fun `ein Rezept, das im Plan steht, verschwindet beim Entfernen nur aus der Sammlung`() = runTest {
        planRepository.savePlan(
            listOf(PlanWrite(Weekday.MONTAG, MealSlot.ABEND, eigenes.id, 2, 9.0, MealLabel.ALLTAG)),
            emptyList(),
        )

        DeleteRecipeUseCase(recipes, planRepository)(eigenes.id)

        assertNotNull(recipes.getRecipe(eigenes.id))
        assertTrue(recipes.visible(RecipeFilter()).isEmpty())

        // Steht es nicht mehr im Plan, ist es beim naechsten Aufraeumen ganz weg.
        planRepository.savePlan(emptyList(), emptyList())
        recipes.deleteUnusedPlanRecipes()
        assertNull(recipes.getRecipe(eigenes.id))
    }

    @Test
    fun `auf die Einkaufsliste kommt ein Rezept in der Menge fuer den eigenen Haushalt`() = runTest {
        val aufDieListe = AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())

        aufDieListe(listOf(eigenes.id), persons = 2)

        // Das Rezept ist fuer vier gedacht - fuer zwei braucht es die Haelfte.
        val hackfleisch = shopping.getItems().first { it.name == "Hackfleisch" }
        assertEquals(400.0, hackfleisch.amount)
        assertEquals(IngredientUnit.GRAMM, hackfleisch.unit)
    }

    @Test
    fun `nennt das Rezept keine Portionen, gilt die Annahme aus der Rueckfrage`() = runTest {
        val ohneAngabe = eigenes.copy(id = 2L, title = "Tante Rosas Eintopf", servings = null)
        recipes.saveRecipe(ohneAngabe)
        val aufDieListe = AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())

        // "Das Rezept reicht fuer 8" - fuer zwei braucht es ein Viertel.
        aufDieListe(listOf(2L), persons = 2, assumedServings = 8)

        assertEquals(200.0, shopping.getItems().first { it.name == "Hackfleisch" }.amount)
    }

    @Test
    fun `eine genannte Portionszahl merkt sich das Rezept - danach stimmt die Rechnung von selbst`() = runTest {
        val ohneAngabe = eigenes.copy(id = 2L, title = "Tante Rosas Eintopf", servings = null)
        recipes.saveRecipe(ohneAngabe)
        val aufDieListe = AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())

        RememberServingsUseCase(recipes, adjustPlanFor(recipes))(2L, servings = 8)
        aufDieListe(listOf(2L), persons = 4)

        assertEquals(8, recipes.getRecipe(2L)?.servings)
        assertEquals(400.0, shopping.getItems().first { it.name == "Hackfleisch" }.amount)
    }

    private suspend fun imEinkauf() = planRepository.savedBasket.associate { it.name to it.amount }

    @Test
    fun `sagt jemand, fuer wie viele ein geplantes Rezept reicht, stimmt auch der Einkauf der Woche`() = runTest {
        val profil = profil()
        val ohneAngabe = eigenes.copy(id = 2L, title = "Tante Rosas Eintopf", servings = null)
        recipes.saveRecipe(ohneAngabe)
        ueberschreiben(profil)(listOf(PlacedRecipe(ohneAngabe, PlanPlace(Weekday.MONTAG, MealSlot.ABEND))))

        RememberServingsUseCase(recipes, anpassen(profil))(2L, servings = 8)

        // 800 g fuer acht sind 200 g fuer die zwei, die hier essen.
        assertEquals(200.0, imEinkauf()["Hackfleisch"])
    }

    @Test
    fun `wird ein geplantes Rezept bearbeitet, folgt der Einkauf - Gekauftes bleibt abgehakt`() = runTest {
        val profil = profil()
        ueberschreiben(profil)(listOf(PlacedRecipe(eigenes, PlanPlace(Weekday.MONTAG, MealSlot.ABEND))))
        shopping.update { posten -> posten.map { it.copy(isChecked = it.name == "Zwiebeln") } }

        SaveRecipeUseCase(recipes, InstructionSplitter(), anpassen(profil))(
            eigenes.copy(
                ingredients = listOf(
                    Ingredient(name = "Hackfleisch", amount = 1200.0, unit = IngredientUnit.GRAMM),
                    Ingredient(name = "Zwiebeln", amount = 200.0, unit = IngredientUnit.GRAMM),
                    Ingredient(name = "Kartoffeln", amount = 800.0, unit = IngredientUnit.GRAMM),
                ),
            ),
        )

        assertEquals(mapOf("Hackfleisch" to 600.0, "Zwiebeln" to 100.0, "Kartoffeln" to 400.0), imEinkauf())
        assertEquals(listOf("Zwiebeln"), planRepository.savedBasket.filter { it.isChecked }.map { it.name })
    }

    @Test
    fun `auch eine Korrektur beim Import kommt im Einkauf an`() = runTest {
        val profil = profil()
        val vonDerSeite = eigenes.copy(id = 0L, sourceUrl = "https://a.example/hackbraten")
        val id = recipes.saveRecipe(vonDerSeite.copy(title = "Hackbraten vom Blech", inCollection = false))
        val imPlan = recipes.getRecipe(id)!!
        ueberschreiben(profil)(listOf(PlacedRecipe(imPlan, PlanPlace(Weekday.MONTAG, MealSlot.ABEND))))

        val korrigiert = vonDerSeite.copy(
            ingredients = listOf(Ingredient(name = "Hackfleisch", amount = 400.0, unit = IngredientUnit.GRAMM)),
        )
        SaveRecipeUseCase(recipes, InstructionSplitter(), anpassen(profil))(korrigiert, original = vonDerSeite)

        assertEquals(mapOf("Hackfleisch" to 200.0), imEinkauf())
    }

    @Test
    fun `steht das Rezept nicht im Plan, bleibt der unberuehrt`() = runTest {
        val profil = profil()
        ueberschreiben(profil)(listOf(auf(1, Weekday.MONTAG)))
        val vorher = planRepository.currentPlan()
        profil.update { it.copy(householdSize = 6) }

        SaveRecipeUseCase(recipes, InstructionSplitter(), anpassen(profil))(eigenes.copy(title = "Hackbraten"))

        assertEquals(vorher, planRepository.currentPlan())
    }

    @Test
    fun `zweimal dasselbe Rezept auf die Liste zaehlt die Mengen zusammen`() = runTest {
        val aufDieListe = AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())

        aufDieListe(listOf(eigenes.id), persons = 4)
        aufDieListe(listOf(eigenes.id), persons = 2)

        // 800 g fuer vier und 400 g fuer zwei - ein Posten, nicht zwei: 1,2 kg.
        val hackfleisch = shopping.getItems().filter { it.name == "Hackfleisch" }
        assertEquals(listOf(1.2 to IngredientUnit.KILOGRAMM), hackfleisch.map { it.amount to it.unit })
    }

    @Test
    fun `ohne Personenangabe kommen die Mengen so auf die Liste, wie das Rezept sie nennt`() = runTest {
        val aufDieListe = AddRecipesToShoppingListUseCase(recipes, shopping, ShoppingListAggregator())

        aufDieListe(listOf(eigenes.id))

        assertEquals(800.0, shopping.getItems().first { it.name == "Hackfleisch" }.amount)
    }
}
