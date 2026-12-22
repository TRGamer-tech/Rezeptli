package ch.rezeptli.app.presentation.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.plan.FindUnfittingMealsUseCase
import ch.rezeptli.app.domain.plan.GetPlanOfferUseCase
import ch.rezeptli.app.domain.plan.ObservePlanUseCase
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.plan.PlanPlace
import ch.rezeptli.app.domain.plan.ReplaceMealUseCase
import ch.rezeptli.app.domain.plan.StoreComparison
import ch.rezeptli.app.domain.plan.StoreEstimate
import ch.rezeptli.app.domain.profile.Currency
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.ProfileEdits
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.StoreChain
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.usecase.ObserveShoppingListUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Die Mahlzeiten eines Tages - mittags vor abends. */
data class PlanDay(
    val day: Weekday,
    val meals: List<PlanEntry>,
)

/**
 * Die eine Frage vor dem Bauen: woraus soll die Woche entstehen?
 *
 * Vorgewaehlt ist, was beim letzten Mal galt - wer nichts aendern will, tippt einmal.
 */
data class BuildQuestion(
    /** Steht schon ein Plan da, der dafuer weicht? */
    val replacesPlan: Boolean,
    val selected: RecipeChoice,
    /** Wie weit jede Auswahl reicht; `null`, bis nachgezaehlt ist. */
    val offer: PlanOffer? = null,
)

data class PlanUiState(
    val isLoading: Boolean = true,
    val name: String = "",
    /** Der Hauptladen - mit ihm wird gerechnet. */
    val store: StoreChain? = null,
    val currency: Currency = Currency.CHF,
    val budget: Int = UserProfile.EMPTY.budget,
    val expectedMeals: Int = UserProfile.EMPTY.mealsPerWeek,
    val meals: List<PlanEntry> = emptyList(),
    val itemsTotal: Int = 0,
    val itemsChecked: Int = 0,
    /** Was der Einkauf des Plans im Hauptladen kostet, mit ganzen Packungen. */
    val estimatedCost: Double = 0.0,
    /** Dieselbe Rechnung fuer die anderen gewaehlten Laeden - nur zum Vergleich. */
    val comparisons: List<StoreEstimate> = emptyList(),
    val replacing: PlanPlace? = null,
    /** Die Frage, woraus die Woche entstehen soll - `null`, solange sie nicht gestellt ist. */
    val buildQuestion: BuildQuestion? = null,
    /** Mahlzeiten, die nicht (mehr) zu den Vorlieben passen - etwa nach einer neuen Abneigung. */
    val unfitting: Set<PlanPlace> = emptySet(),
) {
    val hasPlan: Boolean get() = meals.isNotEmpty()

    val isOverBudget: Boolean get() = estimatedCost > budget

    /** Wie weit das Budget aufgebraucht ist, fuer den Balken: zwischen 0 und 1. */
    val budgetShare: Float get() = if (budget <= 0) 0f else (estimatedCost / budget).toFloat().coerceIn(0f, 1f)

    /** Die Woche, Tag fuer Tag. */
    val days: List<PlanDay>
        get() = meals
            .groupBy { it.day }
            .map { (day, entries) -> PlanDay(day, entries.sortedBy { it.slot.ordinal }) }
            .sortedBy { it.day.ordinal }

    /** Sobald auch Mittagessen geplant sind, braucht jede Karte ihre Tageszeit. */
    val showsSlots: Boolean get() = meals.any { it.slot == MealSlot.MITTAG }

    val cookedCount: Int get() = meals.count { it.isCooked }
}

sealed interface PlanEvent {
    data object NoAlternative : PlanEvent

    /** Die Auswahl ist gespeichert - jetzt wird gebaut. */
    data object Build : PlanEvent
}

