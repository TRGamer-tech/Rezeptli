package ch.rezeptli.app.domain.steps

import kotlin.math.roundToInt

/**
 * Liest Zeitangaben, wie sie in Rezepten stehen: "20 Minuten", "1½ Stunden", "1 Std. 30 Min.".
 *
 * Eine Stelle fuer alle: Der Kochmodus stellt damit seinen Timer, der Import liest die
 * Zubereitungszeit. Frueher las jeder fuer sich, und beide uebersahen den Bruch: Aus "1/2 Stunde"
 * wurden zwei Stunden, aus "1/4 Stunde" vier.
 */
internal object DurationText {
    /**
     * Die erste Zeitangabe in [text], in ganzen Minuten - oder `null`, wenn keine brauchbare da ist.
     *
     * Bei "10-15 Minuten" ist das die obere Grenze - und bei "10/15 Minuten" auch: So schreiben es
     * franzoesische Rezepte, und als Bruch gelesen klingelte der Timer nach einer Minute. Nur mit einer 1
     * davor ist es einer: "1/2 Min.". Bei Stunden ist es immer einer: "3/4 Stunden" sind 45 Minuten.
     */
    fun minutesIn(text: String): Int? {
        val match = DURATION.find(text) ?: return null
        val unit = match.groupValues[2].lowercase()
        val isHours = unit.startsWith("st") || unit == "h"
        val amount = amountOf(match.groupValues[1], slashIsRange = !isHours) ?: return null

        // "1 Std. 30 Min." ist eine Angabe, nicht zwei.
        val extra = match.groupValues[3].toIntOrNull()?.takeIf { isHours } ?: 0
        val minutes = if (isHours) amount * MINUTES_PER_HOUR + extra else amount
        return minutes.roundToInt().takeIf { it in 1..MAX_MINUTES }
    }

    /** Steht in [line] nichts als eine Zeitangabe - "45 Min."? */
    fun isAlone(line: String): Boolean = ALONE.matches(line.trim())

    /** "2", "1,5", "1/2", "1 1/2", "½" und "1½". */
    private fun amountOf(text: String, slashIsRange: Boolean): Double? {
        val glyph = GLYPHS[text.last()]
        if (glyph != null) {
            val whole = text.dropLast(1).trim()
            return if (whole.isEmpty()) glyph else whole.toDoubleOrNull()?.plus(glyph)
        }
        val fraction = FRACTION.matchEntire(text) ?: return text.replace(',', '.').toDoubleOrNull()
        val (whole, numerator, denominator) = fraction.destructured
        val divisor = denominator.toDouble().takeIf { it != 0.0 } ?: return null
        if (slashIsRange && whole.isEmpty() && numerator != "1") return maxOf(numerator.toDouble(), divisor)
        return (whole.toDoubleOrNull() ?: 0.0) + numerator.toDouble() / divisor
    }

    private val GLYPHS = mapOf('½' to 0.5, '¼' to 0.25, '¾' to 0.75, '⅓' to 1.0 / 3.0, '⅔' to 2.0 / 3.0)

    private val FRACTION = Regex("""(?:(\d+)\s+)?(\d+)\s*[/⁄]\s*(\d+)""")

    /** Das Laengste zuerst: Sonst bliebe von "1 1/2" die "2" uebrig. */
    private const val AMOUNT =
        """(\d+\s+\d+\s*[/⁄]\s*\d+|\d+\s*[/⁄]\s*\d+|\d+\s*[½¼¾⅓⅔]|[½¼¾⅓⅔]|\d+(?:[.,]\d+)?)"""
    private const val TIME = AMOUNT +
        """\s*(minuten|minute|min\.?|stunden|stunde|std\.?|h)\b""" +
        """(?:\.?\s*(?:und\s+)?(\d+)\s*(?:minuten|minute|min)\b)?"""

    private val DURATION = Regex(TIME, RegexOption.IGNORE_CASE)
    private val ALONE = Regex("""(?:ca\.?\s*)?$TIME\.?""", RegexOption.IGNORE_CASE)

    private const val MINUTES_PER_HOUR = 60

    /** Laenger als einen Tag stellt niemand einen Timer - und so lange dauert auch kein Rezept. */
    private const val MAX_MINUTES = 24 * 60
}
