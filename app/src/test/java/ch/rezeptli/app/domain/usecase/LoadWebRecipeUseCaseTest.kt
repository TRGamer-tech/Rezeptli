package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.translate.RecipeTranslator
import ch.rezeptli.app.domain.translate.SourceLanguage
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class LoadWebRecipeUseCaseTest {
    private val url = "https://www.cuisineaz.com/recettes/gratin-1.aspx"
    private val rezept = WebRecipe(
        title = "Gratin",
        ingredientLines = listOf("1 kg Kartoffeln"),
        sourceUrl = url,
        sourceName = "CuisineAZ",
    )
    private val bisher = Locale.getDefault()

    @BeforeEach
    fun deutschesTelefon() = Locale.setDefault(Locale.GERMAN)

    @AfterEach
    fun wieVorher() = Locale.setDefault(bisher)

    private suspend fun geladen(web: WebRecipe, translator: RecipeTranslator = NoTranslation): Recipe {
        val laden = LoadWebRecipeUseCase(
            FakeWebRecipeRepository(recipeByUrl = mapOf(url to web)),
            IngredientTextParser(),
            InstructionSplitter(),
            translator,
        )
        return (laden(url) as WebImportOutcome.Loaded).recipe
    }

    @Test
    fun `wartet nicht ewig auf die Uebersetzung, sondern nimmt das Original`() = runTest {
        // So verhaelt sich ML Kit ohne WLAN: Das Modell wird nicht geladen, und niemand sagt es.
        val wartetAufWlan = object : RecipeTranslator {
            override suspend fun toGerman(texts: List<String>, from: SourceLanguage): List<String>? =
                awaitCancellation()
        }

        val recipe = geladen(rezept.copy(sourceLanguage = SourceLanguage.FRANZOESISCH), wartetAufWlan)

        assertEquals("Gratin", recipe.title)
        assertTrue(currentTime <= 30_000, "Gewartet wurden $currentTime ms")
    }

    @Test
    fun `uebersetzt, wenn es klappt`() = runTest {
        val aufDeutsch = object : RecipeTranslator {
            override suspend fun toGerman(texts: List<String>, from: SourceLanguage) = texts.map { "$it (de)" }
        }

        val recipe = geladen(rezept.copy(sourceLanguage = SourceLanguage.FRANZOESISCH), aufDeutsch)

        assertEquals("Gratin (de)", recipe.title)
    }

    @Test
    fun `teilt eine Zubereitung auf, die als ein Block kommt`() = runTest {
        val block = "Butter schaumig schlagen.\n\nMehl zugeben.\n\n30 Minuten backen."

        val recipe = geladen(rezept.copy(instructions = block))

        assertEquals(
            listOf("Butter schaumig schlagen.", "Mehl zugeben.", "30 Minuten backen."),
            recipe.steps.map { it.text },
        )
        assertEquals(listOf(null, null, 30), recipe.steps.map { it.timerMinutes })
    }

    @Test
    fun `laesst die Gliederung der Quelle stehen`() = runTest {
        val schritte = listOf("Ofen vorheizen. Teig kneten.", "Backen.")

        val recipe = geladen(rezept.copy(instructions = schritte.joinToString("\n"), instructionSteps = schritte))

        assertEquals(schritte, recipe.steps.map { it.text })
    }

    @Test
    fun `eine Zeit von mehr als einem Tag faellt weg, damit sich das Rezept speichern laesst`() = runTest {
        assertEquals(null, geladen(rezept.copy(totalMinutes = 2 * 24 * 60)).prepTimeMinutes)
        assertEquals(24 * 60, geladen(rezept.copy(totalMinutes = 24 * 60)).prepTimeMinutes)
    }
}
