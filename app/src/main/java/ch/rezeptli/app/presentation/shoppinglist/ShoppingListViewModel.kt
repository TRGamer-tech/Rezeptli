package ch.rezeptli.app.presentation.shoppinglist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.model.IngredientCategory
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.profile.Currency
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.usecase.AddManualShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.ClearShoppingListUseCase
import ch.rezeptli.app.domain.usecase.DeleteShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.ObserveShoppingListUseCase
import ch.rezeptli.app.domain.usecase.RestoreShoppingItemUseCase
import ch.rezeptli.app.domain.usecase.SetShoppingItemCheckedUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ShoppingListUiState(
    val isLoading: Boolean = true,
    val items: List<ShoppingItem> = emptyList(),
    val newItemName: String = "",
    val isClearDialogVisible: Boolean = false,
    /** Die Waehrung des Landes aus den Vorlieben - in ihr stehen die geschaetzten Preise. */
    val currency: Currency = Currency.CHF,
) {
    /** Nach Warengruppe gebuendelt, in der Reihenfolge des Ladenrundgangs. */
    val grouped: List<Pair<IngredientCategory, List<ShoppingItem>>>
        get() = items
            .groupBy { it.category }
            .toList()
            .sortedBy { (category, _) -> category.ordinal }
            // Abgehakte sinken ans Ende ihrer Gruppe: Was noch fehlt, bleibt oben im Blick.
            .map { (category, group) ->
                category to group.sortedWith(compareBy({ it.isChecked }, { it.name.lowercase() }))
            }

    val openCount: Int get() = items.count { !it.isChecked }

    val checkedCount: Int get() = items.count { it.isChecked }

    val isEmpty: Boolean get() = items.isEmpty()

    /** Geschaetzter Preis aller Posten, fuer die einer bekannt ist. */
    val estimatedTotal: Double get() = items.sumOf { it.price ?: 0.0 }
}

sealed interface ShoppingListEvent {
    data class ItemDeleted(val item: ShoppingItem) : ShoppingListEvent
}

@HiltViewModel
class ShoppingListViewModel @Inject constructor(
    observeShoppingList: ObserveShoppingListUseCase,
    private val setChecked: SetShoppingItemCheckedUseCase,
    private val deleteItem: DeleteShoppingItemUseCase,
    private val restoreItem: RestoreShoppingItemUseCase,
    private val addManualItem: AddManualShoppingItemUseCase,
    private val clearShoppingList: ClearShoppingListUseCase,
    profileRepository: UserProfileRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ShoppingListUiState())
    val uiState: StateFlow<ShoppingListUiState> = _uiState.asStateFlow()

    private val _events = Channel<ShoppingListEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        observeShoppingList()
            .onEach { items -> _uiState.update { it.copy(items = items, isLoading = false) } }
            .launchIn(viewModelScope)

        profileRepository.profile
            .map { it.market.currency }
            .distinctUntilChanged()
            .onEach { currency -> _uiState.update { it.copy(currency = currency) } }
            .launchIn(viewModelScope)
    }

    fun onCheckedChange(item: ShoppingItem, checked: Boolean) {
        viewModelScope.launch { setChecked(item.id, checked) }
    }

    fun onDelete(item: ShoppingItem) {
        viewModelScope.launch {
            deleteItem(item.id)
            _events.send(ShoppingListEvent.ItemDeleted(item))
        }
    }

    /** Der Papierkorb liegt gleich neben dem Haken - ein Tipp daneben soll nichts kosten. */
    fun onUndoDelete(item: ShoppingItem) {
        viewModelScope.launch { restoreItem(item) }
    }

    fun onNewItemNameChange(name: String) {
        _uiState.update { it.copy(newItemName = name) }
    }

    fun onAddItem() {
        val name = _uiState.value.newItemName
        if (name.isBlank()) return
        viewModelScope.launch {
            addManualItem(name)
            _uiState.update { it.copy(newItemName = "") }
        }
    }

    fun onRemoveChecked() {
        viewModelScope.launch { clearShoppingList.checkedOnly() }
    }

    fun onClearRequest() {
        _uiState.update { it.copy(isClearDialogVisible = true) }
    }

    fun onClearDismiss() {
        _uiState.update { it.copy(isClearDialogVisible = false) }
    }

    fun onClearConfirm() {
        _uiState.update { it.copy(isClearDialogVisible = false) }
        viewModelScope.launch { clearShoppingList.everything() }
    }
}
