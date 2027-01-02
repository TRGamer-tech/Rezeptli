package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.Intolerance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Wort fuer Wort: Was eine einzelne Zutatenzeile verraten muss.
 *
 * Jede Zeile laeuft durch den Zutatenparser wie auf einer echten Seite, und der Titel ist immer
 * "Gericht" - sonst beweist der Test nichts: "3 Hühnereier" galten lange nur deshalb als Ei, weil
 * der Test sein Rezept "Omelette" nannte.
 *
 * Ein uebersehenes Allergen ist schlimmer als ein verpasstes Rezept. Trotzdem steht zu jeder Liste
 * auch das Gegenteil hier: was aehnlich klingt und niemandem schadet.
 */
class IngredientWordsTest {
    private val classifier = RecipeClassifier()
    private val parser = IngredientTextParser()

    private fun recipe(title: String, vararg lines: String) = classifier.classify(
        Recipe(title = title, ingredients = lines.map { parser.parseLine(it)!!.toIngredient() }),
    )

    private fun line(text: String) = recipe("Gericht", text)

    // ------------------------------------------------------------------ Gluten

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "500 g Spätzli", "500 g Spätzle", "500 g Kässpatzen", "400 g Knöpfli", "300 g Magronen",
            "300 g Älplermagronen", "400 g Macaroni", "400 g Maccaroni", "400 g Fettuccine", "400 g Tagliolini",
            "400 g Linguini", "400 g Spaghettoni", "400 g Bucatini", "400 g Conchiglie", "400 g Casarecce",
            "400 g Tortiglioni", "400 g Capellini", "400 g Vermicelli", "400 g Mafaldine", "400 g Trofie",
            "400 g Ditalini", "400 g Strozzapreti", "200 g Risoni", "200 g Kritharaki", "100 g Fideli",
            "300 g Müscheli", "500 g Kartoffelgnocchi", "500 g Kartoffel-Gnocchi", "500 g Kartoffelteig",
            "200 g Ebly", "200 g Perlgraupen", "200 g Freekeh", "200 g Bulghur", "200 g Kuskus", "4 EL Brosamen",
            "2 Weggli", "2 Bürli", "4 Hamburgerbrötli", "4 Weckerl", "4 Burgerbuns", "8 Scheiben Butterzopf",
            "2 Nussgipfel", "4 Blätterteigplatten", "1 Pizzateigkugel", "4 Strudelblätter", "4 Phylloblätter",
            "3 EL Sojasoße", "3 EL Sojasosse", "3 EL Soyasauce", "3 EL Soya-Sauce", "3 EL Ketjap Manis",
            "3 EL Kecap Manis", "100 g Mandelkekse", "100 g Maisbrot",
        ],
    )
    fun `Gluten steckt in`(text: String) {
        assertTrue(Intolerance.GLUTEN in line(text).allergens)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "1 Ciabatta", "1 Focaccia", "1 Parisette", "4 Bagels", "4 Brioches", "8 Scheiben Pumpernickel",
            "4 Weggen", "4 Pitas", "4 Pitataschen", "4 Panini", "12 Grissini", "100 g Salzstangen", "4 Crostini",
            "8 Bruschette, z. B. Bruschetta", "200 g Löffelbiscuits", "150 g Biscotti", "150 g Cookies",
            "150 g Oreos", "100 g Cantuccini", "100 g Müesli", "100 g Knuspermüsli", "100 g Granola",
            "5 dl Béchamelsauce", "8 Maultaschen", "4 Crespelle", "12 Wan-Tan-Blätter", "12 Wontonblätter",
            "12 Gyoza-Blätter", "12 Frühlingsrollenblätter", "1 Pizzaboden", "2 Pizzaböden", "1 Flammkuchenboden",
            "1 Tortenboden", "2 EL Teriyakisauce", "2 EL Hoisin-Sauce", "2 EL Ponzu", "2 EL Gochujang",
            "200 g Surimi", "Ehl",
        ],
    )
    fun `Gluten steckt in gekaufter Ware`(text: String) {
        assertTrue(Intolerance.GLUTEN in line(text).allergens)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "1 kg mehligkochende Kartoffeln", "1 kg mehlige Kartoffeln", "200 g Kartoffelmehl", "200 g Kartoffelstärke",
            "1 kg Kartoffelstock", "250 g Maismehl", "250 g Mais-Mehl", "200 g Maisgriess", "4 Maistortillas",
            "1 Dose Maiskörner", "200 g Maisnudeln", "200 g Polenta", "250 g Buchweizenmehl", "250 g Reismehl",
            "200 g Reisnudeln", "200 g Reisvermicelli", "12 Reisteigblätter", "200 g Glasnudeln",
            "250 g Kichererbsenmehl", "250 g Kichererbsenpasta", "250 g Linsennudeln", "400 g Zucchini-Nudeln",
            "200 g Konjaknudeln", "200 g Mandelmehl", "100 g Kokosmehl", "100 g Kokosflocken", "200 g Hirsemehl",
            "100 g Marronimehl", "250 g glutenfreie Spaghetti", "250 g Mehl (glutenfrei)", "1 TL Brotgewürz",
            "2 dl Mandelmilch", "200 g Vermicelles", "150 g glutenfreie Cookies",
        ],
    )
    fun `kein Gluten steckt in`(text: String) {
        assertFalse(Intolerance.GLUTEN in line(text).allergens)
    }

    // ------------------------------------------------------------------ Milch

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "100 g Comté", "100 g Edamer", "200 g Philadelphia", "200 g Cream Cheese", "200 g Cottage Cheese",
            "2 EL Sour Cream", "200 g Mozarella", "100 g Chèvre", "100 g Schabziger", "200 g Ziger", "100 g Tomme",
            "100 g Limburger", "100 g Munster", "100 g Cambozola", "100 g Asiago", "100 g Leerdammer",
            "100 g Maasdamer", "100 g Robiola", "200 g Crème légère", "2 dl Double-Crème", "200 g Crème double",
            "2 dl Ayran", "200 g Raita", "2 dl Mango-Lassi", "100 g Liptauer", "2 dl Oberssauce",
            "2 dl Milch/Hafermilch", "200 g Joghurt (Kokos)", "4 Dinkel-Milchbrötchen", "50 g Parmesan (vegetarisch)",
            "50 g geriebener vegetarischer Hartkäse", "50 g vegetarischer Parmesan",
        ],
    )
    fun `Milch steckt in`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.LAKTOSE in traits.allergens)
        assertEquals(DietClass.VEGETARISCH, traits.diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 EL Pesto", "100 g Basilikumpesto", "1 Glas Pesto rosso", "2 EL Nutella", "5 dl Béchamelsauce",
            "2 dl Sauce hollandaise", "2 dl Sauce béarnaise", "3 dl Vanillesauce", "4 Kugeln Vanilleglace",
            "1 Kugel Glace", "4 Kugeln Vanilleeis", "500 ml Eiscreme", "400 g Fonduemischung", "2 cl Baileys",
            "100 g weisse Schokolade", "100 g weiße Kuvertüre", "10 Raffaello", "10 Toffifee", "4 Scheiben Brioche",
            "8 Scheiben Zopf",
        ],
    )
    fun `Milch steckt in gekaufter Ware`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.LAKTOSE in traits.allergens)
        assertEquals(DietClass.VEGETARISCH, traits.diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 dl Kokosmilch", "4 dl Kokosnussmilch", "2 dl Kokosrahm", "200 g Kokosjoghurt", "2 dl Hafermilch",
            "2 dl Hafer-Milch", "2 dl Mandelmilch", "2 dl Dinkelmilch", "2 dl Kokosobers", "200 g Reiscreme",
            "50 g Cashewmus", "100 g Cashew-Parmesan", "200 g Sojajoghurt",
            "2 dl Sojarahm", "200 g Tofu-Feta", "2 dl Reismilch", "3 EL Erdnussbutter", "3 EL Peanut Butter",
            "50 g Kakaobutter", "50 g Pflanzenbutter", "200 g Pflanzenjoghurt", "1 Butternusskürbis",
            "1 Butternut-Kürbis", "50 g vegane Butter",
            "4 EL veganes Pesto", "2 Kugeln vegane Glace", "500 g südamerikanisches Rindfleisch",
        ],
    )
    fun `keine Milch steckt in`(text: String) {
        assertFalse(Intolerance.LAKTOSE in line(text).allergens)
    }

    // ------------------------------------------------------------------ Ei

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "2 Eier", "1 Ei", "2 Ei(er)", "2 Eier (Grösse L)", "4 Eiklar", "3 Dotter", "2 Eidotter", "1 Vollei",
            "3 Hühnereier", "1 Hühnerei", "3 Bio-Hühnereier", "3 Freilandeier", "12 Wachteleier", "3 Ostereier",
            "4 Omelettes", "500 g Eiernudeln", "100 g Eiaufstrich",
        ],
    )
    fun `Ei steckt in`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.EIER in traits.allergens)
        assertEquals(DietClass.VEGETARISCH, traits.diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "100 g Mayonnaise", "100 g Salatmayonnaise", "4 EL Mayonaise", "4 EL Majonnaise", "4 EL Majonäse",
            "4 EL Chili-Mayo", "4 EL Majo", "4 EL Aioli", "4 EL Remoulade", "4 EL Tartarsauce", "4 EL Sauce Tartare",
            "2 dl Sauce hollandaise", "2 dl Sauce béarnaise", "100 g Meringues", "100 g Baiser", "4 Baisers",
            "200 g Löffelbiskuits", "200 g Löffelbiscuits", "1 Biskuitboden", "2 dl Zabaione", "2 dl Sabayon",
            "1 EL Lemon Curd", "500 g Spätzli", "500 g Spätzle", "400 g Knöpfli", "4 Crespelle", "4 Brioches",
            "250 g Quorn",
        ],
    )
    fun `Ei steckt in gekaufter Ware`(text: String) {
        assertTrue(Intolerance.EIER in line(text).allergens)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "300 g Reis", "500 g Weizenmehl", "200 g Eierschwämmli", "1 Eierfrucht", "2 TL Eiersatzpulver",
            "800 g Eiertomaten", "200 g glutenfreier Teig", "2 dl alkoholfreier Sekt", "200 g Schokoladeneier",
            "300 g Knöpflimehl", "100 g vegane Mayonnaise",
        ],
    )
    fun `kein Ei steckt in`(text: String) {
        assertFalse(Intolerance.EIER in line(text).allergens)
    }

    // ------------------------------------------------------------------ Nuesse

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "100 g salzige Nussmischung", "50 g knackige Nussstücke", "80 g knusprige Nusskerne", "2 EL Peanut Butter",
            "2 EL Pignoli", "2 EL Pinien", "2 EL Pinienkerne", "100 g Kokosraspel und Haselnüsse",
            "100 g Kokos-Mandel-Mischung", "100 g Baumnüsse", "4 EL Pesto", "100 g Basilikumpesto", "100 g Amaretti",
            "100 g Amarettini", "100 g Cantucci", "2 EL Satay-Sauce", "2 EL Satésauce", "100 g Studentenfutter",
            "2 EL Dukkah", "10 Raffaello", "10 Toffifee", "4 Stück Baklava", "100 g Pralinenmasse",
            "4 EL veganes Pesto",
        ],
    )
    fun `Nuesse stecken in`(text: String) {
        assertTrue(Intolerance.NUESSE in line(text).allergens)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "1 Prise Muskatnuss", "1 Prise Muskat-Nuss", "1 Kokosnuss", "800 g Kalbsnuss", "1 Butternusskürbis",
            "100 g Nussschinkli", "100 g Erdmandeln", "200 g Calamaretti", "100 g Marroni", "2 EL Tahini",
            "1 Packung Genuss-Mischung",
        ],
    )
    fun `keine Nuesse stecken in`(text: String) {
        assertFalse(Intolerance.NUESSE in line(text).allergens)
    }

    // ------------------------------------------------------------------ Soja

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "3 EL Soyasauce", "2 dl Soyadrink", "100 g Soyasprossen", "3 EL Ketjap Manis", "3 EL Kecap Manis",
            "2 EL Hoisin-Sauce", "2 EL Ponzu", "2 EL Gochujang", "2 EL Teriyakisauce", "1 EL helle Misopaste",
        ],
    )
    fun `Soja steckt in`(text: String) {
        assertTrue(Intolerance.SOJA in line(text).allergens)
    }

    // ------------------------------------------------------------------ Meeresfruechte und Fisch

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "500 g Frutti di Mare", "300 g Krevetten", "300 g Schrimps", "500 g Seafood-Mix", "2 dl Krustentierfond",
            "12 Coquilles Saint-Jacques", "200 g Crab Sticks", "200 g Surimi", "300 g Riesencrevetten",
        ],
    )
    fun `Meeresfruechte sind`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.MEERESFRUECHTE in traits.allergens)
        assertTrue(Dislike.MEERESFRUECHTE in traits.dislikes)
        assertEquals(DietClass.FISCH, traits.diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "500 g Loup de mer", "500 g Skrei", "500 g Snapperfilet", "500 g Steinbeisser", "500 g Seebrasse",
            "500 g Goldbrassenfilet", "500 g Branzino", "500 g Flunder", "500 g Pollack", "500 g Seewolf",
            "500 g Rochenflügel", "500 g Stör", "500 g Reinanken", "500 g Wallerfilet", "100 g Bückling",
            "4 Anschovis", "1 TL Worcestersauce", "1 TL Worcestershire-Sauce", "1 TL Worchestersauce",
            "8 Goldbuttfilets", "500 g Glattbutt", "500 g Turbot", "500 g Cabillaud", "500 g Solefilets",
            "500 g Bodenseefelchen", "4 Äschen", "500 g Lottefilet", "500 g Roter Thun",
        ],
    )
    fun `Fisch ist`(text: String) {
        val traits = line(text)

        assertTrue(Dislike.FISCH in traits.dislikes)
        assertEquals(DietClass.FISCH, traits.diet)
    }

    @Test
    fun `Sole ist auch die Salzlake, und ein Löffelchen kein Felchen`() {
        assertEquals(DietClass.VEGAN, line("200 g Oliven in Sole").diet)
        assertEquals(DietClass.VEGAN, line("1 Löffelchen Salz").diet)
        assertEquals(DietClass.VEGAN, recipe("Turbo Tomatensugo").diet)
        assertEquals(DietClass.VEGAN, recipe("Glasierte Auberginen Unagi Art").diet)
    }

    @Test
    fun `Worcestersauce ist aus Sardellen - ausser sie ist vegan oder vegetarisch`() {
        assertEquals(DietClass.FISCH, recipe("Chili sin Carne", "1 TL Worcestersauce", "2 Dosen Bohnen").diet)
        assertEquals(DietClass.VEGAN, line("1 TL vegane Worcestersauce").diet)
        assertEquals(DietClass.VEGAN, line("1 TL Worcestersauce (vegan)").diet)
        assertEquals(DietClass.VEGAN, line("1 TL vegetarische Worcestersauce").diet)
        assertTrue(line("1 TL vegane Worcestersauce").dislikes.none { it == Dislike.FISCH })
    }

    // ------------------------------------------------------------------ Fleisch

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["1 Henderl", "1 Gansl (ca. 3 kg)", "4 Ganslkeulen", "1 Martinigansl", "1 Suppenhenne"])
    fun `Gefluegel ist`(text: String) {
        assertTrue(Dislike.POULET in line(text).dislikes)
        assertEquals(DietClass.FLEISCH, line(text).diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "1 Rollschinkli (ca. 1 kg)", "1 Schüfeli", "1 Schäufele", "2 Gnagi", "4 Cervelas", "1 kg Ripperl",
            "1 kg Selchripperl", "100 g Grammeln", "100 g Grieben", "1 Schüblig", "200 g Schwartenmagen",
            "1 kg Schopfbraten", "1 kg Surbraten", "4 Wiener", "2 Paar Frankfurter", "4 Knacker",
        ],
    )
    fun `Schwein ist`(text: String) {
        assertTrue(Dislike.SCHWEIN in line(text).dislikes)
        assertEquals(DietClass.FLEISCH, line(text).diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["1 T-Bone-Steak", "1 Flank Steak", "1 Rib-Eye"])
    fun `Rind ist`(text: String) {
        assertTrue(Dislike.RIND in line(text).dislikes)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "500 g Ghackets", "500 g Ghackts", "500 g Gehacktes halb und halb", "500 g Gehacktes, halb und halb",
            "4 Hamburger", "4 Hamburger-Patties", "4 Burger-Patties", "500 g Meatballs", "500 g Köttbullar",
        ],
    )
    fun `Hackfleisch ist`(text: String) {
        assertEquals(setOf(Dislike.RIND, Dislike.SCHWEIN), line(text).dislikes)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "600 g Voressen", "600 g Ragout", "4 Plätzli", "1 kg Rollbraten", "1 kg Schmorbraten", "1 kg Krustenbraten",
            "800 g Nierstück", "2 Markknochen", "2 Markbeine", "500 g Suppenknochen", "1 l Knochenbrühe",
            "2 dl Wildfond", "500 g Wildragout", "500 g Wildpfeffer", "1 Rehschlegel", "800 g Rehschulter",
            "800 g Gämspfeffer", "500 g Straussenfilet", "1 Päckchen Aspikpulver", "1 Päckchen Sulz",
            "100 g Marshmallows", "100 g Gummibärchen",
        ],
    )
    fun `vom Tier ist`(text: String) {
        assertEquals(DietClass.FLEISCH, line(text).diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 Hamburger-Brötchen", "4 Hamburgerbrötli", "4 Hamburger Buns", "1 Wiener Boden", "200 g Wiener Griessler",
            "100 g Marshmallow Fluff", "4 vegane Burger-Patties", "4 vegetarische Wiener", "1 EL Öl zum Braten",
            "1 EL Bratbutter zum Braten und Bestreichen",
        ],
    )
    fun `kein Fleisch ist`(text: String) {
        assertFalse(line(text).diet == DietClass.FLEISCH)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 Linsenfrikadellen", "4 Gemüse-Frikadellen", "4 Zucchini-Frikadellen", "4 Kichererbsen-Buletten",
            "4 Linsen-Köfte", "4 Gemüseschnitzel", "4 Randenschnitzel", "4 Gemüse-Plätzli", "4 Linsen-Patties",
            "500 g Jackfruit-Gulasch", "1 TL Gyrosgewürz", "1 TL Gyros-Gewürz", "1 TL Kebabgewürz",
            "1 TL Gulaschgewürz", "1 TL Steakgewürz", "1 TL Hähnchengewürz", "1 TL Brathähnchen-Gewürz",
            "750 g Steakhouse-Pommes", "200 g Käseaufschnitt",
        ],
    )
    fun `nach Fleisch heisst bloss`(text: String) {
        val traits = line(text)

        assertTrue(traits.diet == DietClass.VEGAN || traits.diet == DietClass.VEGETARISCH, "${traits.diet}")
        assertTrue(traits.dislikes.none { it in setOf(Dislike.POULET, Dislike.RIND, Dislike.SCHWEIN) })
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 Thonsteaks", "4 Thon-Steaks", "4 Tunfischsteaks", "4 Tuna-Steaks",
            "4 Thunfischsteaks", "4 Heilbuttsteaks",
            "4 Lachskoteletts", "4 Lachssteaks", "4 Fischfrikadellen", "400 g Fischgeschnetzeltes",
        ],
    )
    fun `Fisch ist auch als Steak kein Fleisch`(text: String) {
        assertEquals(DietClass.FISCH, line(text).diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "4 Schnitzel", "4 Steaks", "4 Frikadellen", "500 g Gyros", "500 g Kebabfleisch", "4 Cordons bleus",
            "4 Cordon bleu", "600 g Gulasch", "500 g Geschnetzeltes", "4 Koteletts", "4 Piccata",
        ],
    )
    fun `ohne naehere Angabe ist es Fleisch`(text: String) {
        assertEquals(DietClass.FLEISCH, line(text).diet)
    }

    // ------------------------------------------------------------------ Namen, die lange fehlten

    /** Gefunden an den haeufigsten Woertern der Titel. Vier von fuenf Titeln kommen aus Oesterreich. */
    private val lateFinds = mapOf(
        Intolerance.GLUTEN to """
            250 g Fleckerl; 400 g Spirelli; 250 g Hörnchen; 250 g Hörndl; 250 g Krawättli; 250 g Fregola sarda;
            250 g Cavatelli; 250 g Paccheri; 250 g Conchiglioni; 250 g Mafalde; 250 g Egg Noodles; 250 g Soba;
            500 g Nockerl; 100 g Backerbsen; 100 g Frittaten; 100 g Flädli; 4 Palatschinken; 8 Pfannkuchen; 4 Crêpes;
            12 Blinis; 4 Krapfen; 4 Buchteln; 1 Striezel; 4 Kipferl; 2 Wecken vom Vortag; 4 Schrippen; 2 Mohnsemmerl;
            4 Brezn; 4 Brezen; 4 Bretzeln; 4 Salzstangerl; 2 Kornspitz; 4 Fladen; 4 Dürüm-Fladen; 4 Pide; 1 Lavash;
            4 English Muffins; 200 g Shortbread; 200 g Kleingebäck; 36 Biskotten; 200 g Löffelbisquits;
            1 Bisquitboden; 200 g Savoiardi; 1 Obstkuchenboden; 1 Wiener Boden; 1 Panettone; 150 g Petit Beurre;
            200 g Läckerli; 1 Packung Oblaten; 12 Tartelettes; 12 Torteletts; 4 Pastetli; 12 Mini-Windbeutel;
            4 panierte Schnitzel; 4 Cordons bleus; 12 Chicken Nuggets; 12 Fischstäbchen; 4 EL Röstzwiebeln;
            1 Backmischung; 200 g Kernotto; 100 g 5-Korn-Flocken; 100 g Cornflakes; 3 EL Ovomaltine; 100 g Kräcker;
            100 g Salzstängeli; 1 EL Gluten; 3 EL Soy Sauce; 3 EL Soysauce; 2 EL Shoyu; 3 dl Pils
        """,
        Intolerance.LAKTOSE to """
            150 g Mozzarelline; 150 g Bocconcini; 200 g Zaziki; 200 g Gervais; 200 g Séré; 200 g Blanc battu;
            200 g Brimsen; 100 g Quargel; 100 g Tête de Moine; 100 g Belper Knolle; 100 g L'Etivaz; 200 g Haloumi;
            100 g Formaggini; 400 g Fondue moitié-moitié; 30 g Whey-Protein; 2 dl Nidel; 50 g Anken; 1/8 l Schlag;
            4 Kugeln Eis; 2 dl Holländische Sauce; 250 g QimiQ; 100 g Toblerone; 150 g Petit Beurre; 1 Panettone;
            3 EL Cappuccino-Pulver; 4 Palatschinken; 8 Pfannkuchen; 12 Mini-Windbeutel; 200 g Kürbis-Topfen-Fülle
        """,
        Intolerance.EIER to """
            1 Freilandei; 1 Landei; 1 Bioei; 36 Biskotten; 1 Biskuit; 200 g Löffelbisquits; 200 g Savoiardi;
            1 Tortenboden; 4 EL Tartaresauce; 4 EL Tatarsauce; 4 EL Cocktailsauce; 2 dl Holländische Sauce;
            4 EL Caesar-Dressing; 4 Palatschinken; 8 Pfannkuchen; 4 Crêpes; 100 g Frittaten; 100 g Flädli;
            100 g Backerbsen; 500 g Nockerl; 250 g Egg Noodles; 4 Meringen; 12 Macarons; 12 Schokoküsse; 1 Panettone
        """,
        Intolerance.NUESSE to """
            50 g gesalzene Erdnüssli; 100 g Baumnüssli; 100 g Haselnüssli; 50 g Spanische Nüssli; 100 g Pistaches;
            100 g Pistacchi; 100 g Pinoli; 200 g Läckerli; 100 g Toblerone; 12 Macarons
        """,
        Intolerance.SOJA to "3 EL Soy Sauce; 3 EL Soysauce; 100 g Yuba; 1 EL Doenjang",
        Intolerance.MEERESFRUECHTE to """
            2 EL Oyster Sauce; 2 EL Oystersauce; 500 g Clams; 200 g Langostinos; 100 g Krupuk; 1 TL Trassi;
            1 TL Belacan; 12 Weinbergschnecken
        """,
    )

    private fun split(list: String): List<String> = list.split(';').map { it.trim() }

    @Test
    fun `auch diese Namen verraten, was darin steckt`() {
        val missed = lateFinds.flatMap { (allergen, list) ->
            split(list).filter { allergen !in line(it).allergens }.map { "$allergen: $it" }
        }

        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun `auch diese Namen sind vom Tier`() {
        val fish = """
            2 EL Fish Sauce; 2 EL Nam Pla; 1 TL Anchovypaste; 400 g Merlanfilets; 400 g Rotbarben; 400 g Meeräsche;
            4 Huchenfilets; 400 g Aalfilet; 1 Dose Tonno; 50 g Tobiko
        """
        val meat = """
            4 Saftplätzli; 400 g Gschnetzlets; 1 kg Schulterscherzl; 1 kg Hüferl; 1 kg Suure Mocke; 4 Tournedos;
            1 kg Kümmelbraten; 1 kg Selchkarree; 100 g Hamme; 4 Servelas; 100 g San Daniele; 4 Ćevapi; 4 Adrio;
            1 kg Rehschlögel; 4 Hasenläufe; 8 Medaillons; 4 Rouladen; 1 Glas Bolognese; 250 g QimiQ; 200 g Sülze
        """

        assertEquals(emptyList<String>(), split(fish).filter { line(it).diet != DietClass.FISCH })
        assertEquals(emptyList<String>(), split(meat).filter { line(it).diet != DietClass.FLEISCH })
    }

    @Test
    fun `was nur so klingt wie einer dieser Namen, bleibt frei`() {
        val harmless = """
            2 TL Weinstein-Backpulver; Margarine für ein Backblech; 1 Glas Kürbis-Quitten-Chutney; 4 Maisfladen;
            200 g Rice Noodles; 200 g Oyster Mushrooms; 200 g Reherl; 4 Kartoffelplätzli; 8 Selleriemedaillons;
            500 g Linsen-Bolognese; 200 g gefüllte Pirogen mit Kraut; 8 Gläser zum Einwecken; 2 EL Brathähnchengewürz
        """

        assertEquals(
            emptyList<String>(),
            split(harmless).filter { line(it).run { allergens.isNotEmpty() || diet != DietClass.VEGAN } },
        )
        assertFalse(Intolerance.NUESSE in line("100 g Nüsslisalat").allergens)
        assertFalse(Intolerance.NUESSE in line("4 Rehnüsschen").allergens)
        assertEquals(DietClass.VEGAN, line("100 g Rüebli-Mandel-Mischung").diet)
        // Im Titel steht ein Gericht: Die Palatschinken koennen auch ohne Mehl gemacht sein.
        assertTrue(classifier.classifyTitle("Palatschinken").allergens.isEmpty())
    }

    // ------------------------------------------------------------------ Regeln

    @Test
    fun `der Titel nennt ein Gericht, die Zutatenliste eine Ware`() {
        // Selber gemacht, ohne Nuesse und Kaese: Der Name allein darf das Rezept niemandem verstecken.
        val homemade = recipe("Bärlauchpesto", "100 g Bärlauch", "1 dl Olivenöl", "1 TL Salz")
        val bought = recipe("Schneller Znacht", "400 g Reisnudeln", "4 EL Pesto")

        assertEquals(DietClass.VEGAN, homemade.diet)
        assertTrue(homemade.allergens.isEmpty(), "erkannt wurde ${homemade.allergens}")
        assertEquals(setOf(Intolerance.LAKTOSE, Intolerance.NUESSE), bought.allergens)
        assertEquals(DietClass.FLEISCH, recipe("Sonntagsessen", "600 g Ragout", "1 Zwiebel").diet)
        assertEquals(DietClass.VEGAN, recipe("Pilz-Ragout", "600 g Champignons", "1 Zwiebel").diet)
    }

    @Test
    fun `ein Patty mit Tierangabe ist nur dieses Tier`() {
        assertEquals(setOf(Dislike.POULET), line("4 Poulet-Patties").dislikes)
        assertEquals(setOf(Dislike.RIND), line("4 Burger-Patties vom Rind").dislikes)
        // Im Titel ist ein Hamburger ein Gericht - aus was, sagen die Zutaten.
        assertEquals(DietClass.VEGAN, recipe("Hamburger", "1 Dose Kidneybohnen").diet)
    }

    @Test
    fun `auch die Notiz zu einer Zutat zaehlt`() {
        val noted = Recipe(
            title = "Gericht",
            ingredients = listOf(
                parser.parseLine("200 g Sauce")!!.toIngredient().copy(note = "z. B. Pesto oder Aioli"),
            ),
        )

        assertEquals(
            setOf(Intolerance.LAKTOSE, Intolerance.NUESSE, Intolerance.EIER),
            classifier.classify(noted).allergens,
        )
    }

    @Test
    fun `in Sojasauce mariniert bleibt Poulet Poulet`() {
        val spiesse = line("500 g Pouletbrust, in Sojasauce mariniert")

        assertEquals(DietClass.FLEISCH, spiesse.diet)
        assertEquals(setOf(Dislike.POULET), spiesse.dislikes)
        // Ersatz aus Soja ist weiterhin keiner vom Tier.
        assertEquals(DietClass.VEGAN, line("250 g Soja-Geschnetzeltes").diet)
        assertEquals(DietClass.VEGAN, line("250 g Sojahack").diet)
    }

    @Test
    fun `ein Gericht nach Fleischart ist im Titel nur aus Fleisch, wenn nichts anderes davorsteht`() {
        fun diet(title: String) = classifier.classifyTitle(title).diet

        listOf(
            "Zucchini-Piccata",
            "Linsenfrikadellen",
            "Blumenkohl-Shawarma",
            "Gemüsekebab",
            "Pilz-Gyros",
            "Eierschwammerlgulasch",
            "Wurzelgemüsegulasch",
            "Rotkrautsteaks",
        ).forEach {
            assertEquals(DietClass.VEGAN, diet(it), it)
        }
        assertEquals(DietClass.FISCH, diet("Fischfrikadellen mit Dip"))
        assertEquals(DietClass.FISCH, diet("Heilbuttsteak auf Gemüse"))
        assertEquals(DietClass.FLEISCH, diet("Paprikagulasch"))
        // Das eine Gericht macht das andere nicht fleischlos.
        assertEquals(DietClass.FLEISCH, diet("Linsenfrikadellen und Steak vom Grill"))
        assertEquals(DietClass.FLEISCH, diet("Steak mit Gyros-Gewürz"))
    }

    // ------------------------------------------------------------------ mehreres in einer Zeile

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "100 g Butter oder vegane Margarine", "2 dl Milch (oder pflanzliche Alternative)",
            "2 dl Rahm oder Rahmersatz", "2 dl Milch oder laktosefreie Milch", "2 dl Rahm (ev. laktosefrei)",
            "2 dl Milch, wahlweise laktosefrei", "2 dl Milch, bei Bedarf laktosefrei",
            "2 dl Milch (laktosefrei oder normal)", "2 dl Rahm bzw. veganer Rahm", "2 dl Milch / pflanzliche Milch",
            "100 g Butter o. vegane Butter", "2 dl Rahm, veganer Rahm",
            "50 g Butter, für die vegane Variante Margarine", "50 g Parmesan (für Veganer: Hefeflocken)",
            "50 g Butter vegan: Margarine", "50 g Butter (vegane Butter geht auch)", "200 g Feta (auch vegan möglich)",
            "50 g Butter und pflanzliches Öl", "50 g Butter mit pflanzlichem Öl", "100 g Halloumi, Tofu oder Seitan",
        ],
    )
    fun `Milch bleibt Milch, auch wenn ein Ersatz danebensteht`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.LAKTOSE in traits.allergens)
        assertEquals(DietClass.VEGETARISCH, traits.diet)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "2 Eier (oder Eiersatz)", "1 Ei oder Ei-Ersatz", "2 Eier / Eiersatz", "2 Eier oder pflanzliche Alternative",
            "2 Eier (vegan: 2 EL Leinsamen)", "2 Eier (für vegane Variante: Apfelmus)", "2 Eier und Zuckerersatz",
            "1 EL Zuckerersatz, 2 Eidotter",
        ],
    )
    fun `ein Ei bleibt ein Ei, auch wenn ein Ersatz danebensteht`(text: String) {
        val traits = line(text)

        assertTrue(Intolerance.EIER in traits.allergens)
        assertEquals(DietClass.VEGETARISCH, traits.diet)
    }

    @Test
    fun `Fleisch, Fisch und Mehl bleiben es, auch wenn ein Ersatz danebensteht`() {
        listOf(
            "400 g Poulet oder Tofu",
            "400 g Hackfleisch (oder veganes Hack)",
            "400 g Poulet, Tofu oder Seitan",
            "100 g Speckwürfeli (vegetarisch: weglassen)",
            "400 g Pouletbrust in Soja-Marinade",
        ).forEach { assertEquals(DietClass.FLEISCH, line(it).diet, it) }
        listOf("200 g Lachs oder Tofu", "2 EL Fischsauce oder vegetarische Fischsauce", "200 g Crevetten (oder Tofu)")
            .forEach { assertEquals(DietClass.FISCH, line(it).diet, it) }
        assertTrue(Intolerance.GLUTEN in line("200 g Mehl, glutenfrei oder normal").allergens)
        // Auch was hinter dem Komma als Notiz steht.
        assertEquals(DietClass.FLEISCH, line("200 g Gemüse, fein gehackt, mit Tofu oder Speck").diet)
        // Welches Tier im Hackfleisch ist, sagt die Klammer - aber nicht das Poulet, das es statt seiner tut.
        assertEquals(setOf(Dislike.RIND, Dislike.LAMM), line("400 g Hackfleisch (Rind oder Lamm)").dislikes)
        assertEquals(
            setOf(Dislike.RIND, Dislike.SCHWEIN, Dislike.POULET),
            line("400 g Hackfleisch oder Poulet").dislikes,
        )
    }

    @Test
    fun `neben echtem Fleisch zaehlt auch, was nur die Zubereitung nennt`() {
        fun dislikes(vararg lines: String) = classifier
            .classify(
                Recipe(
                    title = "Pfanne",
                    ingredients = lines.map { parser.parseLine(it)!!.toIngredient() },
                    instructions = "Zuerst den Speck anbraten.",
                ),
            ).dislikes

        assertTrue(Dislike.SCHWEIN in dislikes("400 g Poulet oder Tofu"))
        assertFalse(Dislike.SCHWEIN in dislikes("400 g Tofu"))
    }

    @Test
    fun `ein Vermerk, der fuer die ganze Zeile gilt, gilt weiterhin`() {
        listOf(
            "100 g vegane Butter (z.B. Alsan oder Naturli)",
            "200 g Käse, vegan",
            "2 dl Kokosmilch oder Kokosrahm",
            "2 dl Hafermilch (Hafer- oder Mandelmilch)",
            "300 g vegane Würstchen, in Scheiben",
            "2 EL Ei-Ersatz für 2 Portionen",
            "2 dl Sojarahm, 17 % Fett",
        ).forEach { assertEquals(DietClass.VEGAN, line(it).diet, it) }
        listOf("2 dl Milch (laktosefrei) oder Hafermilch", "2 dl Sahne (laktosefrei oder pflanzlich)")
            .forEach { assertFalse(Intolerance.LAKTOSE in line(it).allergens, it) }
        listOf("250 g Nudeln (glutenfreie Spaghetti)", "250 g glutenfreie Nudeln oder Reis")
            .forEach { assertFalse(Intolerance.GLUTEN in line(it).allergens, it) }
        assertTrue(Intolerance.EIER !in line("250 g Hartweizennudeln (ohne Ei oder Milch)").allergens)
    }

    @Test
    fun `was ausdruecklich fehlt, zaehlt nicht`() {
        fun allergens(title: String) = classifier.classifyTitle(title).allergens

        assertTrue(allergens("Tiramisu ohne Ei").isEmpty())
        assertTrue(allergens("Pfannkuchen ohne Ei und Milch").isEmpty())
        assertTrue(allergens("Brownies ohne Nüsse").isEmpty())
        assertTrue(allergens("Brot ohne Mehl und Hefe") == setOf(Intolerance.GLUTEN), "Brot bleibt Brot")
        assertEquals(setOf(Intolerance.LAKTOSE), allergens("Kuchen ohne Backen und mit Quark"))
        assertEquals(setOf(Intolerance.LAKTOSE), allergens("Quarktorte ohne Boden"))
        assertFalse(Intolerance.EIER in line("250 g Hartweizennudeln (ohne Ei)").allergens)
        assertFalse(Intolerance.LAKTOSE in line("50 g Margarine (statt Butter)").allergens)
        assertTrue(Intolerance.LAKTOSE in line("50 g Butter (statt Margarine)").allergens)
        assertEquals(DietClass.FLEISCH, line("500 g Pouletbrust ohne Haut und Knochen").diet)
        assertFalse(Dislike.KNOBLAUCH in classifier.classifyTitle("Suppe ohne Knoblauch").dislikes)
        // Auch das eigene Stichwort versteckt nicht, was fehlt.
        val traits = classifier.classifyTitle("Kartoffelsalat ohne Rosinen")
        assertTrue(DietaryFilter(customDislikes = listOf("Rosinen")).allows(traits))
    }

    @Test
    fun `glutenfrei und laktosefrei im Namen gelten`() {
        assertTrue(classifier.classifyTitle("Glutenfreies Laugen-Knoblauchbrot").allergens.isEmpty())
        assertTrue(classifier.classifyTitle("Brot mit Hirsemehl, glutenfrei").allergens.isEmpty())
        // Der Titel verspricht es, die Zutaten widersprechen: Dann gelten die Zutaten.
        assertEquals(setOf(Intolerance.GLUTEN), recipe("Glutenfreies Brot", "500 g Weizenmehl").allergens)
        // "Fuer die glutenfreie Variante" macht das Mehl davor nicht glutenfrei.
        assertEquals(setOf(Intolerance.GLUTEN), line("200 g Mehl, für die glutenfreie Variante Maizena").allergens)

        val milk = line("2 dl laktosefreie Milch")
        assertTrue(milk.allergens.isEmpty())
        assertEquals(DietClass.VEGETARISCH, milk.diet)
        assertEquals(setOf(Intolerance.LAKTOSE), recipe("Gericht", "2 dl laktosefreie Milch", "50 g Butter").allergens)
    }

    @Test
    fun `vegan ausgeschrieben ist weder Ei noch Milch`() {
        listOf("Vegane Mayonnaise", "Veganes Rührei", "Veganes Omelett", "Vegane Glace", "Veganer Käse").forEach {
            val traits = classifier.classifyTitle(it)
            assertEquals(DietClass.VEGAN, traits.diet, it)
            assertTrue(traits.allergens.none { a -> a == Intolerance.EIER || a == Intolerance.LAKTOSE }, it)
        }
        listOf("2 EL Ei-Ersatz", "2 EL Eiersatz", "2 dl Pflanzenmilch", "2 dl Pflanzensahne").forEach {
            assertEquals(DietClass.VEGAN, line(it).diet, it)
        }
    }

    @Test
    fun `der hochdeutsche Name ersetzt den Schweizer, nicht was davorsteht`() {
        // "Rahm" heisst fuer die App auch "Sahne" - der vegane ist darum trotzdem vegan.
        assertEquals(DietClass.VEGAN, line("2 dl veganer Rahm").diet)
        assertEquals(DietClass.VEGAN, line("2 EL Ei-Ersatz für 2 Eier").diet)
        assertTrue(line("2 dl laktosefreier Rahm").allergens.isEmpty())
        assertTrue(line("250 g glutenfreie Teigwaren").allergens.isEmpty())
        assertEquals(setOf(Intolerance.GLUTEN), line("250 g Hartweizennudeln ohne Eier").allergens)
        // Nennt die Zeile beides, zaehlt beides.
        assertTrue(Intolerance.LAKTOSE in line("2 dl Rahm oder veganer Rahm").allergens)
        assertTrue(Intolerance.GLUTEN in line("250 g Teigwaren").allergens)
        assertEquals(setOf(Dislike.RIND, Dislike.SCHWEIN), line("400 g Gehacktes").dislikes)
    }

    // ------------------------------------------------------------------ Franzoesisch und Italienisch

    @Test
    fun `ein nicht uebersetztes Rezept gilt nicht als frei von allem`() {
        listOf(
            "100 g de noix",
            "50 g de noisettes",
            "noix de cajou",
            "100 g d'amandes",
            "50 g di noci",
            "80 g mandorle",
        ).forEach { assertTrue(Intolerance.NUESSE in line(it).allergens, it) }
        listOf("20 cl de lait", "50 g de beurre", "2 yaourts", "1 l di latte", "100 g di burro", "2 dl di panna")
            .forEach { assertTrue(Intolerance.LAKTOSE in line(it).allergens, it) }
        listOf("3 œufs", "2 uova", "3 tuorli").forEach { assertTrue(Intolerance.EIER in line(it).allergens, it) }
        listOf("250 g de farine", "400 g de pâtes", "200 g di farina 00", "100 g di pangrattato", "farine de blé")
            .forEach { assertTrue(Intolerance.GLUTEN in line(it).allergens, it) }
        listOf("500 g de moules", "300 g di gamberi")
            .forEach { assertTrue(Intolerance.MEERESFRUECHTE in line(it).allergens, it) }
        listOf("4 tranches de saumon", "400 g di merluzzo").forEach { assertEquals(DietClass.FISCH, line(it).diet, it) }
        listOf("500 g de viande hachée", "1 magret de canard", "300 g di manzo", "4 côtes de porc", "500 g di carne")
            .forEach { assertEquals(DietClass.FLEISCH, line(it).diet, it) }
    }

    @Test
    fun `Muskatnuss, Kokosmilch und Reismehl sind auch dort keine Nuss, keine Milch und kein Gluten`() {
        listOf(
            "1 pincée de noix de muscade",
            "100 g de noix de coco",
            "20 cl de lait de coco",
            "200 g de farine de riz",
            "noce moscata",
            "200 ml di latte di cocco",
            "150 g di farina di riso",
            "200 g di grano saraceno",
        ).forEach {
            assertEquals(emptySet<Intolerance>(), line(it).allergens, it)
            assertEquals(DietClass.VEGAN, line(it).diet, it)
        }
        assertEquals(DietClass.VEGAN, recipe("Chili sin Carne").diet)
        assertEquals(DietClass.FLEISCH, recipe("Chili con Carne").diet)
        // Rillettes gibt es auch aus Forellen.
        assertEquals(DietClass.FISCH, recipe("Forellen-Rillettes").diet)
        assertEquals(DietClass.FLEISCH, line("150 g de rillettes").diet)
        assertFalse(Intolerance.GLUTEN in recipe("Fond de Gibier").allergens)
    }

    // ------------------------------------------------------------------ an echten Seiten gefunden

    @Test
    fun `was auf echten Seiten stand und niemand erkannte`() {
        assertTrue(Intolerance.MEERESFRUECHTE in line("400 g küchenfertige Kalmarringe").allergens)
        listOf("4 Salsicce ticinesi", "1.5 kg Schopf (mit Schwarte)").forEach {
            assertTrue(Dislike.SCHWEIN in line(it).dislikes, it)
            assertEquals(DietClass.FLEISCH, line(it).diet, it)
        }
        listOf(
            "2 Becher Activia",
            "4 Fruchtzwerge",
            "200 g Kefalotiri",
            "50 g Montello",
            "1 Rosette Mönchskopf",
            "100 g Luftschokolade",
            "2 Kugeln Vanilla Ice Cream",
        ).forEach { assertTrue(Intolerance.LAKTOSE in line(it).allergens, it) }
        listOf("250 g Frischteigwaren", "1 TL Backmalz", "2 EL Brösmeli").forEach {
            assertTrue(Intolerance.GLUTEN in line(it).allergens, it)
        }
        listOf("8 Caramels", "1 TL Aromat").forEach { assertTrue(Intolerance.LAKTOSE in line(it).allergens, it) }
        listOf("2 Filets mignons", "400 g Minifilets", "2 Ringeltauben", "1 kg Schulter").forEach {
            assertEquals(DietClass.FLEISCH, line(it).diet, it)
        }
        assertEquals(DietClass.FISCH, line("4 Sardelenfilets").diet)
    }

    @Test
    fun `was nur so klingt, bleibt frei`() {
        listOf("1 EL Fett für das Waffeleisen", "250 g Linsenteigwaren", "250 g Reisteigwaren").forEach {
            assertFalse(Intolerance.GLUTEN in line(it).allergens, it)
        }
        assertFalse(Intolerance.LAKTOSE in line("1 TL Cream of Tartar").allergens)
        assertEquals(DietClass.VEGAN, line("1 TL Cream of Tartar").diet)
        assertEquals(DietClass.VEGAN, line("600 g Plant based Gehacktes").diet)
        assertEquals(DietClass.VEGAN, line("200 g vegane Wurst").diet)
    }

    // ------------------------------------------------------------------ wofuer etwas gedacht ist

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "2 EL Öl für die Pancakes", "Rapsöl, für die Crêpes", "Für die Bolognese",
            "200 g Linsen für die Bolognese", "200 g Seitling für das Gyros", "1 EL Gewürzmischung für Gyros",
            "1 EL Öl für die Kartoffel-Pancakes und die Pfanne", "3 EL Kokosöl (für die Plätzli)",
        ],
    )
    fun `wofuer eine Zutat gedacht ist, steckt nicht darin`(text: String) {
        assertEquals(DietClass.VEGAN, line(text).diet)
        assertEquals(emptySet<Intolerance>(), line(text).allergens)
    }

    @Test
    fun `was sonst hinter dem Fuer steht, zaehlt weiterhin`() {
        assertEquals(DietClass.VEGAN, line("200 g Tofu für das Gyros").diet)
        assertTrue(Intolerance.LAKTOSE in line("Für das Topping: 100 g Nutella").allergens)
        assertTrue(Intolerance.EIER in line("2 Eier (für vegane Variante: Apfelmus)").allergens)
        assertEquals(DietClass.FLEISCH, line("Für die Bolognese: 500 g Hackfleisch").diet)
        assertEquals(DietClass.FLEISCH, line("500 g Hackfleisch für die Bolognese").diet)
        assertTrue(Intolerance.LAKTOSE in line("50 g Butter für die Pancakes").allergens)
        // Was fertig gekauft wird, ist, wonach es heisst.
        assertTrue(Intolerance.GLUTEN in line("1 Backmischung für Pancakes").allergens)
        assertTrue(Intolerance.EIER in line("1 Fertigmischung für Pancakes").allergens)
        assertTrue(Intolerance.GLUTEN in line("1 Rolle Teig für Crêpes").allergens)
    }

    @Test
    fun `ein Rentier aus Guetzliteig ist kein Fleisch, und Nuesslisalat keine Nuss`() {
        listOf("Rentier Guetzli", "Weihnachtlicher Rentiertoast", "Rentiere aus Sirupteig", "Känguru Kekse").forEach {
            assertFalse(recipe(it).diet == DietClass.FLEISCH, it)
        }
        assertEquals(DietClass.FLEISCH, recipe("Rentierbraten mit Hagebuttensauce").diet)
        assertEquals(DietClass.FLEISCH, recipe("Känguru in Senfsauce").diet)
        assertEquals(DietClass.FLEISCH, line("400 g Rentierfilet").diet)
        assertEquals(DietClass.FLEISCH, line("400 g Känguru").diet)
        assertFalse(Intolerance.NUESSE in line("100 g Nüssli-Salat").allergens)
        assertFalse(Intolerance.NUESSE in line("100 g Nüsslisalat").allergens)
        assertTrue(Intolerance.NUESSE in line("100 g Nüssli").allergens)
    }

    @Test
    fun `Pizza Frutti di Mare steht schon im Titel`() {
        assertTrue(Intolerance.MEERESFRUECHTE in classifier.classifyTitle("Pizza Frutti di Mare").allergens)
        assertTrue(classifier.classifyTitle("Tutti Frutti").allergens.isEmpty())
    }
}