/** Die Startseite: Woche, Kosten und Einkauf auf einen Blick. */
@HiltViewModel
class PlanViewModel @Inject constructor(
    private val profileRepository: UserProfileRepository,
    observePlan: ObservePlanUseCase,
    observeShoppingList: ObserveShoppingListUseCase,
    private val replaceMeal: ReplaceMealUseCase,
    findUnfittingMeals: FindUnfittingMealsUseCase,
    private val getPlanOffer: GetPlanOfferUseCase,
) : ViewModel() {
    private val local = MutableStateFlow(LocalState())

    /** Neu bestimmt, sobald sich der Plan oder die Vorlieben aendern. */
    private val unfitting = combine(profileRepository.profile, observePlan()) { profile, meals ->
        findUnfittingMeals(meals, profile)
    }

    val uiState: StateFlow<PlanUiState> = combine(
        profileRepository.profile,
        observePlan(),
        observeShoppingList(),
        local,
        unfitting,
    ) { profile, meals, items, state, unpassend ->
        val planItems = items.filter { it.fromPlan }
        val cost = planItems.sumOf { it.price ?: 0.0 }
        PlanUiState(
            isLoading = false,
            name = profile.firstName,
            store = profile.store,
            currency = profile.market.currency,
            budget = profile.budget,
            expectedMeals = profile.mealsPerWeek,
            meals = meals,
            itemsTotal = items.size,
            itemsChecked = items.count { it.isChecked },
            estimatedCost = cost,
            comparisons = StoreComparison.of(profile, cost),
            replacing = state.replacing,
            buildQuestion = state.buildQuestion,
            unfitting = unpassend,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = PlanUiState(),
    )

    private val _events = Channel<PlanEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun onReplace(day: Weekday, slot: MealSlot) {
        if (local.value.replacing != null) return
        local.update { it.copy(replacing = PlanPlace(day, slot)) }
        viewModelScope.launch {
            val replaced = replaceMeal(day, slot)
            local.update { it.copy(replacing = null) }
            if (!replaced) _events.send(PlanEvent.NoAlternative)
        }
    }

    /** Laeuft das Nachzaehlen noch? Ein zweiter Tipp soll nicht zweimal bauen. */
    private var asking: Job? = null

    /**
     * Fragt, woraus die Woche entstehen soll.
     *
     * Wer noch gar nichts Passendes gespeichert hat, hat keine Wahl - dann wird auch nicht
     * gefragt, und der erste Plan steht nach einem Tipp.
     */
    fun onBuildRequest() {
        if (local.value.buildQuestion != null || asking?.isActive == true) return
        asking = viewModelScope.launch {
            val replacesPlan = uiState.value.hasPlan
            val remembered = profileRepository.profile.first().recipeChoice
            // Der bestehende Plan ist schnell zerstoert - die Frage steht darum sofort da, die
            // Zahlen kommen nach.
            if (replacesPlan) {
                local.update { it.copy(buildQuestion = BuildQuestion(replacesPlan = true, selected = remembered)) }
            }
            val offer = getPlanOffer()
            if (!replacesPlan && offer.saved == 0) {
                _events.send(PlanEvent.Build)
                return@launch
            }
            local.update { state ->
                // Inzwischen kann die Frage weggetippt sein - dann kommt sie nicht zurueck.
                val question = state.buildQuestion
                    ?: BuildQuestion(replacesPlan = false, selected = remembered).takeIf { !replacesPlan }
                    ?: return@update state
                state.copy(
                    buildQuestion = question.copy(
                        offer = offer,
                        // Was gerade nichts hergibt, bleibt nicht vorgewaehlt.
                        selected = question.selected.takeIf(offer::isAvailable) ?: RecipeChoice.GEMISCHT,
                    ),
                )
            }
        }
    }

    fun onChoiceSelect(choice: RecipeChoice) = local.update { state ->
        state.copy(buildQuestion = state.buildQuestion?.copy(selected = choice))
    }

    fun onBuildDismiss() = local.update { it.copy(buildQuestion = null) }

    /** Merkt sich die Auswahl und baut. Auch das Tauschen einer Mahlzeit haelt sich danach daran. */
    fun onBuildConfirm() {
        val choice = local.value.buildQuestion?.selected ?: return
        local.update { it.copy(buildQuestion = null) }
        viewModelScope.launch {
            profileRepository.update { ProfileEdits.recipeChoice(it, choice) }
            _events.send(PlanEvent.Build)
        }
    }

    private data class LocalState(
        val replacing: PlanPlace? = null,
        val buildQuestion: BuildQuestion? = null,
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
