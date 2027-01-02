package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientCategory
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Was die Einkaufsliste zu typischen Zutatenzeilen kaufen laesst - vom Zutatentext bis zur Packung.
 *
 * Aufgefallen war: "2 EL gehackte Petersilie" kaufte 400 g Hackfleisch, Eiernudeln waren Eier, und
 * drei Dosen Kokosmilch eine. Einzelne Stichwoerter zu pruefen, findet so etwas nicht - jedes fuer
 * sich war richtig. Darum steht hier die ganze Tabelle.
 */
class PriceCatalogTableTest {
    private fun posten(zeile: String): ShoppingItem {
        val zutat = requireNotNull(IngredientTextParser().parseLine(zeile)) { zeile }.toIngredient(0)
        return ShoppingListAggregator().aggregate(listOf(Recipe(title = "Test", ingredients = listOf(zutat)))).single()
    }

    private val tabelle = """
        # Backen und Vorrat
        500 g Mehl                     | 1 kg
        300 g Vollkornmehl             | 1 kg
        100 g Zucker                   | 1 kg
        50 g Puderzucker               | 500 g
        1 Päckchen Vanillezucker       | Beutel
        1 Päckchen Backpulver          | Beutel
        1 TL Natron                    | Beutel
        1 Würfel Hefe                  | Würfel 42 g
        2 EL Kartoffelstärke           | 250 g
        1 EL Maizena                   | 250 g
        4 EL Paniermehl                | 400 g
        100 g Haferflocken             | 500 g
        200 g Schokolade               | 2 × 100 g
        50 g gehackte Mandeln          | 200 g
        100 g Baumnüsse                | 200 g
        2 EL Honig                     | Glas 500 g
        1 TL Salz                      | 500 g
        1 Prise Meersalz               | 500 g
        Pfeffer                        | Glas
        # Oel, Essig, Saucen
        2 EL Olivenöl                  | 5 dl
        3 EL Rapsöl                    | 1 l
        1 l Frittieröl                 | 1 l
        2 EL Weissweinessig            | 5 dl
        1 EL Balsamico                 | 5 dl
        3 EL Sojasauce                 | 2 dl
        1 EL Senf                      | Tube 200 g
        2 EL Erdnussbutter             | Glas 350 g
        1 Glas Oliven                  | Glas 200 g
        2 EL Kapern                    | Glas 100 g
        5 dl Gemüsebouillon            | Würfel-Packung
        1 l Hühnerbrühe                | Würfel-Packung
        1 TL Bouillonpulver            | Würfel-Packung
        4 dl Kalbsfond                 | Glas 4 dl
        # Aus der Dose
        3 Dosen Kokosmilch             | 3 × Dose 4 dl
        4 dl Kokosmilch                | Dose 4 dl
        2 Dosen Pelati                 | 2 × Dose 400 g
        1 Dose gehackte Tomaten        | Dose 400 g
        800 g gehackte Tomaten         | 2 × Dose 400 g
        1 Dose Tomaten                 | Dose 400 g
        400 g Kichererbsen             | Dose 400 g
        2 Dosen Kidneybohnen           | 2 × Dose 400 g
        1 Dose Mais                    | Dose 280 g
        1 Dose Thunfisch               | Dose 150 g
        2 EL Tomatenmark               | Tube 200 g
        1 Tube Tomatenpüree            | Tube 200 g
        100 g getrocknete Tomaten      | Glas 280 g
        # Milch, Kaese, Eier
        1 dl Milch                     | 1 l
        1.5 l Vollmilch                | 2 × 1 l
        1 Glas Milch                   | 1 l
        5 dl Buttermilch               | 5 dl
        2 dl Rahm                      | 2.5 dl
        600 g Rahm                     | 3 × 2.5 dl
        1 Becher Sahne                 | 2.5 dl
        200 g Sauerrahm                | 200 g
        150 g Crème fraîche            | 200 g
        180 g Joghurt                  | 180 g
        500 g Magerquark               | 500 g
        250 g Mascarpone               | 250 g
        200 g Frischkäse               | 200 g
        2 Packungen Mozzarella         | 2 × 150 g
        80 g geriebener Parmesan       | 100 g
        200 g Gruyère                  | 2 × 100 g
        200 g Feta                     | 200 g
        200 g geriebener Käse          | 200 g
        800 g Fonduemischung           | 2 × 400 g
        1 Mozzarella                   | 150 g
        100 g Butter                   | 250 g
        2 EL Bratbutter                | 250 g
        4 Eier                         | 6 Eier
        8 Eier                         | 2 × 6 Eier
        3 Eigelb                       | 6 Eier
        1 Eiweiss                      | 6 Eier
        # Gemuese
        2 Zwiebeln                     | 1 kg
        1 rote Zwiebel                 | 1 kg
        3 Frühlingszwiebeln            | Bund
        1 Bund Frühlingszwiebeln       | Bund
        2 Schalotten                   | 250 g
        3 Knoblauchzehen               | Knolle
        2 Zehen Knoblauch              | Knolle
        12 Knoblauchzehen              | 2 × Knolle
        1 kg Kartoffeln                | 2.5 kg
        800 g Süsskartoffeln           | 1 kg
        500 g Tomaten                  | 500 g
        8 Tomaten                      | 2 × 500 g
        250 g Cherrytomaten            | 500 g
        3 Rüebli                       | 1 kg
        1 Bund Karotten                | 1 kg
        2 Peperoni                     | 2 × Stück
        200 g Paprika                  | 2 × Stück
        1 kg Zucchetti                 | 4 × Stück
        2 Auberginen                   | 2 × Stück
        1 Gurke                        | Stück
        1 Kopfsalat                    | Kopf
        100 g Rucola                   | 100 g
        500 g Spinat                   | 500 g
        1 Broccoli                     | 500 g
        1 Blumenkohl                   | Stück
        500 g Lauch                    | 500 g
        1 Butternusskürbis             | 1 kg
        1 Hokkaido-Kürbis              | 1 kg
        400 g Mangold                  | 500 g
        200 g Kräuterseitlinge         | 250 g
        1 Bund Suppengrün              | Bund
        2 Bund Suppengrün              | 2 × Bund
        300 g Suppengemüse             | Bund
        4 Stangen Sellerie             | Staude
        2 Selleriestangen              | Staude
        200 g Staudensellerie          | Staude
        600 g Stangensellerie          | 2 × Staude
        1 Knollensellerie              | Stück
        200 g Petersilienwurzeln       | 500 g
        250 g Champignons              | 250 g
        500 g Champignons              | 2 × 250 g
        300 g Eierschwämmli            | 2 × 250 g
        1 Stück Ingwer                 | 100 g
        2 Avocados                     | 2 × Stück
        # Fruechte
        1 Zitrone                      | Stück
        2 EL Zitronensaft              | Stück
        4 Äpfel                        | 1 kg
        250 g Erdbeeren                | 250 g
        300 g Preiselbeeren            | 2 × 250 g
        1 Honigmelone                  | Stück
        1 Kokosnuss                    | Stück
        # Teigwaren, Reis, Brot
        300 g Risottoreis              | 1 kg
        200 g Reisnudeln               | 500 g
        400 g Spaghetti                | 500 g
        750 g Nudeln                   | 2 × 500 g
        400 g Eiernudeln               | 500 g
        500 g Eierspätzli              | 500 g
        500 g Gnocchi                  | 500 g
        300 g rote Linsen              | 500 g
        4 Scheiben Toastbrot           | 500 g
        8 Wraps                        | 8er-Packung
        1 Blätterteig                  | Rolle 320 g
        3 Packungen Blätterteig        | 3 × Rolle 320 g
        1 Flammkuchenteig              | Rolle 320 g
        # Fleisch, Fisch, Tofu
        500 g Hackfleisch              | 2 × 400 g
        400 g Rindshackfleisch         | 400 g
        500 g Gehacktes                | 2 × 400 g
        600 g Pouletbrust              | 2 × 400 g
        4 Pouletbrüstchen              | 2 × 400 g
        600 g Rindfleisch              | 2 × 400 g
        500 g Hirschpfeffer            | 2 × 400 g
        4 Lachsfilets                  | 3 × 200 g
        100 g Speckwürfel              | 150 g
        4 Wienerli                     | 2 × 300 g
        200 g Tofu                     | 200 g
        # Kraeuter und Gewuerze
        2 EL gehackte Petersilie       | Bund
        2 EL gehackter Koriander       | Bund
        1 Bund Schnittlauch            | Bund
        10 Blätter Basilikum           | Bund
        1 TL getrockneter Thymian      | Glas
        1 Bund Thymian                 | Bund
        1 EL Paprikapulver             | Glas
        1 TL Paprika edelsüss          | Glas
        1 EL Paprika, rosenscharf      | Glas
        2 TL geräuchertes Paprika      | Glas
        1 TL Paprika                   | Glas
        Paprika                        | Glas
        3 EL gewürfelte Paprika        | Stück
        1 TL Zitronenpfeffer           | Glas
        5 Wacholderbeeren              | Glas
        1 TL Currypulver               | Glas
        2 Lorbeerblätter               | Glas
        1 Prise Muskatnuss             | Glas
        1 TL Kräuter der Provence      | Glas
        4 Zweige Pfefferminze          | Bund
        # Getraenke
        2 dl Weisswein                 | Flasche 7.5 dl
        1 Flasche Rotwein              | Flasche 7.5 dl
        2 l Wasser                     | 2 × 1 l
    """

