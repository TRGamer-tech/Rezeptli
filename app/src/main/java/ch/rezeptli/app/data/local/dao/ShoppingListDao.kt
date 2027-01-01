package ch.rezeptli.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import ch.rezeptli.app.data.local.entity.ShoppingItemEntity
import kotlinx.coroutines.flow.Flow

/**
 * Die Einkaufsliste.
 *
 * Was der Plan braucht, wird beim Entfernen nur ausgeblendet (`isRemoved`), Eigenes geloescht -
 * siehe ShoppingItem. Ausgeblendetes sieht nur, wer ausdruecklich danach fragt.
 */
@Dao
abstract class ShoppingListDao {
    @Query("SELECT * FROM shopping_items WHERE isRemoved = 0 ORDER BY category, name COLLATE NOCASE ASC")
    abstract fun observeItems(): Flow<List<ShoppingItemEntity>>

    @Query("SELECT * FROM shopping_items WHERE isRemoved = 0 ORDER BY category, name COLLATE NOCASE ASC")
    abstract suspend fun items(): List<ShoppingItemEntity>

    /** Alle Zeilen, auch die ausgeblendeten. */
    @Query("SELECT * FROM shopping_items")
    abstract suspend fun everything(): List<ShoppingItemEntity>

    @Query("SELECT COUNT(*) FROM shopping_items WHERE isChecked = 0 AND isRemoved = 0")
    abstract fun observeOpenCount(): Flow<Int>

    /** Was der ganze Einkauf des Plans kostet - auch, was gekauft und von der Liste genommen ist. */
    @Query("SELECT COALESCE(SUM(price), 0.0) FROM shopping_items WHERE fromPlan = 1")
    abstract fun observePlanCost(): Flow<Double>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(items: List<ShoppingItemEntity>)

    @Query("UPDATE shopping_items SET isChecked = :checked WHERE id = :id")
    abstract suspend fun setChecked(id: Long, checked: Boolean)

    @Query("UPDATE shopping_items SET isRemoved = :removed WHERE id = :id AND fromPlan = 1")
    abstract suspend fun setRemoved(id: Long, removed: Boolean)

    @Query("UPDATE shopping_items SET isRemoved = 1 WHERE fromPlan = 1 AND (isChecked = 1 OR NOT :onlyChecked)")
    abstract suspend fun hidePlanItems(onlyChecked: Boolean)

    @Query("DELETE FROM shopping_items WHERE id = :id AND fromPlan = 0")
    abstract suspend fun deleteOwnItem(id: Long)

    @Query("DELETE FROM shopping_items WHERE fromPlan = 0 AND (isChecked = 1 OR NOT :onlyChecked)")
    abstract suspend fun deleteOwnItems(onlyChecked: Boolean)

    @Query("DELETE FROM shopping_items")
    abstract suspend fun deleteEverything()

    @Transaction
    open suspend fun remove(id: Long) {
        setRemoved(id, removed = true)
        deleteOwnItem(id)
    }

    /** Leert die Liste - ganz oder, mit [onlyChecked], nur von Abgehaktem. */
    @Transaction
    open suspend fun removeAll(onlyChecked: Boolean) {
        hidePlanItems(onlyChecked)
        deleteOwnItems(onlyChecked)
    }

    /**
     * Liest die ganze Liste, laesst [change] rechnen und schreibt das Ergebnis - in einem Zug.
     *
     * Dazwischen kommt niemand: Was waehrenddessen abgehakt wird, steht entweder schon in den
     * gelesenen Zeilen oder trifft danach die neuen. Bestehende Zeilen behalten ihre Nummer.
     */
    @Transaction
    open suspend fun change(change: (List<ShoppingItemEntity>) -> List<ShoppingItemEntity>) {
        val items = change(everything())
        deleteEverything()
        if (items.isNotEmpty()) insert(items)
    }
}
