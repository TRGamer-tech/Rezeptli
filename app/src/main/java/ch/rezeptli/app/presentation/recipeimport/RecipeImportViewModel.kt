package ch.rezeptli.app.presentation.recipeimport

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.parser.LinkInText
import ch.rezeptli.app.domain.repository.WebImportError
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.ParseRecipeTextUseCase
import ch.rezeptli.app.domain.usecase.RecipeValidationError
import ch.rezeptli.app.domain.usecase.SaveRecipeResult
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.domain.usecase.WebImportOutcome
import ch.rezeptli.app.presentation.common.form.IngredientDraft
import ch.rezeptli.app.presentation.common.form.RecipeFormState
import ch.rezeptli.app.presentation.common.form.SavedRecipeForm
import ch.rezeptli.app.presentation.navigation.Destinations
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Zustand des Imports.
 *
 * [form] ist `null`, solange nur der Rohtext eingegeben wird. Sobald der Parser gelaufen
 * ist, enthaelt es den Vorschlag - und ab da arbeitet der Import mit demselben Formular
 * wie das normale Bearbeiten.
 */
data class RecipeImportUiState(
    val rawText: String = "",
    val form: RecipeFormState? = null,
    val isSaving: Boolean = false,
    val nothingFound: Boolean = false,
    val isLoadingFromWeb: Boolean = false,
    val webError: WebImportError? = null,
) {
    val isPreviewVisible: Boolean get() = form != null

    val recognisedIngredientCount: Int get() = form?.ingredients?.size ?: 0

    val hasUncertainLines: Boolean get() = form?.hasUncertainIngredients == true

    /** Der Link, um den es im eingefuegten Text geht - dann wird geladen statt geparst. */
    val link: String? get() = LinkInText.only(rawText)

    val looksLikeUrl: Boolean get() = link != null
}

sealed interface RecipeImportEvent {
    data class Saved(
        val recipeId: Long,
        /** Das Rezept gab es schon - die Korrekturen stehen jetzt dort. */
        val correctedExisting: Boolean = false,
    ) : RecipeImportEvent
}

