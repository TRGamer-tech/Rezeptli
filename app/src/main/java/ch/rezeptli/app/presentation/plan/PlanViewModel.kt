package ch.rezeptli.app.presentation.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.plan.FindUnfittingMealsUseCase
import ch.rezeptli.app.domain.plan.GetPlanOfferUseCase
import ch.rezeptli.app.domain.plan.ObservePlanUseCase
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.plan.PlanPlace
import ch.rezeptli.app.domain.plan.ReplaceMealUseCase
import ch.rezeptli.app.domain.plan.StoreComparison
import ch.rezeptli.app.domain.plan.StoreEstimate
import ch.rezeptli.app.domain.profile.Currency
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.StoreChain
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.usecase.ObservePlanCostUseCase
import ch.rezeptli.app.domain.usecase.ObserveShoppingListUseCase
import ch.rezeptli.app.presentation.common.isDeviceFailure
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Die Mahlzeiten eines Tages - mittags vor abends. */
data class PlanDay(
    val day: Weekday,
    val meals: List<PlanEntry>,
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

    /** Es gab eine Alternative, aber das Telefon konnte sie nicht speichern. */
    data object NotSaved : PlanEvent

    /** Die Auswahl ist gespeichert - jetzt wird gebaut. */
    data object Build : PlanEvent
}

/** Die Startseite: Woche, Kosten und Einkauf auf einen Blick. */
@HiltViewModel
class PlanViewModel @Inject constructor(
    profileRepository: UserProfileRepository,
    observePlan: ObservePlanUseCase,
    observeShoppingList: ObserveShoppingListUseCase,
    observePlanCost: ObservePlanCostUseCase,
    private val replaceMeal: ReplaceMealUseCase,
    findUnfittingMeals: FindUnfittingMealsUseCase,
    getPlanOffer: GetPlanOfferUseCase,
) : ViewModel() {
    private val buildPrompt = BuildPrompt(profileRepository, observePlan, getPlanOffer)

    /** Der Platz, dessen Mahlzeit gerade getauscht wird. */
    private val replacing = MutableStateFlow<PlanPlace?>(null)

    /**
     * Neu bestimmt, sobald sich der Plan oder die Vorlieben aendern. Die Woche wartet nicht darauf:
     * Beim Start steht sie sofort da, der Hinweis kommt dazu.
     */
    private val unfitting = combine(profileRepository.profile, observePlan()) { profile, meals ->
        findUnfittingMeals(meals, profile)
    }.onStart { emit(emptySet()) }

    private val shopping = combine(observeShoppingList(), observePlanCost()) { items, cost -> items to cost }

    val uiState: StateFlow<PlanUiState> = combine(
        profileRepository.profile,
        observePlan(),
        shopping,
        combine(replacing, buildPrompt.question, ::LocalState),
        unfitting,
    ) { profile, meals, (items, cost), state, unpassend ->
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
        if (replacing.value != null) return
        replacing.value = PlanPlace(day, slot)
        viewModelScope.launch {
            try {
                if (!replaceMeal(day, slot)) _events.send(PlanEvent.NoAlternative)
            } catch (e: Exception) {
                if (!e.isDeviceFailure()) throw e
                _events.send(PlanEvent.NotSaved)
            } finally {
                replacing.value = null
            }
        }
    }

    fun onBuildRequest() {
        viewModelScope.launch { if (buildPrompt.ask()) _events.send(PlanEvent.Build) }
    }

    fun onChoiceSelect(choice: RecipeChoice) = buildPrompt.select(choice)

    fun onBuildDismiss() = buildPrompt.dismiss()

    fun onBuildConfirm() {
        viewModelScope.launch { if (buildPrompt.confirm()) _events.send(PlanEvent.Build) }
    }

    private data class LocalState(
        val replacing: PlanPlace?,
        val buildQuestion: BuildQuestion?,
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
