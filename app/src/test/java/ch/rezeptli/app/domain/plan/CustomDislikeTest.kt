package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/**
 * Eigene Stichworte an echten Zutatenzeilen: Was sie verstecken muessen - und was nicht.
 *
 * Wer "Lauch" eintippte, verlor jedes Rezept mit Knoblauch, und "Eier" versteckte Reis, Weizenmehl und
 * Rindfleisch: In allen steckt ein "ei".
 */
class CustomDislikeTest {
    private val classifier = RecipeClassifier()
    private val parser = IngredientTextParser()

    private fun hides(word: String, line: String, title: String = "Gericht"): Boolean {
        val traits = classifier.classify(
            Recipe(title = title, ingredients = listOf(parser.parseLine(line)!!.toIngredient())),
        )
        return !DietaryFilter(customDislikes = listOf(word)).allows(traits)
    }

    @ParameterizedTest(name = "\"{0}\" versteckt {1}")
    @CsvSource(
        "Lauch, 2 Stangen Lauch",
        "Lauch, 200 g Lauchgemüse",
        "Lauch, 1 Stange Porree",
        "Porree, 2 Stangen Lauch",
        "Apfel, 3 Äpfel",
        "Äpfel, 2 Bratäpfel",
        "Nüsse, 100 g Haselnüsse",
        "Nüsse, 100 g gemahlene Mandeln",
        "Nuss, 100 g Baumnusskerne",
        "Eier, 2 Eier",
        "Eier, 1 Ei",
        "Ei, 4 Eiklar",
        "Eier, 100 g Mayonnaise",
        "Kartoffeln, 1 kg Erdäpfel",
        "Kartoffeln, 1 kg festkochende Kartoffeln",
        "Erdäpfel, 1 kg Kartoffeln",
        "Tomaten, 4 Paradeiser",
        "Tomaten, 200 g Cherrytomaten",
        "Aprikosen, 500 g Marillen",
        "Blumenkohl, 1 Karfiol",
        "Bohnen, 300 g Fisolen",
        "Quark, 250 g Topfen",
        "Topfen, 250 g Magertopfen",
        "Topfen, 250 g Quark",
        "Leber, 100 g Gänseleberpastete",
        "Bohnen, 1 Dose Käferbohnen",
        "Hirse, 200 g Hirse",
        "Gurken, 4 Essiggürkli",
        "Gurken, 4 Essiggurkerl",
        "Rahm, 2 dl Schlagobers",
        "Rahm, 2 dl Sahne",
        "Rosinen, 50 g Weinbeeren",
        "Rosinen, 50 g Sultaninen",
        "Randen, 500 g Rote Beete",
        "Randen, 500 g Rote Rüben",
        "Rote Bete, 500 g Randen",
        "Peperoni, 2 rote Paprika",
        "Wurst, 200 g Pouletwurst",
        "Oliven, 50 g schwarze Oliven",
        "Lamm, 800 g Lammgigot",
        "Senf, 1 EL Dijonsenf",
        "Champignons, 200 g Champignons",
        "Zimt, 1 TL Zimtpulver",
        "Milch, 2 dl Vollmilch",
        "Käse, 100 g Bergkäse",
        "Wein, 1 dl Weisswein",
        "Reis, 300 g Langkornreis",
        "Rum, 2 EL Rum",
        "Eis, 4 Kugeln Eiscreme",
    )
    fun `ein Stichwort trifft, was es meint`(word: String, line: String) {
        assertTrue(hides(word, line))
    }

    @ParameterizedTest(name = "\"{0}\" laesst {1}")
    @CsvSource(
        "Lauch, 2 Knoblauchzehen",
        "Lauch, 1 Bund Schnittlauch",
        "Lauch, 1 Bund Bärlauch",
        "Porree, 2 Knoblauchzehen",
        "Eier, 300 g Reis",
        "Eier, 500 g Weizenmehl",
        "Eier, 800 g Rindfleisch",
        "Eier, '3 Rüebli, in feine Scheiben geschnitten'",
        "Ei, 1 EL Speiseöl",
        "Nüsse, 1 Prise Muskatnuss",
        "Nüsse, 100 g Nüsslisalat",
        "Nüsse, 1 Butternusskürbis",
        "Äpfel, 1 kg Erdäpfel",
        "Äpfel, 1 Granatapfel",
        "Lamm, 1 Flammkuchenteig",
        "Rind, 1 EL Tamarindenpaste",
        "Rind, abgeriebene Zitronenrinde",
        "Kohl, 1 Blumenkohl",
        "Kohl, 2 Kohlrabi",
        "Oliven, 2 EL Olivenöl",
        "Paprika, 1 EL Paprikapulver",
        "Peperoni, 1 EL Paprikapulver",
        "Kümmel, 1 TL Kreuzkümmel",
        "Erbsen, 1 Dose Kichererbsen",
        "Erbsen, 1 Bund Herbstkräuter",
        "Quark, 1 Portion Eintopf",
        "Topfen, 1 Portion Eintopf",
        "Hirse, 800 g Hirschragout",
        "Mais, 1 Maispoularde",
        "Rahm, 800 g Oberschale vom Kalb",
        "Leber, 1 Päckchen Weizenkleber",
        "Kuchen, 1 Bund Küchenkräuter",
        "Randen, 1 Brandteig",
        "Kartoffeln, 2 Süsskartoffeln",
        "Kürbis, 2 EL Kürbiskernöl",
        "Senf, 4 Hasenfilets",
        "Senf, 4 Linsenfrikadellen",
        "Wein, 600 g Schweinsfilet",
        "Wein, 200 g Weintrauben",
        "Kraut, 1 Bund Kräuter",
        "Kirschen, 200 g Kirschtomaten",
        "Zucker, 200 g Zuckerschoten",
        "Butter, 1 Butternusskürbis",
        "Milch, 4 dl Kokosmilch",
        "Hase, 50 g Haselnüsse",
        "Rum, 2 Rumpsteaks",
        "Rum, 300 g Durum-Weizen",
        "Eis, 300 g Reis",
        "Tee, 1 TL Salz",
        "Schinken, 4 Palatschinken",
    )
    fun `ein Stichwort trifft nicht, was nur so klingt`(word: String, line: String) {
        assertFalse(hides(word, line))
    }

    @Test
    fun `wer genau das Andere eintippt, bekommt es auch`() {
        assertTrue(hides("Knoblauch", "2 Knoblauchzehen"))
        assertTrue(hides("Granatapfel", "1 Granatapfel"))
        assertTrue(hides("Muskatnuss", "1 Prise Muskatnuss"))
        assertTrue(hides("Paprikapulver", "1 EL Paprikapulver"))
        assertTrue(hides("Kichererbsen", "1 Dose Kichererbsen"))
        assertTrue(hides("Olivenöl", "2 EL Olivenöl"))
        assertTrue(hides("Kreuzkümmel", "1 TL Kreuzkümmel"))
    }

    @Test
    fun `ein leeres Stichwort versteckt nichts`() {
        assertFalse(hides(" ", "300 g Reis"))
        assertFalse(hides("?!", "300 g Reis"))
    }
}
