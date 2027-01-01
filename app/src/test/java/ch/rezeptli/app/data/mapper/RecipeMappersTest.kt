package ch.rezeptli.app.data.mapper

import ch.rezeptli.app.data.local.entity.RecipeSummaryProjection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecipeMappersTest {
    private fun zeile(tags: String?) = RecipeSummaryProjection(
        id = 1L,
        title = "Rösti",
        photoUri = null,
        prepTimeMinutes = null,
        lastCookedAt = null,
        cookCount = 0,
        tags = tags,
    )

    @Test
    fun `die Schlagworte einer Karte kommen so an, wie sie gespeichert sind`() {
        val spalte = listOf("vegan", "Znacht|schnell").joinToString(TAG_SEPARATOR)

        assertEquals(listOf("Znacht|schnell", "vegan"), zeile(spalte).toDomain().tags)
        assertEquals(emptyList<String>(), zeile(null).toDomain().tags)
    }
}