    private val zeilen = tabelle
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { zeile -> zeile.split("|").map(String::trim).let { (zutat, packung) -> zutat to packung } }

    @Test
    fun `zu typischen Zutaten steht die richtige Packung auf der Liste`() {
        assertTrue(zeilen.size >= 100, "${zeilen.size} Zeilen")

        val falsch = zeilen.mapNotNull { (zutat, erwartet) ->
            val gekauft = PriceCatalog.choose(posten(zutat)).text
            "$zutat: erwartet $erwartet, gekauft $gekauft".takeIf { gekauft != erwartet }
        }

        assertEquals(emptyList<String>(), falsch)
    }

    @Test
    fun `in der Warengruppe steht, was es ist`() {
        assertEquals(IngredientCategory.FLEISCH_FISCH, posten("500 g Hirschpfeffer").category)
        assertEquals(IngredientCategory.GEMUESE, posten("200 g Petersilienwurzeln").category)
        assertEquals(IngredientCategory.GEWUERZE_KRAEUTER, posten("1 TL Paprika edelsüss").category)
        assertEquals(IngredientCategory.GEWUERZE_KRAEUTER, posten("1 TL Pfeffer").category)
    }

    @Test
    fun `gleich viel kostet gleich viel - egal, wie die Menge dasteht`() {
        fun preis(zeile: String) = PriceCatalog.choose(posten(zeile)).total

        assertEquals(preis("8 dl Kokosmilch"), preis("2 Dosen Kokosmilch"))
        assertEquals(preis("250 ml Rahm"), preis("250 g Rahm"))
        assertEquals(preis("600 g Lachsfilet"), preis("4 Lachsfilets"))
        // Eine Mahlzeit bezahlt ihren Anteil - auch bei einer ganzen Dose ist das die ganze Dose.
        assertEquals(1.9, PriceCatalog.fractionalCost(posten("1 Dose Kokosmilch")), 0.001)
        assertTrue(PriceCatalog.fractionalCost(posten("2 EL gehackte Petersilie")) < 0.5)
    }
}
