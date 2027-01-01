package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.plan.AdjustPlanUseCase
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.steps.InstructionSplitter
import javax.inject.Inject

/** Gruende, weshalb ein Rezept nicht gespeichert werden kann. */
enum class RecipeValidationError {
    /** Ohne Titel laesst sich ein Rezept weder finden noch swipen. */
    TITLE_BLANK,

    /** Zubereitungszeit muss positiv und realistisch sein. */
    PREP_TIME_INVALID,
}

sealed interface SaveRecipeResult {
    data class Saved(
        val recipeId: Long,
        /** Das Rezept gab es schon, und die Aenderungen daran sind uebernommen. */
        val correctedExisting: Boolean = false,
    ) : SaveRecipeResult

    data class Invalid(val errors: Set<RecipeValidationError>) : SaveRecipeResult
}

/**
 * Speichert ein Rezept nach einer Validierung und raeumt dabei leere Eingaben auf:
 * Zutaten ohne Namen, doppelte Tags und ueberfluessige Leerzeichen verschwinden,
 * bevor etwas in die Datenbank geschrieben wird.
 *
 * Ein Rezept aus dem Web, das es schon gibt, wird nicht ein zweites Mal angelegt: Stand
 * es bisher nur im Wochenplan, kommt es in die Sammlung; war es schon dort, bleibt alles,
 * wie es ist. Vorher landete dasselbe Rezept doppelt in der Liste, wenn man es zweimal mochte.
 *
 * Nur wer vor dem Speichern etwas daran geaendert hat, will offenbar nicht, dass alles bleibt. Genau diese
 * Aenderungen kommen dann ins vorhandene Rezept. Frueher fielen sie ohne ein Wort weg.
 *
 * Steht ein geaendertes Rezept im Wochenplan, folgen dessen Kosten und der Einkauf. Sonst kaufte man
 * ein, was vor der Aenderung darin stand.
 */
class SaveRecipeUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val splitter: InstructionSplitter,
    private val adjustPlan: AdjustPlanUseCase,
) {
    /**
     * [original] ist das Rezept, wie es von seiner Seite kam - anzugeben, wenn es vor dem Speichern
     * jemand aendern konnte.
     */
    suspend operator fun invoke(recipe: Recipe, original: Recipe? = null): SaveRecipeResult {
        val errors = buildSet {
            if (recipe.title.isBlank()) add(RecipeValidationError.TITLE_BLANK)
            val prepTime = recipe.prepTimeMinutes
            if (prepTime != null && (prepTime <= 0 || prepTime > MAX_PREP_TIME_MINUTES)) {
                add(RecipeValidationError.PREP_TIME_INVALID)
            }
        }
        if (errors.isNotEmpty()) return SaveRecipeResult.Invalid(errors)

        val cleaned = recipe.copy(
            title = recipe.title.trim(),
            instructions = recipe.instructions.trim(),
            ingredients = recipe.ingredients
                .filter { it.name.isNotBlank() }
                .mapIndexed { index, ingredient ->
                    ingredient.copy(name = ingredient.name.trim(), position = index)
                },
            tags = recipe.tags
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() },
            // Bringt das Rezept eigene Schritte mit - etwa aus einem Import, wo die
            // Quelle sie selbst gegliedert hat -, bleiben die erhalten. Sonst wird der
            // Text aufgeteilt, damit der Kochmodus immer etwas zu zeigen hat.
            steps = recipe.steps
                .filter { it.text.isNotBlank() }
                .mapIndexed { index, step -> step.copy(text = step.text.trim(), position = index) }
                .ifEmpty { splitter.split(recipe.instructions) },
        )

        val existing = if (recipe.id == 0L) recipe.sourceUrl?.let { repository.findIdBySourceUrl(it) } else null
        val saved = if (existing != null) {
            SaveRecipeResult.Saved(existing, correctedExisting = keepExisting(existing, cleaned, recipe, original))
        } else {
            SaveRecipeResult.Saved(repository.saveRecipe(cleaned))
        }
        if (recipe.id != 0L || saved.correctedExisting) adjustPlan.ifPlanned(saved.recipeId)
        return saved
    }

    /**
     * Nimmt das Rezept [id] in die Sammlung und uebertraegt darauf, was sich von [original] zu [recipe]
     * geaendert hat. Alles andere bleibt, wie es gespeichert ist - eigene Notizen und das eigene Foto
     * stehen ja nicht im Formular. Liefert, ob etwas zu uebertragen war.
     */
    private suspend fun keepExisting(id: Long, cleaned: Recipe, recipe: Recipe, original: Recipe?): Boolean {
        repository.setInCollection(id, inCollection = true)
        if (original == null || recipe == original) return false
        val stored = repository.getRecipe(id) ?: return false

        fun <T> changed(part: (Recipe) -> T): Recipe = if (part(recipe) != part(original)) cleaned else stored
        val text = changed { it.instructions }
        repository.saveRecipe(
            stored.copy(
                title = changed { it.title }.title,
                instructions = text.instructions,
                steps = text.steps,
                ingredients = changed { it.ingredients }.ingredients,
                // Nur was dazukam oder wegfiel: Eigene Schlagworte des gespeicherten Rezepts zeigt das Formular nicht.
                tags = (stored.tags - (original.tags - recipe.tags).toSet() + (recipe.tags - original.tags))
                    .distinctBy { it.lowercase() },
                prepTimeMinutes = changed { it.prepTimeMinutes }.prepTimeMinutes,
            ),
        )
        return true
    }

    companion object {
        /** 24 Stunden - alles darueber ist mit Sicherheit ein Tippfehler. */
        const val MAX_PREP_TIME_MINUTES = 24 * 60
    }
}
