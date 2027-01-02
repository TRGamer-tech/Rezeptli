package ch.rezeptli.app.domain.parser

import ch.rezeptli.app.domain.model.SuggestedTags
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecipeTextParserTest {
    private val parser = RecipeTextParser(IngredientTextParser())

    @Test
    fun `zerlegt ein typisches aus Google Docs kopiertes Rezept`() {
        val text =
            """
            Älplermagronen

            Zubereitungszeit: 40 Minuten
            Portionen: 4

            Zutaten
            400 g Hörnli
            4 mittelgrosse Kartoffeln
            2 dl Vollrahm
            2 dl Milch
            200 g Käse, gerieben
            2 Zwiebeln
            Salz nach Belieben

            Zubereitung
            Kartoffeln schälen und in Würfel schneiden.
            Hörnli und Kartoffeln zusammen im Salzwasser kochen.
            Rahm und Milch aufkochen, Käse darin schmelzen lassen.
            Zwiebeln in Ringe schneiden und goldbraun braten.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals("Älplermagronen", result.title)
        assertEquals(40, result.prepTimeMinutes)
        assertEquals(7, result.ingredients.size)
        assertEquals(
            listOf("Hörnli", "mittelgrosse Kartoffeln", "Vollrahm", "Milch", "Käse", "Zwiebeln", "Salz"),
            result.ingredients.map { it.name },
        )
        assertEquals("gerieben", result.ingredients[4].note)
        assertTrue(result.instructions.startsWith("Kartoffeln schälen"))
        assertTrue(result.instructions.lines().size == 4, "Zubereitung: ${result.instructions}")
    }

    @Test
    fun `erkennt Zutaten und Zubereitung auch ohne Ueberschriften`() {
        val text =
            """
            Tomatensugo
            2 Dosen Pelati
            1 Zwiebel
            2 EL Olivenöl
            Zwiebel im Olivenöl andünsten, Pelati dazugeben und 20 Minuten köcheln lassen.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals("Tomatensugo", result.title)
        assertEquals(listOf("Pelati", "Zwiebel", "Olivenöl"), result.ingredients.map { it.name })
        assertTrue(result.instructions.contains("köcheln"))
    }

    @Test
    fun `erkennt Abschnittsueberschriften innerhalb der Zutaten`() {
        val text =
            """
            Wähe

            Zutaten
            Für den Teig:
            250 g Mehl
            125 g Butter

            Für den Guss:
            2 dl Rahm
            2 Eier

            Zubereitung
            Teig auswallen und in eine Form legen.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals("Wähe", result.title)
        assertEquals(listOf("Mehl", "Butter", "Rahm", "Eier"), result.ingredients.map { it.name })
        assertEquals("Teig auswallen und in eine Form legen.", result.instructions)
    }

    @Test
    fun `rechnet Stunden in Minuten um`() {
        val text =
            """
            Schmorbraten
            Zubereitungszeit: 2 Stunden 30 Minuten
            Zutaten
            1 kg Rindfleisch
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals(150, result.prepTimeMinutes)
    }

    @Test
    fun `schlaegt Tags aus dem Text vor`() {
        val text =
            """
            Gemüsecurry
            Ein schnelles vegetarisches Gericht.
            Zutaten
            200 g Reis
            """.trimIndent()

        val result = parser.parse(text)

        assertTrue(SuggestedTags.VEGETARISCH in result.tags, "Tags: ${result.tags}")
    }

    @Test
    fun `markiert kurze Rezepte automatisch als schnell`() {
        val text =
            """
            Rührei
            Zubereitungszeit: 10 Minuten
            Zutaten
            4 Eier
            """.trimIndent()

        val result = parser.parse(text)

        assertTrue(SuggestedTags.SCHNELL in result.tags, "Tags: ${result.tags}")
    }

    @Test
    fun `liefert ein leeres Ergebnis fuer leeren Text`() {
        val result = parser.parse("   \n  \n")

        assertTrue(result.isEmpty)
        assertEquals("", result.title)
        assertNull(result.prepTimeMinutes)
    }

    @Test
    fun `verliert keine Zeilen die nicht als Zutat erkannt werden`() {
        val text =
            """
            Suppe
            Zutaten
            1 l Bouillon
            Diese Suppe schmeckt am nächsten Tag noch besser.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals(listOf("Bouillon"), result.ingredients.map { it.name })
        assertTrue(
            result.instructions.contains("nächsten Tag"),
            "Nicht erkannte Zeilen muessen in der Zubereitung landen: ${result.instructions}",
        )
    }

    @Test
    fun `kein Arbeitsschritt verschwindet, weil er wie eine Angabe anfaengt`() {
        val text =
            """
            Omas Gulasch
            Zutaten
            800 g Rindfleisch
            Zubereitung
            Portionsweise in heissem Öl anbraten.
            Dauernd rühren, bis es duftet.
            Mengen Sie das Mehl darunter.
            Quellen lassen und servieren.
            """.trimIndent()

        assertEquals(
            listOf(
                "Portionsweise in heissem Öl anbraten.",
                "Dauernd rühren, bis es duftet.",
                "Mengen Sie das Mehl darunter.",
                "Quellen lassen und servieren.",
            ),
            parser.parse(text).instructions.lines(),
        )
        // Ohne Ueberschriften bleibt die Zeile ebenfalls sichtbar - die Angabe zaehlt nur als ganzes Wort.
        val bare = parser.parse("Gulasch\nPortionsweise im heissen Öl anbraten, dann schmoren.")
        assertEquals("Portionsweise im heissen Öl anbraten, dann schmoren.", bare.instructions)
    }

    @Test
    fun `liest eine Zubereitungszeit mit Komma und Bruch`() {
        fun minutes(time: String) = parser.parse("Zopf\nZubereitungszeit: $time\nZutaten\n500 g Mehl").prepTimeMinutes

        assertEquals(90, minutes("1,5 Stunden"))
        assertEquals(90, minutes("1 1/2 Stunden"))
        assertEquals(90, minutes("1½ Stunden"))
        assertEquals(90, minutes("1 Std. 30 Min."))
        assertEquals(45, minutes("ca. 45 Min."))
        assertEquals(20, minutes("15/20 Min."))
    }

    @Test
    fun `liest, fuer wie viele das Rezept reicht`() {
        fun parsed(line: String) = parser.parse("Risotto\n$line\n200 g Risottoreis\nZubereitung\nReis andünsten.")

        listOf(
            "Zutaten für 2 Personen",
            "Zutaten für 2 Personen:",
            "Zutaten (2 Portionen)",
            "Für 2 Personen",
            "2 Portionen",
            "Portionen: 2",
            "Ergibt 2 Portionen",
            "Für 2-3 Personen",
        ).forEach {
            val recipe = parsed(it)

            assertEquals(2, recipe.servings, it)
            assertEquals(listOf("Risottoreis"), recipe.ingredients.map { zutat -> zutat.name }, it)
            assertEquals("Reis andünsten.", recipe.instructions, it)
        }
        assertNull(parsed("Zutaten").servings)
        // Was herauskommt, sagt nicht, fuer wie viele es reicht.
        assertNull(parsed("Zutaten für 1 Springform (26 cm)").servings)
    }

    @Test
    fun `eine Zwischenueberschrift in der Zubereitung macht aus Schritten keine Zutaten`() {
        val text =
            """
            Pizza
            Zutaten
            Für den Teig:
            300 g Mehl
            Für den Belag:
            200 g Mozzarella
            Zubereitung
            Teig kneten.
            Für den Belag:
            Mozzarella schneiden.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals(listOf("Mehl", "Mozzarella"), result.ingredients.map { it.name })
        assertEquals("Teig kneten.\nFür den Belag:\nMozzarella schneiden.", result.instructions)
    }

    @Test
    fun `liest eine Liste mit Kaestchen, wie sie aus einem Blog kommt`() {
        val text =
            """
            Rüeblisuppe
            ▢ 500 g Rüebli
            ▢ 1 kl. Zwiebel
            ▢ ½-1 TL Salz
            Alles kochen und mixen.
            """.trimIndent()

        val result = parser.parse(text)

        assertEquals("Rüeblisuppe", result.title)
        assertEquals(listOf("Rüebli", "kl. Zwiebel", "Salz"), result.ingredients.map { it.name })
        assertEquals("Alles kochen und mixen.", result.instructions)
    }
}