@HiltViewModel
class RecipeImportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val parseRecipeText: ParseRecipeTextUseCase,
    private val loadWebRecipe: LoadWebRecipeUseCase,
    private val saveRecipe: SaveRecipeUseCase,
) : ViewModel() {
    private val savedForm = SavedRecipeForm(savedStateHandle)
    private val savedOriginal = SavedRecipeForm(savedStateHandle, key = "importoriginal")

    /** Das Formular, wie es von der Rezeptseite kam - daran laesst sich ablesen, was jemand geaendert hat. */
    private var loadedForm: RecipeFormState? = null
        set(value) {
            field = value
            if (value == null) savedOriginal.clear() else savedOriginal.store(value)
        }

    /** Das korrigierte Formular und der Text dazu, seit jemand von dort zum Text zurueckging. */
    private var putAside: PutAside? = null

    private class PutAside(val text: String, val form: RecipeFormState, val loadedForm: RecipeFormState?)

    private val _uiState = MutableStateFlow(RecipeImportUiState())
    val uiState: StateFlow<RecipeImportUiState> = _uiState.asStateFlow()

    private val _events = Channel<RecipeImportEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var loading: Job? = null

    init {
        // Aus der Web-Suche oder ueber "Teilen" kommt eine Adresse mit - dann wird
        // direkt geladen, statt erst nach einem Text zu fragen. Geteilt werden kann auch das
        // Rezept selbst; das steht dann schon im Feld.
        val shared = savedStateHandle.get<String>(Destinations.ARG_URL).orEmpty()
        _uiState.update { it.copy(rawText = shared) }
        val kept = savedForm.restore()
        if (kept != null) {
            // Android hat die App beendet, waehrend jemand am Rezept korrigierte. Neu geladen waere
            // die Korrektur weg.
            loadedForm = savedOriginal.restore()
            _uiState.update { it.copy(form = kept) }
        } else {
            _uiState.value.link?.let(::loadFromUrl)
        }

        _uiState
            .map { it.form }
            .distinctUntilChanged()
            .onEach { form -> if (form == null) savedForm.clear() else savedForm.store(form) }
            .launchIn(viewModelScope)
    }

    fun onTextChange(text: String) {
        _uiState.update { it.copy(rawText = text, nothingFound = false) }
    }

    /** Ein geleertes Feld beendet auch das Laden - sonst taucht das verworfene Rezept doch noch auf. */
    fun onClearText() {
        loading?.cancel()
        loadedForm = null
        putAside = null
        _uiState.update { RecipeImportUiState() }
    }

    /**
     * Wertet den eingefuegten Inhalt aus - je nachdem als Link oder als Text.
     *
     * Das Ergebnis wird in beiden Faellen nur angezeigt, nie direkt gespeichert: Erst
     * die Bestaetigung der Nutzerin legt das Rezept an.
     *
     * Ging sie vom Vorschlag zum Text zurueck und hat ihn nicht veraendert, steht der Vorschlag
     * wieder da, wie sie ihn verlassen hat. Neu ausgewertet waeren ihre Korrekturen weg.
     */
    fun onAnalyse() {
        val kept = putAside?.takeIf { it.text == _uiState.value.rawText }
        if (kept != null) {
            loadedForm = kept.loadedForm
            _uiState.update { it.copy(form = kept.form, nothingFound = false) }
        } else {
            _uiState.value.link?.let(::loadFromUrl) ?: onParse()
        }
    }

    private fun loadFromUrl(url: String) {
        loading?.cancel()
        loading = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFromWeb = true, webError = null, nothingFound = false) }
            when (val outcome = loadWebRecipe(url, byHand = true)) {
                is WebImportOutcome.Loaded -> {
                    val form = RecipeFormState.from(outcome.recipe)
                    loadedForm = form
                    _uiState.update { it.copy(form = form, isLoadingFromWeb = false) }
                }

                is WebImportOutcome.Failed -> _uiState.update {
                    it.copy(isLoadingFromWeb = false, webError = outcome.error)
                }
            }
        }
    }

    fun onParse() {
        val parsed = parseRecipeText(_uiState.value.rawText)
        if (parsed.isEmpty) {
            _uiState.update { it.copy(nothingFound = true, form = null) }
            return
        }
        loadedForm = null
        val form = RecipeFormState.fromParsed(parsed)
        _uiState.update {
            it.copy(
                form = if (form.ingredients.isEmpty()) form.withNewIngredient() else form,
                nothingFound = false,
            )
        }
    }

    fun onBackToText() {
        val state = _uiState.value
        putAside = state.form?.let { PutAside(state.rawText, it, loadedForm) }
        _uiState.update { it.copy(form = null, webError = null) }
    }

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

    /** Eine korrigierte Zeile gilt als geprueft und wird nicht mehr hervorgehoben. */
    fun onIngredientChange(index: Int, draft: IngredientDraft) = updateForm {
        it.withIngredientAt(index) { _ -> draft.copy(needsReview = false) }
    }

    fun onIngredientRemove(index: Int) = updateForm { it.withoutIngredientAt(index) }

    fun onIngredientAdd() = updateForm { it.withNewIngredient() }

    fun onSave() {
        val form = _uiState.value.form ?: return
        if (_uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            when (val result = saveRecipe(form.toRecipe(), original = loadedForm?.toRecipe())) {
                is SaveRecipeResult.Saved -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(RecipeImportEvent.Saved(result.recipeId, result.correctedExisting))
                }

                is SaveRecipeResult.Invalid -> _uiState.update { state ->
                    state.copy(
                        isSaving = false,
                        form = state.form?.copy(
                            titleError = RecipeValidationError.TITLE_BLANK in result.errors,
                            prepTimeError = RecipeValidationError.PREP_TIME_INVALID in result.errors,
                        ),
                    )
                }
            }
        }
    }

    private fun updateForm(transform: (RecipeFormState) -> RecipeFormState) {
        _uiState.update { state ->
            state.copy(form = state.form?.let(transform))
        }
    }
}
