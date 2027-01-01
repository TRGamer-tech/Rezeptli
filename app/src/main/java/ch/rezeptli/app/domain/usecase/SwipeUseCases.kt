package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.domain.model.SwipeDecision
import ch.rezeptli.app.domain.model.SwipeMode
import ch.rezeptli.app.domain.plan.DietaryFilter
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.repository.SwipeSessionRepository
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.swipe.SwipeMatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Eine frisch gestartete Session samt der Rezepte, durch die geswiped wird. */
data class StartedSwipeSession(
    val sessionId: Long,
    val recipeIds: List<Long>,
)

/** Was aus der Sammlung auf den Stapel kommt - und wie viel wegen der Vorlieben draussen bleibt. */
data class SwipeSelection(
    val recipeIds: List<Long>,
    /** So viele Rezepte passen zum Filter, aber nicht zu Ernaehrung, Unvertraeglichkeiten oder Abneigungen. */
    val hiddenByPreferences: Int = 0,
)

/**
 * Waehlt aus der eigenen Sammlung, durch welche Rezepte gewischt wird.
 *
 * Zum Filter des Bildschirms (Schlagworte, Zeit) kommen die Vorlieben: Wer keine Pilze mag,
 * bekommt auch aus der eigenen Sammlung kein Pilzgericht vorgelegt. Frueher galten die
 * Vorlieben hier nicht - gespeicherte Rezepte kamen ungeprueft auf den Stapel, etwa solche,
 * die jemand aus der Sammlung einer anderen Person uebernommen hatte. Das Versprechen der
 * Vorlieben ("zeigt Rezeptli beim Wischen nicht") gilt aber fuer jedes Wischen.
 *
 * Die Rezepte bleiben in der Sammlung, wie sie sind. Der Bildschirm sagt, wie viele deshalb
 * fehlen - ein Stapel, der still kleiner ist als die Sammlung, waere ein Raetsel.
 *
 * Gefragt wird bei jedem Antippen eines Schlagworts. Ob ein Rezept zu den Vorlieben passt,
 * haengt aber nicht am Filter - also wird es je Rezept einmal geprueft und behalten, bis sich
 * das Rezept oder die Vorlieben aendern.
 */
@Singleton
class SelectSwipeRecipesUseCase @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val profileRepository: UserProfileRepository,
    private val classifier: RecipeClassifier,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    private val lock = Mutex()
    private var checked = Checked(DietaryFilter())

    /** Was fuer diese Vorlieben schon geprueft ist. */
    private class Checked(val wishes: DietaryFilter) {
        val byRecipe = HashMap<Long, Verdict>()
    }

    /** Passt das Rezept - in der Fassung, die es bei [stamp] hatte? */
    private class Verdict(val stamp: Long, val fits: Boolean)

    /**
     * Die Vorlieben, soweit sie die Auswahl betreffen. Wer die Auswahl anzeigt, rechnet neu,
     * sobald sich hier etwas aendert - der Bildschirm bleibt liegen, wenn man zum Tab
     * "Vorlieben" wechselt.
     */
    val wishes: Flow<DietaryFilter> = profileRepository.profile.map { DietaryFilter.of(it) }.distinctUntilChanged()

    suspend operator fun invoke(filter: RecipeFilter = RecipeFilter.NONE): SwipeSelection {
        val ids = recipeRepository.getFilteredRecipeIds(filter)
        val wishes = DietaryFilter.of(profileRepository.profile.first())
        if (!wishes.isActive) return SwipeSelection(ids)

        // Eine ganze Sammlung einzuschaetzen dauert einen Moment - auf dem Hauptfaden stockte der Bildschirm.
        val fitting = withContext(dispatcher) { lock.withLock { fitting(ids, wishes) } }
        return SwipeSelection(recipeIds = fitting, hiddenByPreferences = ids.size - fitting.size)
    }

    private suspend fun fitting(ids: List<Long>, wishes: DietaryFilter): List<Long> {
        if (checked.wishes != wishes) checked = Checked(wishes)
        val verdicts = checked.byRecipe
        val stamps = recipeRepository.changeStamps()

        // Neu dazugekommen oder seither bearbeitet. In Stuecken, damit ein schnelles zweites
        // Antippen nicht wartet, bis die ganze Sammlung durch ist: Was schon geprueft ist, bleibt.
        val open = ids.filter { id -> verdicts[id].let { it == null || it.stamp != stamps[id] } }
        open.forEach(verdicts::remove)
        open.chunked(CHECKED_AT_ONCE).forEach { part ->
            recipeRepository.getRecipes(part).forEach { recipe ->
                val stamp = stamps[recipe.id] ?: return@forEach
                verdicts[recipe.id] = Verdict(stamp, fits = wishes.allows(classifier.classify(recipe)))
            }
        }
        return ids.filter { verdicts[it]?.fits == true }
    }

    private companion object {
        const val CHECKED_AT_ONCE = 200
    }
}

