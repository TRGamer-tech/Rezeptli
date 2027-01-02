package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientCategory
import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.nutrition.Food
import ch.rezeptli.app.domain.nutrition.FoodTable
import ch.rezeptli.app.domain.nutrition.NutritionEstimator
import ch.rezeptli.app.domain.shopping.UnitConverter
import ch.rezeptli.app.domain.shopping.UnitConverter.dimension
import ch.rezeptli.app.domain.shopping.UnitDimension
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.round

/** Eine Packung, wie man sie im Regal kauft. */
data class Pack(
    val label: String,
    /** Inhalt in Gramm, Millilitern oder Stueck. */
    val size: Double,
    val price: Double,
)

/** Was auf dem Einkaufszettel steht: wie viele Packungen von welcher Sorte, zu welchem Preis. */
data class PackChoice(
    val packs: Int,
    val pack: Pack,
) {
    val total: Double get() = round(packs * pack.price * CENTS) / CENTS
    val text: String get() = if (packs == 1) pack.label else "$packs × ${pack.label}"

    private companion object {
        const val CENTS = 100.0
    }
}

/**
 * Richtpreise und Packungsgroessen.
 *
 * Das sind Schaetzwerte fuer die Schweiz (Stand 2026, Niveau Migros/Coop), keine Live-Preise:
 * Die App fragt kein Geschaeft ab. Ein Faktor verschiebt das Niveau je Land und Laden -
 * siehe `UserProfile.priceFactor`. Die Oberflaeche zeigt alle Summen deshalb mit "ca.".
 */
object PriceCatalog {
    /**
     * Rechnet eine Zutat in die Packungen um, die man dafuer kaufen muss.
     *
     * [factor] ist der Aufschlag auf die Schweizer Richtpreise: Preisniveau des Landes mal
     * Niveau des Hauptladens.
     */
    fun choose(item: ShoppingItem, factor: Double = 1.0): PackChoice = needOf(item).choice(factor)

    /**
     * Der Anteil einer Packung, den dieser Posten verbraucht - fuer den Preis einer einzelnen Mahlzeit.
     *
     * Ganze Packungen zaehlen erst im Wocheneinkauf; eine einzelne Mahlzeit bezahlt nur, was sie isst.
     */
    fun fractionalCost(item: ShoppingItem, factor: Double = 1.0): Double {
        val need = needOf(item)
        val choice = need.choice(factor)
        return choice.pack.price * (need.packs ?: MIN_SHARE).coerceIn(MIN_SHARE, choice.packs.toDouble())
    }

    private class Need(
        val spec: PackSpec,
        /** So viele Packungen braucht es, auch angebrochene - `null`, wenn es sich nicht sagen laesst. */
        val packs: Double?,
    ) {
        fun choice(factor: Double) = PackChoice(
            packs = packs?.let { ceil(it - TOLERANCE).toInt() }?.coerceAtLeast(1) ?: 1,
            pack = Pack(spec.label, spec.size, round(spec.price * factor * CENTS) / CENTS),
        )
    }

    private fun needOf(item: ShoppingItem): Need {
        val known = known(item)
        val pack = packOf(item, known)
        val amount = item.amount?.takeIf { it > 0.0 } ?: return Need(pack, packs = null)
        val needed = when {
            // "3 Dosen Kokosmilch" sind drei Packungen - egal, wie viel in einer steckt.
            item.unit.isPack || known.namesPack(pack) -> amount * pack.size
            item.unit == IngredientUnit.BUND && pack.isBunch -> amount * pack.size
            pack.soldWhole && item.unit.dimension == UnitDimension.COUNT -> amount * pack.size
            pack.isCounted -> piecesOf(amount, item.unit, known, pack)
            else -> gramsOf(amount, item.unit, known)
        }
        return Need(pack, needed?.let { it / pack.size })
    }

