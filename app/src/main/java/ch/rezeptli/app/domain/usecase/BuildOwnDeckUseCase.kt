package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.plan.CardRules
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.repository.RecipeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Macht aus der eigenen Sammlung Karten fuer den Wischstapel.
 *
 * Anders als bei einer Karte aus dem Verzeichnis liegt hier das ganze Rezept vor: Ob es zu
 * den Vorlieben passt, steht damit gleich fest, und keine Seite muss geladen werden. Der
 * Stapel ist sofort da, auch ohne Netz.
 */
class BuildOwnDeckUseCase @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    /**
     * Alle passenden Karten der Sammlung, ausser denen in [exclude] ([DeckEntry.url]).
     *
     * Bei "haeufig gekocht" liegt oben, was am oeftesten gekocht wurde; sonst ist die
     * Reihenfolge zufaellig, damit nicht jede Runde gleich beginnt.
     */
    suspend operator fun invoke(
        choice: RecipeChoice,
        rules: CardRules,
        exclude: Set<String> = emptySet(),
    ): List<DeckEntry> = withContext(dispatcher) {
        if (choice == RecipeChoice.NEU) return@withContext emptyList()

        val passend = recipeRepository
            .getFilteredRecipeIds(RecipeFilter.NONE)
            .shuffled()
            .mapNotNull { recipeRepository.getRecipe(it) }
            .filter { choice != RecipeChoice.HAEUFIG_GEKOCHT || it.wasCooked }
            .filter { rules.allows(classifier.classify(it)) }

        val geordnet = if (choice == RecipeChoice.HAEUFIG_GEKOCHT) {
            passend.sortedByDescending { it.cookCount }
        } else {
            passend
        }
        geordnet.map { it.toCard() }.filterNot { it.url in exclude }
    }

    private fun Recipe.toCard() = DeckEntry(
        url = DeckEntry.ownUrl(id),
        title = title,
        imageUrl = photoUri,
        sourceId = DeckEntry.OWN_SOURCE,
        sourceName = sourceName.orEmpty(),
        own = DeckEntry.Own(
            recipeId = id,
            sourceUrl = sourceUrl,
            prepTimeMinutes = prepTimeMinutes,
            cookCount = cookCount,
        ),
    )
}
