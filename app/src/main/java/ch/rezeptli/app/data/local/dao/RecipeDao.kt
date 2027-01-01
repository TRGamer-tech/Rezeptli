package ch.rezeptli.app.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import ch.rezeptli.app.data.local.entity.CookMarkRow
import ch.rezeptli.app.data.local.entity.IngredientEntity
import ch.rezeptli.app.data.local.entity.RecipeChange
import ch.rezeptli.app.data.local.entity.RecipeEntity
import ch.rezeptli.app.data.local.entity.RecipeIdentity
import ch.rezeptli.app.data.local.entity.RecipeStepEntity
import ch.rezeptli.app.data.local.entity.RecipeSummaryProjection
import ch.rezeptli.app.data.local.entity.RecipeTagEntity
import ch.rezeptli.app.data.local.entity.RecipeWithDetails
import ch.rezeptli.app.domain.model.CookMark
import kotlinx.coroutines.flow.Flow

@Dao
abstract class RecipeDao {
    /**
     * Seitenweise Liste fuer die Rezeptuebersicht. Die Suche beruecksichtigt Titel,
     * Zubereitung und Zutatennamen; Tags werden mit UND-Semantik gefiltert.
     *
     * Gezeigt wird nur die Sammlung - Rezepte, die bloss fuer den Wochenplan gespeichert
     * sind, gehoeren nicht dazu. Mit [cooked] laesst sich auf schon Gekochtes (`true`) oder
     * noch nie Gekochtes (`false`) einschraenken.
     */
    @Query(
        """
        SELECT
            r.id AS id,
            r.title AS title,
            r.photoUri AS photoUri,
            r.prepTimeMinutes AS prepTimeMinutes,
            r.lastCookedAt AS lastCookedAt,
            r.cookCount AS cookCount,
            (SELECT group_concat(rt.tag, '|') FROM recipe_tags rt WHERE rt.recipeId = r.id) AS tags
        FROM recipes r
        WHERE
            r.inCollection = 1
            AND (:query = ''
            OR r.title LIKE '%' || :query || '%'
            OR r.instructions LIKE '%' || :query || '%'
            OR EXISTS (SELECT 1 FROM ingredients i WHERE i.recipeId = r.id AND i.name LIKE '%' || :query || '%'))
            AND (:maxPrepTimeMinutes IS NULL
            OR (r.prepTimeMinutes IS NOT NULL AND r.prepTimeMinutes <= :maxPrepTimeMinutes))
            AND (:tagCount = 0
            OR (SELECT COUNT(DISTINCT t.tag) FROM recipe_tags t
            WHERE t.recipeId = r.id AND t.tag IN (:tags)) = :tagCount)
            AND (:cooked IS NULL
            OR (:cooked = 1 AND r.lastCookedAt IS NOT NULL)
            OR (:cooked = 0 AND r.lastCookedAt IS NULL))
        ORDER BY r.title COLLATE NOCASE ASC
        """,
    )
    abstract fun pagedSummaries(
        query: String,
        tags: List<String>,
        tagCount: Int,
        maxPrepTimeMinutes: Int?,
        cooked: Boolean?,
    ): PagingSource<Int, RecipeSummaryProjection>

    /**
     * Die IDs aller Rezepte, die zum Filter passen - in zufaelliger Reihenfolge, damit
     * jede Swipe-Session anders aussieht. Es werden bewusst nur IDs geladen; die Karten
     * holt der Swipe-Screen erst, wenn er sie braucht.
     */
    @Query(
        """
        SELECT r.id
        FROM recipes r
        WHERE
            r.inCollection = 1
            AND (:query = ''
            OR r.title LIKE '%' || :query || '%'
            OR r.instructions LIKE '%' || :query || '%'
            OR EXISTS (SELECT 1 FROM ingredients i WHERE i.recipeId = r.id AND i.name LIKE '%' || :query || '%'))
            AND (:maxPrepTimeMinutes IS NULL
            OR (r.prepTimeMinutes IS NOT NULL AND r.prepTimeMinutes <= :maxPrepTimeMinutes))
            AND (:tagCount = 0
            OR (SELECT COUNT(DISTINCT t.tag) FROM recipe_tags t
            WHERE t.recipeId = r.id AND t.tag IN (:tags)) = :tagCount)
            AND (:cooked IS NULL
            OR (:cooked = 1 AND r.lastCookedAt IS NOT NULL)
            OR (:cooked = 0 AND r.lastCookedAt IS NULL))
        ORDER BY RANDOM()
        """,
    )
    abstract suspend fun filteredRecipeIds(
        query: String,
        tags: List<String>,
        tagCount: Int,
        maxPrepTimeMinutes: Int?,
        cooked: Boolean?,
    ): List<Long>

