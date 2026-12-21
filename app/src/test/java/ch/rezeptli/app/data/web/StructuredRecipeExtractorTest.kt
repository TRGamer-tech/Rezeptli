package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.nutrition.SourceNutrition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/**
 * Die Vorlagen bilden nach, wie die echten Quellen ihre Daten ausliefern - erhoben
 * ueber einen Analyse-Lauf gegen die Seiten selbst (siehe docs/adr/0005-web-import.md).
 */
class StructuredRecipeExtractorTest {
    private val extractor = StructuredRecipeExtractor()

    private fun page(vararg jsonLd: String, body: String = "") = buildString {
        append("<html><head><title>Testseite</title>")
        jsonLd.forEach { append("""<script type="application/ld+json">$it</script>""") }
        append("</head><body>").append(body).append("</body></html>")
    }

    @Nested
    @DisplayName("JSON-LD vom Typ Recipe")
    inner class RecipeJsonLd {
        private val gutekuecheStyle = page(
            """
            {
              "@context": "https://schema.org",
              "@type": "Recipe",
              "name": "Gebratener Kartoffelsalat",
              "image": "https://example.ch/bild.jpg",
              "totalTime": "PT60M",
              "prepTime": "PT15M",
              "recipeYield": 4,
              "keywords": "Salat, Vegetarisch",
              "recipeIngredient": ["50 ml Buttermilch", "1 Stk Knoblauchzehe", "200 g Mayonnaise"],
              "recipeInstructions": [
                "1. Sauerrahm mit der Mayonnaise verrühren.",
                "2. Knoblauchzehe schälen und dazupressen."
              ]
            }
            """,
        )

        @Test
        fun `liest Titel, Zutaten und Zubereitung`() {
            val recipe = extractor.extract(gutekuecheStyle, "https://example.ch/salat", "Gutekueche")

            requireNotNull(recipe)
            assertEquals("Gebratener Kartoffelsalat", recipe.title)
            assertEquals(
                listOf("50 ml Buttermilch", "1 Stk Knoblauchzehe", "200 g Mayonnaise"),
                recipe.ingredientLines,
            )
            assertTrue(recipe.instructions.contains("Sauerrahm"))
            assertEquals(2, recipe.instructions.lines().size)
            assertEquals("https://example.ch/bild.jpg", recipe.imageUrl)
            assertEquals(60, recipe.totalMinutes)
            assertEquals("4", recipe.servings)
            assertEquals(listOf("Salat", "Vegetarisch"), recipe.keywords)
            assertEquals("https://example.ch/salat", recipe.sourceUrl)
        }

        @Test
        fun `versteht Zubereitungsschritte als HowToStep-Objekte`() {
            val html = page(
                """
                {
                  "@type": "Recipe",
                  "name": "Znüni-Müesli",
                  "recipeIngredient": ["80 g Haferflocken", "2 dl Milch"],
                  "recipeInstructions": [
                    {"@type": "HowToStep", "name": "Schritt 1", "text": "Haferflocken mit Milch mischen."},
                    {"@type": "HowToStep", "text": "Zugedeckt ziehen lassen."}
                  ],
                  "totalTime": "PT2H20M"
                }
                """,
            )

            val recipe = extractor.extract(html, "https://example.ch/muesli", "Migusto")

            requireNotNull(recipe)
            assertEquals(
                "Haferflocken mit Milch mischen.\nZugedeckt ziehen lassen.",
                recipe.instructions,
            )
            assertEquals(140, recipe.totalMinutes, "PT2H20M sind 140 Minuten")
        }

        @Test
        fun `findet das Rezept auch verschachtelt in einem Graph`() {
            val html = page(
                """
                {
                  "@context": "https://schema.org",
                  "@graph": [
                    {"@type": "WebSite", "name": "Blog"},
                    {"@type": ["Recipe"], "name": "Griechischer Salat",
                     "recipeIngredient": ["4 Eier", "120 g Zucker"],
                     "recipeInstructions": "Alles verrühren."}
                  ]
                }
                """,
            )

            val recipe = extractor.extract(html, "https://example.ch/salat", "Bettys Küchenschätze")

            requireNotNull(recipe)
            assertEquals("Griechischer Salat", recipe.title)
            assertEquals(listOf("4 Eier", "120 g Zucker"), recipe.ingredientLines)
            assertEquals("Alles verrühren.", recipe.instructions)
        }

        @Test
        fun `addiert Vorbereitungs- und Kochzeit wenn keine Gesamtzeit angegeben ist`() {
            val html = page(
                """
                {"@type": "Recipe", "name": "Braten", "recipeIngredient": ["1 kg Fleisch"],
                 "prepTime": "PT45M", "cookTime": "PT45M"}
                """,
            )

            assertEquals(90, extractor.extract(html, "https://example.ch/x", "Betty Bossi")?.totalMinutes)
        }

        @Test
        fun `nimmt bei mehreren Bildern das erste und liest ImageObject`() {
            val html = page(
                """
                {"@type": "Recipe", "name": "A", "recipeIngredient": ["1 Ei"],
                 "image": [{"@type": "ImageObject", "url": "https://example.ch/a.jpg"}]}
                """,
            )

            assertEquals("https://example.ch/a.jpg", extractor.extract(html, "https://example.ch/x", "Q")?.imageUrl)
        }
    }

