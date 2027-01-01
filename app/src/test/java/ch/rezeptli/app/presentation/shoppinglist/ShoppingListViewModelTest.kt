package ch.rezeptli.app.presentation.shoppinglist

import app.cash.turbine.test
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.usecase.AddManualShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.ClearShoppingListUseCase
import ch.rezeptli.app.domain.usecase.DeleteShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.ObserveShoppingListUseCase
import ch.rezeptli.app.domain.usecase.RestoreShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.SetShoppingItemCheckedUseCase
import ch.rezeptli.app.fake.FakeShoppingListRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class ShoppingListViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val eigener =
        ShoppingItem(name = "Kaffee", matchKey = "kaffee", isChecked = true, isManual = true, addedAt = 9L)
    private val geplanter = ShoppingItem(
        name = "Reis",
        matchKey = "reis",
        amount = 300.0,
        unit = IngredientUnit.GRAMM,
        packText = "1 kg",
        price = 3.4,
        fromPlan = true,
    )

    @Test
    fun `ein Tipp daneben laesst sich zuruecknehmen - der Posten steht wieder da, wie er war`() = runTest {
        val liste = FakeShoppingListRepository(listOf(eigener, geplanter))
        val viewModel = ShoppingListViewModel(
            observeShoppingList = ObserveShoppingListUseCase(liste),
            setChecked = SetShoppingItemCheckedUseCase(liste),
            deleteItem = DeleteShoppingItemUseCase(liste),
            restoreItem = RestoreShoppingItemUseCase(liste),
            addManualItem = AddManualShoppingItemUseCase(liste),
            clearShoppingList = ClearShoppingListUseCase(liste),
            profileRepository = FakeUserProfileRepository(),
        )
        val vorher = viewModel.uiState.value.items
        assertEquals(2, vorher.size)

        viewModel.events.test {
            vorher.forEach { posten ->
                viewModel.onDelete(posten)
                assertEquals(ShoppingListEvent.ItemDeleted(posten), awaitItem())
                assertEquals(vorher - posten, viewModel.uiState.value.items)

                viewModel.onUndoDelete(posten)
                assertEquals(
                    vorher.toSet(),
                    viewModel.uiState.value.items
                        .toSet(),
                    posten.name,
                )
            }
        }
    }
}