    @Query(
        """
        SELECT
            r.id AS id,
            r.title AS title,
            r.photoUri AS photoUri,
            r.prepTimeMinutes AS prepTimeMinutes,
            r.lastCookedAt AS lastCookedAt,
            r.cookCount AS cookCount,
            (SELECT group_concat(rt.tag, '|') FROM recipe_tags rt WHERE rt.recipeId = r.id) AS tags
        FROM recipes r
        WHERE r.id IN (:ids)
        """,
    )
    abstract suspend fun summariesByIds(ids: List<Long>): List<RecipeSummaryProjection>

    @Query("SELECT COUNT(*) FROM recipes WHERE inCollection = 1")
    abstract fun observeRecipeCount(): Flow<Int>

    /**
     * Die Schlagworte der Sammlung - die meistbenutzten zuerst.
     *
     * Importierte Rezepte bringen die Stichworte ihrer Seite mit; nach ein paar Dutzend
     * Rezepten sind das hunderte. Die Reihenfolge nach Haeufigkeit laesst die Oberflaeche
     * die wenigen zeigen, mit denen sich wirklich eingrenzen laesst, und den Rest einklappen.
     */
    @Query(
        """
        SELECT t.tag FROM recipe_tags t
        JOIN recipes r ON r.id = t.recipeId
        WHERE r.inCollection = 1
        GROUP BY t.tag
        ORDER BY COUNT(*) DESC, t.tag COLLATE NOCASE ASC
        """,
    )
    abstract fun observeAllTags(): Flow<List<String>>

    @Transaction
    @Query("SELECT * FROM recipes WHERE id = :id")
    abstract fun observeRecipeWithDetails(id: Long): Flow<RecipeWithDetails?>

    @Transaction
    @Query("SELECT * FROM recipes WHERE id = :id")
    abstract suspend fun recipeWithDetails(id: Long): RecipeWithDetails?

    /**
     * Mehrere Rezepte auf einmal: vier Abfragen zusammen statt vier je Rezept. SQLite nimmt je
     * Abfrage hoechstens 999 Werte an - lange Listen teilt der Aufrufer auf.
     */
    @Transaction
    @Query("SELECT * FROM recipes WHERE id IN (:ids)")
    abstract suspend fun recipesWithDetails(ids: List<Long>): List<RecipeWithDetails>

    @Insert
    abstract suspend fun insertRecipe(recipe: RecipeEntity): Long

    @Update
    abstract suspend fun updateRecipe(recipe: RecipeEntity)

    /**
     * Woran sich Rezepte wiedererkennen lassen - von allen, auch den nur fuer den Plan
     * gespeicherten. Verglichen wird im Code und nicht hier: Adressen gelten auch dann als
     * gleich, wenn sie leicht verschieden geschrieben sind, und das kann SQL nicht.
     */
    @Query("SELECT id, title, sourceUrl, inCollection FROM recipes")
    abstract suspend fun identities(): List<RecipeIdentity>

    @Query("SELECT id, updatedAt FROM recipes WHERE inCollection = 1")
    abstract suspend fun changes(): List<RecipeChange>

    @Query("SELECT sourceUrl FROM recipes WHERE inCollection = 1 AND sourceUrl IS NOT NULL")
    abstract suspend fun savedSourceUrls(): List<String>

    @Query("UPDATE recipes SET inCollection = :inCollection, updatedAt = :now WHERE id = :id")
    abstract suspend fun setInCollection(id: Long, inCollection: Boolean, now: Long)

    @Query("UPDATE recipes SET servings = :servings, updatedAt = :now WHERE id = :id")
    abstract suspend fun setServings(id: Long, servings: Int, now: Long)