    @Nested
    @DisplayName("Swissmilk: HowTo mit Microdata-Zutaten")
    inner class HowToWithMicrodata {
        private val swissmilkStyle = page(
            """
            {
              "@context": "https://schema.org",
              "@type": "HowTo",
              "name": "Aprikosen-Blechkuchen ",
              "totalTime": 45,
              "step": [
                {"@type": "HowToStep", "position": 1,
                 "itemListElement": {"@type": "HowToDirection", "text": "Ofen auf 180°C vorheizen. "}},
                {"@type": "HowToStep", "position": 2,
                 "itemListElement": {"@type": "HowToDirection", "text": "Teig in das Blech geben. "}}
              ]
            }
            """,
            body = """
                <ul>
                  <li itemprop="recipeIngredient">200 g Mehl</li>
                  <li itemprop="recipeIngredient">1 &nbsp;Prise Salz</li>
                  <li itemprop="recipeIngredient">2 dl Rahm</li>
                </ul>
            """,
        )

        @Test
        fun `kombiniert Anleitung aus HowTo mit Zutaten aus Microdata`() {
            val recipe = extractor.extract(swissmilkStyle, "https://www.swissmilk.ch/x", "Swissmilk")

            requireNotNull(recipe)
            assertEquals("Aprikosen-Blechkuchen", recipe.title, "Nachlaufende Leerzeichen fallen weg")
            assertEquals(listOf("200 g Mehl", "1 Prise Salz", "2 dl Rahm"), recipe.ingredientLines)
            assertEquals(
                "Ofen auf 180°C vorheizen.\nTeig in das Blech geben.",
                recipe.instructions,
            )
            assertEquals(45, recipe.totalMinutes, "Swissmilk liefert die Minuten als blosse Zahl")
        }
    }

    @Nested
    @DisplayName("Rueckfall und Fehlerfaelle")
    inner class Fallbacks {
        @Test
        fun `liest reine Microdata ohne JSON-LD`() {
            val html = page(
                body = """
                    <h1 itemprop="name">Rösti</h1>
                    <li itemprop="recipeIngredient">800 g Kartoffeln</li>
                    <div itemprop="recipeInstructions">Raffeln und braten.</div>
                """,
            )

            val recipe = extractor.extract(html, "https://example.ch/roesti", "Quelle")

            requireNotNull(recipe)
            assertEquals("Rösti", recipe.title)
            assertEquals(listOf("800 g Kartoffeln"), recipe.ingredientLines)
            assertEquals("Raffeln und braten.", recipe.instructions)
        }

        @Test
        fun `liefert null wenn die Seite kein Rezept enthaelt`() {
            assertNull(extractor.extract(page(), "https://example.ch/", "Quelle"))
        }

        @Test
        fun `liefert null bei einem Rezept ohne Titel und Inhalt`() {
            val html = page("""{"@type": "Recipe", "name": ""}""")

            assertNull(extractor.extract(html, "https://example.ch/", "Quelle"))
        }

        @Test
        fun `ueberspringt kaputtes JSON und nutzt den naechsten Block`() {
            val html = page(
                "{ das ist kein JSON",
                """{"@type": "Recipe", "name": "Rettung", "recipeIngredient": ["1 Ei"]}""",
            )

            assertEquals("Rettung", extractor.extract(html, "https://example.ch/", "Q")?.title)
        }

        @Test
        fun `entfernt HTML aus Zubereitungstexten`() {
            val html = page(
                """
                {"@type": "Recipe", "name": "A", "recipeIngredient": ["1 Ei"],
                 "recipeInstructions": "<p>Erst r&uuml;hren,</p><p>dann backen.</p>"}
                """,
            )

            val instructions = extractor.extract(html, "https://example.ch/", "Q")?.instructions
            assertTrue(instructions!!.contains("rühren"), "Entities werden aufgeloest: $instructions")
            assertTrue(!instructions.contains("<p>"), "HTML-Reste bleiben nicht stehen")
        }
    }

