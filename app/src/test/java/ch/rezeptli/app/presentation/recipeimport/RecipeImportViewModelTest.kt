package ch.rezeptli.app.presentation.recipeimport

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.parser.RecipeTextParser
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.ParseRecipeTextUseCase
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.fake.adjustPlanFor
import ch.rezeptli.app.presentation.navigation.Destinations
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeImportViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val repository = FakeRecipeRepository()

    private val link = "https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/SM1/waehe/"
    private val adresse = "https://beispiel.ch/roesti"
    private val seite = WebRecipe(
        title = "Rösti",
        ingredientLines = listOf("800 g Kartoffeln", "2 EL Butter"),
        instructionSteps = listOf("Raffeln.", "Braten."),
        instructions = "Raffeln.\nBraten.",
        totalMinutes = 30,
        sourceUrl = adresse,
        sourceName = "Beispiel",
    )

    private val web = FakeWebRecipeRepository(
        recipeByUrl = mapOf(
            link to WebRecipe(
                title = "Aprikosenwähe",
                ingredientLines = listOf("500 g Aprikosen"),
                sourceUrl = link,
                sourceName = "Swissmilk",
            ),
            adresse to seite,
        ),
    )

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()) =
        RecipeImportViewModel(
            savedStateHandle = savedStateHandle,
            parseRecipeText = ParseRecipeTextUseCase(RecipeTextParser(IngredientTextParser())),
            loadWebRecipe = LoadWebRecipeUseCase(
                web,
                IngredientTextParser(),
                InstructionSplitter(),
                NoTranslation,
            ),
            saveRecipe = SaveRecipeUseCase(repository, InstructionSplitter(), adjustPlanFor(repository)),
        )

    private val sampleText =
        """
        Rösti
        Zubereitungszeit: 30 Minuten

        Zutaten
        800 g Kartoffeln
        2 EL Butter
        Salz nach Belieben

        Zubereitung
        Kartoffeln raffeln und in der Butter goldbraun braten.
        """.trimIndent()

    @Test
    fun `zeigt den Vorschlag erst nach dem Auswerten und speichert nichts von selbst`() = runTest {
        val viewModel = createViewModel()

        viewModel.onTextChange(sampleText)
        assertNull(viewModel.uiState.value.form, "Vor dem Auswerten gibt es keinen Vorschlag")

        viewModel.onAnalyse()

        val form = viewModel.uiState.value.form
        assertNotNull(form)
        assertEquals("Rösti", form!!.title)
        assertEquals("30", form.prepTimeText)
        assertEquals(listOf("Kartoffeln", "Butter", "Salz"), form.ingredients.map { it.name })
        assertEquals(IngredientUnit.GRAMM, form.ingredients.first().unit)
        assertTrue(repository.savedRecipes.isEmpty(), "Der Parser darf nichts stillschweigend speichern")
    }

    @Test
    fun `markiert unsichere Zeilen zur Kontrolle`() = runTest {
        val viewModel = createViewModel()

        viewModel.onTextChange(sampleText)
        viewModel.onAnalyse()

        val salt = viewModel.uiState.value.form!!
            .ingredients
            .last()
        assertTrue(salt.needsReview, "\"Salz nach Belieben\" hat keine Menge und ist damit unsicher")
        assertTrue(viewModel.uiState.value.hasUncertainLines)
    }

    @Test
    fun `eine korrigierte Zeile gilt als geprueft`() = runTest {
        val viewModel = createViewModel()
        viewModel.onTextChange(sampleText)
        viewModel.onAnalyse()

        val index = viewModel.uiState.value.form!!
            .ingredients
            .indexOfLast { it.needsReview }
        val draft = viewModel.uiState.value.form!!
            .ingredients[index]
        viewModel.onIngredientChange(index, draft.copy(amountText = "1", unit = IngredientUnit.PRISE))

        val corrected = viewModel.uiState.value.form!!
            .ingredients[index]
        assertFalse(corrected.needsReview)
        assertEquals(IngredientUnit.PRISE, corrected.unit)
        assertFalse(viewModel.uiState.value.hasUncertainLines)
    }

    @Test
    fun `speichert den korrigierten Vorschlag und meldet die neue ID`() = runTest {
        val viewModel = createViewModel()
        viewModel.onTextChange(sampleText)
        viewModel.onAnalyse()

        viewModel.events.test {
            viewModel.onSave()
            advanceUntilIdle()

            val event = awaitItem()
            assertTrue(event is RecipeImportEvent.Saved)
            assertEquals(1, repository.savedRecipes.size)
            assertEquals("Rösti", repository.savedRecipes.single().title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `meldet wenn aus dem Text nichts zu holen war`() = runTest {
        val viewModel = createViewModel()

        viewModel.onTextChange("   \n  ")
        viewModel.onAnalyse()

        assertTrue(viewModel.uiState.value.nothingFound)
        assertNull(viewModel.uiState.value.form)
    }

    @Test
    fun `laedt den Link auch aus einem Begleittext - und sagt der Seite, dass es jemand selbst will`() = runTest {
        val viewModel = createViewModel()

        viewModel.onTextChange("Schau dir dieses Rezept an: $link")
        assertTrue(viewModel.uiState.value.looksLikeUrl)
        viewModel.onAnalyse()

        assertEquals(
            "Aprikosenwähe",
            viewModel.uiState.value.form
                ?.title,
        )
        assertEquals(listOf(link), web.byHandCalls)
    }

    @Test
    fun `ein geteilter Link laedt von selbst`() = runTest {
        val viewModel = createViewModel(SavedStateHandle(mapOf(Destinations.ARG_URL to "Wähe\n$link")))

        assertEquals(
            "Aprikosenwähe",
            viewModel.uiState.value.form
                ?.title,
        )
    }

    @Test
    fun `ein geteilter Rezepttext steht schon im Feld`() = runTest {
        val viewModel = createViewModel(SavedStateHandle(mapOf(Destinations.ARG_URL to sampleText)))

        assertEquals(sampleText, viewModel.uiState.value.rawText)
        assertEquals(emptyList<String>(), web.loadCalls)
        viewModel.onAnalyse()
        assertEquals(
            "Rösti",
            viewModel.uiState.value.form
                ?.title,
        )
    }

    @Test
    fun `wer das Feld leert, bekommt das Rezept nicht doch noch`() = runTest {
        web.latencyMs = { 5_000 }
        val viewModel = createViewModel()
        viewModel.onTextChange(link)
        viewModel.onAnalyse()
        assertTrue(viewModel.uiState.value.isLoadingFromWeb)

        viewModel.onClearText()
        mainDispatcher.testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(RecipeImportUiState(), viewModel.uiState.value)
    }

    @Test
    fun `ein korrigierter Import uebersteht, dass Android die App beendet`() = runTest {
        val handle = SavedStateHandle(mapOf(Destinations.ARG_URL to adresse))
        repository.saveRecipe(gespeichert)
        createViewModel(handle).onTitleChange("Berner Rösti")

        // Was danach kommt, ist ein neuer Prozess: Nur der aufgehobene Zustand ist noch da.
        val danach = createViewModel(handle)

        assertEquals(
            "Berner Rösti",
            danach.uiState.value.form
                ?.title,
        )
        assertEquals(1, web.loadCalls.size, "Noch einmal geladen waere die Korrektur weg")
        danach.events.test {
            danach.onSave()
            assertEquals(RecipeImportEvent.Saved(4L, correctedExisting = true), awaitItem())
        }
    }

    @Test
    fun `wer kurz zum Text zurueckgeht, findet seine Korrekturen wieder`() = runTest {
        val viewModel = createViewModel()
        viewModel.onTextChange(sampleText)
        viewModel.onAnalyse()
        viewModel.onTitleChange("Omas Rösti")
        viewModel.onIngredientRemove(2)

        viewModel.onBackToText()
        assertNull(viewModel.uiState.value.form)
        viewModel.onAnalyse()

        val form = viewModel.uiState.value.form!!
        assertEquals("Omas Rösti", form.title)
        assertEquals(listOf("Kartoffeln", "Butter"), form.ingredients.map { it.name })

        // Ein anderer Text ist ein anderes Rezept.
        viewModel.onBackToText()
        viewModel.onTextChange(sampleText.replace("Rösti", "Härdöpfel"))
        viewModel.onAnalyse()
        assertEquals(
            "Härdöpfel",
            viewModel.uiState.value.form
                ?.title,
        )
    }

    @Test
    fun `auch nach dem Umweg ueber den Text gilt, was an der Seite geaendert wurde`() = runTest {
        repository.saveRecipe(gespeichert)
        val viewModel = mitLink()
        advanceUntilIdle()
        viewModel.onTitleChange("Berner Rösti")

        viewModel.onBackToText()
        viewModel.onAnalyse()
        advanceUntilIdle()

        assertEquals(1, web.loadCalls.size, "Noch einmal geladen waere die Korrektur weg")
        viewModel.events.test {
            viewModel.onSave()
            assertEquals(RecipeImportEvent.Saved(4L, correctedExisting = true), awaitItem())
        }
        val rezept = repository.all().single()
        assertEquals("Berner Rösti", rezept.title)
        assertEquals(gespeichert.instructions, rezept.instructions)
    }

    // ----------------------------------------------------- ein Link, den es schon als Rezept gibt

    /** Schon gespeichert - mit eigenem Foto, eigener Notiz und schon dreimal gekocht. */
    private val gespeichert = Recipe(
        id = 4L,
        title = "Rösti",
        instructions = "Raffeln.\nBraten.\nMeine Notiz: doppelt Butter.",
        tags = listOf("Lieblingsessen"),
        photoUri = "file:///fotos/roesti.jpg",
        cookCount = 3,
        createdAt = 5L,
        sourceUrl = adresse,
        sourceName = "Beispiel",
    )

    private fun mitLink() = createViewModel(SavedStateHandle(mapOf(Destinations.ARG_URL to adresse)))

    @Test
    fun `Korrekturen an einem schon gespeicherten Rezept gehen nicht verloren`() = runTest {
        repository.saveRecipe(gespeichert)
        val viewModel = mitLink()
        advanceUntilIdle()

        viewModel.onTitleChange("Berner Rösti")
        viewModel.onPrepTimeChange("45")
        viewModel.onTagInputChange("Znacht")
        viewModel.onTagAdd()
        viewModel.events.test {
            viewModel.onSave()
            // Und es wird gesagt: Sonst wundert sich, wer ein neues Rezept erwartet.
            assertEquals(RecipeImportEvent.Saved(4L, correctedExisting = true), awaitItem())
        }

        val rezept = repository.all().single()
        assertEquals("Berner Rösti", rezept.title)
        assertEquals(45, rezept.prepTimeMinutes)
        // Was im Formular niemand angefasst hat, bleibt, wie es gespeichert ist - nicht, wie die Seite es nennt.
        assertEquals(gespeichert.instructions, rezept.instructions)
        assertEquals(listOf("Lieblingsessen", "Znacht"), rezept.tags)
        assertEquals("file:///fotos/roesti.jpg", rezept.photoUri)
        assertEquals(3, rezept.cookCount)
        assertEquals(5L, rezept.createdAt)
    }

    @Test
    fun `ohne Korrekturen bleibt ein schon gespeichertes Rezept, wie es ist`() = runTest {
        repository.saveRecipe(gespeichert)
        val viewModel = mitLink()
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(RecipeImportEvent.Saved(4L, correctedExisting = false), awaitItem())
        }

        assertEquals(listOf(gespeichert), repository.all())
    }
}