    @Query("DELETE FROM recipes WHERE id = :id")
    abstract suspend fun deleteRecipe(id: Long)

    /**
     * Raeumt Rezepte weg, die nur fuer den Plan gespeichert wurden und dort nicht mehr
     * stehen. Was zur Sammlung gehoert, bleibt unberuehrt.
     */
    @Query("DELETE FROM recipes WHERE inCollection = 0 AND id NOT IN (SELECT recipeId FROM plan_entries)")
    abstract suspend fun deleteUnusedPlanRecipes()

    @Query(
        """
        SELECT photoUri FROM recipes
        WHERE inCollection = 0 AND photoUri IS NOT NULL AND id NOT IN (SELECT recipeId FROM plan_entries)
        """,
    )
    abstract suspend fun unusedPlanPhotos(): List<String>

    /** Wie [deleteUnusedPlanRecipes], und liefert die Fotos, die damit niemandem mehr gehoeren. */
    @Transaction
    open suspend fun takeOutUnusedPlanRecipes(): List<String> {
        val photos = unusedPlanPhotos()
        deleteUnusedPlanRecipes()
        return photos
    }

    /** Das Foto jedes Rezepts, auch der Planrezepte - `null` fuer eines ohne. Leer heisst: Es gibt kein Rezept. */
    @Query("SELECT photoUri FROM recipes")
    abstract suspend fun photoUris(): List<String?>

    @Query("SELECT lastCookedAt, cookCount FROM recipes WHERE id = :id")
    abstract suspend fun cookMark(id: Long): CookMarkRow?

    @Query("UPDATE recipes SET lastCookedAt = :cookedAt, cookCount = :cookCount WHERE id = :id")
    abstract suspend fun setCookMark(id: Long, cookedAt: Long?, cookCount: Int)

    /** Vermerkt, dass gekocht wurde, und zaehlt mit - `null` nimmt den letzten Vermerk zurueck. */
    @Transaction
    open suspend fun markCooked(id: Long, cookedAt: Long?) {
        val before = cookMark(id) ?: return
        val after = CookMark(before.lastCookedAt, before.cookCount).after(cookedAt)
        setCookMark(id, after.lastCookedAt, after.count)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertIngredients(ingredients: List<IngredientEntity>)

    @Query("DELETE FROM ingredients WHERE recipeId = :recipeId")
    abstract suspend fun deleteIngredientsOf(recipeId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertTags(tags: List<RecipeTagEntity>)

    @Query("DELETE FROM recipe_tags WHERE recipeId = :recipeId")
    abstract suspend fun deleteTagsOf(recipeId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertSteps(steps: List<RecipeStepEntity>)

    @Query("DELETE FROM recipe_steps WHERE recipeId = :recipeId")
    abstract suspend fun deleteStepsOf(recipeId: Long)

    /**
     * Legt ein Rezept an oder aktualisiert es samt Zutaten, Tags und Schritten - in
     * einer Transaktion, damit nie ein halb gespeicherter Zustand entstehen kann.
     */
    @Transaction
    open suspend fun upsertRecipe(
        recipe: RecipeEntity,
        ingredients: List<IngredientEntity>,
        tags: List<String>,
        steps: List<RecipeStepEntity> = emptyList(),
    ): Long {
        val recipeId = if (recipe.id == 0L) {
            insertRecipe(recipe)
        } else {
            updateRecipe(recipe)
            recipe.id
        }

        deleteIngredientsOf(recipeId)
        deleteTagsOf(recipeId)
        deleteStepsOf(recipeId)

        if (ingredients.isNotEmpty()) {
            insertIngredients(
                ingredients.mapIndexed { index, ingredient ->
                    ingredient.copy(id = 0L, recipeId = recipeId, position = index)
                },
            )
        }
        if (tags.isNotEmpty()) {
            insertTags(tags.map { RecipeTagEntity(recipeId = recipeId, tag = it) })
        }
        if (steps.isNotEmpty()) {
            insertSteps(
                steps.mapIndexed { index, step ->
                    step.copy(id = 0L, recipeId = recipeId, position = index)
                },
            )
        }

        return recipeId
    }
}