    @Test
    fun `nimmt bei Microdata den Rezeptnamen und nicht den erstbesten Namen`() {
        // So sieht ichkoche.at aus: kein JSON-LD, dafuer Microdata - und vor dem
        // Rezept stehen Brotkrumen und der Seitenbetreiber, beide mit itemprop=name.
        val seite = page(
            body = """
            <div itemscope itemtype="https://schema.org/Organization">
              <span itemprop="name">ichkoche.at</span>
            </div>
            <div itemscope itemtype="https://schema.org/Recipe">
              <h1 itemprop="name">Fleischbällchen mit Tomatensauce</h1>
              <span itemprop="recipeIngredient">500 g Faschiertes</span>
              <span itemprop="recipeIngredient">1 Dose Tomaten</span>
              <div itemprop="recipeInstructions">
                <ol>
                  <li>Faschiertes anbraten.</li>
                  <li>Tomaten dazugeben und köcheln lassen.</li>
                </ol>
              </div>
            </div>
            """.trimIndent(),
        )

        val recipe = extractor.extract(seite, "https://www.ichkoche.at/x-rezept-1", "Ichkoche")

        assertNotNull(recipe)
        assertEquals("Fleischbällchen mit Tomatensauce", recipe?.title)
        assertEquals(2, recipe?.ingredientLines?.size)
        // Die Anleitung ist eine Liste - also zwei Schritte, nicht ein langer Block.
        assertEquals(2, recipe?.instructionSteps?.size)
        assertEquals("Faschiertes anbraten.", recipe?.instructionSteps?.first())
    }

    @Test
    fun `liest Microdata auch aus meta-Elementen und bei mehreren Namen im itemprop`() {
        // Zwei Schreibweisen, an denen ein Vergleich auf Gleichheit und auf sichtbaren Text
        // scheitert: der Wert im content eines unsichtbaren meta-Elements, und ein itemprop,
        // das zwei Namen traegt.
        val seite = page(
            body = """
            <div itemscope itemtype="https://schema.org/Recipe">
              <meta itemprop="name" content="Schwammerlgulasch">
              <meta itemprop="recipeIngredient" content="500 g Eierschwammerl">
              <li itemprop="ingredients recipeIngredient">1 Zwiebel</li>
              <meta itemprop="recipeInstructions" content="Schwammerl putzen und mit der Zwiebel anbraten.">
            </div>
            """.trimIndent(),
        )

        val recipe = extractor.extract(seite, "https://www.ichkoche.at/x-rezept-2", "ichkoche.at")

        assertNotNull(recipe)
        assertEquals("Schwammerlgulasch", recipe?.title)
        assertEquals(listOf("500 g Eierschwammerl", "1 Zwiebel"), recipe?.ingredientLines)
        assertEquals(listOf("Schwammerl putzen und mit der Zwiebel anbraten."), recipe?.instructionSteps)
    }

