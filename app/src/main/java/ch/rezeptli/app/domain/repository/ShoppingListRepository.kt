package ch.rezeptli.app.domain.repository

import ch.rezeptli.app.domain.model.ShoppingItem
import kotlinx.coroutines.flow.Flow

/**
 * Zugriff auf die Einkaufsliste.
 *
 * Was der Wochenplan braucht, wird beim Entfernen nur ausgeblendet ([ShoppingItem.isRemoved]);
 * eigene Posten verschwinden ganz. Ausgeblendetes zaehlt nirgends mit ausser bei den Kosten des Plans.
 */
interface ShoppingListRepository {
    fun observeItems(): Flow<List<ShoppingItem>>

    /** Anzahl noch offener Posten - fuer die Anzeige am Einkaufslisten-Symbol. */
    fun observeOpenCount(): Flow<Int>

    /** Was der ganze Einkauf des Plans kostet - auch, was gekauft und schon von der Liste genommen ist. */
    fun observePlanCost(): Flow<Double>

    suspend fun getItems(): List<ShoppingItem>

    /**
     * Aendert die Liste in einem Zug: [change] bekommt alle Posten, auch die ausgeblendeten, und
     * liefert, was danach dasteht. Was waehrenddessen abgehakt wird, geht nicht verloren.
     */
    suspend fun update(change: (List<ShoppingItem>) -> List<ShoppingItem>)

    suspend fun addItem(item: ShoppingItem)

    suspend fun setChecked(itemId: Long, checked: Boolean)

    suspend fun deleteItem(itemId: Long)

    /** Nimmt [deleteItem] zurueck: [item] steht wieder da, wie es war, samt Haken. */
    suspend fun restoreItem(item: ShoppingItem)

    suspend fun deleteChecked()

    suspend fun clear()
}
