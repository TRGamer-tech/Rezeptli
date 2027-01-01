package ch.rezeptli.app.domain.usecase

import androidx.paging.PagingData
import ch.rezeptli.app.domain.model.CookMark
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.domain.plan.AdjustPlanUseCase
import ch.rezeptli.app.domain.plan.PlanMemory
import ch.rezeptli.app.domain.plan.PlanRepository
import ch.rezeptli.app.domain.plan.RecentlyCooked
import ch.rezeptli.app.domain.repository.RecipeRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Seitenweise Rezeptliste passend zum aktuellen Filter. */
class ObservePagedRecipesUseCase @Inject constructor(
    private val repository: RecipeRepository,
) {
    operator fun invoke(filter: RecipeFilter): Flow<PagingData<RecipeSummary>> =
        repository.pagedSummaries(filter)
}

/** Ein einzelnes Rezept samt Zutaten beobachten. */
class ObserveRecipeUseCase @Inject constructor(
    private val repository: RecipeRepository,
) {
    operator fun invoke(recipeId: Long): Flow<Recipe?> = repository.observeRecipe(recipeId)
}

/** Anzahl aller Rezepte - steuert den Leerzustand der App. */
class ObserveRecipeCountUseCase @Inject constructor(
    private val repository: RecipeRepository,
) {
    operator fun invoke(): Flow<Int> = repository.observeRecipeCount()
}

/** Alle vergebenen Tags, die meistbenutzten zuerst - Grundlage der Filter-Chips. */
class ObserveTagsUseCase @Inject constructor(
    private val repository: RecipeRepository,
) {
    operator fun invoke(): Flow<List<String>> = repository.observeAllTags()
}

/**
 * Entfernt ein Rezept aus der Sammlung.
 *
 * Steht es gerade im Wochenplan, bleibt es fuer den Plan gespeichert und verschwindet nur
 * aus "Meine Rezepte" - sonst risse das Loeschen ein Loch in die Woche, waehrend die
 * Zutaten noch auf der Einkaufsliste stehen.
 */
class DeleteRecipeUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val planRepository: PlanRepository,
) {
    suspend operator fun invoke(recipeId: Long) {
        val planned = planRepository.currentPlan().any { it.recipeId == recipeId }
        if (planned) repository.setInCollection(recipeId, inCollection = false) else repository.deleteRecipe(recipeId)
    }
}

/** Nimmt ein Rezept, das bisher nur im Wochenplan stand, in die Sammlung auf. */
class KeepRecipeUseCase @Inject constructor(
    private val repository: RecipeRepository,
) {
    suspend operator fun invoke(recipeId: Long) = repository.setInCollection(recipeId, inCollection = true)
}

/**
 * Haelt fest, fuer wie viele ein Rezept gedacht ist, wenn es das selbst nicht sagt.
 *
 * Die Angabe kommt von der Person, die es kocht - sie weiss, ob "ein Blech" bei ihr fuer
 * vier oder fuer acht reicht. Einmal gesagt, rechnet die App ab da richtig um - auch im
 * Wochenplan, der bis dahin von einer ueblichen Zahl ausging.
 */
class RememberServingsUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val adjustPlan: AdjustPlanUseCase,
) {
    suspend operator fun invoke(recipeId: Long, servings: Int) {
        if (servings <= 0) return
        repository.setServings(recipeId, servings)
        adjustPlan.ifPlanned(recipeId)
    }
}

/**
 * Wie es vor einem Vermerk "gekocht" aussah - am Rezept, an der Mahlzeit im Plan und im Gedaechtnis des Plans.
 *
 * Ein Vermerk ueberschreibt den davor. Nur wer den alten Stand noch hat, kann ihn zuruecknehmen, ohne dass
 * auch verloren geht, wann zuvor gekocht wurde.
 */
data class BeforeCooked(
    val recipeId: Long,
    /** Der Vermerk, der diesen Stand abgeloest hat. */
    val markedAt: Long,
    val mark: CookMark,
    val mealCookedAt: Long?,
    /** Je Erkennungszeichen des Gerichts, wann es dem Plan zufolge zuletzt gekocht wurde. */
    val remembered: Map<String, Long?>,
)

/**
 * Haelt fest, dass ein Rezept gekocht wurde - am Rezept selbst und, falls es diese Woche
 * im Plan steht, an der Mahlzeit dort. Mit `null` wird der letzte Vermerk gestrichen.
 */
class MarkRecipeCookedUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val planRepository: PlanRepository,
    private val memory: PlanMemory,
) {
    /** Liefert den Stand davor fuer [takeBack] - `null`, wenn kein neuer Vermerk dazukam. */
    suspend operator fun invoke(
        recipeId: Long,
        cookedAt: Long? = System.currentTimeMillis(),
    ): BeforeCooked? {
        val keys = repository.getRecipe(recipeId)?.let(RecentlyCooked::keysOf).orEmpty()
        val meal = planRepository
            .currentPlan()
            .filter { it.recipeId == recipeId }
            .mapNotNull { it.cookedAt }
            .maxOrNull()
        val remembered = memory.cooked()

        val mark = repository.markCooked(recipeId, cookedAt) ?: return null
        planRepository.markCooked(recipeId, cookedAt)
        // Der Plan merkt es sich fuer sich: Ein Rezept, das nur fuer ihn geholt wurde, ist mit
        // dem naechsten Plan wieder weg - und mit ihm der Vermerk am Rezept.
        memory.noteCooked(keys, cookedAt)

        if (cookedAt == null) return null
        return BeforeCooked(recipeId, cookedAt, mark, meal, keys.associateWith { remembered[it] })
    }

    /**
     * Nimmt den letzten Vermerk zurueck.
     *
     * Mit [before] steht danach alles so da wie vor ihm. Ohne - oder wenn inzwischen ein anderer Vermerk
     * dazukam - wird der letzte gestrichen; wann davor gekocht wurde, weiss dann niemand mehr.
     */
    suspend fun takeBack(recipeId: Long, before: BeforeCooked?) {
        if (before == null || repository.getRecipe(recipeId)?.lastCookedAt != before.markedAt) {
            invoke(recipeId, cookedAt = null)
            return
        }
        repository.setCookMark(recipeId, before.mark)
        planRepository.markCooked(recipeId, before.mealCookedAt)
        before.remembered.forEach { (key, at) -> memory.noteCooked(listOf(key), at) }
    }
}
