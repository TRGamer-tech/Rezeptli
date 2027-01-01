package ch.rezeptli.app.fake

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.plan.PlanStock

/** Haelt den Vorrat im Speicher - wer ihn einer zweiten Quelle gibt, hat die App neu gestartet. */
class FakePlanStock(
    var recipes: List<Recipe> = emptyList(),
) : PlanStock {
    override suspend fun read(): List<Recipe> = recipes

    override suspend fun write(recipes: List<Recipe>) {
        this.recipes = recipes
    }
}
