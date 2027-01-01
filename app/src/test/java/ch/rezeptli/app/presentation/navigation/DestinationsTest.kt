package ch.rezeptli.app.presentation.navigation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DestinationsTest {
    @Test
    fun `ein Schlagwort mit einem Strich bleibt auf dem Weg zum Wischen ein Schlagwort`() {
        // Aus "Znacht|schnell" wurden zwei Schlagworte, die kein Rezept traegt - der Stapel war leer.
        val tags = setOf("Znacht|schnell", "Suppe")

        val filter = Destinations.filterFrom(query = "", tags = Destinations.tagsArgument(tags), maxPrepTime = 0)

        assertEquals(tags, filter.tags)
    }
}
