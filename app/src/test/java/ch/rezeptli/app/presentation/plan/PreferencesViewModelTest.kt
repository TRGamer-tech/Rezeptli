package ch.rezeptli.app.presentation.plan

import app.cash.turbine.test
import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckTitles
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.plan.AdjustPlanUseCase
import ch.rezeptli.app.domain.plan.GetPlanOfferUseCase
import ch.rezeptli.app.domain.plan.MealLabel
import ch.rezeptli.app.domain.plan.ObservePlanUseCase
import ch.rezeptli.app.domain.plan.PlanCandidateSource
import ch.rezeptli.app.domain.plan.PlanGenerator
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.plan.PlanPersister
import ch.rezeptli.app.domain.plan.PlanWrite
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.Mood
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.StoreChain
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.settings.AppearanceRepository
import ch.rezeptli.app.domain.settings.ThemeChoice
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakePlanStock
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Die Vorlieben-Seite: Was sofort gilt und was erst mit dem naechsten Plan.
 *
 * Aufgefallen war, dass Personenzahl und Laden zwar gespeichert wurden, der bestehende Plan
 * aber weiter mit den alten Mengen und Preisen dastand - unter dem Namen des neuen Ladens.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private class FakeAppearance : AppearanceRepository {
        override val reduceMotion = MutableStateFlow(false)

        override suspend fun setReduceMotion(reduce: Boolean) {
            reduceMotion.value = reduce
        }

        override val theme = MutableStateFlow(ThemeChoice.SYSTEM)

        override suspend fun setTheme(choice: ThemeChoice) {
            theme.value = choice
        }
    }

    private val gratin = Recipe(
        id = 1L,
        title = "Kartoffelgratin",
        instructions = "Im Ofen backen.",
        ingredients = listOf(
            Ingredient(name = "Kartoffeln", amount = 800.0, unit = IngredientUnit.GRAMM),
            Ingredient(name = "Rahm", amount = 2.0, unit = IngredientUnit.DEZILITER),
        ),
        servings = 4,
    )

    private val profile = FakeUserProfileRepository(
        UserProfile(
            country = Country.SCHWEIZ,
            householdSize = 2,
            stores = listOf(StoreChain.COOP, StoreChain.ALDI),
            onboardingCompleted = true,
        ),
    )
    private val plan = FakePlanRepository()
    private val recipes = FakeRecipeRepository(listOf(gratin)).also { it.plan = plan }
    private val appearance = FakeAppearance()

    private fun createViewModel(
        recipes: FakeRecipeRepository = this.recipes,
        generator: PlanGenerator = PlanGenerator(ShoppingListAggregator()),
        classifier: RecipeClassifier = RecipeClassifier(),
        web: FakeWebRecipeRepository = FakeWebRecipeRepository(),
    ) = PreferencesViewModel(
        profileRepository = profile,
        appearanceRepository = appearance,
        observePlan = ObservePlanUseCase(plan),
        getPlanOffer = GetPlanOfferUseCase(
            profile,
            PlanCandidateSource(
                buildDeck = BuildSwipeDeckUseCase(
                    web,
                    profile,
                    CuratedDeckBuilder(),
                    DeckTitles(classifier),
                    mainDispatcher.testDispatcher,
                ),
                loadWebRecipe = LoadWebRecipeUseCase(
                    web,
                    IngredientTextParser(),
                    InstructionSplitter(),
                    NoTranslation,
                ),
                recipeRepository = recipes,
                classifier = classifier,
                dispatcher = mainDispatcher.testDispatcher,
                store = FakePlanStock(),
            ),
            generator,
        ),
        adjustPlan = AdjustPlanUseCase(
            profileRepository = profile,
            planRepository = plan,
            recipeRepository = recipes,
            classifier = classifier,
            generator = generator,
            persister = PlanPersister(recipes, plan, Dispatchers.Unconfined),
        ),
    )

    private suspend fun mitPlan() {
        plan.savePlan(
            listOf(PlanWrite(Weekday.MONTAG, MealSlot.ABEND, gratin.id, 2, 5.0, MealLabel.ALLTAG)),
            emptyList(),
        )
    }

    @Test
    fun `eine Person mehr rechnet den bestehenden Plan sofort um`() = runTest {
        mitPlan()
        val viewModel = createViewModel()

        viewModel.onPersonsChange(+1)
        viewModel.onPersonsChange(+1)
        advanceUntilIdle()

        assertEquals(4, profile.current.persons)
        val mahlzeit = plan.currentPlan().single()
        assertEquals(gratin.id, mahlzeit.recipeId)
        assertEquals(4, mahlzeit.servings)
        // Fuer vier braucht es, was im Rezept steht - vorher war es die Haelfte.
        assertEquals(800.0, plan.savedBasket.first { it.name == "Kartoffeln" }.amount)
    }

    @Test
    fun `ein neuer Hauptladen rechnet die Preise des bestehenden Plans um`() = runTest {
        mitPlan()
        val viewModel = createViewModel()
        // Erst einmal mit dem geltenden Laden rechnen lassen, dann wechseln.
        viewModel.onPersonsChange(+1)
        advanceUntilIdle()
        val beiCoop = plan.currentPlan().single().cost

        viewModel.onMainStore(StoreChain.ALDI)
        advanceUntilIdle()

        assertEquals(StoreChain.ALDI, profile.current.store)
        val beiAldi = plan.currentPlan().single().cost
        assertEquals(beiCoop * StoreChain.ALDI.priceFactor / StoreChain.COOP.priceFactor, beiAldi, 0.01)
        assertTrue(beiAldi < beiCoop)
    }

    @Test
    fun `ein weiterer Laden zum Vergleich aendert am Plan nichts`() = runTest {
        mitPlan()
        val viewModel = createViewModel()
        val vorher = plan.currentPlan()

        viewModel.onStoreToggle(StoreChain.MIGROS)
        advanceUntilIdle()

        assertEquals(listOf(StoreChain.COOP, StoreChain.ALDI, StoreChain.MIGROS), profile.current.stores)
        assertSame(vorher.single(), plan.currentPlan().single())
    }

    @Test
    fun `eine Stimmung laesst den bestehenden Plan in Ruhe`() = runTest {
        mitPlan()
        val viewModel = createViewModel()
        val vorher = plan.currentPlan()

        viewModel.onMoodToggle(Mood.SCHNELL)
        advanceUntilIdle()

        assertEquals(setOf(Mood.SCHNELL), profile.current.moods)
        assertSame(vorher.single(), plan.currentPlan().single())
    }

    @Test
    fun `zuruecksetzen loescht die Angaben, aber nicht die Gerichte im Plan`() = runTest {
        profile.update { it.copy(firstName = "Mara", householdSize = 5) }
        mitPlan()
        val viewModel = createViewModel()

        viewModel.onResetRequest()
        viewModel.onResetConfirm()
        advanceUntilIdle()

        assertEquals(UserProfile(onboardingCompleted = true), profile.current)
        val mahlzeit = plan.currentPlan().single()
        assertEquals(gratin.id, mahlzeit.recipeId)
        // Ohne Angabe wird fuer zwei gekocht - der Plan zeigt, was jetzt gilt.
        assertEquals(2, mahlzeit.servings)
    }

    @Test
    fun `neu bauen fragt auch von hier aus, bevor die bestehende Woche weicht`() = runTest {
        // Frueher genuegte hier ein Tipp, und die Woche war weg - samt allem Abgehakten.
        mitPlan()
        val viewModel = createViewModel()
        viewModel.uiState.launchIn(backgroundScope + mainDispatcher.testDispatcher)

        viewModel.events.test {
            viewModel.onBuildRequest()
            assertEquals(
                BuildQuestion(
                    replacesPlan = true,
                    selected = RecipeChoice.GEMISCHT,
                    offer = PlanOffer(meals = 10, saved = 1, cooked = 0),
                ),
                viewModel.uiState.value.buildQuestion,
            )
            viewModel.onBuildDismiss()
            assertNull(viewModel.uiState.value.buildQuestion)
            expectNoEvents()

            viewModel.onBuildRequest()
            viewModel.onChoiceSelect(RecipeChoice.GESPEICHERT)
            viewModel.onBuildConfirm()
            assertEquals(PreferencesEvent.Build, awaitItem())
            assertEquals(RecipeChoice.GESPEICHERT, profile.current.recipeChoice)
        }
    }

    @Test
    fun `gibt es nichts zu fragen und nichts zu verlieren, wird auch von hier aus gleich gebaut`() = runTest {
        val viewModel = createViewModel(recipes = FakeRecipeRepository())

        viewModel.events.test {
            viewModel.onBuildRequest()
            assertEquals(PreferencesEvent.Build, awaitItem())
        }
    }

    @Test
    fun `beim Zuruecksetzen gilt die Einrichtung keinen Moment lang als offen`() = runTest {
        // Ein einziger Stand ohne diesen Vermerk genuegte: Die App zeigte die Begruessung und
        // landete danach auf dem Plan statt wieder in den Vorlieben.
        createViewModel().onResetConfirm()
        advanceUntilIdle()

        assertTrue(profile.history.isNotEmpty())
        assertTrue(profile.history.all { it.onboardingCompleted })
    }

    @Test
    fun `Bewegung und Design gehoeren nicht zu den Vorlieben und ueberstehen das Zuruecksetzen`() = runTest {
        val viewModel = createViewModel()

        viewModel.onReduceMotionChange(true)
        viewModel.onThemeSelect(ThemeChoice.DUNKEL)
        viewModel.onResetConfirm()
        advanceUntilIdle()

        assertTrue(appearance.reduceMotion.value)
        assertEquals(ThemeChoice.DUNKEL, appearance.theme.value)
    }

    @Test
    fun `ein unbekannter gespeicherter Wert faellt auf das Design des Geraets zurueck`() {
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromName(null))
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromName("LILA"))
        assertEquals(ThemeChoice.MATERIAL_YOU, ThemeChoice.fromName("MATERIAL_YOU"))
    }
}
