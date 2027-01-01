package ch.rezeptli.app.presentation.common.form

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecipeFormStateTest {
    @Test
    fun `ein getipptes Schlagwort geht beim Speichern mit, auch ohne Plus`() {
        val form = RecipeFormState(title = "Rösti", tags = listOf("schnell"), tagInput = " Znacht ")

        assertEquals(listOf("schnell", "Znacht"), form.toRecipe().tags)
    }

    @Test
    fun `ein leeres Feld oder ein schon vergebenes Schlagwort aendert nichts`() {
        val form = RecipeFormState(title = "Rösti", tags = listOf("schnell"))

        assertEquals(listOf("schnell"), form.toRecipe().tags)
        assertEquals(listOf("schnell"), form.copy(tagInput = "  ").toRecipe().tags)
        assertEquals(listOf("schnell"), form.copy(tagInput = "Schnell").toRecipe().tags)
    }
}
