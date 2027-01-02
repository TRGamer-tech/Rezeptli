package ch.rezeptli.app.presentation.recipeedit

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.data.local.PhotoStorage
import ch.rezeptli.app.di.ApplicationScope
import ch.rezeptli.app.domain.usecase.ObserveRecipeUseCase
import ch.rezeptli.app.domain.usecase.RecipeValidationError
import ch.rezeptli.app.domain.usecase.SaveRecipeResult
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.presentation.common.form.IngredientDraft
import ch.rezeptli.app.presentation.common.form.RecipeFormState
import ch.rezeptli.app.presentation.common.form.SavedRecipeForm
import ch.rezeptli.app.presentation.navigation.Destinations
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class RecipeEditUiState(
    val form: RecipeFormState = RecipeFormState(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isNewRecipe: Boolean = true,
    val isDiscardDialogVisible: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
)

sealed interface RecipeEditEvent {
    data class Saved(val recipeId: Long) : RecipeEditEvent

    data object Discarded : RecipeEditEvent
}

/**
 * Bearbeitet ein bestehendes Rezept oder legt ein neues an.
 *
 * Das Rezept wird einmalig geladen und danach nur noch lokal im Formular gehalten -
 * ein laufendes Flow-Abo wuerde die Eingaben der Nutzerin ueberschreiben.
 *
 * Fotos wechseln ihren Besitzer erst mit dem Speichern. Bis dahin gehoert dem Rezept sein bisheriges,
 * und jedes neue gehoert niemandem. Frueher verschwand die alte Datei schon beim Antippen von "Foto
 * entfernen" - wer danach verwarf, hatte das Foto trotzdem verloren.
 */
@HiltViewModel
class RecipeEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val observeRecipe: ObserveRecipeUseCase,
    private val saveRecipe: SaveRecipeUseCase,
    private val photoStorage: PhotoStorage,
    @ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {
    private val recipeId: Long = savedStateHandle.get<Long>(Destinations.ARG_RECIPE_ID) ?: 0L
    private val savedForm = SavedRecipeForm(savedStateHandle)

    /** Das Foto, das dem gespeicherten Rezept gehoert. */
    private var recipePhoto: String? = null

    /**
     * Fotos, die keinem Rezept gehoeren: neue, bis sie gespeichert sind - und das bisherige, sobald ein
     * anderes gespeichert ist. Sie verschwinden, wenn der Bildschirm zugeht.
     */
    private var sparePhotos: Set<String> = savedStateHandle.get<ArrayList<String>>(KEY_SPARE_PHOTOS).orEmpty().toSet()
        set(value) {
            field = value
            savedStateHandle[KEY_SPARE_PHOTOS] = ArrayList(value)
        }

    /** Legt das gewaehlte Foto ab. Wer schneller auf "Speichern" tippt, soll es trotzdem haben. */
    private var photoJob: Job? = null

    private val _uiState = MutableStateFlow(
        RecipeEditUiState(isLoading = recipeId != 0L, isNewRecipe = recipeId == 0L),
    )
    val uiState: StateFlow<RecipeEditUiState> = _uiState.asStateFlow()

    private val _events = Channel<RecipeEditEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        val unfinished = savedForm.restore()
        if (unfinished != null) {
            resume(unfinished)
        } else if (recipeId != 0L) {
            viewModelScope.launch {
                val recipe = observeRecipe(recipeId).first()
                recipePhoto = recipe?.photoUri
                _uiState.update { state ->
                    if (recipe == null) {
                        state.copy(isLoading = false)
                    } else {
                        state.copy(form = RecipeFormState.from(recipe), isLoading = false)
                    }
                }
            }
        } else {
            // Ein neues Rezept startet mit einer leeren Zutatenzeile, damit sofort
            // klar ist, wo Zutaten hingehoeren.
            _uiState.update { it.copy(form = it.form.withNewIngredient()) }
        }
    }

    /** Android hat die App im Hintergrund beendet - es geht weiter mit dem, was im Formular stand. */
    private fun resume(form: RecipeFormState) {
        _uiState.update { it.copy(form = form, isLoading = false, hasUnsavedChanges = true) }
        viewModelScope.launch {
            val own = if (recipeId == 0L) null else observeRecipe(recipeId).first()?.photoUri
            recipePhoto = own
            // Das Formular kann tagelang gewartet haben. Ist das neue Foto noch da, zaehlt es ab jetzt wieder
            // als frisch abgelegt; ist es weg, steht im Formular wieder das des Rezepts.
            val picked = form.photoUri?.takeIf { it in sparePhotos } ?: return@launch
            if (!photoStorage.keep(picked)) {
                _uiState.update { if (it.form.photoUri == picked) it.copy(form = it.form.copy(photoUri = own)) else it }
            }
        }
    }

    /** Uebernimmt einen Import-Vorschlag als Ausgangspunkt fuer die Bearbeitung. */
    fun applyForm(form: RecipeFormState) = updateForm { form }

    fun onTitleChange(title: String) = updateForm { it.copy(title = title, titleError = false) }

    /**
     * Wird der Zubereitungstext bearbeitet, verfaellt eine mitgebrachte Gliederung.
     * Sie gehoerte zum alten Text; beim Speichern wird der neue frisch aufgeteilt.
     */
    fun onInstructionsChange(instructions: String) = updateForm {
        it.copy(instructions = instructions, importedSteps = emptyList())
    }

    fun onPrepTimeChange(text: String) = updateForm {
        it.copy(prepTimeText = text.filter { char -> char.isDigit() }, prepTimeError = false)
    }

    fun onTagInputChange(text: String) = updateForm { it.copy(tagInput = text) }

    fun onTagAdd() = updateForm { it.withTagAdded(it.tagInput) }

    fun onTagRemove(tag: String) = updateForm { it.withTagRemoved(tag) }

    fun onIngredientChange(index: Int, draft: IngredientDraft) = updateForm {
        it.withIngredientAt(index) { _ -> draft.copy(needsReview = false) }
    }

    fun onIngredientRemove(index: Int) = updateForm { it.withoutIngredientAt(index) }

    fun onIngredientAdd() = updateForm { it.withNewIngredient() }

    fun onPhotoSelected(uri: Uri?) {
        if (uri == null) return
        val earlier = photoJob
        photoJob = viewModelScope.launch {
            val stored = photoStorage.savePhoto(uri) ?: return@launch
            sparePhotos += stored
            updateForm { it.copy(photoUri = stored) }
        }
        // Erst danach: Wer gerade speichert, wartete sonst auf keines von beiden.
        earlier?.cancel()
    }

    fun onPhotoRemove() {
        photoJob?.cancel()
        updateForm { it.copy(photoUri = null) }
    }

    fun onSave() {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            // Ein grosses Foto wird noch verkleinert, oder es kommt erst aus dem Netz. Endlos wartet niemand darauf.
            withTimeoutOrNull(PHOTO_PATIENCE_MS) { while (photoJob?.isActive == true) photoJob?.join() }
            val recipe = _uiState.value.form.toRecipe()
            when (val result = saveRecipe(recipe)) {
                is SaveRecipeResult.Saved -> {
                    handOver(recipe.photoUri)
                    savedForm.clear()
                    _uiState.update { it.copy(isSaving = false, hasUnsavedChanges = false) }
                    _events.send(RecipeEditEvent.Saved(result.recipeId))
                }

                is SaveRecipeResult.Invalid -> _uiState.update { state ->
                    state.copy(
                        isSaving = false,
                        form = state.form.copy(
                            titleError = RecipeValidationError.TITLE_BLANK in result.errors,
                            prepTimeError = RecipeValidationError.PREP_TIME_INVALID in result.errors,
                        ),
                    )
                }
            }
        }
    }

    fun onBackRequest() {
        if (_uiState.value.hasUnsavedChanges) {
            _uiState.update { it.copy(isDiscardDialogVisible = true) }
        } else {
            viewModelScope.launch { _events.send(RecipeEditEvent.Discarded) }
        }
    }

    fun onDiscardDismiss() {
        _uiState.update { it.copy(isDiscardDialogVisible = false) }
    }

    fun onDiscardConfirm() {
        _uiState.update { it.copy(isDiscardDialogVisible = false) }
        viewModelScope.launch { _events.send(RecipeEditEvent.Discarded) }
    }

    /** Ab jetzt gehoert [saved] dem Rezept - und sein bisheriges Foto niemandem mehr. */
    private fun handOver(saved: String?) {
        sparePhotos = (sparePhotos + setOfNotNull(recipePhoto)) - setOfNotNull(saved)
        recipePhoto = saved
    }

    override fun onCleared() {
        // Laeuft das Speichern noch, steht nicht fest, welches Foto das Rezept danach traegt. Dann bleibt hier
        // alles liegen - was wirklich uebrig ist, raeumt die App spaeter auf.
        if (!_uiState.value.isSaving) {
            val spare = sparePhotos
            appScope.launch { spare.forEach { photoStorage.deletePhoto(it) } }
        }
        super.onCleared()
    }

    private fun updateForm(transform: (RecipeFormState) -> RecipeFormState) {
        _uiState.update { state ->
            state.copy(form = transform(state.form), hasUnsavedChanges = true)
        }
        savedForm.store(_uiState.value.form)
    }

    private companion object {
        const val KEY_SPARE_PHOTOS = "fotosOhneRezept"
        const val PHOTO_PATIENCE_MS = 20_000L
    }
}
