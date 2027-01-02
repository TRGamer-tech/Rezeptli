package ch.rezeptli.app.presentation.recipeedit

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import ch.rezeptli.app.data.local.PhotoStorage
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.usecase.ObserveRecipeUseCase
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.adjustPlanFor
import ch.rezeptli.app.presentation.navigation.Destinations
import ch.rezeptli.app.util.MainDispatcherExtension
import ch.rezeptli.app.util.leave
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeEditViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val existingRecipe = Recipe(
        id = 7L,
        title = "Rösti",
        instructions = "Raffeln und braten.",
        ingredients = listOf(
            Ingredient(id = 1L, recipeId = 7L, name = "Kartoffeln", amount = 800.0, unit = IngredientUnit.GRAMM),
        ),
        tags = listOf("vegetarisch"),
        prepTimeMinutes = 30,
        servings = 4,
        kcalPerServing = 310,
        proteinPerServing = 6.5,
        sourceUrl = "https://beispiel.ch/roesti",
        sourceName = "Beispiel",
    )

    private val repository = FakeRecipeRepository(listOf(existingRecipe))
    private val photoStorage: PhotoStorage = mockk(relaxed = true)

    private fun createViewModel(
        recipeId: Long,
        handle: SavedStateHandle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to recipeId)),
    ) = RecipeEditViewModel(
        savedStateHandle = handle,
        observeRecipe = ObserveRecipeUseCase(repository),
        saveRecipe = SaveRecipeUseCase(repository, InstructionSplitter(), adjustPlanFor(repository)),
        photoStorage = photoStorage,
        appScope = CoroutineScope(mainDispatcher.testDispatcher),
    )

    @Test
    fun `laedt ein bestehendes Rezept ins Formular`() = runTest {
        val viewModel = createViewModel(existingRecipe.id)
        advanceUntilIdle()

        val form = viewModel.uiState.value.form
        assertFalse(viewModel.uiState.value.isLoading)
        assertFalse(viewModel.uiState.value.isNewRecipe)
        assertEquals("Rösti", form.title)
        assertEquals("30", form.prepTimeText)
        assertEquals(listOf("Kartoffeln"), form.ingredients.map { it.name })
        assertEquals("800", form.ingredients.single().amountText)
    }

    @Test
    fun `startet ein neues Rezept mit einer leeren Zutatenzeile`() = runTest {
        val viewModel = createViewModel(0L)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isNewRecipe)
        assertEquals(1, viewModel.uiState.value.form.ingredients.size)
        assertEquals(
            "",
            viewModel.uiState.value.form.ingredients
                .single()
                .name,
        )
    }

    @Test
    fun `meldet einen fehlenden Titel statt zu speichern`() = runTest {
        val viewModel = createViewModel(0L)
        advanceUntilIdle()

        viewModel.onSave()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.form.titleError)
        assertTrue(repository.savedRecipes.isEmpty())
    }

    @Test
    fun `speichert die Aenderungen und meldet die ID zurueck`() = runTest {
        val viewModel = createViewModel(existingRecipe.id)
        advanceUntilIdle()

        viewModel.onTitleChange("Rösti mit Speck")
        viewModel.onIngredientAdd()
        val newIndex = viewModel.uiState.value.form.ingredients.lastIndex
        viewModel.onIngredientChange(
            newIndex,
            viewModel.uiState.value.form.ingredients[newIndex]
                .copy(name = "Speck", amountText = "100"),
        )

        viewModel.events.test {
            viewModel.onSave()
            advanceUntilIdle()

            assertEquals(RecipeEditEvent.Saved(existingRecipe.id), awaitItem())
            val saved = repository.savedRecipes.single()
            assertEquals("Rösti mit Speck", saved.title)
            assertEquals(listOf("Kartoffeln", "Speck"), saved.ingredients.map { it.name })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bearbeiten laesst stehen, was das Formular nicht zeigt - Portionen, Quelle und ihre Naehrwerte`() = runTest {
        val viewModel = createViewModel(existingRecipe.id)
        advanceUntilIdle()

        viewModel.onTitleChange("Berner Rösti")
        viewModel.onSave()
        advanceUntilIdle()

        // Frueher ging die Portionszahl bei jedem Speichern verloren - und mit ihr die Umrechnung.
        val saved = repository.savedRecipes.single()
        assertEquals("Berner Rösti", saved.title)
        assertEquals(4, saved.servings)
        assertEquals(310, saved.kcalPerServing)
        assertEquals(6.5, saved.proteinPerServing)
        assertEquals("https://beispiel.ch/roesti", saved.sourceUrl)
    }

    @Test
    fun `fragt vor dem Verwerfen ungespeicherter Aenderungen nach`() = runTest {
        val viewModel = createViewModel(existingRecipe.id)
        advanceUntilIdle()

        viewModel.onTitleChange("Anderer Titel")
        viewModel.onBackRequest()

        assertTrue(viewModel.uiState.value.isDiscardDialogVisible)
    }

    @Test
    fun `geht ohne Rueckfrage zurueck wenn nichts geaendert wurde`() = runTest {
        val viewModel = createViewModel(existingRecipe.id)
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.onBackRequest()
            advanceUntilIdle()

            assertEquals(RecipeEditEvent.Discarded, awaitItem())
            assertFalse(viewModel.uiState.value.isDiscardDialogVisible)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // ------------------------------------------------------------------------------------- Foto

    private val altesFoto = "file:///data/user/0/ch.rezeptli.app/files/recipe-photos/alt.jpg"
    private val neuesFoto = "file:///data/user/0/ch.rezeptli.app/files/recipe-photos/neu.jpg"

    private suspend fun mitFoto(): Long = repository.saveRecipe(existingRecipe.copy(id = 8L, photoUri = altesFoto))

    private fun RecipeEditViewModel.waehleFoto(ablage: String) {
        coEvery { photoStorage.savePhoto(any()) } returns ablage
        onPhotoSelected(mockk())
    }

    @Test
    fun `wer das Foto entfernt und dann verwirft, behaelt es`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()

        viewModel.onPhotoRemove()
        viewModel.onBackRequest()
        viewModel.onDiscardConfirm()
        viewModel.leave()
        advanceUntilIdle()

        // Frueher war die Datei sofort geloescht - das Rezept zeigte auf ein Foto, das es nicht mehr gab.
        coVerify(exactly = 0) { photoStorage.deletePhoto(altesFoto) }
        assertEquals(altesFoto, repository.current(8L)?.photoUri)
    }

    @Test
    fun `ein neues Foto loest das alte erst mit dem Speichern ab`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()

        viewModel.waehleFoto(neuesFoto)
        advanceUntilIdle()
        assertEquals(neuesFoto, viewModel.uiState.value.form.photoUri)
        coVerify(exactly = 0) { photoStorage.deletePhoto(any()) }

        viewModel.onSave()
        advanceUntilIdle()
        viewModel.leave()
        advanceUntilIdle()

        assertEquals(neuesFoto, repository.current(8L)?.photoUri)
        coVerify(exactly = 1) { photoStorage.deletePhoto(altesFoto) }
        coVerify(exactly = 0) { photoStorage.deletePhoto(neuesFoto) }
    }

    @Test
    fun `wer speichert, bevor das Foto verkleinert ist, bekommt es trotzdem`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()

        coEvery { photoStorage.savePhoto(any()) } coAnswers {
            delay(3_000)
            neuesFoto
        }
        viewModel.onPhotoSelected(mockk())
        viewModel.onSave()
        advanceUntilIdle()
        viewModel.leave()
        advanceUntilIdle()

        assertEquals(neuesFoto, repository.current(8L)?.photoUri)
        coVerify(exactly = 1) { photoStorage.deletePhoto(altesFoto) }
        coVerify(exactly = 0) { photoStorage.deletePhoto(neuesFoto) }
    }

    @Test
    fun `kommt das Foto nie an, wird das Rezept ohne es gespeichert`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()

        coEvery { photoStorage.savePhoto(any()) } coAnswers { awaitCancellation() }
        viewModel.onPhotoSelected(mockk())
        viewModel.onSave()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSaving)
        assertEquals(altesFoto, repository.current(8L)?.photoUri)
        coVerify(exactly = 0) { photoStorage.deletePhoto(altesFoto) }
    }

    @Test
    fun `wer zweimal waehlt, bekommt das zweite Foto - auch wenn das erste laenger braucht`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()
        val gross = mockk<Uri>()
        val klein = mockk<Uri>()
        coEvery { photoStorage.savePhoto(gross) } coAnswers {
            delay(3_000)
            "file:///fotos/gross.jpg"
        }
        coEvery { photoStorage.savePhoto(klein) } returns neuesFoto

        viewModel.onPhotoSelected(gross)
        viewModel.onPhotoSelected(klein)
        advanceUntilIdle()

        assertEquals(neuesFoto, viewModel.uiState.value.form.photoUri)
    }

    @Test
    fun `ein Foto, das nie ankommt, haelt das naechste nicht auf`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()
        val ausDerCloud = mockk<Uri>()
        val vomTelefon = mockk<Uri>()
        coEvery { photoStorage.savePhoto(ausDerCloud) } coAnswers { awaitCancellation() }
        coEvery { photoStorage.savePhoto(vomTelefon) } returns neuesFoto

        viewModel.onPhotoSelected(ausDerCloud)
        viewModel.onPhotoSelected(vomTelefon)
        viewModel.onSave()
        advanceUntilIdle()

        assertEquals(neuesFoto, repository.current(8L)?.photoUri)
    }

    @Test
    fun `wer das Foto entfernt, bevor es da ist, bekommt es auch spaeter nicht`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()
        coEvery { photoStorage.savePhoto(any()) } coAnswers {
            delay(3_000)
            neuesFoto
        }

        viewModel.onPhotoSelected(mockk())
        viewModel.onPhotoRemove()
        viewModel.onSave()
        advanceUntilIdle()

        assertNull(repository.current(8L)?.photoUri)
    }

    @Test
    fun `wer waehrend des Speicherns noch ein anderes waehlt, bekommt das andere`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()
        val erstes = mockk<Uri>()
        val zweites = mockk<Uri>()
        coEvery { photoStorage.savePhoto(erstes) } coAnswers {
            delay(3_000)
            "file:///fotos/erstes.jpg"
        }
        coEvery { photoStorage.savePhoto(zweites) } coAnswers {
            delay(500)
            neuesFoto
        }

        viewModel.onPhotoSelected(erstes)
        viewModel.onSave()
        advanceTimeBy(1_000)
        viewModel.onPhotoSelected(zweites)
        advanceUntilIdle()

        assertEquals(neuesFoto, repository.current(8L)?.photoUri)
    }

    @Test
    fun `ein Foto, das nie gespeichert wurde, bleibt nicht liegen`() = runTest {
        val viewModel = createViewModel(mitFoto())
        advanceUntilIdle()

        viewModel.waehleFoto(neuesFoto)
        advanceUntilIdle()
        viewModel.onDiscardConfirm()
        viewModel.leave()
        advanceUntilIdle()

        coVerify(exactly = 1) { photoStorage.deletePhoto(neuesFoto) }
        coVerify(exactly = 0) { photoStorage.deletePhoto(altesFoto) }
    }

    @Test
    fun `solange das Speichern laeuft, wird kein Foto geloescht`() = runTest {
        val id = mitFoto()
        val langsam = object : RecipeRepository by repository {
            override suspend fun saveRecipe(recipe: Recipe): Long = awaitCancellation()
        }
        val viewModel = RecipeEditViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to id)),
            observeRecipe = ObserveRecipeUseCase(repository),
            saveRecipe = SaveRecipeUseCase(langsam, InstructionSplitter(), adjustPlanFor(langsam)),
            photoStorage = photoStorage,
            appScope = CoroutineScope(mainDispatcher.testDispatcher),
        )
        advanceUntilIdle()
        viewModel.waehleFoto(neuesFoto)
        viewModel.onSave()
        advanceUntilIdle()

        viewModel.leave()
        advanceUntilIdle()

        // Ob das Rezept das alte oder das neue Foto traegt, entscheidet erst die Datenbank.
        coVerify(exactly = 0) { photoStorage.deletePhoto(any()) }
    }

    // ------------------------------------------------- die App wurde im Hintergrund beendet

    @Test
    fun `das Formular samt Foto ueberlebt, dass Android die App im Hintergrund beendet`() = runTest {
        val handle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to mitFoto()))
        coEvery { photoStorage.keep(neuesFoto) } returns true
        val vorher = createViewModel(8L, handle)
        advanceUntilIdle()
        vorher.onTitleChange("Berner Rösti")
        vorher.onIngredientAdd()
        vorher.waehleFoto(neuesFoto)
        advanceUntilIdle()

        // Ein neues ViewModel mit demselben gespeicherten Zustand - ohne dass das alte aufraeumen konnte.
        val nachher = createViewModel(8L, handle)
        advanceUntilIdle()

        assertEquals(vorher.uiState.value, nachher.uiState.value)
        assertEquals("Berner Rösti", nachher.uiState.value.form.title)
        assertTrue(nachher.uiState.value.hasUnsavedChanges)

        // Auch wem welches Foto gehoert, ist noch bekannt.
        nachher.onSave()
        advanceUntilIdle()
        nachher.leave()
        advanceUntilIdle()
        assertEquals(neuesFoto, repository.current(8L)?.photoUri)
        coVerify(exactly = 1) { photoStorage.deletePhoto(altesFoto) }
        coVerify(exactly = 0) { photoStorage.deletePhoto(neuesFoto) }
    }

    @Test
    fun `ist das neue Foto inzwischen weg, steht wieder das des Rezepts im Formular`() = runTest {
        val handle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to mitFoto()))
        coEvery { photoStorage.keep(neuesFoto) } returns false
        createViewModel(8L, handle).also { advanceUntilIdle() }.waehleFoto(neuesFoto)
        advanceUntilIdle()

        val nachher = createViewModel(8L, handle)
        advanceUntilIdle()

        assertEquals(altesFoto, nachher.uiState.value.form.photoUri)
    }

    @Test
    fun `nach dem Speichern wird nichts mehr wiederhergestellt`() = runTest {
        val handle = SavedStateHandle(mapOf(Destinations.ARG_RECIPE_ID to 0L))
        val viewModel = createViewModel(0L, handle)
        viewModel.onTitleChange("Gulasch")
        viewModel.onSave()
        advanceUntilIdle()

        // Sonst stuende dasselbe Rezept noch einmal ungespeichert da - und ein Tipp legte es doppelt an.
        val nachher = createViewModel(0L, handle)
        advanceUntilIdle()
        assertEquals("", nachher.uiState.value.form.title)
        assertFalse(nachher.uiState.value.hasUnsavedChanges)
    }
}
