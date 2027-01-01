package ch.rezeptli.app.presentation.recipedetail

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.usecase.AddRecipesToShoppingListUseCase
import ch.rezeptli.app.domain.usecase.DeleteRecipeUseCase
import ch.rezeptli.app.domain.usecase.KeepRecipeUseCase
import ch.rezeptli.app.domain.usecase.MarkRecipeCookedUseCase
import ch.rezeptli.app.domain.usecase.ObserveRecipeUseCase
import ch.rezeptli.app.domain.usecase.RememberServingsUseCase
import ch.rezeptli.app.fake.FakePlanMemory
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeShoppingListRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.adjustPlanFor
import ch.rezeptli.app.presentation.navigation.Destinations
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class RecipeDetailViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val sammlung = FakeRecipeRepository(
        listOf(Recipe(id = 1L, title = "Rösti", lastCookedAt = 1_700_000_000_000L, cookCount = 2)),
    )
    private val plan = FakePlanRepository()

    private fun createViewModel() = RecipeDetailViewModel(
        savedStateHandle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to 1L)),
        observeRecipe = ObserveRecipeUseCase(sammlung),
        deleteRecipe = DeleteRecipeUseCase(sammlung, plan),
        markRecipeCooked = MarkRecipeCookedUseCase(sammlung, plan, FakePlanMemory()),
        keepRecipe = KeepRecipeUseCase(sammlung),
        addToShoppingList = AddRecipesToShoppingListUseCase(
            sammlung,
            FakeShoppingListRepository(),
            ShoppingListAggregator(),
        ),
        rememberServings = RememberServingsUseCase(sammlung, adjustPlanFor(sammlung)),
        profileRepository = FakeUserProfileRepository(),
    )

    @Test
    fun `ein versehentlicher Vermerk laesst sich gleich wieder zuruecknehmen, samt frueherem Datum`() = runTest {
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onCookedConfirm()
            assertEquals(RecipeDetailEvent.MarkedAsCooked, awaitItem())
            assertEquals(3, sammlung.current(1L)?.cookCount)

            viewModel.onCookedClear()
            assertEquals(RecipeDetailEvent.CookedCleared, awaitItem())
        }

        assertEquals(1_700_000_000_000L, sammlung.current(1L)?.lastCookedAt)
        assertEquals(2, sammlung.current(1L)?.cookCount)
    }
}
