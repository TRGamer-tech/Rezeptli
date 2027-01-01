package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.local.dao.RecipeDao
import ch.rezeptli.app.data.local.entity.RecipeEntity
import ch.rezeptli.app.data.local.entity.RecipeWithDetails
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Eine Sammlung in einem Zug zu lesen soll dasselbe ergeben wie Rezept fuer Rezept. */
class GetRecipesTest {
    private val abfragen = mutableListOf<List<Long>>()

    /** Wie SQLite: gibt zurueck, was es gibt - in der Reihenfolge der Tabelle, nicht der Frage. */
    private val dao = mockk<RecipeDao> {
        coEvery { recipesWithDetails(any()) } answers {
            val ids = firstArg<List<Long>>()
            abfragen += ids
            ids
                .filter { it <= VORHANDEN }
                .distinct()
                .sorted()
                .map(::zeile)
        }
    }
    private val repository = RecipeRepositoryImpl(dao, mockk(), Dispatchers.Unconfined)

    private fun zeile(id: Long) = RecipeWithDetails(
        recipe = RecipeEntity(
            id = id,
            title = "Rezept $id",
            instructions = "",
            prepTimeMinutes = null,
            photoUri = null,
            createdAt = 0L,
            updatedAt = 0L,
            lastCookedAt = null,
        ),
        ingredients = emptyList(),
        tags = emptyList(),
        steps = emptyList(),
    )

    @Test
    fun `behaelt die Reihenfolge der Anfrage und laesst aus, was es nicht gibt`() = runTest {
        val rezepte = repository.getRecipes(listOf(7L, 2L, 99_999L, 5L, 2L))

        assertEquals(listOf(7L, 2L, 5L, 2L), rezepte.map { it.id })
    }

    @Test
    fun `eine grosse Sammlung wird in Stuecken gelesen, die SQLite annimmt`() = runTest {
        val ids = (1L..VORHANDEN).shuffled()

        assertEquals(ids, repository.getRecipes(ids).map { it.id })
        assertTrue(abfragen.all { it.size <= 999 }) { "zu viele Werte in einer Abfrage" }
        assertTrue(abfragen.size < 20) { "${abfragen.size} Abfragen fuer ${ids.size} Rezepte" }
    }

    @Test
    fun `ohne IDs wird gar nicht gefragt`() = runTest {
        assertEquals(emptyList<Any>(), repository.getRecipes(emptyList()))
        assertTrue(abfragen.isEmpty())
    }

    private companion object {
        const val VORHANDEN = 2_500L
    }
}