    /** Was ueber eine Zutat feststeht, egal wie viel davon gebraucht wird. */
    private class Known(
        val words: List<String>,
        val pack: PackSpec?,
        /** Aus der Naehrwerttabelle: was ein Stueck, ein Bund, ein Loeffel davon wiegt. */
        val food: Food?,
    ) {
        /** Nur das eine Wort - "gewürfelte Paprika" ist Gemuese. */
        val isPaprika: Boolean get() = words.singleOrNull() == "paprika"

        /**
         * "1 Becher Rahm", "1 Tube Senf": Was der Zutatenparser nicht als Einheit kennt, steht vorn im
         * Namen. Nur beim Glas ist es nicht immer eine Packung - "1 Glas Milch" ist zum Trinken.
         */
        fun namesPack(pack: PackSpec): Boolean {
            val first = words.first()
            return words.size > 1 &&
                first in CONTAINERS &&
                !(first in GLASSES && pack.dimension == UnitDimension.VOLUME)
        }
    }

    /**
     * Dieselben Zutaten kommen in jedem Plan dutzendfach vor, und beim Bauen wird jede mehrmals
     * bewertet - nachgeschlagen wird sie einmal.
     */
    private val seen = ConcurrentHashMap<String, Known>()

    private fun known(item: ShoppingItem): Known = seen[item.name] ?: run {
        if (seen.size > MAX_SEEN) seen.clear()
        val name = IngredientNameNormalizer.normalize(item.name)
        val words = name.split(' ')
        Known(
            words = words,
            // Der Vergleichsname kennt das hochdeutsche Wort: Was hier "Gehacktes" heisst, steht dort als Hackfleisch.
            pack = PACKS.find(name) ?: PACKS.find(IngredientNameNormalizer.normalize(item.matchKey)),
            food = FoodTable.find(words),
        ).also { seen[item.name] = it }
    }

    private fun packOf(item: ShoppingItem, known: Known): PackSpec {
        val pack = known.pack ?: defaultPack(item.category, item.unit.dimension)
        return when {
            // "1 Dose Tomaten" sind keine frischen.
            item.unit == IngredientUnit.DOSE && !pack.label.startsWith("Dose") -> CAN
            // Ein Teeloeffel Thymian kommt aus dem Glas, ein Bund davon nicht.
            item.unit == IngredientUnit.BUND && pack === SPICE -> HERBS
            // "2 Paprika" sind Peperoni, "1 TL Paprika" ist Pulver - und "Salz, Pfeffer, Paprika" auch.
            known.isPaprika && (item.amount == null || item.unit in SPOONFULS) -> SPICE
            else -> pack
        }
    }

    /** Zaehlt um, was als Stueck oder Bund verkauft wird - auch "200 g Paprika" sind ganze Peperoni. */
    private fun piecesOf(amount: Double, unit: IngredientUnit, known: Known, pack: PackSpec): Double? {
        // Gebraucht werden Zehen, gekauft wird die Knolle - ob die Zehe als Einheit dasteht oder im Namen.
        if (unit == IngredientUnit.ZEHE || known.words.any { it.contains("zehe") }) return amount / CLOVES_PER_BULB

        val one = if (pack.isBunch) known.food?.bunch ?: BUNCH else known.food?.piece
        return when {
            one == null -> amount.takeIf { unit.dimension == UnitDimension.COUNT }
            else -> gramsOf(amount, unit, known)?.let { it / one }
        }
    }

    /** Gramm oder Milliliter - fuer den Einkauf ist das dasselbe. */
    private fun gramsOf(amount: Double, unit: IngredientUnit, known: Known): Double? = when (unit.dimension) {
        UnitDimension.MASS, UnitDimension.VOLUME -> UnitConverter.toBase(amount, unit)
        else -> known.food?.let { NutritionEstimator.gramsOf(amount, unit, it, known.words.first()) } ?: when {
            unit.dimension == UnitDimension.SPOON -> UnitConverter.toBase(amount, unit) * TEASPOON
            unit == IngredientUnit.TASSE || unit == IngredientUnit.CUP -> amount * CUP
            else -> null
        }
    }

    /** Einheiten, die selbst schon eine Packung sind. */
    private val IngredientUnit.isPack: Boolean
        get() = this == IngredientUnit.DOSE || this == IngredientUnit.PACKUNG

