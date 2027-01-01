package ch.rezeptli.app.domain.multiplayer

/**
 * Findet den Code einer Runde in einer Nachricht.
 *
 * Verschickt wird ein ganzer Satz ("Lass uns zusammen entscheiden ... Mein Rezeptli-Code: ABC234").
 * Wer ihn im Chat kopiert und hier einfuegt, hat den Satz im Feld, nicht den Code.
 */
object RoundCode {
    /** Sechs Zeichen aus dem Alphabet des Dienstes - ohne I, O, 0 und 1 -, die fuer sich stehen. */
    private const val CODE = "[A-HJ-NP-Z2-9]{6}(?![A-Za-z0-9])"
    private val ANNOUNCED = Regex("[Cc]ode:\\s*($CODE)")
    private val ANYWHERE = Regex("(?<![A-Za-z0-9])($CODE)")

    /**
     * Der Code aus [text] - `null`, wenn keiner darin steht. Am liebsten der, der als solcher
     * angekuendigt ist: Ein grossgeschriebenes "KUCHEN" dahinter saehe sonst genauso aus.
     */
    fun findIn(
        text: String,
    ): String? = (ANNOUNCED.find(text) ?: ANYWHERE.findAll(text).lastOrNull())?.groupValues?.get(1)
}
