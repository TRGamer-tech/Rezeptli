package ch.rezeptli.app.presentation.common.form

import androidx.lifecycle.SavedStateHandle
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.steps.RecipeStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

class SavedRecipeFormTest {
    private val handle = SavedStateHandle()
    private val gemerkt = SavedRecipeForm(handle)

    /** Kein Feld steht auf seiner Vorgabe - so faellt auf, wenn eines unterwegs verloren geht. */
    private val form = RecipeFormState(
        recipeId = 7L,
        title = "Omas «Gratin»",
        instructions = "Schichten.\n\n60 Minuten backen \\ fertig.",
        prepTimeText = "90",
        photoUri = "file:///fotos/neu.jpg",
        tags = listOf("Znacht|schnell", "Ofen"),
        tagInput = "vega",
        ingredients = listOf(
            IngredientDraft(
                key = 3L,
                name = "Kartoffeln",
                amountText = "1,",
                unit = IngredientUnit.KILOGRAMM,
                note = "mehlig",
                canonicalName = "Kartoffel",
                needsReview = true,
                rawLine = "1 kg Kartoffeln",
            ),
            IngredientDraft(key = 4L),
        ),
        nextIngredientKey = 5L,
        createdAt = 11L,
        lastCookedAt = 12L,
        cookCount = 2,
        sourceUrl = "https://beispiel.ch/gratin",
        sourceName = "Beispiel",
        servings = 6,
        kcalPerServing = 400,
        proteinPerServing = 12.5,
        importedSteps = listOf(RecipeStep(1L, 7L, 0, "Schichten.", null), RecipeStep(2L, 7L, 1, "Backen.", 60)),
        titleError = true,
        prepTimeError = true,
    )

    @Test
    fun `ein Formular kommt so zurueck, wie es war`() {
        gemerkt.store(form)
        assertEquals(form, SavedRecipeForm(handle).restore())

        gemerkt.store(RecipeFormState())
        assertEquals(RecipeFormState(), gemerkt.restore())

        gemerkt.clear()
        assertNull(gemerkt.restore())
    }

    @Test
    fun `kein Feld des Formulars geht vergessen`() {
        // Kommt irgendwo ein Feld dazu, faellt dieser Test um - dann gehoert es auch in SavedRecipeForm.
        fun felder(klasse: Class<*>) =
            klasse.declaredFields
                .filterNot { Modifier.isStatic(it.modifiers) }
                .map { it.name }
                .toSet()

        val root = Json.parseToJsonElement(SavedRecipeForm.encode(form)) as JsonObject
        assertEquals(felder(RecipeFormState::class.java), root.keys)
        assertEquals(
            felder(IngredientDraft::class.java),
            ((root.getValue("ingredients") as JsonArray).first() as JsonObject).keys,
        )
        assertEquals(
            felder(RecipeStep::class.java),
            ((root.getValue("importedSteps") as JsonArray).first() as JsonObject).keys,
        )
    }

    @Test
    fun `was sich nicht lesen laesst oder zu gross ist, faellt weg statt die App zu beenden`() {
        handle["rezeptformular"] = """{"title":"Halb"""
        assertNull(gemerkt.restore())
        handle["rezeptformular"] = """{"title":"Aus einer anderen Fassung"}"""
        assertNull(gemerkt.restore())

        gemerkt.store(form)
        gemerkt.store(form.copy(instructions = "x".repeat(200_000)))
        assertNull(gemerkt.restore())
    }
}