    private val CONTAINERS = setOf(
        "glas",
        "glaeser",
        "flasche",
        "flaschen",
        "beutel",
        "tube",
        "tuben",
        "becher",
        "paket",
        "pakete",
        "paeckli",
        "pack",
        "rolle",
        "rollen",
        "schale",
        "schalen",
        "netz",
    )
    private val GLASSES = setOf("glas", "glaeser")
    private val SPOONFULS = setOf(
        IngredientUnit.ESSLOEFFEL,
        IngredientUnit.TEELOEFFEL,
        IngredientUnit.KAFFEELOEFFEL,
        IngredientUnit.MESSERSPITZE,
        IngredientUnit.PRISE,
    )

    private class Rule(
        val pack: PackSpec,
        val keywords: List<String>,
    )

    private class PackSpec(
        val label: String,
        val size: Double,
        val price: Double,
        val dimension: UnitDimension,
        /** Ein Teig, ein Mozzarella, ein Kuerbis: Das Stueck ist die Packung, egal, was es genau wiegt. */
        val soldWhole: Boolean = false,
    ) {
        val isCounted: Boolean get() = dimension == UnitDimension.COUNT
        val isBunch: Boolean get() = label == "Bund"
    }

    private fun mass(label: String, grams: Double, price: Double, soldWhole: Boolean = false) =
        PackSpec(label, grams, price, UnitDimension.MASS, soldWhole)

    private fun volume(label: String, ml: Double, price: Double) = PackSpec(label, ml, price, UnitDimension.VOLUME)

    private fun count(label: String, pieces: Double, price: Double) =
        PackSpec(label, pieces, price, UnitDimension.COUNT)

    /** Was die Liste unten nicht kennt, bekommt die uebliche Packung seiner Warengruppe. */
    private fun defaultPack(category: IngredientCategory, dimension: UnitDimension): PackSpec = when {
        category == IngredientCategory.GEWUERZE_KRAEUTER -> SPICE
        dimension == UnitDimension.COUNT || dimension == UnitDimension.DISCRETE ->
            count("Stück", 1.0, CATEGORY_PIECE[category] ?: 0.9)
        dimension == UnitDimension.VOLUME -> volume("5 dl", 500.0, 2.2)
        else -> when (category) {
            IngredientCategory.GEMUESE -> mass("500 g", 500.0, 2.4)
            IngredientCategory.FRUECHTE -> mass("500 g", 500.0, 3.2)
            IngredientCategory.MILCHPRODUKTE -> mass("200 g", 200.0, 3.2)
            IngredientCategory.FLEISCH_FISCH -> mass("400 g", 400.0, 8.9)
            IngredientCategory.TEIGWAREN_GETREIDE -> mass("500 g", 500.0, 2.1)
            IngredientCategory.KONSERVEN_SAUCEN -> mass("400 g", 400.0, 1.6)
            IngredientCategory.BACKEN_SUESSES -> mass("250 g", 250.0, 2.6)
            IngredientCategory.TIEFKUEHL -> mass("500 g", 500.0, 4.2)
            IngredientCategory.GETRAENKE -> volume("1 l", 1000.0, 2.0)
            else -> mass("250 g", 250.0, 2.9)
        }
    }

    private val CATEGORY_PIECE = mapOf(
        IngredientCategory.GEMUESE to 0.8,
        IngredientCategory.FRUECHTE to 0.7,
        IngredientCategory.MILCHPRODUKTE to 2.2,
        IngredientCategory.FLEISCH_FISCH to 4.5,
        IngredientCategory.KONSERVEN_SAUCEN to 1.5,
    )

    private val SPICE = mass("Glas", 40.0, 2.9)
    private val HERBS = count("Bund", 1.0, 1.9)
    private val CAN = mass("Dose 400 g", 400.0, 1.8)

    private fun rule(pack: PackSpec, keywords: String) = Rule(pack, keywords.split(',').map { it.trim() })

