package ch.rezeptli.app.domain.steps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InstructionSplitterTest {
    private val splitter = InstructionSplitter()

    @Test
    fun `nutzt die Nummerierung, wenn der Text welche hat`() {
        val text = """
            1. Zwiebeln schneiden.
            2. In der Pfanne anbraten.
            3. Mit Bouillon abloeschen.
        """.trimIndent()

        val steps = splitter.split(text)

        assertEquals(3, steps.size)
        assertEquals("Zwiebeln schneiden.", steps[0].text)
        assertEquals("In der Pfanne anbraten.", steps[1].text)
        assertEquals(listOf(0, 1, 2), steps.map { it.position })
    }

    @Test
    fun `erkennt auch die Schreibweise mit Klammer und mit dem Wort Schritt`() {
        val mitKlammer = splitter.split("1) Teig kneten.\n2) Ruhen lassen.")
        assertEquals(listOf("Teig kneten.", "Ruhen lassen."), mitKlammer.map { it.text })

        val mitWort = splitter.split("Schritt 1: Ofen vorheizen.\nSchritt 2: Blech einschieben.")
        assertEquals(listOf("Ofen vorheizen.", "Blech einschieben."), mitWort.map { it.text })
    }

    @Test
    fun `trennt an Leerzeilen, wenn keine Nummerierung da ist`() {
        val text = "Zwiebeln schneiden.\n\nAnbraten bis sie glasig sind.\n\nServieren."

        val steps = splitter.split(text)

        assertEquals(3, steps.size)
        assertEquals("Anbraten bis sie glasig sind.", steps[1].text)
    }

    @Test
    fun `trennt an einfachen Zeilenumbruechen, wenn es mehrere gibt`() {
        val steps = splitter.split("Gemuese ruesten.\nAlles in die Pfanne geben.")

        assertEquals(2, steps.size)
    }

    @Test
    fun `entfernt Aufzaehlungszeichen am Zeilenanfang`() {
        val steps = splitter.split("- Ruesten.\n- Anbraten.")

        assertEquals(listOf("Ruesten.", "Anbraten."), steps.map { it.text })
    }

    @Test
    fun `laesst einen kurzen Text als einen Schritt stehen`() {
        val steps = splitter.split("Alles zusammen kochen und servieren.")

        assertEquals(1, steps.size)
        assertEquals("Alles zusammen kochen und servieren.", steps.first().text)
    }

    @Test
    fun `trennt einen langen Fliesstext nach Saetzen`() {
        val text = "Die Zwiebeln schaelen und fein schneiden. " +
            "Das Olivenoel in einer grossen Pfanne erhitzen und die Zwiebeln glasig duensten. " +
            "Den Reis dazugeben und kurz mitroesten, bis er glasig ist. " +
            "Mit Weisswein abloeschen und vollstaendig einkochen lassen."

        val steps = splitter.split(text)

        assertTrue(steps.size >= 3, "erwartet mehrere Schritte, waren ${steps.size}")
        assertTrue(steps.first().text.startsWith("Die Zwiebeln"))
    }

    @Test
    fun `liefert fuer leeren Text keine Schritte`() {
        assertTrue(splitter.split("").isEmpty())
        assertTrue(splitter.split("   \n  ").isEmpty())
    }

    @Test
    fun `erkennt eine Wartezeit in Minuten`() {
        assertEquals(20, splitter.timerMinutesIn("20 Minuten backen."))
        assertEquals(5, splitter.timerMinutesIn("Ca. 5 Min. ziehen lassen."))
        assertEquals(45, splitter.timerMinutesIn("45 minuten koecheln"))
    }

    @Test
    fun `rechnet Stunden in Minuten um`() {
        assertEquals(120, splitter.timerMinutesIn("2 Stunden schmoren."))
        assertEquals(90, splitter.timerMinutesIn("1,5 Stunden ruhen lassen."))
        assertEquals(60, splitter.timerMinutesIn("1 h garen."))
    }

    @Test
    fun `haelt Temperaturen und Mengen nicht fuer eine Zeit`() {
        assertNull(splitter.timerMinutesIn("Bei 200 Grad backen."))
        assertNull(splitter.timerMinutesIn("3 EL Olivenoel dazugeben."))
        assertNull(splitter.timerMinutesIn("Auf 180 Grad Umluft vorheizen."))
    }

    @Test
    fun `nimmt bei mehreren Zeiten die erste`() {
        assertEquals(20, splitter.timerMinutesIn("20 Minuten backen, dann 5 Minuten ruhen lassen."))
    }

    @Test
    fun `haengt den Timer an den Schritt, in dem die Zeit steht`() {
        val steps = splitter.split("1. Teig kneten.\n2. 30 Minuten ruhen lassen.\n3. Ausrollen.")

        assertNull(steps[0].timerMinutes)
        assertEquals(30, steps[1].timerMinutes)
        assertTrue(steps[1].hasTimer)
        assertNull(steps[2].timerMinutes)
    }

    @Test
    fun `haelt einen Bruch fuer einen Bruch`() {
        assertEquals(30, splitter.timerMinutesIn("1/2 Stunde ruhen lassen."))
        assertEquals(90, splitter.timerMinutesIn("1½ Stunden schmoren."))
        assertEquals(90, splitter.timerMinutesIn("1 Std. 30 Min. backen."))
    }

    @Test
    fun `eine Menge am Zeilenanfang ist keine Nummer`() {
        // Aus "1.5 dl" wurden "5 dl": Die Eins galt als Nummer des Schritts.
        val steps = splitter.split("1.5 dl Wasser aufkochen.\n2.5 dl Milch dazugiessen.\nAbkühlen lassen.")

        assertEquals(
            listOf("1.5 dl Wasser aufkochen.", "2.5 dl Milch dazugiessen.", "Abkühlen lassen."),
            steps.map { it.text },
        )
        assertEquals(
            listOf("1.5 dl Wasser aufkochen.", "Mehl einrühren."),
            splitter.split("1. 1.5 dl Wasser aufkochen.\n2. Mehl einrühren.").map { it.text },
        )
        assertEquals(listOf("Ruesten.", "Anbraten."), splitter.split("1.Ruesten.\n2.Anbraten.").map { it.text })
    }

    @Test
    fun `was vor der ersten Nummer steht, geht nicht verloren`() {
        val steps = splitter.split("Backofen auf 200 Grad vorheizen.\n1. Mehl mischen.\n2. Kneten.")
        assertEquals(listOf("Backofen auf 200 Grad vorheizen.", "Mehl mischen.", "Kneten."), steps.map { it.text })
        assertEquals(listOf(0, 1, 2), steps.map { it.position })

        val heading = splitter.split("Teig:\n1. Mehl mischen.\n2. Kneten.")
        assertEquals(listOf("Teig: Mehl mischen.", "Kneten."), heading.map { it.text })
    }

    @Test
    fun `auch ein sehr kurzer Satz geht nicht verloren`() {
        val text = "Alle Zutaten in einer grossen Schüssel gut verrühren und abdecken. Salzen. Den Teig an einem " +
            "warmen Ort gehen lassen, bis er doppelt so gross ist. Wenden. Im Ofen goldbraun backen. Servieren."

        val steps = splitter.split(text)

        assertEquals(3, steps.size)
        assertEquals(text, steps.joinToString(" ") { it.text })
        assertTrue(steps[0].text.endsWith("abdecken. Salzen."), steps[0].text)
        assertEquals("Im Ofen goldbraun backen. Servieren.", steps[2].text)
    }

    @Test
    fun `weist unsinnige Zeitangaben ab`() {
        assertNull(splitter.timerMinutesIn("0 Minuten warten."))
        assertNull(splitter.timerMinutesIn("500 Stunden warten."))
    }
}
