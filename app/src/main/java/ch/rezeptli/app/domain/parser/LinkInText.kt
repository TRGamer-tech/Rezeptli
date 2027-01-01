package ch.rezeptli.app.domain.parser

/**
 * Findet den Link in einem geteilten oder eingefuegten Text.
 *
 * Kaum eine App teilt die nackte Adresse: Davor steht der Titel oder "Schau dir das an:",
 * drumherum stehen Klammern. Und wer eine Adresse abtippt, laesst das "https://" weg. Beides
 * wurde als Rezepttext gelesen, und heraus kam ein Rezept, das wie der Link hiess.
 */
object LinkInText {
    /** Der erste Link im Text, mit Protokoll und ohne die Satzzeichen dahinter - oder `null`. */
    fun find(text: String): String? {
        val trimmed = text.trim()
        val found = LINK.find(trimmed)?.value ?: trimmed.takeIf { BARE_ADDRESS.matches(it) } ?: return null
        val link = withoutTrailingMarks(found)
        val address = link.substringAfter("://")
        val scheme = if (link.startsWith("http://", ignoreCase = true)) "http" else "https"
        return if (address.length > MIN_ADDRESS) "$scheme://$address" else null
    }

    /**
     * Der Link, um den es in [text] geht - `null`, wenn der Text selbst das Rezept ist.
     *
     * Unter einem kopierten Rezept steht oft, woher es stammt. Dann soll gelesen werden, was
     * dasteht, und nicht die Seite geladen.
     */
    fun only(text: String): String? = find(text)?.takeUnless { isRecipeItself(text, it) }

    /** Zwei Zeilen, die mit einer Menge beginnen, hat kein Begleittext, eine Zutatenliste schon. */
    private fun isRecipeItself(text: String, link: String): Boolean =
        text.length - link.length > MAX_COVER_TEXT || text.lineSequence().count { AMOUNT.containsMatchIn(it) } > 1

    /** Ein Punkt oder eine Klammer hinter dem Link gehoert zum Satz - ausser, sie ging darin auch auf. */
    private fun withoutTrailingMarks(link: String): String {
        var end = link.length
        while (end > 0 && (link[end - 1] in MARKS || (link[end - 1] == ')' && '(' !in link))) end -= 1
        return link.substring(0, end)
    }

    private val LINK = Regex("(?:https?://|(?<![a-z0-9@./-])www\\.)[^\\s<>\"„“”«»]+", RegexOption.IGNORE_CASE)

    /** "fooby.ch/de/rezepte/123" - ohne "www." nur, wenn sonst nichts dasteht. */
    private val BARE_ADDRESS = Regex("(?:[a-z0-9-]+\\.)+[a-z]{2,}/\\S+", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("^\\s*(?:[-•*]\\s*)?[\\d½¼¾⅓⅔⅛]")
    private const val MARKS = ".,;:!?'*_]}"

    /** Kuerzer ist keine Adresse, sondern ein angefangenes "https://". */
    private const val MIN_ADDRESS = 3
    private const val MAX_COVER_TEXT = 500
}
