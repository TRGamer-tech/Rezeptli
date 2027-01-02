package ch.rezeptli.app.domain.steps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class DurationTextTest {
    /** Aus "1/2 Stunde" wurden zwei Stunden: Der Timer lief viermal zu lang. */
    @ParameterizedTest(name = "{0} sind {1} Minuten")
    @CsvSource(
        "1/2 Stunde ruhen lassen, 30",
        "1/4 Stunde ziehen lassen, 15",
        "3/4 Stunde backen, 45",
        "3/4 Std. backen, 45",
        "1 1/2 Stunden schmoren, 90",
        "1½ Stunden schmoren, 90",
        "1 ½ Stunden schmoren, 90",
        "½ Stunde ruhen lassen, 30",
        "2¼ Std. schmoren, 135",
        "1 Std. 30 Min. backen, 90",
        "1 Stunde 15 Minuten backen, 75",
        "1 Stunde und 30 Minuten backen, 90",
        "1 h 20 min garen, 80",
        "'1,5 Stunden ruhen lassen', 90",
        "1.5 Std. schmoren, 90",
        "2 Stunden schmoren, 120",
        "1 h garen, 60",
        "20min backen, 20",
        "Ca. 5 Min. ziehen lassen., 5",
        "7 1/2 Minuten kochen, 8",
        "10-15 Min. köcheln lassen, 15",
        "Im Ofen 15/20 Min. backen, 20",
        "10/12 Minuten kochen, 12",
        "20/25 min à 180°, 25",
        "1/2 Minute ziehen lassen, 1",
        "1/2 Min. ziehen lassen, 1",
        "2/3 Minuten anbraten, 3",
        "2-3 Stunden kühl stellen, 180",
        "Im 180 °C heissen Ofen ca. 45 Min. backen, 45",
        "'20 Minuten backen, dann 5 Minuten ruhen lassen', 20",
        "1 Stunde oder über Nacht kühl stellen, 60",
    )
    fun `liest eine Zeitangabe`(text: String, minutes: Int) {
        assertEquals(minutes, DurationText.minutesIn(text))
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "Über Nacht kühl stellen.", "Bei 200 Grad backen.", "3 EL Olivenöl dazugeben.", "0 Minuten warten.",
            "500 Stunden warten.", "48 Stunden marinieren.", "1/0 Stunde", "3 Hefewürfel", "2 hohe Gläser füllen",
            "20 Minutensteaks braten", "90 Sekunden pürieren.",
        ],
    )
    fun `liest keine, wo keine brauchbare steht`(text: String) {
        assertNull(DurationText.minutesIn(text))
    }

    @Test
    fun `liest aus leerem Text nichts`() {
        assertNull(DurationText.minutesIn(""))
    }

    @Test
    fun `erkennt eine Zeile, in der nur eine Zeit steht`() {
        listOf("45 Min.", "1½ Stunden", "1/2 Std.", "1 Std. 30 Min.", "ca. 20 Minuten").forEach {
            assertTrue(DurationText.isAlone(it), it)
        }
        listOf("45 Min. backen", "2 dl Milch", "", "Zubereitungszeit 45 Min.").forEach {
            assertFalse(DurationText.isAlone(it), it)
        }
    }
}
