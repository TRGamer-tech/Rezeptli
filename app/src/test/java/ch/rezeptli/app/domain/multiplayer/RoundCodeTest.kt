package ch.rezeptli.app.domain.multiplayer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Im Chat kopiert man die ganze Nachricht, nicht den Code. */
class RoundCodeTest {
    @Test
    fun `aus der verschickten Einladung kommt genau der Code`() {
        val einladung = "Lass uns zusammen entscheiden, was wir kochen! Mein Rezeptli-Code: ABC234"

        assertEquals("ABC234", RoundCode.findIn(einladung))
        assertEquals("ABCDEF", RoundCode.findIn("[20:14] Anna: $einladung".replace("ABC234", "ABCDEF")))
        assertEquals("ABC234", RoundCode.findIn("$einladung\nICH MACHE KUCHEN"))
    }

    @Test
    fun `steht er allein, auch mit Leerzeichen davor und danach, ist es derselbe`() {
        assertEquals("ABC234", RoundCode.findIn(" ABC234 "))
        assertEquals("ABC234", RoundCode.findIn("Hier: ABC234."))
    }

    @Test
    fun `was kein Code sein kann, ist keiner`() {
        assertNull(RoundCode.findIn(""))
        assertNull(RoundCode.findIn("abc 2"))
        // Ein halb getippter und einer mit Zeichen, die der Dienst nie vergibt.
        assertNull(RoundCode.findIn("ABC23"))
        assertNull(RoundCode.findIn("ABC10I"))
        assertNull(RoundCode.findIn("ABC2345"))
    }
}