    /**
     * So liefert rezepte.lidl.ch aus (Analyse vom 21. Dezember 2026): das Rezept in einem
     * `@graph` neben der Brotkrumenleiste, mehrere Bildformate als Liste, Portionen als
     * Text und jeder Schritt mit einem Zeilenumbruch am Ende.
     */
    @Test
    fun `liest ein Rezept von Lidl - Graph, Bildliste und Schritte mit Zeilenumbruch`() {
        val seite = page(
            """
            {"@context":"https://schema.org","@graph":[
              {"@type":"Recipe","@id":"https://rezepte.lidl.ch/rezepte/ofengegarter-hokkaido-kuerbis",
               "name":"Ofengegarter Hokkaido-Kürbis in Pistazienmarinade",
               "image":["https://cdn.recipes.lidl/images-v2/recipes/de-CH/d39a/1x1_kuerbis.jpg",
                        "https://cdn.recipes.lidl/images-v2/recipes/de-CH/d39a/16x9_kuerbis.jpg"],
               "author":{"@type":"Organization","name":"Lidl","url":"https://rezepte.lidl.ch"},
               "cookTime":"PT45M","totalTime":"PT45M","recipeYield":"4 Personen",
               "recipeCategory":"Hauptgang","keywords":"Obst & Gemüse, Vegetarisch",
               "nutrition":{"@type":"NutritionInformation"},
               "recipeIngredient":["1 Hokkaido-Kürbis","2 EL Olivenöl","0.5 TL Pfeffer","1 Prise Salz"],
               "recipeInstructions":[
                 {"@type":"HowToStep","position":1,"text":"Den Backofen auf 190 °C Ober-/Unterhitze vorheizen.\n"},
                 {"@type":"HowToStep","position":2,"text":"Hokkaido waschen, entkernen und in Spalten schneiden.\n"}
               ]},
              {"@type":"BreadcrumbList","itemListElement":[{"@type":"ListItem","position":1,"name":"Rezepte"}]}
            ]}
            """,
        )

        val rezept = extractor.extract(
            seite,
            "https://rezepte.lidl.ch/rezepte/ofengegarter-hokkaido-kuerbis",
            "Lidl",
        )

        requireNotNull(rezept)
        assertEquals("Ofengegarter Hokkaido-Kürbis in Pistazienmarinade", rezept.title)
        assertEquals(
            listOf("1 Hokkaido-Kürbis", "2 EL Olivenöl", "0.5 TL Pfeffer", "1 Prise Salz"),
            rezept.ingredientLines,
        )
        assertEquals(
            listOf(
                "Den Backofen auf 190 °C Ober-/Unterhitze vorheizen.",
                "Hokkaido waschen, entkernen und in Spalten schneiden.",
            ),
            rezept.instructionSteps,
        )
        assertEquals("https://cdn.recipes.lidl/images-v2/recipes/de-CH/d39a/1x1_kuerbis.jpg", rezept.imageUrl)
        assertEquals(45, rezept.totalMinutes)
        assertNotNull(rezept.servings)
    }

    @Nested
    @DisplayName("Bildadressen")
    inner class Bildadressen {
        /**
         * Kochrezepte.at liefert kein JSON-LD, nur Microdata - und die Bildadresse
         * ohne Protokoll. Genau daran sind dort die Bilder gescheitert.
         */
        @Test
        fun `macht die schemalose Adresse von kochrezepte punkt at vollstaendig`() {
            val seite = """
                <html><head>
                  <meta property="og:image"
                        content="//img2.kochrezepte.at/use/5/marinaden_5446.jpg">
                </head><body>
                  <h1 itemprop="name">Marinaden für Schweinekoteletts</h1>
                  <span itemprop="recipeIngredient">4 Schweinekoteletts</span>
                  <span itemprop="recipeIngredient">2 EL Olivenöl</span>
                  <div itemprop="recipeInstructions">Fleisch einlegen.</div>
                </body></html>
            """.trimIndent()

            val rezept = extractor.extract(
                seite,
                "https://www.kochrezepte.at/marinaden-rezept-4456",
                "Kochrezepte.at",
            )

            assertNotNull(rezept)
            assertEquals(
                "https://img2.kochrezepte.at/use/5/marinaden_5446.jpg",
                rezept?.imageUrl,
                "Ohne Protokoll kann der Bildlader die Adresse nicht oeffnen",
            )
            assertEquals(2, rezept?.ingredientLines?.size)
        }

        @Test
        fun `macht auch eine wurzelrelative Adresse aus JSON-LD vollstaendig`() {
            val seite = page(
                """
                {"@context":"https://schema.org","@type":"Recipe","name":"Rösti",
                 "image":"/bilder/roesti.jpg",
                 "recipeIngredient":["1 kg Kartoffeln"],
                 "recipeInstructions":"Raffeln und braten."}
                """.trimIndent(),
            )

            val rezept = extractor.extract(seite, "https://example.ch/rezepte/roesti", "Beispiel")

            assertEquals("https://example.ch/bilder/roesti.jpg", rezept?.imageUrl)
        }
    }

