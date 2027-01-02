package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.nutrition.SourceNutrition
import ch.rezeptli.app.domain.nutrition.SourceNutritionParser
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import javax.inject.Inject

/**
 * Liest ein Rezept aus den strukturierten Daten einer Webseite.
 *
 * Bewusst quellenunabhaengig: Ausgewertet wird das, was die Seiten fuer Suchmaschinen
 * ohnehin mitliefern (schema.org), nicht ihr HTML-Geruest. Damit funktioniert derselbe
 * Code fuer alle Quellen, und ein Redesign der Seite bricht den Import nicht.
 *
 * Drei Strategien, in dieser Reihenfolge:
 * 1. JSON-LD vom Typ `Recipe` - der Normalfall (Betty Bossi, Gutekueche, Migusto).
 * 2. JSON-LD vom Typ `HowTo` fuer Titel und Zubereitung, kombiniert mit
 *    Microdata-Zutaten - so liefert Swissmilk seine Rezepte aus.
 * 3. Reine Microdata nach schema.org als Rueckfall.
 */
class StructuredRecipeExtractor @Inject constructor() {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        // Ein Komma zu viel am Ende einer Liste ist schnell passiert - und kostete sonst das ganze Rezept.
        allowTrailingComma = true
    }

    /** Was eine Seite hergibt: ihr Rezept, falls eines darauf steht, und ihr Vorschaubild. */
    class PageContent(val recipe: WebRecipe?, val previewImage: String?)

    /** Rezept und Vorschaubild aus einem Durchgang - eine Seite zu zerlegen ist die teure Arbeit daran. */
    fun read(html: String, sourceUrl: String, sourceName: String): PageContent {
        val document = Jsoup.parse(html, sourceUrl)
        val jsonLd = document
            .select("script[type^=application/ld+json]")
            .mapNotNull { element -> parseJson(element.data()) }

        return PageContent(
            recipe = fromRecipeNode(jsonLd, document, sourceUrl, sourceName)
                ?: fromHowTo(jsonLd, document, sourceUrl, sourceName)
                ?: fromMicrodata(document, sourceUrl, sourceName),
            previewImage = WebUrl.absolute(document.metaImage(), sourceUrl),
        )
    }

    fun extract(html: String, sourceUrl: String, sourceName: String): WebRecipe? =
        read(html, sourceUrl, sourceName).recipe

    /**
     * Manche Seiten wickeln ihr JSON-LD in CDATA oder einen HTML-Kommentar, andere haengen ein
     * Semikolon an. Suchmaschinen sehen darueber hinweg. Deshalb gilt erst der Text, wie er ist,
     * und wenn das nicht aufgeht, das, was zwischen der ersten und der letzten Klammer steht.
     */
    private fun parseJson(data: String): JsonElement? {
        fun parsed(text: String): JsonElement? = runCatching { json.parseToJsonElement(text) }
            .getOrNull()
            ?.takeIf { it !is JsonPrimitive }

        parsed(data)?.let { return it }
        val core = WRAPPER.replace(data, "")
        val start = core.indexOfAny(charArrayOf('{', '['))
        val end = core.lastIndexOfAny(charArrayOf('}', ']'))
        return if (start < 0 || end <= start) null else parsed(core.substring(start, end + 1))
    }

    // ------------------------------------------------------------------ JSON-LD Recipe

    private fun fromRecipeNode(
        jsonLd: List<JsonElement>,
        document: Document,
        sourceUrl: String,
        sourceName: String,
    ): WebRecipe? = jsonLd
        .flatMap { nodesOfType(it, "Recipe") }
        // Vor dem eigentlichen Rezept stehen auf manchen Seiten Anrisse anderer Rezepte: derselbe
        // Typ, aber nur Name und Bild. Wer Zutaten nennt, geht deshalb vor.
        .sortedByDescending { it["recipeIngredient"] != null || it["ingredients"] != null }
        .firstNotNullOfOrNull { toRecipe(it, document, sourceUrl, sourceName) }

    private fun toRecipe(
        recipe: JsonObject,
        document: Document,
        sourceUrl: String,
        sourceName: String,
    ): WebRecipe? {
        val ingredients = recipe
            .textLines("recipeIngredient")
            .ifEmpty { recipe.textLines("ingredients") }
            .ifEmpty { document.microdataIngredients() }
        val instructions = Instructions.of(recipe["recipeInstructions"].stepTexts())

        return WebRecipe(
            title = recipe.stringOrNull("name")?.cleanText().orEmpty(),
            ingredientLines = ingredients,
            instructions = instructions.text,
            instructionSteps = instructions.steps,
            imageUrl = WebUrl.absolute(recipe["image"].toImageUrl() ?: document.metaImage(), sourceUrl),
            totalMinutes = IsoDuration.toMinutes(recipe.stringOrNull("totalTime"))
                ?: sumOf(
                    IsoDuration.toMinutes(recipe.stringOrNull("prepTime")),
                    IsoDuration.toMinutes(recipe.stringOrNull("cookTime")),
                ),
            servings = recipe["recipeYield"].toYield(),
            keywords = recipe.toKeywords(),
            sourceUrl = sourceUrl,
            sourceName = sourceName,
            nutrition = recipe["nutrition"].toNutrition() ?: document.microdataNutrition(),
        ).takeIf { it.isUsable }
    }

    // ------------------------------------------------------------------ JSON-LD HowTo

    private fun fromHowTo(
        jsonLd: List<JsonElement>,
        document: Document,
        sourceUrl: String,
        sourceName: String,
    ): WebRecipe? {
        val howTo = jsonLd.firstNotNullOfOrNull { nodesOfType(it, "HowTo").firstOrNull() } ?: return null
        val instructions = Instructions.of(howTo["step"].stepTexts())

        return WebRecipe(
            title = howTo.stringOrNull("name")?.cleanText().orEmpty(),
            ingredientLines = howTo
                .stringList("supply")
                .ifEmpty { document.microdataIngredients() },
            instructions = instructions.text,
            instructionSteps = instructions.steps,
            imageUrl = WebUrl.absolute(
                howTo["image"].toImageUrl() ?: document.metaImage(),
                sourceUrl,
            ),
            totalMinutes = IsoDuration.toMinutes(howTo.stringOrNull("totalTime")),
            servings = howTo["yield"].toYield(),
            keywords = howTo.toKeywords(),
            sourceUrl = sourceUrl,
            sourceName = sourceName,
            nutrition = howTo["nutrition"].toNutrition() ?: document.microdataNutrition(),
        ).takeIf { it.isUsable }
    }

    // ------------------------------------------------------------------ Microdata

    private fun fromMicrodata(document: Document, sourceUrl: String, sourceName: String): WebRecipe? {
        // Innerhalb des Rezeptbereichs suchen, wenn die Seite einen auszeichnet. Sonst
        // greift jedes `itemprop` der ganzen Seite - und `name` steht auch am
        // Seitenbetreiber, an Brotkrumen und an jeder einzelnen Zutat. Als Titel kam
        // dann irgendein Fremdtext heraus statt des Rezeptnamens.
        val bereich = document.selectFirst("[itemtype~=(?i)schema.org/Recipe]") ?: document

        val ingredients = bereich.microdataIngredients().ifEmpty { document.microdataIngredients() }
        if (ingredients.isEmpty()) return null

        val title = bereich.recipeName()
            ?: document.selectFirst("h1")?.text()?.cleanText()
            ?: document.title().cleanText()

        // Mehrere Elemente mit recipeInstructions sind bereits die Gliederung der
        // Seite - jedes davon ist ein Schritt.
        val blocks = bereich.select(prop("recipeInstructions"))
        val steps = blocks
            .flatMap { block ->
                // Steht die Anleitung als Liste im Block, ist jeder Punkt ein Schritt;
                // sonst der Block selbst. Ohne das wurde die ganze Zubereitung zu einem
                // einzigen, seitenlangen Schritt.
                val punkte = block.select("li, p").map { it.text().cleanText().trim() }
                punkte.filter { it.isNotBlank() }.ifEmpty { listOf(block.microdataValue().trim()) }
            }.filter { it.isNotBlank() }
            .distinct()
        val instructions = if (steps.size > 1) {
            Instructions(text = steps.joinToString("\n"), steps = steps)
        } else {
            val block = blocks.firstOrNull()
            val text = block?.linesOfText().orEmpty().ifBlank { block?.attr("content").orEmpty().cleanBlock() }
            Instructions(text = text, steps = emptyList())
        }

        return WebRecipe(
            title = title,
            ingredientLines = ingredients,
            instructions = instructions.text,
            instructionSteps = instructions.steps,
            imageUrl = WebUrl.absolute(document.metaImage(), sourceUrl),
            totalMinutes = bereich.microdataMinutes("totalTime")
                ?: sumOf(bereich.microdataMinutes("prepTime"), bereich.microdataMinutes("cookTime")),
            servings = bereich.selectFirst(prop("recipeYield"))?.microdataValue()?.takeIf { it.isNotBlank() },
            sourceUrl = sourceUrl,
            sourceName = sourceName,
            nutrition = bereich.microdataNutrition(),
        ).takeIf { it.isUsable }
    }

    /**
     * Der Rezeptname aus dem ausgezeichneten Bereich.
     *
     * Genommen wird nur ein `name`, das nicht selbst in einer Zutat oder einem anderen
     * verschachtelten Objekt steht - sonst heisst das Rezept am Ende "Mehl".
     */
    private fun Element.recipeName(): String? =
        select(prop("name"))
            .firstOrNull { kandidat ->
                kandidat.parents().none { eltern ->
                    eltern !== this && eltern.hasAttr("itemscope")
                }
            }?.microdataValue()
            ?.takeIf { it.isNotBlank() }

    /**
     * Die Naehrwerte, wie Microdata sie auszeichnet - als sichtbarer Text ("512 kcal") oder im
     * `content`-Attribut eines `meta`-Elements.
     */
    private fun Element.microdataNutrition(): SourceNutrition? {
        fun wert(name: String): String? = selectFirst("[itemprop=$name]")?.let { element ->
            element
                .attr("content")
                .ifBlank { element.text() }
                .cleanText()
                .takeIf { it.isNotBlank() }
        }
        return SourceNutritionParser.parse(
            calories = wert("calories"),
            protein = wert("proteinContent"),
            servingSize = wert("servingSize"),
        )
    }

    private fun Element.microdataIngredients(): List<String> =
        select("${prop("recipeIngredient")}, ${prop("ingredients")}")
            .map { it.microdataValue() }
            .filter { it.isNotBlank() }
            .distinct()

    /**
     * Der Wert einer Microdata-Eigenschaft: der sichtbare Text - oder, bei einem unsichtbaren
     * `meta`-Element, sein `content`.
     */
    private fun Element.microdataValue(): String = text().cleanText().ifBlank { attr("content").cleanText() }

    /** Eine Dauer steht im `content`, im `datetime` eines `time`-Elements - oder nur als Text da. */
    private fun Element.microdataMinutes(name: String): Int? = selectFirst(prop(name))?.let { element ->
        sequenceOf(element.attr("content"), element.attr("datetime"), element.text())
            .firstNotNullOfOrNull { IsoDuration.toMinutes(it) }
    }

    /**
     * Sucht eine Microdata-Eigenschaft. `itemprop` darf mehrere Namen tragen
     * ("ingredients recipeIngredient") - ein Vergleich auf Gleichheit faende sie dann nicht.
     */
    private fun prop(name: String): String = "[itemprop~=(?:^|\\s)$name(?:\\s|$)]"

    private fun Document.metaImage(): String? =
        selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ JSON-Hilfen

    /** Alle Knoten des gewuenschten Typs in der Reihenfolge der Seite, auch aus `@graph`. */
    private fun nodesOfType(element: JsonElement, type: String): List<JsonObject> = when (element) {
        is JsonArray -> element.flatMap { nodesOfType(it, type) }
        is JsonObject -> if (element.typeNames().any { it.equals(type, ignoreCase = true) }) {
            listOf(element)
        } else {
            CONTAINER_KEYS.mapNotNull { element[it] }.flatMap { nodesOfType(it, type) }
        }

        else -> emptyList()
    }

    /** Der Typ ohne Vorspann: "http://schema.org/Recipe" und "schema:Recipe" meinen "Recipe". */
    private fun JsonObject.typeNames(): List<String> = when (val type = this["@type"]) {
        is JsonPrimitive -> listOf(type.contentOrEmpty())
        is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrEmpty() }
        else -> emptyList()
    }.map { it.substringAfterLast('/').substringAfterLast(':') }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrEmpty()?.takeIf { it.isNotBlank() }

    private fun JsonObject.stringList(key: String): List<String> = when (val value = this[key]) {
        is JsonArray -> value.mapNotNull { it.toPlainText() }
        is JsonPrimitive -> listOfNotNull(value.contentOrEmpty().takeIf { it.isNotBlank() })
        else -> emptyList()
    }.map { it.cleanText() }.filter { it.isNotBlank() }

    /**
     * Zeilen, die auch als ein einziger Text kommen duerfen: Dann trennen seine Zeilenumbrueche.
     * Sonst stand die ganze Zutatenliste als eine einzige Zutat da.
     */
    private fun JsonObject.textLines(key: String): List<String> {
        val single = when (val value = this[key]) {
            is JsonPrimitive -> value.contentOrEmpty()
            is JsonArray -> value.singleOrNull()?.toPlainText()
            else -> null
        } ?: return stringList(key)
        return single.cleanBlock().lines().filter { it.isNotBlank() }
    }

    private fun JsonObject.toKeywords(): List<String> {
        val raw = stringList("keywords") + stringList("recipeCategory") + stringList("recipeCuisine")
        return raw
            .flatMap { it.split(",") }
            .map { it.trim() }
            .filter { it.isNotBlank() && it.length <= MAX_KEYWORD_LENGTH }
            .distinctBy { it.lowercase() }
            .take(MAX_KEYWORDS)
    }

    /**
     * Die Texte der Zubereitung, wie sie in freier Wildbahn vorkommen: als einzelner Text, als
     * Liste von Texten, als `HowToStep` oder als `HowToSection` mit Unterschritten. Noch roh -
     * was davon ein Schritt ist und was nur eine Zeile, entscheidet [Instructions].
     */
    private fun JsonElement?.stepTexts(): List<String> = when (this) {
        null -> emptyList()
        is JsonPrimitive -> listOf(contentOrEmpty())
        is JsonArray -> flatMap { it.stepTexts() }
        is JsonObject -> {
            // Ein HowToSection buendelt weitere Schritte - die zaehlen einzeln.
            val nested = CONTAINER_KEYS.firstNotNullOfOrNull { key -> this[key] }
            val text = stringOrNull("text")
            when {
                text != null -> listOf(text)
                nested != null -> nested.stepTexts()
                else -> listOfNotNull(stringOrNull("name"))
            }
        }
    }

    /**
     * Die Zubereitung einer Seite.
     *
     * Hat die Quelle sie in Schritte gegliedert, bleiben die erhalten: Diese Gliederung ist von
     * Menschen gesetzt und damit besser als jede spaetere Aufteilung eines Fliesstextes. Liefert
     * sie einen einzigen Block, sind [steps] leer, und [text] behaelt seine Zeilen - daran teilt
     * ihn der InstructionSplitter auf. Vorher gingen die Zeilen verloren, und der Kochmodus zeigte
     * die ganze Zubereitung als einen seitenlangen Schritt.
     */
    private class Instructions(val text: String, val steps: List<String>) {
        companion object {
            fun of(texts: List<String>): Instructions {
                val single = texts.filter { it.isNotBlank() }.singleOrNull()
                if (single != null) return Instructions(text = single.cleanBlock(), steps = emptyList())

                val steps = texts.map { it.cleanText() }.filter { it.isNotBlank() }
                return Instructions(text = steps.joinToString("\n"), steps = steps)
            }
        }
    }

    private fun JsonElement?.toImageUrl(): String? = when (this) {
        null -> null
        is JsonPrimitive -> contentOrEmpty().takeIf { it.isNotBlank() }
        is JsonArray -> firstNotNullOfOrNull { it.toImageUrl() }
        is JsonObject -> stringOrNull("url") ?: stringOrNull("contentUrl")
        else -> null
    }

    /**
     * Die Angaben aus `nutrition` (schema.org `NutritionInformation`): Kalorien und Eiweiss,
     * als Text oder Zahl. Was davon zu halten ist, entscheidet der [SourceNutritionParser].
     */
    private fun JsonElement?.toNutrition(): SourceNutrition? = when (this) {
        is JsonObject -> SourceNutritionParser.parse(
            calories = stringOrNull("calories"),
            protein = stringOrNull("proteinContent"),
            servingSize = stringOrNull("servingSize"),
        )
        is JsonArray -> firstNotNullOfOrNull { it.toNutrition() }
        else -> null
    }

    private fun JsonElement?.toYield(): String? = when (this) {
        null -> null
        is JsonPrimitive -> contentOrEmpty().cleanText().takeIf { it.isNotBlank() }
        is JsonArray -> mapNotNull { it.toYield() }.maxByOrNull { it.length }
        is JsonObject -> stringOrNull("value")
    }

    private fun JsonElement.toPlainText(): String? = when (this) {
        is JsonPrimitive -> contentOrEmpty()
        is JsonObject -> stringOrNull("name") ?: stringOrNull("text")
        else -> null
    }

    /** `null` ist in JSON ein Wert, aber kein Text - sonst heisst das Bild am Ende "null". */
    private fun JsonPrimitive.contentOrEmpty(): String = if (this is JsonNull) "" else content

    private fun sumOf(vararg minutes: Int?): Int? = minutes.filterNotNull().takeIf { it.isNotEmpty() }?.sum()

    private companion object {
        /** Entfernt HTML-Reste, geschuetzte Leerzeichen und doppelte Abstaende. */
        fun String.cleanText(): String {
            // Die meisten Zeilen sind blosser Text; nur fuer den Rest lohnt sich der HTML-Leser. Er nimmt
            // auch weiche Trennstriche und breitenlose Leerzeichen heraus.
            val text = if (any { it in NEEDS_PARSER }) Jsoup.parse(this).text() else this
            return text.replace(NO_BREAK_SPACE, ' ').replace(WHITESPACE, " ").trim()
        }

        /**
         * Wie [cleanText], aber die Zeilen bleiben. Steht HTML darin, gliedert das HTML den Text,
         * sonst tun es seine eigenen Zeilenumbrueche.
         */
        fun String.cleanBlock(): String {
            val html = if (BLOCK_TAG.containsMatchIn(this)) this else replace("\n", "<br>")
            return Jsoup.parse(html).body().linesOfText()
        }

        /** Der Text eines Elements - was im Browser eine neue Zeile beginnt, beginnt auch hier eine. */
        fun Element.linesOfText(): String {
            val copy = clone()
            copy.select("br").forEach { it.replaceWith(TextNode(LINE_END)) }
            copy.select("p, li, div, tr, h1, h2, h3, h4, h5, h6").forEach { it.appendText(LINE_END) }
            return copy
                .text()
                .split(LINE_END)
                .joinToString("\n") { it.cleanText() }
                .replace(EMPTY_LINES, "\n\n")
                .trim()
        }

        val WRAPPER = Regex("<!\\[CDATA\\[|]]>|<!--|-->")
        val BLOCK_TAG = Regex("<(?:br|p|li|div|tr|h[1-6])\\b", RegexOption.IGNORE_CASE)
        val EMPTY_LINES = Regex("\\n{3,}")

        /** Ein Zeichen, das in keinem Text vorkommt und das Glaetten der Leerzeichen uebersteht. */
        const val LINE_END = "\uE000"
        const val NO_BREAK_SPACE = '\u00A0'

        /** Ein Tag, ein Zeichen wie "&amp;" - oder eines, das man nicht sieht. */
        const val NEEDS_PARSER = "<&\u00AD\u200B"

        val WHITESPACE = Regex("\\s+")
        val CONTAINER_KEYS = listOf("@graph", "mainEntity", "itemListElement")
        const val MAX_KEYWORDS = 6
        const val MAX_KEYWORD_LENGTH = 30
    }
}