    /**
     * Stichwoerter und ihre Packung. Die Reihenfolge ist gleichgueltig - es gewinnt das genaueste
     * Stichwort, siehe [PackFinder].
     */
    private val RULES: List<Rule> = listOf(
        // Oel, Essig, Saucen
        rule(volume("5 dl", 500.0, 7.9), "olivenöl"),
        rule(volume("2.5 dl", 250.0, 4.9), "sesamöl"),
        rule(mass("Glas 300 g", 300.0, 5.2), "kokosöl, kokosfett"),
        rule(volume("1 l", 1000.0, 4.2), "öl"),
        rule(volume("5 dl", 500.0, 2.3), "essig, balsamico, aceto"),
        rule(volume("2 dl", 200.0, 2.9), "sojasauce, sojasosse"),
        rule(volume("Flasche 2.5 dl", 250.0, 2.9), "sauce, sosse, dressing"),
        rule(mass("Flasche 500 g", 500.0, 2.9), "ketchup"),
        rule(mass("Tube 250 g", 250.0, 2.6), "mayonnaise, mayo"),
        rule(mass("Tube 200 g", 200.0, 1.6), "senf"),
        rule(mass("Glas 190 g", 190.0, 3.2), "pesto"),
        rule(mass("Glas 100 g", 100.0, 3.3), "currypaste, curry paste, misopaste, harissa, sambal oelek, sambal"),
        rule(mass("Glas 350 g", 350.0, 4.5), "erdnussbutter, erdnussmus, mandelmus, tahini, tahin, sesampaste"),
        rule(mass("Glas 200 g", 200.0, 3.2), "olive"),
        rule(mass("Glas 100 g", 100.0, 2.4), "kapern, kaper"),
        rule(mass("Glas 290 g", 290.0, 2.9), "essiggurke, cornichon, gewürzgurke, salzgurke"),
        // Ein Wuerfel gibt einen halben Liter - gerechnet wird mit der fertigen Bouillon.
        rule(
            volume("Würfel-Packung", 6000.0, 2.9),
            "bouillon, brühe, bouillonwürfel, brühwürfel, suppenwürfel, bouillonpulver",
        ),
        rule(volume("Glas 4 dl", 400.0, 4.5), "fond"),
        // Aus der Dose, aus der Tube
        rule(volume("Dose 4 dl", 400.0, 1.9), "kokosmilch, kokosnussmilch, kokoscreme"),
        rule(volume("Packung 7 dl", 700.0, 2.2), "passata, tomatensauce, tomatensosse, sugo, passierte tomaten"),
        rule(mass("Tube 200 g", 200.0, 1.8), "tomatenmark, tomatenpüree, tomatenkonzentrat"),
        rule(
            mass("Dose 400 g", 400.0, 1.3),
            "pelati, dosentomate, gehackte tomaten, geschälte tomaten, stückige tomaten, tomaten stückig",
        ),
        rule(mass("Glas 280 g", 280.0, 4.5), "getrocknete tomaten, dörrtomate"),
        rule(mass("Dose 400 g", 400.0, 1.4), "kichererbse, bohne, bohnenkerne"),
        rule(mass("Dose 280 g", 280.0, 1.6), "mais, zuckermais, maiskörner"),
        rule(mass("Dose 150 g", 150.0, 2.1), "thunfisch, thon"),
        rule(mass("Dose 50 g", 50.0, 2.6), "sardelle, sardellenfilet, anchovis"),
        // Milch, Kaese, Eier
        rule(volume("1 l", 1000.0, 1.7), "milch"),
        rule(volume("5 dl", 500.0, 1.6), "buttermilch"),
        rule(volume("1 l", 1000.0, 2.6), "sojamilch, hafermilch, mandelmilch, reismilch, sojadrink, haferdrink, drink"),
        rule(mass("Tube 300 g", 300.0, 2.9), "kondensmilch"),
        rule(volume("2.5 dl", 250.0, 2.2), "rahm, sahne, obers"),
        rule(
            mass("200 g", 200.0, 1.9),
            "sauerrahm, saure sahne, saurer halbrahm, crème fraîche, schmand, hüttenkäse, cottage cheese",
        ),
        rule(mass("180 g", 180.0, 0.9), "joghurt, jogurt, yoghurt, skyr"),
        rule(mass("500 g", 500.0, 3.2), "quark, topfen"),
        rule(mass("250 g", 250.0, 2.9), "mascarpone, ricotta"),
        rule(mass("200 g", 200.0, 2.6), "frischkäse, philadelphia"),
        rule(mass("250 g", 250.0, 3.6), "butter"),
        rule(mass("250 g", 250.0, 2.4), "margarine"),
        rule(mass("150 g", 150.0, 1.5, soldWhole = true), "mozzarella, burrata"),
        rule(mass("100 g", 100.0, 3.1), "parmesan, sbrinz, gruyère, greyerzer, pecorino, grana padano, reibkäse"),
        rule(mass("200 g", 200.0, 3.3), "feta, fetakäse, ziegenkäse, schafskäse, hirtenkäse"),
        rule(mass("200 g", 200.0, 4.5, soldWhole = true), "halloumi, grillkäse"),
        rule(mass("400 g", 400.0, 8.9), "fondue, fonduekäse, raclette, raclettekäse"),
        rule(
            mass("200 g", 200.0, 4.2),
            "käse, emmentaler, appenzeller, tilsiter, cheddar, gouda, brie, camembert, gorgonzola",
        ),
        rule(count("6 Eier", 6.0, 3.1), "ei, eier, eigelb, eiweiss, eidotter, eischnee"),
        // Gemuese
        rule(mass("1 kg", 1000.0, 3.2), "zwiebel"),
        rule(mass("250 g", 250.0, 2.6), "schalotte"),
        rule(HERBS, "frühlingszwiebel, bundzwiebel, lauchzwiebel, radieschen"),
        // Anders als ein Bund Kraeuter wiegt dieser ein Pfund - "300 g Suppengemüse" sind nicht deren zehn.
        rule(mass("Bund", 500.0, 2.9), "suppengrün, suppengemüse"),
        rule(mass("500 g", 500.0, 2.4), "petersilienwurzel, petersilwurzel, peterliwurzel"),
        rule(mass("100 g", 100.0, 1.9), "röstzwiebel"),
        rule(count("Knolle", 1.0, 0.8), "knoblauch, knobli"),
        rule(mass("2.5 kg", 2500.0, 5.1), "kartoffel, härdöpfel, erdäpfel, gschwellti"),
        rule(mass("1 kg", 1000.0, 3.9), "süsskartoffel, batate"),
        rule(mass("500 g", 500.0, 3.5), "tomate, spinat, gemüse, mangold, krautstiel"),
        rule(mass("1 kg", 1000.0, 2.2), "karotte, rüebli, rübli, möhre"),
        rule(count("Stück", 1.0, 1.4), "paprika, peperoni"),
        rule(count("Stück", 1.0, 0.5), "chilischote, peperoncini, peperoncino, jalapeno"),
        rule(count("Stück", 1.0, 1.1), "zucchini, zucchetti"),
        rule(count("Stück", 1.0, 1.6), "aubergine"),
        rule(count("Stück", 1.0, 1.0), "gurke"),
        rule(count("Kopf", 1.0, 1.9), "salat, lattich"),
        rule(mass("100 g", 100.0, 2.4), "rucola, nüsslisalat, feldsalat"),
        rule(mass("500 g", 500.0, 2.9), "broccoli, brokkoli"),
        rule(mass("500 g", 500.0, 3.9), "rosenkohl, grüne bohnen"),
        rule(count("Stück", 1.0, 3.9), "blumenkohl, kohl, kabis, wirz, wirsing"),
        rule(mass("500 g", 500.0, 2.2), "sauerkraut"),
        rule(mass("500 g", 500.0, 2.6), "lauch, porree, erbse"),
        rule(mass("250 g", 250.0, 4.2), "kefen, zuckererbse, zuckerschote"),
        rule(count("Stück", 1.0, 2.5), "sellerie, fenchel"),
        // Gebraucht werden Stangen, gekauft wird die ganze Staude.
        rule(
            mass("Staude", 500.0, 2.5),
            "staudensellerie, stangensellerie, bleichsellerie, selleriestange, stangen sellerie, stange sellerie",
        ),
        rule(mass("1 kg", 1000.0, 3.9, soldWhole = true), "kürbis, butternuss"),
        rule(mass("250 g", 250.0, 3.2), "champignon, pilz, schwammerl, seitling"),
        rule(mass("250 g", 250.0, 7.9), "eierschwämmli, eierschwamm, pfifferling"),
        rule(mass("500 g", 500.0, 2.4), "randen, rande, rote bete, rote beete"),
        rule(mass("500 g", 500.0, 7.5), "spargel"),
        rule(mass("200 g", 200.0, 2.4), "sprossen"),
        rule(mass("100 g", 100.0, 1.2), "ingwer"),
        rule(count("Stück", 1.0, 1.8), "avocado"),
        // Fruechte
        rule(count("Stück", 1.0, 0.6), "zitrone, limette, zitronensaft, limettensaft"),
        rule(count("Stück", 1.0, 0.9), "zitronengras"),
        rule(mass("1 kg", 1000.0, 2.6), "banane"),
        rule(mass("1 kg", 1000.0, 3.9), "apfel, äpfel, birne, orange, mandarine"),
        rule(mass("Glas 360 g", 360.0, 2.2), "apfelmus, apfelkompott"),
        rule(mass("250 g", 250.0, 3.9), "beere"),
        rule(mass("500 g", 500.0, 3.9), "traube, pfirsich, aprikose, zwetschge, pflaume, kirsche"),
        rule(count("Stück", 1.0, 2.5), "mango, granatapfel, kokosnuss"),
        rule(count("Stück", 1.0, 3.9), "melone, ananas"),
        rule(mass("200 g", 200.0, 2.4), "rosine, sultanine, dattel, cranberry, cranberries"),
        // Teigwaren, Reis, Brot, Backen
        rule(mass("1 kg", 1000.0, 3.4), "reis"),
        rule(mass("200 g", 200.0, 2.9), "reispapier, reisblatt, reisblätter"),
        rule(mass("1 kg", 1000.0, 1.6), "mehl"),
        rule(mass("400 g", 400.0, 1.9), "paniermehl, semmelbrösel, brösel, panko"),
        rule(mass("250 g", 250.0, 2.2), "stärke, maizena, mondamin, kartoffelmehl"),
        rule(mass("1 kg", 1000.0, 1.7), "zucker"),
        rule(mass("500 g", 500.0, 1.9), "puderzucker, staubzucker, griess, polenta"),
        rule(mass("Beutel", 10.0, 0.3), "vanillezucker, vanillinzucker"),
        rule(mass("Beutel", 15.0, 0.4), "backpulver, natron"),
        rule(mass("Beutel", 40.0, 0.9), "puddingpulver"),
        rule(mass("Würfel 42 g", 42.0, 1.0), "hefe"),
        rule(mass("500 g", 500.0, 2.0), "haferflocken, flocken"),
        rule(mass("500 g", 500.0, 3.2), "couscous, bulgur, quinoa, hirse"),
        rule(mass("500 g", 500.0, 2.6), "linse"),
        rule(
            mass("500 g", 500.0, 1.9),
            "spaghetti, penne, nudel, pasta, hörnli, fusilli, teigwaren, tagliatelle, makkaroni, magronen, farfalle, " +
                "rigatoni, linguine, lasagneblätter, lasagneplatten, orzo",
        ),
        rule(mass("500 g", 500.0, 3.2), "gnocchi, spätzli, spätzle, knöpfli, schupfnudel"),
        rule(mass("250 g", 250.0, 3.9), "tortellini, tortelloni, ravioli"),
        rule(mass("500 g", 500.0, 3.4), "brot, toast, zopf"),
        rule(count("Stück", 1.0, 1.9), "baguette, ciabatta"),
        rule(count("Stück", 1.0, 0.8), "brötchen, weggli, bürli, semmel"),
        rule(count("8er-Packung", 8.0, 3.2), "tortilla, wrap"),
        rule(mass("Rolle 320 g", 320.0, 2.5, soldWhole = true), "teig"),
        rule(mass("Packung 450 g", 450.0, 3.2, soldWhole = true), "pizzateig"),
        // Fleisch, Fisch, Tofu
        rule(mass("400 g", 400.0, 7.9), "hackfleisch, hack, ghackets"),
        rule(mass("400 g", 400.0, 9.6), "poulet, huhn, hühner, hähnchen, pute, truthahn, trute"),
        rule(mass("400 g", 400.0, 12.9), "rind, rinds, rinder, rindfleisch, steak, entrecôte, gulasch, siedfleisch"),
        // So heisst auch das Ragout vom Wild.
        rule(
            mass("400 g", 400.0, 12.9),
            "wildpfeffer, hirschpfeffer, rehpfeffer, hasenpfeffer, gamspfeffer, gämspfeffer",
        ),
        rule(
            mass("400 g", 400.0, 8.9),
            "schwein, schweins, fleisch, geschnetzeltes, schnitzel, plätzli, kotelett, braten",
        ),
        rule(mass("400 g", 400.0, 14.9), "kalbfleisch, kalbs, lammfleisch, lammkotelett, lammgigot, lammfilet"),
        rule(mass("200 g", 200.0, 7.9), "lachs"),
        rule(
            mass("400 g", 400.0, 8.9),
            "fisch, fischfilet, seelachs, kabeljau, dorsch, pangasius, zander, egli, forelle",
        ),
        rule(mass("200 g", 200.0, 5.9), "crevette, garnele, shrimp, scampi"),
        rule(mass("150 g", 150.0, 3.4), "speck, schinken, bacon, pancetta"),
        rule(mass("300 g", 300.0, 5.2), "wurst, würste, wienerli, cervelat"),
        rule(mass("100 g", 100.0, 3.2), "salami, chorizo"),
        rule(mass("200 g", 200.0, 3.1), "tofu, tofuwürfel, tempeh, seitan"),
        // Nuesse, Suesses, Getraenke
        rule(
            mass("200 g", 200.0, 3.5),
            "mandel, nuss, nüsse, haselnuss, haselnüsse, baumnuss, baumnüsse, walnuss, walnüsse, cashew, cashewkerne",
        ),
        rule(mass("100 g", 100.0, 5.9), "pinienkerne"),
        rule(mass("200 g", 200.0, 2.6), "sesam, kerne, samen, kokosraspel, kokosflocken"),
        rule(mass("Glas 500 g", 500.0, 6.9), "honig"),
        rule(volume("2.5 dl", 250.0, 4.5), "ahornsirup, agavendicksaft"),
        rule(mass("100 g", 100.0, 1.6), "schokolade, schoggi, kuvertüre"),
        rule(mass("250 g", 250.0, 4.2), "kakao, kakaopulver"),
        rule(mass("Glas 350 g", 350.0, 2.9), "konfitüre, marmelade, gelee"),
        rule(mass("200 g", 200.0, 2.4), "keks, guetzli, biskuit, löffelbiskuit"),
        rule(mass("200 g", 200.0, 3.5), "chips, nachos"),
        rule(volume("9 dl", 900.0, 4.9), "glace, speiseeis, vanilleeis, beereis"),
        rule(mass("Packung", 20.0, 1.6), "gelatine, agar agar"),
        rule(count("Stück", 1.0, 2.9), "vanille, vanilleschote, vanillestängel"),
        rule(volume("Flasche 7.5 dl", 750.0, 8.9), "wein, weisswein, rotwein, prosecco"),
        rule(
            volume("Flasche 3.5 dl", 350.0, 12.9),
            "kirsch, kirschwasser, rum, cognac, portwein, marsala, sherry, likör",
        ),
        rule(volume("5 dl", 500.0, 1.6), "bier"),
        rule(volume("1 l", 1000.0, 2.2), "saft"),
        rule(volume("1 l", 1000.0, 0.0), "wasser, eiswürfel"),
        // Salz, Gewuerze, Kraeuter
        rule(mass("500 g", 500.0, 0.9), "salz"),
        rule(
            SPICE,
            "pfeffer, paprikapulver, curry, currypulver, kreuzkümmel, kümmel, cumin, zimt, zimtstange, oregano, " +
                "thymian, rosmarin, majoran, lorbeer, muskat, muskatnuss, kurkuma, nelke, kardamom, safran, chili, " +
                "chilipulver, chiliflocken, ingwerpulver, knoblauchpulver, zwiebelpulver, fenchelsamen, edelsüss, " +
                "rosenscharf, rosenpaprika, räucherpaprika, edelsüsspaprika, paprika pulver, paprika gemahlen, " +
                "gemahlener paprika, paprika geräuchert, geräucherter paprika, geräuchertes paprika, paprika scharf, " +
                "paprika süss, wacholder, wacholderbeere, koriandersamen, gemahlener koriander, bohnenkraut, " +
                "garam masala, gewürz, gewürzmischung, kräuter der provence, italienische kräuter, " +
                "getrocknete kräuter",
        ),
        rule(
            HERBS,
            "petersilie, peterli, basilikum, schnittlauch, koriander, dill, minze, melisse, salbei, bärlauch, " +
                "kerbel, estragon, kräuter",
        ),
    )

