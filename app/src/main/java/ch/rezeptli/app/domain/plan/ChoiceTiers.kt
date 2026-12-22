package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.profile.RecipeChoice

/** Steht das Rezept in der eigenen Sammlung? Was nur fuer den Plan geholt wurde, zaehlt nicht dazu. */
internal val Recipe.isSaved: Boolean get() = id != 0L && inCollection

/**
 * In welcher Reihenfolge ein Gericht bei dieser Wahl an die Reihe kommt - `0` zuerst.
 *
 * Die Wahl sagt, womit der Plan anfaengt. Eine Sammlung ist aber endlich: Wer erst vier
 * Gerichte gekocht hat, soll trotzdem eine ganze Woche bekommen. Darum folgt auf das
 * haeufig Gekochte zuerst das uebrige Gespeicherte und ganz zuletzt Neues. Der Bildschirm
 * sagt vorher, wie weit die Wahl reicht.
 *
 * `null` heisst: gar nicht. Bei "nur Neues" ist der Vorrat gross genug, da hat Bekanntes
 * nichts verloren.
 */
internal fun RecipeChoice.tierOf(recipe: Recipe, cooked: RecentlyCooked): Int? = when (this) {
    RecipeChoice.GEMISCHT -> 0

    RecipeChoice.HAEUFIG_GEKOCHT -> when {
        recipe.isSaved && recipe.wasCooked -> 0
        recipe.isSaved -> 1
        else -> 2
    }

    RecipeChoice.GESPEICHERT -> if (recipe.isSaved) 0 else 1

    RecipeChoice.NEU -> if (recipe.isSaved || recipe.wasCooked || cooked.knows(recipe)) null else 0
}