/**
 * Startet eine Swipe-Session fuer alle Rezepte, die zum Filter und zu den Vorlieben passen.
 *
 * Geladen werden nur die IDs - die Karteninhalte holt der Swipe-Screen nach Bedarf.
 */
class StartSwipeSessionUseCase @Inject constructor(
    private val selectRecipes: SelectSwipeRecipesUseCase,
    private val sessionRepository: SwipeSessionRepository,
) {
    suspend operator fun invoke(
        filter: RecipeFilter = RecipeFilter.NONE,
        mode: SwipeMode = SwipeMode.SOLO,
        startedAt: Long = System.currentTimeMillis(),
    ): StartedSwipeSession {
        val recipeIds = selectRecipes(filter).recipeIds
        val sessionId = sessionRepository.startSession(mode, startedAt)
        return StartedSwipeSession(sessionId = sessionId, recipeIds = recipeIds)
    }
}

/** Haelt eine einzelne Wisch-Entscheidung fest. */
class RecordSwipeUseCase @Inject constructor(
    private val sessionRepository: SwipeSessionRepository,
) {
    suspend operator fun invoke(
        sessionId: Long,
        recipeId: Long,
        liked: Boolean,
        decidedAt: Long = System.currentTimeMillis(),
        participantId: String = SwipeDecision.LOCAL_PARTICIPANT,
    ) {
        sessionRepository.recordDecision(
            SwipeDecision(
                sessionId = sessionId,
                recipeId = recipeId,
                liked = liked,
                decidedAt = decidedAt,
                participantId = participantId,
            ),
        )
    }
}

/**
 * Nimmt die zuletzt getroffene Entscheidung zurueck und liefert das betroffene Rezept,
 * damit die UI die Karte zurueck auf den Stapel legen kann.
 */
class UndoLastSwipeUseCase @Inject constructor(
    private val sessionRepository: SwipeSessionRepository,
) {
    suspend operator fun invoke(
        sessionId: Long,
        participantId: String = SwipeDecision.LOCAL_PARTICIPANT,
    ): Long? {
        val last = sessionRepository
            .getDecisions(sessionId)
            .filter { it.participantId == participantId }
            .maxByOrNull { it.decidedAt }
            ?: return null

        sessionRepository.removeDecision(sessionId, last.recipeId, participantId)
        return last.recipeId
    }
}

/**
 * Die Treffer einer Session als fertige Liste.
 *
 * Im Solo-Modus sind das alle "Ja"-Rezepte; sobald mehrere Personen beteiligt sind,
 * bleiben nur die gemeinsamen Treffer uebrig - die Auswertung dafuer steckt im
 * [SwipeMatcher] und ist unabhaengig vom Modus.
 */
class ObserveSwipeMatchesUseCase @Inject constructor(
    private val sessionRepository: SwipeSessionRepository,
    private val recipeRepository: RecipeRepository,
    private val matcher: SwipeMatcher,
) {
    operator fun invoke(sessionId: Long): Flow<List<RecipeSummary>> =
        sessionRepository.observeDecisions(sessionId).map { decisions ->
            recipeRepository.getSummaries(matcher.commonMatches(decisions))
        }
}

/** Beobachtet den Fortschritt einer Session (wie viele Rezepte sind entschieden). */
class ObserveSwipeDecisionsUseCase @Inject constructor(
    private val sessionRepository: SwipeSessionRepository,
) {
    operator fun invoke(sessionId: Long): Flow<List<SwipeDecision>> =
        sessionRepository.observeDecisions(sessionId)
}

/** Schliesst eine Session ab. */
class FinishSwipeSessionUseCase @Inject constructor(
    private val sessionRepository: SwipeSessionRepository,
) {
    suspend operator fun invoke(sessionId: Long, finishedAt: Long = System.currentTimeMillis()) {
        sessionRepository.finishSession(sessionId, finishedAt)
    }
}