    private val PACKS = PackFinder(RULES)

    /**
     * Findet zu einem Zutatennamen die Packung.
     *
     * Deutsche Zutaten sind Zusammensetzungen, und der letzte Teil sagt, was es ist: Eiernudeln sind
     * Nudeln, Kartoffelstaerke ist Staerke. Darum zaehlt zuerst das ganze Wort, dann sein Ende, dann
     * sein Anfang ("Pouletbrust", "Lachsfilet") - und nie die Mitte: In "Preiselbeeren" steckt kein
     * Reis. Passen mehrere Stichwoerter gleich gut, gilt das laengste, also das genaueste.
     */
    private class PackFinder(rules: List<Rule>) {
        private class Entry(val keyword: String, val pack: PackSpec)

        /** Stichwoerter aus mehreren Woertern ("getrocknete tomaten") gelten fuer den Namen als Ganzes. */
        private val phrases: List<Entry>
        private val byWord = HashMap<String, Entry>()

        init {
            val entries = rules.flatMap { rule ->
                rule.keywords.map { Entry(IngredientNameNormalizer.normalize(it), rule.pack) }
            }
            val (phrases, words) = entries.partition { ' ' in it.keyword }
            this.phrases = phrases.sortedByDescending { it.keyword.length }
            words.forEach { byWord[it.keyword] = it }
            // Die Mehrzahl gehoert dazu, darf aber kein eigenes Stichwort verdraengen.
            words
                .filter { it.keyword.length >= MIN_PLURAL }
                .forEach { entry -> PLURALS.forEach { ending -> byWord.putIfAbsent(entry.keyword + ending, entry) } }
        }

