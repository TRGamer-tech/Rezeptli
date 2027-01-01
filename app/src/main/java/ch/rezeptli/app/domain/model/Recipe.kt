package ch.rezeptli.app.domain.model

import ch.rezeptli.app.domain.steps.RecipeStep

/**
 * Ein vollstaendiges Rezept inklusive Zutaten.
 *
 * [id] ist 0, solange das Rezept noch nicht gespeichert wurde.
 */
data class Recipe(
    val id: Long = 0L,
    val title: String,
    val instructions: String = "",
    /**
     * Die Zubereitung in einzelnen Schritten - Grundlage des Kochmodus.
     *
     * Bei importierten Rezepten stammt die Gliederung von der Quelle, bei selbst
     * erfassten aus dem InstructionSplitter. Ist die Liste leer, wurde noch nie
     * aufgeteilt; [instructions] bleibt in beiden Faellen der massgebliche Text.
     */
    val steps: List<RecipeStep> = emptyList(),
    val ingredients: List<Ingredient> = emptyList(),
    val tags: List<String> = emptyList(),
    val prepTimeMinutes: Int? = null,
    /** Fuer wie viele Personen die Mengen der Quelle gedacht sind; `null`, wenn sie es nicht sagt. */
    val servings: Int? = null,
    /**
     * Kalorien (kcal) einer Portion, wie die Quelle sie nennt - `null`, wenn sie nichts dazu sagt.
     * Dann schaetzt die App aus den Zutaten, siehe `RecipeNutrition`.
     */
    val kcalPerServing: Int? = null,
    /** Eiweiss (g) einer Portion laut Quelle - `null`, wenn sie nichts dazu sagt. */
    val proteinPerServing: Double? = null,
    val photoUri: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastCookedAt: Long? = null,
    /** Wie oft das Rezept schon gekocht wurde - siehe [CookMark]. */
    val cookCount: Int = 0,
    /** Herkunft eines importierten Rezepts. Eigene Rezepte haben keine. */
    val sourceUrl: String? = null,
    val sourceName: String? = null,
    /**
     * Gehoert das Rezept zur Sammlung ("Meine Rezepte")?
     *
     * Ein Rezept, das nur fuer den Wochenplan geholt wurde, ist gespeichert, aber nicht in
     * der Sammlung - es taucht weder in der Liste noch beim Wischen auf, bis jemand es
     * ausdruecklich behaelt.
     */
    val inCollection: Boolean = true,
) {
    /** Schon einmal gekocht? */
    val wasCooked: Boolean get() = cookCount > 0 || lastCookedAt != null
}

/**
 * Eine einzelne Zutat eines Rezepts.
 *
 * [amount] ist `null`, wenn keine Menge angegeben ist ("Salz nach Belieben").
 * [canonicalName] haelt - falls bekannt - die hochdeutsche Normalform eines
 * regionalen Begriffs fest (z. B. "Rüebli" -> "Karotte"). Damit lassen sich
 * spaeter Vorrats-Abgleich und Einkaufsliste ueber Synonyme hinweg zusammenfuehren,
 * ohne dass die vom Nutzer eingegebene Schreibweise verloren geht.
 */
data class Ingredient(
    val id: Long = 0L,
    val recipeId: Long = 0L,
    val name: String,
    val amount: Double? = null,
    val unit: IngredientUnit = IngredientUnit.NONE,
    val note: String? = null,
    val canonicalName: String? = null,
    val position: Int = 0,
) {
    /** Name, unter dem diese Zutat mit anderen Zutaten verglichen wird. */
    val matchKey: String
        get() = IngredientNameNormalizer.normalize(canonicalName ?: name)
}

/**
 * Schlanke Projektion fuer Listen- und Swipe-Ansichten. Bewusst ohne Zubereitungstext
 * und ohne Zutaten, damit auch grosse Sammlungen seitenweise geladen werden koennen.
 */
data class RecipeSummary(
    val id: Long,
    val title: String,
    val photoUri: String? = null,
    val prepTimeMinutes: Int? = null,
    val tags: List<String> = emptyList(),
    val lastCookedAt: Long? = null,
    val cookCount: Int = 0,
)

/** Filter fuer Rezeptliste und Swipe-Session. */
data class RecipeFilter(
    val query: String = "",
    val tags: Set<String> = emptySet(),
    val maxPrepTimeMinutes: Int? = null,
    /** `true` zeigt nur schon Gekochtes, `false` nur noch nie Gekochtes, `null` beides. */
    val cooked: Boolean? = null,
) {
    val isActive: Boolean
        get() = query.isNotBlank() || tags.isNotEmpty() || maxPrepTimeMinutes != null || cooked != null

    /**
     * Die Woerter der Suche. Ein Rezept passt, wenn jedes davon irgendwo vorkommt - im Titel, in der
     * Zubereitung oder in einer Zutat. Wer "Poulet Curry" sucht, meint auch "Curry mit Poulet".
     *
     * Begrenzt, weil im Suchfeld auch einmal ein ganzes Rezept landet: Mit tausend Woertern oder einem
     * endlosen kaeme die Datenbank nicht zurecht.
     */
    val words: List<String>
        get() = query
            .split(WHITESPACE)
            .filter { it.isNotEmpty() }
            .take(MAX_WORDS)
            .map { it.take(MAX_WORD_LENGTH) }

    companion object {
        val NONE = RecipeFilter()

        private val WHITESPACE = Regex("\\s+")
        private const val MAX_WORDS = 8
        private const val MAX_WORD_LENGTH = 60
    }
}

/**
 * Tags, die die App beim Import automatisch vorschlaegt. Nutzer sind nicht darauf
 * beschraenkt - Tags sind freier Text.
 */
object SuggestedTags {
    const val VEGETARISCH = "vegetarisch"
    const val VEGAN = "vegan"
    const val SCHNELL = "schnell"
    const val RESTEVERWERTUNG = "Resteverwertung"
    const val DESSERT = "Dessert"
    const val BACKEN = "Backen"
    const val SUPPE = "Suppe"
    const val SALAT = "Salat"
    const val GUETZLI = "Guetzli"

    val ALL: List<String> =
        listOf(VEGETARISCH, VEGAN, SCHNELL, RESTEVERWERTUNG, DESSERT, BACKEN, SUPPE, SALAT, GUETZLI)
}
