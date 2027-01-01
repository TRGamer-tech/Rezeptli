package ch.rezeptli.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import ch.rezeptli.app.data.local.entity.PlanEntryEntity
import ch.rezeptli.app.data.local.entity.PlanEntryRow
import ch.rezeptli.app.data.local.entity.ShoppingItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class PlanDao {
    @Query(
        """
        SELECT p.day AS day, p.slot AS slot, p.recipeId AS recipeId, p.servings AS servings, p.cost AS cost,
               p.label AS label, p.cookedAt AS cookedAt,
               r.title AS title, r.photoUri AS photoUri, r.prepTimeMinutes AS prepTimeMinutes,
               r.inCollection AS inCollection, r.cookCount AS cookCount
        FROM plan_entries p JOIN recipes r ON r.id = p.recipeId
        """,
    )
    abstract fun observeRows(): Flow<List<PlanEntryRow>>

    @Query(
        """
        SELECT p.day AS day, p.slot AS slot, p.recipeId AS recipeId, p.servings AS servings, p.cost AS cost,
               p.label AS label, p.cookedAt AS cookedAt,
               r.title AS title, r.photoUri AS photoUri, r.prepTimeMinutes AS prepTimeMinutes,
               r.inCollection AS inCollection, r.cookCount AS cookCount
        FROM plan_entries p JOIN recipes r ON r.id = p.recipeId
        """,
    )
    abstract suspend fun rows(): List<PlanEntryRow>

    @Query("DELETE FROM plan_entries")
    abstract suspend fun deleteEntries()

    @Query("DELETE FROM plan_entries WHERE day = :day AND slot = :slot")
    abstract suspend fun deleteEntry(day: String, slot: String)

    /** Vermerkt an allen Mahlzeiten mit diesem Rezept, dass gekocht wurde - oder nimmt es zurueck. */
    @Query("UPDATE plan_entries SET cookedAt = :cookedAt WHERE recipeId = :recipeId")
    abstract suspend fun markCooked(recipeId: Long, cookedAt: Long?)

    @Insert
    abstract suspend fun insertEntries(entries: List<PlanEntryEntity>)

    /** Der Einkauf des Plans, auch was schon von der Liste genommen wurde. */
    @Query("SELECT * FROM shopping_items WHERE fromPlan = 1")
    abstract suspend fun planItems(): List<ShoppingItemEntity>

    @Query("DELETE FROM shopping_items WHERE fromPlan = 1")
    abstract suspend fun deletePlanItems()

    @Insert
    abstract suspend fun insertItems(items: List<ShoppingItemEntity>)

    /**
     * Ersetzt den ganzen Plan samt seinen Einkaufsposten in einer Transaktion.
     *
     * Von Hand ergaenzte Posten bleiben stehen; nur was vom Plan stammt, wird getauscht.
     * [basket] bekommt den bisherigen Einkauf des Plans und liefert den neuen: So geht kein
     * Haken verloren, der waehrend des Rechnens noch gesetzt wurde.
     */
    @Transaction
    open suspend fun replacePlan(
        entries: List<PlanEntryEntity>,
        basket: (List<ShoppingItemEntity>) -> List<ShoppingItemEntity>,
    ) {
        deleteEntries()
        if (entries.isNotEmpty()) insertEntries(entries.map { it.copy(id = 0L) })
        replaceBasket(basket)
    }

    /** Tauscht die Mahlzeit eines Platzes und baut den Einkauf neu auf. */
    @Transaction
    open suspend fun replaceEntry(
        entry: PlanEntryEntity,
        basket: (List<ShoppingItemEntity>) -> List<ShoppingItemEntity>,
    ) {
        deleteEntry(entry.day.name, entry.slot.name)
        insertEntries(listOf(entry.copy(id = 0L)))
        replaceBasket(basket)
    }

    private suspend fun replaceBasket(basket: (List<ShoppingItemEntity>) -> List<ShoppingItemEntity>) {
        val items = basket(planItems())
        deletePlanItems()
        if (items.isNotEmpty()) insertItems(items)
    }
}
