package ch.rezeptli.app.fake

import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.repository.ShoppingListRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-Memory-Ersatz fuer die Einkaufsliste. */
class FakeShoppingListRepository(
    initialItems: List<ShoppingItem> = emptyList(),
) : ShoppingListRepository {
    private val rows = MutableStateFlow(
        initialItems.mapIndexed { index, item -> item.copy(id = index.toLong() + 1) },
    )
    private var nextId: Long = initialItems.size.toLong() + 1

    private fun List<ShoppingItem>.visible() = filterNot { it.isRemoved }

    override fun observeItems(): Flow<List<ShoppingItem>> = rows.map { it.visible() }

    override fun observeOpenCount(): Flow<Int> = rows.map { list -> list.visible().count { !it.isChecked } }

    override fun observePlanCost(): Flow<Double> =
        rows.map { list -> list.filter { it.fromPlan }.sumOf { it.price ?: 0.0 } }

    override suspend fun getItems(): List<ShoppingItem> = rows.value.visible()

    override suspend fun update(change: (List<ShoppingItem>) -> List<ShoppingItem>) = replaceAll(change(rows.value))

    /** Nur fuer Tests: setzt die ganze Liste. */
    fun replaceAll(items: List<ShoppingItem>) {
        rows.value = items.map { item -> if (item.id == 0L) item.copy(id = nextId++) else item }
    }

    override suspend fun addItem(item: ShoppingItem) {
        rows.value = rows.value + item.copy(id = nextId++)
    }

    override suspend fun setChecked(itemId: Long, checked: Boolean) {
        rows.value = rows.value.map { if (it.id == itemId) it.copy(isChecked = checked) else it }
    }

    override suspend fun deleteItem(itemId: Long) = remove { it.id == itemId }

    override suspend fun restoreItem(item: ShoppingItem) {
        rows.value = if (item.fromPlan) {
            rows.value.map { if (it.id == item.id) it.copy(isRemoved = false) else it }
        } else {
            rows.value + item
        }
    }

    override suspend fun deleteChecked() = remove { it.isChecked }

    override suspend fun clear() = remove { true }

    /** Wie die Datenbank: Was der Plan braucht, wird ausgeblendet, Eigenes geloescht. */
    private fun remove(which: (ShoppingItem) -> Boolean) {
        rows.value = rows.value
            .filterNot { which(it) && !it.fromPlan }
            .map { if (which(it)) it.copy(isRemoved = true) else it }
    }
}
