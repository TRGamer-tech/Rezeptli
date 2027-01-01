package ch.rezeptli.app.presentation.plan

import android.database.sqlite.SQLiteFullException
import app.cash.turbine.test
import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckTitles
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.plan.FindUnfittingMealsUseCase
import ch.rezeptli.app.domain.plan.GetPlanOfferUseCase
import ch.rezeptli.app.domain.plan.MealLabel
import ch.rezeptli.app.domain.plan.ObservePlanUseCase
import ch.rezeptli.app.domain.plan.PlanCandidateSource
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.plan.PlanGenerator
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.plan.PlanPersister
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.plan.ReplaceMealUseCase
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.ObservePlanCostUseCase
import ch.rezeptli.app.domain.usecase.ObserveShoppingListUseCase
import ch.rezeptli.app.fake.FakePlanMemory
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakePlanStock
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeShoppingListRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.util.MainDispatcherExtension
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** Die Frage vor dem Bauen: woraus soll die Woche entstehen - und wann wird gar nicht erst gefragt. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlanViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private fun rezept(id: Long, gekocht: Int = 0) = Recipe(
        id = id,
        title = "Rösti $id",
        instructions = "Braten.",
        ingredients = listOf(Ingredient(name = "Kartoffeln"), Ingredient(name = "Butter")),
        cookCount = gekocht,
    )

    private val montag = PlanEntry(
        day = Weekday.MONTAG,
        recipeId = 1L,
        title = "Rösti 1",
        photoUri = null,
        prepTimeMinutes = null,
        servings = 2,
        cost = 5.0,
        label = MealLabel.ALLTAG,
    )

    private val profile = FakeUserProfileRepository(UserProfile())

    private fun viewModel(
        rezepte: List<Recipe>,
        plan: List<PlanEntry> = emptyList(),
        replaceMeal: ReplaceMealUseCase? = null,
        shopping: FakeShoppingListRepository = FakeShoppingListRepository(),
    ): PlanViewModel {
        val recipes = FakeRecipeRepository(rezepte)
        val planRepository = FakePlanRepository(plan)
        val web = FakeWebRecipeRepository()
        val classifier = RecipeClassifier()
        val generator = PlanGenerator(ShoppingListAggregator())
        val source = PlanCandidateSource(
            buildDeck = BuildSwipeDeckUseCase(
                web,
                profile,
                CuratedDeckBuilder(),
                DeckTitles(classifier),
                mainDispatcher.testDispatcher,
            ),
            loadWebRecipe = LoadWebRecipeUseCase(web, IngredientTextParser(), InstructionSplitter(), NoTranslation),
            recipeRepository = recipes,
            classifier = classifier,
            dispatcher = mainDispatcher.testDispatcher,
            store = FakePlanStock(),
        )
        return PlanViewModel(
            profileRepository = profile,
            observePlan = ObservePlanUseCase(planRepository),
            observeShoppingList = ObserveShoppingListUseCase(shopping),
            observePlanCost = ObservePlanCostUseCase(shopping),
            replaceMeal = replaceMeal ?: ReplaceMealUseCase(
                profile,
                planRepository,
                recipes,
                source,
                classifier,
                generator,
                PlanPersister(recipes, planRepository, Dispatchers.Unconfined),
                FakePlanMemory(),
            ),
            findUnfittingMeals = FindUnfittingMealsUseCase(recipes, classifier, Dispatchers.Unconfined),
            getPlanOffer = GetPlanOfferUseCase(profile, source, generator),
        )
    }

    /** Wie der Bildschirm: Erst wer zusieht, bringt den Zustand in Gang. */
    private fun TestScope.beobachte(viewModel: PlanViewModel) =
        viewModel.uiState.launchIn(backgroundScope + mainDispatcher.testDispatcher)

    @Test
    fun `neu bauen fragt, woraus - mit der letzten Auswahl und den Zahlen dazu`() = runTest {
        profile.update { it.copy(recipeChoice = RecipeChoice.GESPEICHERT) }
        val viewModel = viewModel(listOf(rezept(1), rezept(2, gekocht = 3)), plan = listOf(montag))
        beobachte(viewModel)

        viewModel.onBuildRequest()

        assertEquals(
            BuildQuestion(
                replacesPlan = true,
                selected = RecipeChoice.GESPEICHERT,
                offer = PlanOffer(meals = 10, saved = 2, cooked = 1),
            ),
            viewModel.uiState.value.buildQuestion,
        )
    }

    @Test
    fun `was gekauft und weggeraeumt ist, kostet trotzdem - und zaehlt nicht mehr als Posten`() = runTest {
        fun posten(name: String, preis: Double, fromPlan: Boolean) =
            ShoppingItem(name = name, matchKey = name.lowercase(), price = preis, isChecked = true, fromPlan = fromPlan)
        val shopping = FakeShoppingListRepository(
            listOf(
                posten("Reis", 3.4, fromPlan = true),
                posten("Lachs", 7.9, fromPlan = true),
                posten("Kaffee", 9.0, false),
            ),
        )
        val viewModel = viewModel(listOf(rezept(1)), plan = listOf(montag), shopping = shopping)
        beobachte(viewModel)
        assertEquals(11.3, viewModel.uiState.value.estimatedCost, 0.001)

        shopping.deleteChecked()

        assertEquals(11.3, viewModel.uiState.value.estimatedCost, 0.001)
        assertEquals(0, viewModel.uiState.value.itemsTotal)
    }

    @Test
    fun `die Auswahl wird gemerkt, bevor gebaut wird`() = runTest {
        val viewModel = viewModel(listOf(rezept(1, gekocht = 1)), plan = listOf(montag))
        beobachte(viewModel)

        viewModel.events.test {
            viewModel.onBuildRequest()
            viewModel.onChoiceSelect(RecipeChoice.HAEUFIG_GEKOCHT)
            viewModel.onBuildConfirm()

            assertEquals(PlanEvent.Build, awaitItem())
            assertEquals(RecipeChoice.HAEUFIG_GEKOCHT, profile.current.recipeChoice)
            assertNull(viewModel.uiState.value.buildQuestion)
            expectNoEvents()
        }
    }

    @Test
    fun `abbrechen baut nichts und merkt sich nichts`() = runTest {
        val viewModel = viewModel(listOf(rezept(1)), plan = listOf(montag))
        beobachte(viewModel)

        viewModel.events.test {
            viewModel.onBuildRequest()
            viewModel.onChoiceSelect(RecipeChoice.NEU)
            viewModel.onBuildDismiss()

            expectNoEvents()
            assertEquals(RecipeChoice.GEMISCHT, profile.current.recipeChoice)
        }
    }

    @Test
    fun `wer noch nichts gespeichert hat, wird nicht gefragt - der erste Plan steht nach einem Tipp`() = runTest {
        val viewModel = viewModel(emptyList())
        beobachte(viewModel)

        viewModel.events.test {
            viewModel.onBuildRequest()

            assertEquals(PlanEvent.Build, awaitItem())
            assertNull(viewModel.uiState.value.buildQuestion)
        }
    }

    @Test
    fun `ohne Plan, aber mit eigenen Rezepten, kommt die Frage auch beim ersten Mal`() = runTest {
        val viewModel = viewModel(listOf(rezept(1)))
        beobachte(viewModel)

        viewModel.onBuildRequest()

        val frage = viewModel.uiState.value.buildQuestion!!
        assertEquals(false, frage.replacesPlan)
        assertEquals(1, frage.offer?.saved)
    }

    @Test
    fun `laesst sich eine getauschte Mahlzeit nicht speichern, steht das da - und der naechste Tipp geht`() = runTest {
        val tauschen = mockk<ReplaceMealUseCase>()
        coEvery { tauschen(any(), any(), any()) } throws SQLiteFullException("database or disk is full") andThen true
        val viewModel = viewModel(listOf(rezept(1)), plan = listOf(montag), replaceMeal = tauschen)
        beobachte(viewModel)

        viewModel.events.test {
            viewModel.onReplace(montag.day, montag.slot)
            assertEquals(PlanEvent.NotSaved, awaitItem())
            assertNull(viewModel.uiState.value.replacing)

            viewModel.onReplace(montag.day, montag.slot)
            expectNoEvents()
        }
        coVerify(exactly = 2) { tauschen(any(), any(), any()) }
    }

    @Test
    fun `gibt die gemerkte Auswahl nichts mehr her, ist gemischt vorgewaehlt`() = runTest {
        profile.update { it.copy(recipeChoice = RecipeChoice.HAEUFIG_GEKOCHT) }
        val viewModel = viewModel(listOf(rezept(1)), plan = listOf(montag))
        beobachte(viewModel)

        viewModel.onBuildRequest()

        val frage = viewModel.uiState.value.buildQuestion!!
        assertEquals(RecipeChoice.GEMISCHT, frage.selected)
        assertTrue(!frage.offer!!.isAvailable(RecipeChoice.HAEUFIG_GEKOCHT))
    }
}
