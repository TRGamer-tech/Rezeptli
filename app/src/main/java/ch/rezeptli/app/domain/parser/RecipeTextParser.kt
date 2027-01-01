package ch.rezeptli.app.domain.parser

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import ch.rezeptli.app.domain.model.SuggestedTags
import ch.rezeptli.app.domain.plan.ServingsParser
import ch.rezeptli.app.domain.steps.DurationText
import javax.inject.Inject

/**
 * Ergebnis des Imports eines kompletten Rezepttexts.
 *
 * Alle Felder sind Vorschlaege - die Import-UI zeigt sie zur Kontrolle an, bevor
 * gespeichert wird.
 */
data class ParsedRecipe(
    val title: String = "",
    val ingredients: List<ParsedIngredient> = emptyList(),
    val instructions: String = "",
    val tags: List<String> = emptyList(),
    val prepTimeMinutes: Int? = null,
    /** Fuer wie viele das Rezept reicht - `null`, wenn der Text es nicht sagt. */
    val servings: Int? = null,
) {
    val isEmpty: Boolean
        get() = title.isBlank() && ingredients.isEmpty() && instructions.isBlank()
}

/**
 * Zerlegt einen kompletten, aus einer anderen Quelle kopierten Rezepttext
 * (z. B. aus Google Docs) in Titel, Zutaten, Zubereitung, Tags und Zubereitungszeit.
 *
 * Das Vorgehen ist bewusst konservativ: Erkannte Abschnittsueberschriften steuern die
 * Zuordnung, und wo keine Ueberschrift vorhanden ist, gilt eine Zeile nur dann als
 * Zutat, wenn [IngredientTextParser] sie sicher genug erkennt. Alles andere landet in
 * der Zubereitung, wo es sichtbar bleibt statt verloren zu gehen.
 */
