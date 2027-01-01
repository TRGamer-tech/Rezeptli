package ch.rezeptli.app.presentation.plan

import ch.rezeptli.app.domain.plan.GetPlanOfferUseCase
import ch.rezeptli.app.domain.plan.ObservePlanUseCase
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.profile.ProfileEdits
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.repository.UserProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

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

/**
 * Stellt die Frage, bevor gebaut wird - ueberall, wo sich der Plan neu bauen laesst.
 *
 * Das ist auf der Plan-Seite so und in den Vorlieben. Dort baute ein Tipp frueher sofort: Die
 * Woche war weg, samt abgehaktem Einkauf und dem Vermerk, was schon gekocht ist.
 */
class BuildPrompt(
    private val profileRepository: UserProfileRepository,
    private val observePlan: ObservePlanUseCase,
    private val getPlanOffer: GetPlanOfferUseCase,
) {
    private val _question = MutableStateFlow<BuildQuestion?>(null)

    /** Die offene Frage - `null`, solange keine gestellt ist. */
    val question: StateFlow<BuildQuestion?> = _question.asStateFlow()

    /** Laeuft das Nachzaehlen noch? Ein zweiter Tipp soll nicht zweimal bauen. */
    private var isCounting = false

    /**
     * Stellt die Frage. `true` heisst: Es gibt nichts zu fragen, es kann gebaut werden.
     *
     * Wer noch gar nichts Passendes gespeichert hat, hat keine Wahl - dann wird auch nicht
     * gefragt, und der erste Plan steht nach einem Tipp.
     */
    suspend fun ask(): Boolean {
        if (_question.value != null || isCounting) return false
        isCounting = true
        try {
            val replacesPlan = observePlan().first().isNotEmpty()
            val remembered = profileRepository.profile.first().recipeChoice
            // Der bestehende Plan ist schnell zerstoert - die Frage steht darum sofort da, die
            // Zahlen kommen nach.
            if (replacesPlan) _question.value = BuildQuestion(replacesPlan = true, selected = remembered)

            val offer = getPlanOffer()
            if (!replacesPlan && offer.saved == 0) return true

            _question.update { open ->
                // Inzwischen kann die Frage weggetippt sein - dann kommt sie nicht zurueck.
                val question = open
                    ?: BuildQuestion(replacesPlan = false, selected = remembered).takeIf { !replacesPlan }
                question?.copy(
                    offer = offer,
                    // Was gerade nichts hergibt, bleibt nicht vorgewaehlt.
                    selected = question.selected.takeIf(offer::isAvailable) ?: RecipeChoice.GEMISCHT,
                )
            }
            return false
        } finally {
            isCounting = false
        }
    }

    fun select(choice: RecipeChoice) = _question.update { it?.copy(selected = choice) }

    fun dismiss() {
        _question.value = null
    }

    /**
     * Merkt sich die Auswahl - auch das Tauschen einer Mahlzeit haelt sich danach daran.
     * `false`, wenn gar keine Frage offen war.
     */
    suspend fun confirm(): Boolean {
        val choice = _question.value?.selected ?: return false
        _question.value = null
        profileRepository.update { ProfileEdits.recipeChoice(it, choice) }
        return true
    }
}
