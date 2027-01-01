package ch.rezeptli.app.domain.parser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class LinkInTextTest {
    private val link = "https://www.swissmilk.ch/de/rezepte-kochideen/rezepte/LM201412_98/roesti/"

    @ParameterizedTest
    @ValueSource(
        strings = [
            "%s",
            "  %s\n",
            "Schau dir dieses Rezept an: %s",
            "Rösti:%s",
            "Rösti (%s).",
            "Rösti - Swissmilk\n\n%s\n\nGeteilt mit meinem Telefon",
            "1. August-Weggen\n%s",
            "„%s“",
            "*%s*",
        ],
    )
    fun `findet den Link, egal was eine App drumherum schreibt`(text: String) {
        assertEquals(link, LinkInText.only(text.replace("%s", link)))
    }

    @Test
    fun `ergaenzt das Protokoll, das beim Abtippen wegbleibt`() {
        assertEquals("https://www.fooby.ch/de/rezepte/123", LinkInText.only("www.fooby.ch/de/rezepte/123"))
        assertEquals("https://fooby.ch/de/rezepte/123", LinkInText.only("fooby.ch/de/rezepte/123"))
        assertEquals("https://Fooby.ch/de", LinkInText.only("HTTPS://Fooby.ch/de"))
        assertEquals("http://fooby.ch/de", LinkInText.only("http://fooby.ch/de"))
    }

    @Test
    fun `laesst Klammern stehen, die zur Adresse gehoeren`() {
        val mitKlammern = "https://de.wikipedia.org/wiki/Birnel_(Dicksaft)"

        assertEquals(mitKlammern, LinkInText.find("Siehe $mitKlammern."))
    }

    @Test
    fun `ein Rezept, das seine Quelle nennt, bleibt ein Rezept`() {
        val rezept = "Pfannkuchen\n200 g Mehl\n2 Eier\n4 dl Milch\n\nAlles mischen.\nQuelle: $link"

        assertNull(LinkInText.only(rezept))
        assertEquals(link, LinkInText.find(rezept))
    }

    @Test
    fun `ein langer Text mit einem Link am Ende auch`() {
        assertNull(LinkInText.only("Mehl, Eier und Milch mischen und ruhen lassen. ".repeat(15) + link))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "https://", "www.", "Rösti", "1/2 Zwiebel", "z.B./oder Butter", "omas@www.example.ch"])
    fun `erfindet keinen Link`(text: String) {
        assertNull(LinkInText.find(text))
    }
}