class RecipeTextParser @Inject constructor(
    private val ingredientParser: IngredientTextParser,
) {
    fun parse(text: String): ParsedRecipe {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

        var section = Section.UNKNOWN
        var title = ""
        val ingredients = mutableListOf<ParsedIngredient>()
        val instructions = mutableListOf<String>()
        var prepTimeMinutes: Int? = null
        var servings: Int? = null

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                if (section == Section.INSTRUCTIONS && instructions.isNotEmpty()) {
                    instructions.add("")
                }
                continue
            }

            // "Zutaten für 4 Personen" ist Ueberschrift und Portionsangabe zugleich.
            if (isServingsLine(line)) {
                if (servings == null) servings = ServingsParser.parse(line)
                if (isIngredientHeader(line, section)) section = Section.INGREDIENTS
                continue
            }

            val headerSection = sectionForHeader(line, section)
            if (headerSection != null) {
                section = headerSection
                continue
            }

            // Meta-Angaben (Portionen, Zeiten, Quelle) sind keine Zutaten und kein Fliesstext.
            // Nur aus ihnen wird die Zubereitungszeit gelesen - so wird aus einem
            // "20 Minuten koecheln lassen" in der Zubereitung nie versehentlich eine Zeitangabe.
            // In der Zubereitung gibt es keine mehr: "Portionsweise anbraten" ist ein Arbeitsschritt.
            if (section != Section.INSTRUCTIONS && isMetaLine(line)) {
                if (prepTimeMinutes == null) prepTimeMinutes = DurationText.minutesIn(line)
                if (servings == null && line.startsWith("portion", ignoreCase = true)) {
                    servings = ServingsParser.parse(line)
                }
                continue
            }

            when (section) {
                Section.INGREDIENTS -> addIngredientOrFallback(line, ingredients, instructions)

                Section.INSTRUCTIONS -> instructions.add(line)

                Section.UNKNOWN -> when {
                    title.isEmpty() && !ingredientParser.startsWithAmountOrBullet(line) -> title = line
                    ingredientParser.looksLikeIngredientLine(line) ->
                        addIngredientOrFallback(line, ingredients, instructions)

                    else -> instructions.add(line)
                }
            }
        }

        val instructionText = instructions
            .joinToString("\n")
            .trim()
            .replace(Regex("\n{3,}"), "\n\n")

        return ParsedRecipe(
            title = title.removeSuffix(":").trim(),
            ingredients = ingredients,
            instructions = instructionText,
            tags = detectTags(text, prepTimeMinutes),
            prepTimeMinutes = prepTimeMinutes,
            servings = servings,
        )
    }

    /**
     * Uebernimmt eine Zeile als Zutat - aber nur, wenn der Parser sie sicher genug
     * erkennt. Alles andere landet in der Zubereitung, damit keine Zeile verloren geht.
     */
    private fun addIngredientOrFallback(
        line: String,
        ingredients: MutableList<ParsedIngredient>,
        instructions: MutableList<String>,
    ) {
        val parsed = ingredientParser.parseLine(line)
        if (parsed != null && parsed.confidence != ParseConfidence.LOW) {
            ingredients.add(parsed)
        } else {
            instructions.add(line)
        }
    }

    private fun sectionForHeader(line: String, current: Section): Section? {
        val normalized = IngredientNameNormalizer.normalize(line.removeSuffix(":"))
        if (normalized.isEmpty()) return null
        if (normalized in INGREDIENT_HEADERS || isIngredientHeader(line, current)) return Section.INGREDIENTS
        if (normalized in INSTRUCTION_HEADERS) return Section.INSTRUCTIONS
        // Steht "Für den Belag:" mitten in der Zubereitung, gliedert es die Schritte - danach kommen
        // keine Zutaten mehr.
        if (current != Section.INSTRUCTIONS &&
            line.endsWith(":") &&
            INGREDIENT_HEADER_PREFIXES.any { normalized.startsWith(it) }
        ) {
            return Section.INGREDIENTS
        }
        return null
    }

    /** "Zutaten für den Teig" - aber nicht der Arbeitsschritt "Zutaten für den Teig verkneten." */
    private fun isIngredientHeader(line: String, current: Section): Boolean {
        val normalized = IngredientNameNormalizer.normalize(line)
        return normalized.startsWith("zutaten ") &&
            (current != Section.INSTRUCTIONS || line.endsWith(":")) &&
            !line.endsWith(".") &&
            normalized.split(' ').size <= MAX_HEADER_WORDS
    }

    /** "Für 4 Personen", "4 Portionen", "Zutaten für 2-3 Personen:" - und sonst nichts in der Zeile. */
    private fun isServingsLine(line: String): Boolean = SERVINGS_LINE.matches(IngredientNameNormalizer.normalize(line))

    private fun isMetaLine(line: String): Boolean {
        if (DurationText.isAlone(line)) return true
        val normalized = IngredientNameNormalizer.normalize(line)
        // Als ganzes Wort: "Dauer: 1 Std." - aber nicht "Dauernd rühren".
        return META_KEYWORDS.any { normalized == it || normalized.startsWith("$it ") }
    }

    private fun detectTags(text: String, prepTimeMinutes: Int?): List<String> {
        val normalized = IngredientNameNormalizer.normalize(text)
        val tags = SuggestedTags.ALL
            .filter { tag -> normalized.contains(IngredientNameNormalizer.normalize(tag)) }
            .toMutableList()

        if (prepTimeMinutes != null &&
            prepTimeMinutes <= FAST_RECIPE_MINUTES &&
            SuggestedTags.SCHNELL !in tags
        ) {
            tags.add(SuggestedTags.SCHNELL)
        }
        return tags
    }

    private enum class Section {
        UNKNOWN,
        INGREDIENTS,
        INSTRUCTIONS,
    }

    private companion object {
        const val FAST_RECIPE_MINUTES = 30
        const val MAX_HEADER_WORDS = 7

        val INGREDIENT_HEADERS = setOf(
            "zutaten",
            "zutatenliste",
            "einkaufsliste",
            "das brauchst du",
            "du brauchst",
            "ingredients",
        )

        val INSTRUCTION_HEADERS = setOf(
            "zubereitung",
            "anleitung",
            "zubereitungsschritte",
            "schritte",
            "vorgehen",
            "so gehts",
            "und so gehts",
            "arbeitsschritte",
            "instructions",
        )

        val INGREDIENT_HEADER_PREFIXES = listOf("fuer den", "fuer die", "fuer das", "fuer")

        val META_KEYWORDS = listOf(
            "portionen",
            "portion",
            "menge",
            "ergibt",
            "zubereitungszeit",
            "arbeitszeit",
            "gesamtzeit",
            "kochzeit",
            "backzeit",
            "ruhezeit",
            "dauer",
            "schwierigkeit",
            "schwierigkeitsgrad",
            "quelle",
        )

        /** In der geglaetteten Form - der Bindestrich von "2-3" ist darin ein Leerzeichen. */
        val SERVINGS_LINE = Regex(
            """(?:(?:zutaten|menge|rezept|ergibt|reicht|fuer|ca|etwa) )*""" +
                """\d{1,2}(?: (?:bis )?\d{1,2})? (?:personen|person|pers|portionen|portion)""",
        )
    }
}
