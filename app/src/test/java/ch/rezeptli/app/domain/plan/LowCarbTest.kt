package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** "Kohlenhydratarm" liess Tagliatelle durch und hielt Zuckerschoten fuer Zucker. */
class LowCarbTest {
    private val classifier = RecipeClassifier()
    private val parser = IngredientTextParser()

    private fun isLowCarb(title: String, vararg lines: String) = classifier
        .classify(Recipe(title = title, ingredients = lines.map { parser.parseLine(it)!!.toIngredient() }))
        .lowCarb

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "400 g Tagliatelle", "400 g Linguine", "400 g Fusilli", "500 g Ravioli", "500 g Spätzli", "300 g Magronen",
            "400 g Teigwaren", "300 g Hörnli", "4 Brötchen", "2 Weggli", "1 Baguette", "1 kg Kartoffeln",
            "1 kg Erdäpfel", "750 g Pommes frites", "100 g Haferflocken", "200 g Hirse", "200 g Quinoa", "300 g Reis",
            "50 g Griess", "200 g Mehl", "100 g Zucker", "300 g Basmatireis",
        ],
    )
    fun `viele Kohlenhydrate hat`(line: String) {
        assertFalse(isLowCarb("Gericht", line))
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "200 g Zuckerschoten", "200 g Zuckererbsen", "400 g Zucchini-Nudeln", "400 g Blumenkohlreis",
            "50 g Preiselbeeren", "2 EL Reisessig", "100 g Mandelmehl", "200 g Konjaknudeln", "1 Spaghettikürbis",
            "500 g Pouletbrust", "1 TL Brotgewürz", "2 dl Hafermilch", "5 dl grüner Eistee",
        ],
    )
    fun `wenige Kohlenhydrate hat`(line: String) {
        assertTrue(isLowCarb("Gericht", line))
    }

    @Test
    fun `verspricht es der Titel, entscheiden die Zutaten`() {
        assertTrue(isLowCarb("Low Carb Brot", "200 g Mandelmehl", "4 Eier"))
        assertFalse(isLowCarb("Low Carb Brot", "200 g Dinkelmehl"))
        assertFalse(isLowCarb("Bauernbrot", "4 Eier"))
    }
}
