package ch.rezeptli.app.fake

import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.plan.AdjustPlanUseCase
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.plan.PlanGenerator
import ch.rezeptli.app.domain.plan.PlanMemory
import ch.rezeptli.app.domain.plan.PlanPersister
import ch.rezeptli.app.domain.plan.PlanRepository
import ch.rezeptli.app.domain.plan.PlanWrite
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Haelt den Wochenplan im Speicher.
 *
 * In der Datenbank stehen Plan und Einkaufsliste nebeneinander, und wer den Plan schreibt, schreibt
 * auch seine Posten. Mit [shopping] tut das auch dieser Ersatz.
 */
class FakePlanRepository(
    initial: List<PlanEntry> = emptyList(),
    private val shopping: FakeShoppingListRepository? = null,
) : PlanRepository {
    private val entries = MutableStateFlow(initial)

    var savedBasket: List<ShoppingItem> = emptyList()
        private set

    override fun observePlan(): Flow<List<PlanEntry>> = entries

    override suspend fun currentPlan(): List<PlanEntry> =
        entries.value.sortedWith(compareBy({ it.day.ordinal }, { it.slot.ordinal }))

    override suspend fun savePlan(
        entries: List<PlanWrite>,
        basket: (before: List<ShoppingItem>) -> List<ShoppingItem>,
    ) {
        this.entries.value = entries.map { it.toEntry() }
        write(basket)
    }

    /** Nur fuer Tests: ein Plan samt Einkauf, egal was vorher war. */
    suspend fun savePlan(entries: List<PlanWrite>, basket: List<ShoppingItem>) = savePlan(entries) { basket }

    private suspend fun write(basket: (List<ShoppingItem>) -> List<ShoppingItem>) {
        if (shopping == null) {
            savedBasket = basket(savedBasket)
            return
        }
        shopping.update { items ->
            val (planned, own) = items.partition { it.fromPlan }
            savedBasket = basket(planned)
            own + savedBasket
        }
    }

    /** Ein Platz ist Tag und Mahlzeit - getauscht wird nur genau dieser. */
    override suspend fun replaceEntry(
        entry: PlanWrite,
        basket: (before: List<ShoppingItem>) -> List<ShoppingItem>,
    ) {
        entries.value = entries.value.filterNot { it.day == entry.day && it.slot == entry.slot } + entry.toEntry()
        write(basket)
    }

    override suspend fun markCooked(recipeId: Long, cookedAt: Long?) {
        entries.value = entries.value.map { if (it.recipeId == recipeId) it.copy(cookedAt = cookedAt) else it }
    }

    private fun PlanWrite.toEntry() = PlanEntry(
        day = day,
        slot = slot,
        recipeId = recipeId,
        title = "Rezept $recipeId",
        photoUri = null,
        prepTimeMinutes = null,
        servings = servings,
        cost = cost,
        label = label,
        cookedAt = cookedAt,
    )
}

/** Rechnet [plan] um, wenn sich eines seiner Rezepte aendert. Ohne Plan gibt es nichts zu tun. */
fun adjustPlanFor(recipes: RecipeRepository, plan: PlanRepository = FakePlanRepository()) = AdjustPlanUseCase(
    profileRepository = FakeUserProfileRepository(),
    planRepository = plan,
    recipeRepository = recipes,
    classifier = RecipeClassifier(),
    generator = PlanGenerator(ShoppingListAggregator()),
    persister = PlanPersister(recipes, plan, Dispatchers.Unconfined),
)

/** Merkt sich im Speicher, was beim Tauschen verworfen, was eingeplant und was gekocht wurde. */
class FakePlanMemory : PlanMemory {
    private val keys = mutableSetOf<String>()
    private val cookedAt = mutableMapOf<String, Long>()
    private val plannedAt = mutableMapOf<String, Long>()

    override suspend fun rejected(): Set<String> = keys.toSet()

    override suspend fun reject(key: String) {
        keys += key
    }

    override suspend fun clearRejected() {
        keys.clear()
    }

    override suspend fun cooked(): Map<String, Long> = cookedAt.toMap()

    override suspend fun noteCooked(keys: Collection<String>, at: Long?) {
        keys.forEach { key -> if (at == null) cookedAt.remove(key) else cookedAt[key] = at }
    }

    override suspend fun planned(): Map<String, Long> = plannedAt.toMap()

    override suspend fun notePlanned(keys: Collection<String>, at: Long) {
        keys.forEach { key -> plannedAt[key] = at }
    }
}