        fun find(name: String): PackSpec? {
            val framed = " $name "
            phrases.firstOrNull { " ${it.keyword} " in framed }?.let { return it.pack }

            val words = name.split(' ')
            val entry = longest(words) { byWord[it] } ?: longest(words, ::atEnd) ?: longest(words, ::atStart)
            return entry?.pack
        }

        private fun longest(words: List<String>, find: (String) -> Entry?): Entry? =
            words.mapNotNull(find).maxByOrNull { it.keyword.length }

        private fun atEnd(word: String): Entry? =
            (1..word.length - MIN_END).firstNotNullOfOrNull { start -> byWord[word.substring(start)] }

        private fun atStart(word: String): Entry? =
            (word.length - 1 downTo MIN_START).firstNotNullOfOrNull { end -> byWord[word.substring(0, end)] }

        private companion object {
            val PLURALS = listOf("n", "en", "e", "s")

            /** Kuerzere Stichwoerter bekommen keine Mehrzahl: Aus "ei" wuerde sonst "ein" und "eis". */
            const val MIN_PLURAL = 4

            /** "oel" steht hinten in jedem Speiseoel, "ei" aber auch im Brei. */
            const val MIN_END = 3

            /**
             * Was vorn steht, sagt am wenigsten: "Eierlikoer" ist kein Ei und "Salzkapern" kein Salz. Wo auch
             * ein laengerer Anfang taeuscht ("Mangold" ist keine Mango), steht das Wort selbst in der Liste.
             */
            const val MIN_START = 5
        }
    }

    private const val MIN_SHARE = 0.1
    private const val TOLERANCE = 1e-6
    private const val CENTS = 100.0
    private const val TEASPOON = 5.0
    private const val CLOVES_PER_BULB = 10.0
    private const val CUP = 240.0
    private const val BUNCH = 30.0
    private const val MAX_SEEN = 4_000
}
