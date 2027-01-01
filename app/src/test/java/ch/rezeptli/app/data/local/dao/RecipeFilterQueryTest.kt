package ch.rezeptli.app.data.local.dao

import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
import ch.rezeptli.app.domain.model.RecipeFilter
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Ob die Abfragen finden, was sie sollen, prueft der RecipeDaoTest auf einem Geraet. Hier geht es um ihren Aufbau. */
class RecipeFilterQueryTest {
    private fun SupportSQLiteQuery.values(): List<Any> {
        val bound = sortedMapOf<Int, Any>()
        bindTo(
            mockk<SupportSQLiteProgram>(relaxed = true) {
                every { bindString(any(), any()) } answers { bound[firstArg()] = secondArg() }
                every { bindLong(any(), any()) } answers { bound[firstArg()] = secondArg() }
            },
        )
        return bound.values.toList()
    }

    @Test
    fun `jeder Platzhalter bekommt seinen Wert`() {
        val alles = RecipeFilter(
            query = "Poulet  Curry",
            tags = setOf("vegan", "schnell"),
            maxPrepTimeMinutes = 30,
            cooked = false,
        )

        listOf(RecipeFilter.NONE, alles, RecipeFilter(cooked = true), RecipeFilter(query = "x ".repeat(500))).forEach {
            for (query in listOf(RecipeFilterQuery.summaries(it), RecipeFilterQuery.shuffledIds(it))) {
                assertEquals(query.sql.count { char -> char == '?' }, query.argCount)
                assertEquals(query.argCount, query.values().size)
            }
        }
        assertEquals(
            List(3) { "%Poulet%" } + List(3) { "%Curry%" } + listOf("vegan", "schnell", 30L),
            RecipeFilterQuery.shuffledIds(alles).values(),
        )
    }

    @Test
    fun `Platzhalter von LIKE werden als Zeichen gesucht`() {
        assertEquals(
            List(3) { """%50\%%""" } + List(3) { """%a\_b\\c%""" },
            RecipeFilterQuery.summaries(RecipeFilter(query = """50% a_b\c""")).values(),
        )
    }
}