    @Nested
    @DisplayName("Naehrwerte der Quelle")
    inner class Naehrwerte {
        private fun rezeptMit(nutrition: String?, body: String = ""): String = page(
            """
            {"@context":"https://schema.org","@type":"Recipe","name":"Linsensuppe",
             "recipeYield":"4 Portionen",
             "recipeIngredient":["300 g Linsen","2 Karotten"],
             "recipeInstructions":"Kochen."${nutrition?.let { ",\"nutrition\":$it" }.orEmpty()}}
            """.trimIndent(),
            body = body,
        )

        private fun naehrwerte(seite: String) =
            extractor.extract(seite, "https://example.ch/rezepte/linsensuppe", "Beispiel")?.nutrition

        @Test
        fun `liest Kalorien und Eiweiss aus den Naehrwertangaben der Seite`() {
            val seite = rezeptMit(
                """{"@type":"NutritionInformation","calories":"412 kcal","proteinContent":"24 g","fatContent":"9 g"}""",
            )

            assertEquals(SourceNutrition(kcal = 412, proteinGrams = 24.0), naehrwerte(seite))
        }

        @Test
        fun `versteht Zahlen ohne Einheit und Kilojoule`() {
            assertEquals(
                SourceNutrition(kcal = 412, proteinGrams = 24.5),
                naehrwerte(rezeptMit("""{"calories":412,"proteinContent":24.5}""")),
            )
            assertEquals(
                SourceNutrition(kcal = 412, proteinGrams = null),
                naehrwerte(rezeptMit("""{"calories":"1724 kJ"}""")),
            )
        }

        @Test
        fun `Angaben pro 100 Gramm zaehlen nicht - dann schaetzt die App`() {
            val seite = rezeptMit("""{"calories":"95 kcal","proteinContent":"6 g","servingSize":"100 g"}""")

            assertNull(naehrwerte(seite))
        }

        @Test
        fun `ohne Angabe oder mit leeren Feldern gibt es keine Naehrwerte`() {
            assertNull(naehrwerte(rezeptMit(null)))
            assertNull(
                naehrwerte(rezeptMit("""{"@type":"NutritionInformation","calories":"","proteinContent":"0 g"}""")),
            )
            assertNull(naehrwerte(rezeptMit("""{"calories":"0 kcal"}""")))
        }

        @Test
        fun `findet Naehrwerte auch als Microdata neben dem JSON-LD`() {
            val seite = rezeptMit(
                nutrition = null,
                body = """
                    <div itemprop="nutrition" itemscope itemtype="https://schema.org/NutritionInformation">
                      <span itemprop="calories">412 kcal</span>
                      <meta itemprop="proteinContent" content="24 g">
                    </div>
                """.trimIndent(),
            )

            assertEquals(SourceNutrition(kcal = 412, proteinGrams = 24.0), naehrwerte(seite))
        }

        @Test
        fun `liest die Naehrwerte einer Seite, die nur Microdata hat`() {
            val seite = """
                <html><body>
                <div itemscope itemtype="https://schema.org/Recipe">
                  <h1 itemprop="name">Linsensuppe</h1>
                  <span itemprop="recipeIngredient">300 g Linsen</span>
                  <div itemprop="recipeInstructions">Kochen.</div>
                  <span itemprop="calories">412 kcal</span>
                  <span itemprop="proteinContent">24 g</span>
                </div>
                </body></html>
            """.trimIndent()

            assertEquals(SourceNutrition(kcal = 412, proteinGrams = 24.0), naehrwerte(seite))
        }
    }
}
