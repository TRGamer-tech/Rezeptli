package ch.rezeptli.app.data.local.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import ch.rezeptli.app.domain.model.RecipeFilter

/**
 * Die beiden Abfragen, die nach dem Filter der Sammlung auswaehlen: die Liste und der Stapel zum Wischen.
 *
 * Sie stehen nicht wie die anderen als fester Text am [RecipeDao], weil jedes Suchwort und jedes Schlagwort
 * eine eigene Bedingung braucht. Dafuer steht die Bedingung nur noch einmal da - Liste und Stapel koennen
 * nicht mehr verschieden filtern.
 */
internal object RecipeFilterQuery {
    /** Die Zeilen der Liste, nach Titel sortiert. Umlaute stehen, wo man sie sucht: "Älplermagronen" bei A, nicht nach Z. */
    fun summaries(filter: RecipeFilter): SupportSQLiteQuery = build(
        filter,
        select = """
            SELECT
                r.id AS id,
                r.title AS title,
                r.photoUri AS photoUri,
                r.prepTimeMinutes AS prepTimeMinutes,
                r.lastCookedAt AS lastCookedAt,
                r.cookCount AS cookCount,
                (SELECT group_concat(rt.tag, char(31)) FROM recipe_tags rt WHERE rt.recipeId = r.id) AS tags
            FROM recipes r
        """.trimIndent(),
        orderBy = "r.title COLLATE LOCALIZED ASC, r.id ASC",
    )

    /** Nur die Nummern, in zufaelliger Reihenfolge - damit jede Runde anders aussieht. */
    fun shuffledIds(filter: RecipeFilter): SupportSQLiteQuery =
        build(filter, select = "SELECT r.id FROM recipes r", orderBy = "RANDOM()")

    private fun build(filter: RecipeFilter, select: String, orderBy: String): SupportSQLiteQuery {
        // Was nur fuer den Wochenplan gespeichert ist, gehoert nicht zur Sammlung.
        val conditions = mutableListOf("r.inCollection = 1")
        val values = mutableListOf<Any>()

        filter.words.forEach { word ->
            conditions += """
                (r.title LIKE ? ESCAPE '\' OR r.instructions LIKE ? ESCAPE '\'
                OR EXISTS (SELECT 1 FROM ingredients i WHERE i.recipeId = r.id AND i.name LIKE ? ESCAPE '\'))
            """.trimIndent()
            repeat(3) { values += "%${word.literally()}%" }
        }
        filter.tags.forEach { tag ->
            conditions += "EXISTS (SELECT 1 FROM recipe_tags t WHERE t.recipeId = r.id AND t.tag = ?)"
            values += tag
        }
        filter.maxPrepTimeMinutes?.let { minutes ->
            conditions += "r.prepTimeMinutes <= ?"
            values += minutes
        }
        // Wer den letzten Vermerk entfernt, loescht das Datum, nicht die Male davor - darum zaehlt beides.
        when (filter.cooked) {
            true -> conditions += "(r.lastCookedAt IS NOT NULL OR r.cookCount > 0)"
            false -> conditions += "(r.lastCookedAt IS NULL AND r.cookCount = 0)"
            null -> Unit
        }

        return SimpleSQLiteQuery(
            "$select\nWHERE ${conditions.joinToString("\nAND ")}\nORDER BY $orderBy",
            values.toTypedArray(),
        )
    }

    /** "%" und "_" sind fuer LIKE Platzhalter. Wer "50%" sucht, meint das Zeichen. */
    private fun String.literally(): String =
        replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}
