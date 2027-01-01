package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.plan.IngredientScaler
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.repository.ShoppingListRepository
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.shopping.manualShoppingItem
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveShoppingListUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    operator fun invoke(): Flow<List<ShoppingItem>> = repository.observeItems()
}

/** Anzahl offener Posten - blendet den Einkaufslisten-Einstieg nur ein, wenn es etwas gibt. */
class ObserveOpenShoppingCountUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    operator fun invoke(): Flow<Int> = repository.observeOpenCount()
}

/** Was der Einkauf des Wochenplans kostet, mit ganzen Packungen - auch, was davon schon gekauft ist. */
class ObservePlanCostUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    operator fun invoke(): Flow<Double> = repository.observePlanCost()
}

/**
 * Uebernimmt die Zutaten der angegebenen Rezepte in die Einkaufsliste.
 *
 * Bestehende Posten bleiben erhalten und werden ergaenzt - wer nach einer zweiten
 * Swipe-Runde nochmal Zutaten hinzufuegt, verliert die erste Liste nicht. Posten des Wochenplans
 * bleiben fuer sich, siehe [ShoppingListAggregator.merge].
 *
 * Mit [persons] werden die Mengen umgerechnet: von der Zahl, fuer die das Rezept gedacht ist,
 * auf die gewuenschte. Sagt ein Rezept nicht, fuer wie viele es reicht, gilt
 * [assumedServings] - die Oberflaeche fragt danach, statt still zu raten. Ohne [persons]
 * bleiben die Mengen, wie das Rezept sie nennt.
 *
 * Gibt zurueck, wie viele Posten die Liste danach umfasst.
 */
class AddRecipesToShoppingListUseCase @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val shoppingListRepository: ShoppingListRepository,
    private val aggregator: ShoppingListAggregator,
) {
    suspend operator fun invoke(
        recipeIds: List<Long>,
        persons: Int? = null,
        assumedServings: Int = IngredientScaler.DEFAULT_SERVINGS,
    ): Int {
        val recipes = recipeRepository
            .getRecipes(recipeIds)
            .map { recipe ->
                if (persons == null) {
                    recipe
                } else {
                    val factor = IngredientScaler.factor(persons, recipe.servings ?: assumedServings)
                    recipe.copy(ingredients = IngredientScaler.scale(recipe.ingredients, factor), servings = persons)
                }
            }
        if (recipes.isEmpty()) return shoppingListRepository.getItems().size

        val additions = aggregator.aggregate(recipes)
        shoppingListRepository.update { items -> aggregator.merge(items, additions) }
        return shoppingListRepository.getItems().size
    }
}

class AddManualShoppingItemUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    suspend operator fun invoke(name: String, addedAt: Long = System.currentTimeMillis()) {
        if (name.isBlank()) return
        repository.addItem(manualShoppingItem(name, addedAt))
    }
}

class SetShoppingItemCheckedUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    suspend operator fun invoke(itemId: Long, checked: Boolean) = repository.setChecked(itemId, checked)
}

class DeleteShoppingItemUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    suspend operator fun invoke(itemId: Long) = repository.deleteItem(itemId)
}

/** Macht das Loeschen rueckgaengig - der Posten steht wieder da, wie er war. */
class RestoreShoppingItemUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    suspend operator fun invoke(item: ShoppingItem) = repository.restoreItem(item)
}

class ClearShoppingListUseCase @Inject constructor(
    private val repository: ShoppingListRepository,
) {
    suspend fun checkedOnly() = repository.deleteChecked()

    suspend fun everything() = repository.clear()
}
