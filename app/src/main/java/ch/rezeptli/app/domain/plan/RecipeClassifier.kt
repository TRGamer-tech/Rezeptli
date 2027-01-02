package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.profile.Appliance
import ch.rezeptli.app.domain.profile.Cuisine
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.Intolerance
import ch.rezeptli.app.domain.profile.Mood
import javax.inject.Inject

/**
 * Schaetzt aus einem Rezept, wofuer es taugt.
 *
 * Quellen liefern keine Angaben wie "vegetarisch" oder "glutenfrei" in einheitlicher Form.
 * Deshalb liest die App die Zutaten selbst - Stichwort fuer Stichwort. Das ist eine
 * Heuristik und wird in der App auch nie als Gewaehr dargestellt.
 *
 * Gewichtet wird zugunsten der Vorsicht: Im Zweifel gilt ein Rezept als "nicht vegan" und
 * "enthaelt Allergen" - ein ausgeschlossenes gutes Rezept ist weniger schlimm als ein
 * eingeschlossenes schlechtes.
 */
class RecipeClassifier @Inject constructor() {
    fun classify(recipe: Recipe): RecipeTraits {
        val title = Phrase(recipe.title)
        val names = recipe.ingredients.flatMap { Phrase.readingsOf(it.name, it.canonicalName) }
        // Auch was hinter dem Komma steht, gehoert zum Rezept: "z. B. Schinken oder Speckwuerfeli".
        val notes = recipe.ingredients
            .mapNotNull { it.note?.takeIf(String::isNotBlank) }
            .flatMap(Phrase::readingsOf)
        val content = Content(ingredients = names, title = title, noted = notes)

        val ingredientWords = names.flatMapTo(mutableSetOf()) { it.words }
        val titleWords = title.words
        val all = ingredientWords + titleWords
        val ingredientHits = WordHits(lexicon, ingredientWords)
        val everything = all + notes.flatMap { it.words }
        val tagWords = recipe.tags.flatMap(::words).toSet()
        // Die Zubereitung wird nur einmal geglaettet - sie ist der laengste Text am Rezept.
        val steps = IngredientNameNormalizer.normalize(recipe.instructions)
        val text = IngredientNameNormalizer.normalize(recipe.title + " " + recipe.tags.joinToString(" ")) + " " + steps

        // Was die Zubereitung nennt, zaehlt mit - siehe [mentionsIn]. Bei einem Rezept, das sich
        // als vegetarisch ausweist oder auf Fleischersatz baut, meint "die Wuerstchen anbraten"
        // den Ersatz: Dort zaehlen aus der Zubereitung nur die Pflanzen.
        val labels = titleWords.toSet() + tagWords
        val mentions = mentionsIn(steps)
        val listed = animalsIn(content)
        val meatless = labels.any(MEATLESS_LABELS::matches) ||
            // Steht echtes Fleisch daneben ("Poulet oder Tofu"), meint die Zubereitung beides.
            (listed.isEmpty() && (content.has(SUBSTITUTES) || content.plantBased.any(::namesMeat)))
        val animalMentions = when {
            meatless -> emptySet()
            // Steht "vegane Worcestersauce" auf der Liste, meint die Zubereitung dieselbe.
            content.plantBased.any { FISH.isIn(it) } -> mentions - Mention.FISH
            else -> mentions
        }

        val animals = listed + mentionedAnimals(animalMentions, known = listed)
        val hasMeat = animals.isNotEmpty() ||
            content.real.any { OTHER_MEAT.isIn(it) || hasMeatDish(MEAT_DISH_NAMES, it) } ||
            content.realIngredients.any { hasMeatDish(MEAT_AS_INGREDIENT, it) }
        val hasSeafood = content.real.any { SEAFOOD.isIn(it) } || Mention.SEAFOOD in animalMentions
        val hasFishItself = content.real.any { FISH.isIn(it) } || Mention.FISH in animalMentions
        val hasFish = hasSeafood || hasFishItself
        val fromTheSea = setOfNotNull(
            Dislike.FISCH.takeIf { hasFishItself },
            Dislike.MEERESFRUECHTE.takeIf { hasSeafood },
        )
        val dairy = content.notVegan.filter { DAIRY.isIn(it) || (it !== title && DAIRY_AS_INGREDIENT.isIn(it)) }
        val hasDairy = dairy.isNotEmpty()
        val hasEgg = content.notVegan.any { phrase ->
            phrase.words.any(::isEgg) || (phrase !== title && EGG_AS_INGREDIENT.isIn(phrase))
        }
        val hasHoney = content.has(HONEY)

        val diet = when {
            hasMeat -> DietClass.FLEISCH
            hasFish -> DietClass.FISCH
            hasDairy || hasEgg || hasHoney -> DietClass.VEGETARISCH
            else -> DietClass.VEGAN
        }

        val allergens = buildSet {
            // "Glutenfreies Laugenbrot" sagt selber, was nicht darin ist: Dann zaehlen nur die Zutaten.
            val named = if (GLUTEN_FREE.isIn(title)) content.lists(GLUTEN) else content.has(GLUTEN)
            if (named || content.lists(GLUTEN_AS_INGREDIENT)) add(Intolerance.GLUTEN)
            // Laktosefreie Milch bleibt Milch - vegan ist sie nicht, vertragen wird sie.
            if (dairy.any { !LACTOSE_FREE.isIn(it) }) add(Intolerance.LAKTOSE)
            if (content.has(NUTS) || content.lists(NUTS_AS_INGREDIENT)) add(Intolerance.NUESSE)
            if (hasEgg) add(Intolerance.EIER)
            if (content.has(SOY)) add(Intolerance.SOJA)
            if (content.has(SEAFOOD) || Mention.SEAFOOD in animalMentions) add(Intolerance.MEERESFRUECHTE)
        }

        // Suess und herzhaft zaehlen nur an den Zutaten - der Titel entscheidet in CourseRules.
        val sweet = ingredientHits.count(SWEET)
        val savory = ingredientHits.count(SAVORY)
        val allHits = WordHits(lexicon, all)

        return RecipeTraits(
            diet = diet,
            allergens = allergens,
            moods = moodsOf(recipe, allHits, WordHits(lexicon, titleWords.toSet()), diet, text),
            requiredAppliances = appliancesOf(text),
            lowCarb = isLowCarb(content, title),
            dislikes = dislikesOf(content, animals + fromTheSea, ingredientHits, labels, mentions),
            course = CourseRules.of(titleWords, tagWords, sweet, savory),
            cuisines = CuisineRules.of(titleWords, tagWords),
            words = everything,
        )
    }

    /**
     * Schaetzt ein Rezept nur aus seinem Titel ein.
     *
     * Mehr als den Titel kennt die App von einer Wischkarte nicht, solange die Rezeptseite
     * nicht geladen ist. Das reicht, um Offensichtliches auszusortieren ("Lachsfilet" fuer
     * jemanden, der keinen Fisch mag) - aber nie, um etwas zuzusagen.
     */
    fun classifyTitle(title: String): RecipeTraits = classify(Recipe(title = title))

    /**
     * "Low Carb Brot" verspricht es selber - dann entscheiden die Zutaten.
     *
     * Treffen muss ein einzelnes Wort, denn als Paar gelesen steckt in "grüner Eistee" der Reis. Die
     * Ausnahmen gelten auch fuer Paare: "Zucchini-Nudeln" sind keine Nudeln.
     */
    private fun isLowCarb(content: Content, title: Phrase): Boolean {
        val named = if (LOW_CARB.isIn(title)) content.ingredients else content.ingredients + title
        return named.none { phrase -> CARBS.isIn(phrase) && phrase.words.any(CARBS::matches) }
    }

    /** Nur die Kuechen, die sich dem Titel ansehen lassen - dasselbe wie in [classifyTitle], aber viel schneller. */
    fun cuisinesOf(title: String): Set<Cuisine> = CuisineRules.of(withoutNegated(words(title)), tags = emptySet())

    /**
     * Was in einem Rezept steht: die Zutaten, der Titel und die Notizen zu den Zutaten.
     *
     * [real] laesst weg, was als pflanzlicher Ersatz ausgeschrieben ist: Eine "vegane
     * Bratwurst" ist keine Wurst und "Soja-Geschnetzeltes" kein Fleisch. Fuer Milch und Ei zaehlt
     * das strengere [notVegan] - "vegetarisch" sagt darueber nichts.
     *
     * Der Titel nennt ein Gericht, kein gekauftes Produkt. Was nur als Ware etwas verraet ("4 EL
     * Pesto", "200 g Löffelbiscuits"), wird darum mit [lists] gesucht: auf der Zutatenliste, nicht
     * im Titel.
     */
    private class Content(val ingredients: List<Phrase>, val title: Phrase, noted: List<Phrase>) {
        private val listed: List<Phrase> = ingredients + noted
        val everything: List<Phrase> = listed + title
        val real: List<Phrase> = everything.filterNot { PLANT_MARKER.isIn(it) }
        val realIngredients: List<Phrase> = ingredients.filterNot { PLANT_MARKER.isIn(it) }
        val plantBased: List<Phrase> = everything.filter { PLANT_MARKER.isIn(it) }
        val notVegan: List<Phrase> = everything.filterNot { VEGAN_MARKER.isIn(it) }

        fun has(set: WordSet): Boolean = everything.any { set.isIn(it) }

        fun lists(set: WordSet): Boolean = listed.any { set.isIn(it) }
    }

    /**
     * Welche Tiere im Rezept stecken - als die Abneigungen, die dazu gehoeren.
     *
     * Hackfleisch ohne naehere Angabe ist hierzulande Rind, in Deutschland und Oesterreich oft
     * mit Schwein gemischt. Wer eines von beiden nicht mag, will es deshalb nicht sehen.
     */
    private fun animalsIn(content: Content): Set<Dislike> = buildSet {
        content.real.forEach { phrase ->
            val poultry = POULTRY.isIn(phrase)
            val beef = BEEF.isIn(phrase)
            val pork = PORK.isIn(phrase)
            val lamb = LAMB.isIn(phrase)
            if (poultry) add(Dislike.POULET)
            if (beef) add(Dislike.RIND)
            if (pork) add(Dislike.SCHWEIN)
            if (lamb) add(Dislike.LAMM)
            if (OFFAL.isIn(phrase)) add(Dislike.INNEREIEN)
            val isPatty = phrase !== content.title && hasMeatDish(MINCED_AS_INGREDIENT, phrase)
            if ((isMinced(phrase) || isPatty) && !poultry && !beef && !pork && !lamb && !FISH.isIn(phrase)) {
                add(Dislike.RIND)
                add(Dislike.SCHWEIN)
            }
        }
        // "Tatar" als Zutat ist rohes Rindfleisch - im Titel ist es bloss eine Zubereitungsart.
        if (content.realIngredients.any { BEEF_AS_INGREDIENT.isIn(it) }) add(Dislike.RIND)
        if (content.realIngredients.any { it.words.lastOrNull() in SAUSAGE_NAMES }) add(Dislike.SCHWEIN)
    }

    /**
     * "Hackfleisch", "Hackbraten", "Faschiertes" - und "Gehacktes", wenn es als Hauptwort
     * dasteht. "Gehacktes Basilikum" ist dagegen bloss gehackt.
     */
    private fun isMinced(phrase: Phrase): Boolean {
        if (MINCED.isIn(phrase)) return true
        val index = phrase.words.indexOf(MINCED_NOUN)
        if (index < 0) return false
        val next = phrase.words.getOrNull(index + 1)
        return next == null || next in AFTER_A_NOUN
    }

    /**
     * Was das Rezept enthaelt, das jemand nicht moegen koennte.
     *
     * [animals] sind die Tiere, Fisch und Meeresfruechte - sie stehen schon fest. [labels] sind
     * Titel und Schlagworte: Nur dort steht, ob ein Rezept als vegan oder scharf ausgeschrieben
     * ist. [mentions] ist, was nur die Zubereitung nennt.
     */
    private fun dislikesOf(
        content: Content,
        animals: Set<Dislike>,
        ingredientWords: WordHits,
        labels: Set<String>,
        mentions: Set<Mention>,
    ): Set<Dislike> = buildSet {
        addAll(animals)
        if (hasMushrooms(content, mentions)) add(Dislike.PILZE)
        if (content.has(ONIONS) || Mention.ONION in mentions) add(Dislike.ZWIEBELN)
        if (content.has(GARLIC) || Mention.GARLIC in mentions) add(Dislike.KNOBLAUCH)
        if (content.has(CORIANDER) || Mention.CORIANDER in mentions) add(Dislike.KORIANDER)
        if (content.has(OLIVES) || Mention.OLIVE in mentions) add(Dislike.OLIVEN)
        if (content.has(AUBERGINE) || Mention.AUBERGINE in mentions) add(Dislike.AUBERGINE)
        if (content.has(CABBAGE) || Mention.CABBAGE in mentions) add(Dislike.KOHL)
        // "Scharf" als Wort zaehlt nur am Namen ("Senf scharf") und am Etikett - in einer Notiz
        // heisst es meist "scharf angebraten".
        val isLabelledHot = ingredientWords.any(HOT_LABELS) || labels.any(HOT_LABELS::matches)
        if (content.has(HOT_FOOD) || isLabelledHot) add(Dislike.SCHARF)
        if (content.has(STRONG_CHEESE)) add(Dislike.KRAEFTIGER_KAESE)

        val substitute = content.has(SUBSTITUTES) || content.plantBased.any(::namesMeat)
        if (substitute) add(Dislike.TOFU)
        if (substitute || labels.any { it.startsWith("vegan") }) add(Dislike.VEGAN)
    }

    /** Trueffel sind Pilze - ausser sie sind aus Schokolade. */
    private fun hasMushrooms(content: Content, mentions: Set<Mention>): Boolean =
        content.has(MUSHROOMS) ||
            Mention.MUSHROOM in mentions ||
            ((content.has(TRUFFLES) || Mention.TRUFFLE in mentions) && !content.has(CONFECTIONERY))

    /**
     * Was die Zubereitung an Zutaten nennt.
     *
     * Die Zutatenliste einer Seite ist nicht immer vollstaendig. An den echten Seiten gemessen:
     * Bei rund jeder fuenfzigsten steht etwas nur in der Zubereitung - "Gebackene Champignons"
     * mit vier verstuemmelten Zutaten, waehrend der Text Zwiebel und Sardellen nennt, oder
     * Backerbsen, die "in Schmalz" gebacken werden. Wer keinen Fisch isst, will das nicht sehen.
     *
     * Gelesen wird mit Bedacht, denn in einer Zubereitung steht vieles, was nicht im Topf landet:
     *
     * - Nur Fleisch, Fisch, Meeresfruechte und die Lebensmittel unter "Mag ich nicht". Nicht
     *   Gluten, Milch, Eier oder Nuesse - dort stand fast immer ein Serviervorschlag ("dazu
     *   Baguette") - und nicht "scharf", das im Text "scharf anbraten" heisst.
     * - Nur einzelne, bestimmte Woerter. Gerichte ("wie ein Schnitzel panieren"), Geraete
     *   ("Knoblauchpresse") und Vergleiche ("in walnussgrosse Stuecke") zaehlen nicht.
     */
    private fun mentionsIn(steps: String): Set<Mention> {
        if (steps.isBlank()) return emptySet()
        var hits = 0L
        // [steps] ist schon geglaettet: Kleinbuchstaben, Woerter durch je ein Leerzeichen getrennt.
        steps.split(' ').forEach { word ->
            if (word.length >= MIN_WORD) {
                val found = lexicon.hitsAt(word)
                if (!NOT_FOOD_IN_TEXT.isAmong(found)) hits = hits or found
            }
        }
        if (hits == 0L) return emptySet()
        return mentionSets.mapNotNullTo(mutableSetOf()) { (mention, list) -> mention.takeIf { list.isAmong(hits) } }
    }

    /**
     * Die Tiere aus der Zubereitung, als Abneigungen. Hackfleisch ohne Tierangabe zaehlt wie in
     * der Zutatenliste als Rind und Schwein - ausser das Tier steht schon fest ([known]).
     */
    private fun mentionedAnimals(mentions: Set<Mention>, known: Set<Dislike>): Set<Dislike> = buildSet {
        if (Mention.POULTRY in mentions) add(Dislike.POULET)
        if (Mention.BEEF in mentions) add(Dislike.RIND)
        if (Mention.PORK in mentions) add(Dislike.SCHWEIN)
        if (Mention.LAMB in mentions) add(Dislike.LAMM)
        if (Mention.OFFAL in mentions) add(Dislike.INNEREIEN)
        if (Mention.MINCED in mentions && isEmpty() && known.none { it in MEAT_ANIMALS }) {
            add(Dislike.RIND)
            add(Dislike.SCHWEIN)
        }
    }

    /** Was sich aus der Zubereitung herauslesen laesst - jedes haengt an einer der Wortlisten. */
    private enum class Mention {
        POULTRY,
        BEEF,
        PORK,
        LAMB,
        OFFAL,
        MINCED,
        FISH,
        SEAFOOD,
        MUSHROOM,
        TRUFFLE,
        ONION,
        GARLIC,
        CORIANDER,
        OLIVE,
        AUBERGINE,
        CABBAGE,
    }

    /** Nennt der Name ein Fleischprodukt? Zusammen mit "vegan" ist es dann ein Fleischersatz. */
    private fun namesMeat(phrase: Phrase): Boolean = MEAT_NAMES.isIn(phrase)

    /**
     * Ist [phrase] eines der Gerichte aus [names] - und zwar aus Fleisch?
     *
     * Im Deutschen steht davor, woraus es ist: "Linsenfrikadellen" und "Zucchini-Piccata" sind
     * vegetarisch, das "Thonsteak" ist Fisch. Steht nichts davon da, gilt es als Fleisch.
     */
    private fun hasMeatDish(names: WordSet, phrase: Phrase): Boolean {
        if (!names.isIn(phrase)) return false
        val words = phrase.words
        return words.indices.any { index ->
            names.matches(words[index]) &&
                !MEATLESS_BASE.matches(words[index]) &&
                (index == 0 || !MEATLESS_BASE.matches(words[index - 1]))
        }
    }

    private fun moodsOf(
        recipe: Recipe,
        all: WordHits,
        title: WordHits,
        diet: DietClass,
        text: String,
    ): Set<Mood> = buildSet {
        val minutes = recipe.prepTimeMinutes
        if (minutes != null && minutes <= QUICK_MINUTES) add(Mood.SCHNELL)

        val heavy = all.any(HEAVY) || FRIED.isIn(text)
        val vegetables = all.count(VEGETABLES)
        if (!heavy && vegetables >= 2) add(Mood.LEICHT)

        if (title.any(FAMILY)) add(Mood.FAMILIE)
        if (title.any(COMFORT)) add(Mood.COMFORT)
        if (title.any(TAKEAWAY)) add(Mood.FAKEAWAY)

        val gutHits = all.count(GUT)
        if (gutHits >= 2) add(Mood.DARMFREUNDLICH)

        val proteinHits = all.count(PROTEIN)
        if (proteinHits >= 1 && (diet == DietClass.FLEISCH || diet == DietClass.FISCH || proteinHits >= 2)) {
            add(Mood.PROTEIN)
        }
    }

    private fun appliancesOf(text: String): Set<Appliance> = buildSet {
        if (OVEN.isIn(text)) add(Appliance.BACKOFEN)
        if (text.contains("mikrowelle")) add(Appliance.MIKROWELLE)
        if (text.contains("heissluftfritteuse") || text.contains("airfryer") || text.contains("air fryer")) {
            add(Appliance.HEISSLUFT)
        }
        if (text.contains("slow cooker") || text.contains("schongarer") || text.contains("langsamkocher")) {
            add(Appliance.SLOWCOOKER)
        }
        if (text.contains("reiskocher")) add(Appliance.REISKOCHER)
        if (STEAMER.isIn(text)) add(Appliance.DAMPFGARER)
        // Alles, was keines der Geraete verlangt, geht auf dem Herd.
        if (isEmpty() || STOVE.isIn(text)) add(Appliance.HERD)
    }

    /**
     * Eier stehen als ganzes Wort da ("Ei", "Eier") - ein blosses "ei" im Wort waere bei
     * "Reis" und "Weizen" ein Fehlalarm. Zusammensetzungen mit "Eier-" und "-eier" zaehlen mit
     * ("Eiernudeln", "Freilandeier").
     *
     * Geprueft wird Wort fuer Wort und mit Absicht nie ein Wortpaar: Als Paar gelesen, faende die
     * Ausnahme fuer die Eierfrucht auch den "Eier-Fruchtsalat".
     */
    private fun isEgg(word: String): Boolean {
        if (word in EGG) return true
        val compound = word.startsWith("eier") || word.endsWith("eier") || word.endsWith("eiern")
        return compound && !EGG_LOOKALIKES.matches(word)
    }

    private fun words(text: String): List<String> =
        IngredientNameNormalizer.normalize(text).split(' ').filter { it.length >= 2 }

    private companion object {
        /** Muss vor den Wortlisten stehen: Sie tragen sich hier ein. */
        private val lexicon = Lexicon()

        const val QUICK_MINUTES = 30

        val MEAT_ANIMALS = setOf(Dislike.POULET, Dislike.RIND, Dislike.SCHWEIN, Dislike.LAMM)

        /** Kuerzere Woerter der Zubereitung sagen nichts ("in", "g", "l"). */
        const val MIN_WORD = 3

        private val mentionSets: List<Pair<Mention, WordSet>> by lazy {
            listOf(
                Mention.POULTRY to POULTRY,
                Mention.BEEF to BEEF,
                Mention.PORK to PORK,
                Mention.LAMB to LAMB,
                Mention.OFFAL to OFFAL,
                Mention.MINCED to MINCED,
                Mention.FISH to FISH,
                Mention.SEAFOOD to SEAFOOD,
                Mention.MUSHROOM to MUSHROOMS,
                Mention.TRUFFLE to TRUFFLES,
                Mention.ONION to ONIONS,
                Mention.GARLIC to GARLIC,
                Mention.CORIANDER to CORIANDER,
                Mention.OLIVE to OLIVES,
                Mention.AUBERGINE to AUBERGINE,
                Mention.CABBAGE to CABBAGE,
            )
        }

        /**
         * Woerter der Zubereitung, in denen ein Lebensmittel steckt und die doch keines sind:
         * Vergleiche ("walnussgross", "lachsfarben"), Geraete ("Knoblauchpresse", "Fischheber"),
         * Ersatz und Aroma - und ein paar Tunwoerter und Redensarten ("das Fleisch braet",
         * "herausfischen", "zergeht auf der Zunge").
         */
        val NOT_FOOD_IN_TEXT = lexicon.wordSet(
            "*gross, *grosse, *grossen, *grosser, *grosses, *artig, *artige, *artigen, *ähnlich, *ähnliche, " +
                "*ähnlichen, *farben, *farbene, *farbenen, *farbig, *farbige, *hacker, *presse, *messer, " +
                "*klopfer, *schere, *heber, *zange, *gabel, *besteck, *brett, *hobel, *ersatz, *alternative, " +
                "*aroma, *geschmack, =brät, =anbrät, =zunge, speckig*, herausfischen, rausfischen, auffischen, " +
                "abfischen, herausgefischt, " +
                // "Das Lorbeerblatt aus der Suppe fischen", "die Zwiebel hackst du fein".
                "=fischen, =fischt, =hackst, =hackte, =hackten, =hackend, hackbeil, " +
                // Stuecke, die es von mehreren Tieren gibt: Welches gemeint ist, sagt die Zutatenliste
                // ("Kalbshaxen") - im Text steht dann nur noch "die Haxen".
                "=haxe, =haxen, =haxn, =stelze, =stelzen, =ribs, =rippchen",
        )

        // ------------------------------------------------------------------------------
        // Die Wortlisten. Sie sind an echten Rezeptseiten der Quellen gemessen (siehe
        // FilterAuditTest): Was dort als Treffer oder als Fehlalarm auffiel, steht hier.
        //
        // Dazu die haeufigsten Woerter auf Franzoesisch und Italienisch: Ein Rezept von dort bleibt
        // in seiner Sprache, solange das Sprachmodell fehlt. In der eigenen Sammlung galt es dann als
        // frei von allem, was hier nur auf Deutsch stand.
        // ------------------------------------------------------------------------------

        /** So weist sich ein Rezept in Titel oder Schlagworten als fleischlos aus. */
        val MEATLESS_LABELS = lexicon.wordSet(
            "vegan*, veggie*, =vegi, vegi*, vegetarisch*, vegetarian, pflanzlich*, fleischlos*, plantbased",
        )

        /** Als pflanzlicher Ersatz ausgeschrieben - dann zaehlt das Tier im Namen nicht. */
        val PLANT_MARKER = lexicon.wordSet(
            "vegan*, veggie*, =vegi, vegi*, vegetarisch*, pflanzlich*, planted*, plant based, fleischlos*, " +
                "*ersatz, soja*, tofu*, seitan*",
            // "Pouletbrust, in Sojasauce mariniert" bleibt Poulet.
            except = "sojasauce, sojasosse, sojasprosse",
        )

        /**
         * Ganz ohne Tier ausgeschrieben - erst dann sind auch Milch und Ei keine. "Vegetarisch" genuegt
         * nicht: Ein "vegetarischer Hartkäse" ist Kaese ohne Lab, aber aus Milch.
         */
        val VEGAN_MARKER = lexicon.wordSet("vegan*, pflanzlich*, plant based, *ersatz")

        val GLUTEN_FREE = lexicon.wordSet("glutenfrei")
        val LACTOSE_FREE = lexicon.wordSet("laktosefrei, lactosefrei")

        val POULTRY = lexicon.wordSet(
            "poulet, huhn, hühn, hähnchen, hänchen, hendl, henderl, pute, truthahn, trute, geflügel, chicken, " +
                "=ente, =enten, enten*, knusperente, pekingente, wildente, flugente, mastente, bauernente, " +
                "barbarie, =gans, gänse*, *gans, =gansl, gansl*, *gansl, wachtel, fasan, stubenküken, mistkratzer, " +
                "coquelet, poularde, =kapaun, =henne, suppenhenne, güggeli, =pollo, =broiler, =taube, tauben*, " +
                "ringeltaube, wildtaube, " +
                "=poussin, =turkey, =dinde, =dindonneau, =canard, =canette, =magret, =volaille, =volailles, " +
                "=pintade, =tacchino, =anatra, =faraona",
            // Das Ei eines Huhns ist kein Huhn - der Huehnereintopf dagegen schon, darum als ganze Woerter.
            except = "wachtelei, gänseblümchen, =hühnerei, =hühnereier, =hühnereiern, hühnereiweiss, hühnereigelb, " +
                "=entenei, =enteneier, =gänseei, =gänseeier, =straussenei, computer, *gewürz, *gewürzmischung",
        )

        val BEEF = lexicon.wordSet(
            "=rind, rinds*, rinder*, rindfleisch, *rind, kalb*, *kalb, beef, entrecôte, siedfleisch, hohrücken, " +
                "ochsen, =ochse, bündnerfleisch, tafelspitz, =huft, huft*, *huft, rumpsteak, flank steak, rib eye, " +
                "bone steak, =boeuf, bresaola, pastrami, mostbröckli, bindenfleisch, vitello, wagyu, =angus, " +
                "sauerbraten, beiried, rostbraten, ossobuco, *scherzl, scherzel*, *scherzel, hüfer*, suure mocke, " +
                "saurer mocken, tournedos, chateaubriand, picanha, brasato, =veau, =manzo, =vitellone, =bovino",
            // "Ochsenaugen" sind Spiegeleier, und das Scherzl vom Brot ist ein Anschnitt.
            except = "ochsenherz, ochsenauge, kochsendung, tamarind, tomate, brotscherz, *gewürz, *gewürzmischung",
        )

        /** Gilt nur als Zutat - im Titel ist ein "Tatar" oft aus Gemuese oder Fisch. "Cream of Tartar" ist Weinstein. */
        val BEEF_AS_INGREDIENT = lexicon.wordSet("=tatar, =tartar, rindstatar", except = "of tartar")

        /**
         * Ebenso: Ein "Ragout" im Titel kann aus Pilzen sein - "600 g Ragout" auf der Liste ist Fleisch.
         * In Aspik, Marshmallows, Gummibaerchen und QimiQ steckt Gelatine.
         */
        val MEAT_AS_INGREDIENT = lexicon.wordSet(
            "=ragout, *plätzli, medaillon, karree*, *karree, *karee, =rouladen, bolognese, =ragù, adrio, =knochen, " +
                "aspik, =sulz, sulzpulver, sülz, marshmallow, gummibär, qimiq, =rillettes, =boudin, minifilet, " +
                "=schulter",
            except = "marshmallow fluff, *gewürz, *gewürzmischung",
        )

        /** Ebenso aus Hackfleisch: "4 Burger-Patties" auf der Liste - nicht aber "4 Hamburger-Brötchen". */
        val MINCED_AS_INGREDIENT = lexicon.wordSet(
            "=hamburger, hamburgerpatt*, burgerpatt*, pattie, =patty",
            except = "hamburgerbr, hamburgerbun, hamburgersemmel, hamburgersauce, *gewürz, *gewürzmischung",
        )

        /** Steht eines davon am Schluss der Zutat, ist es eine Wurst: "4 Wiener" - nicht aber "Wiener Boden". */
        val SAUSAGE_NAMES = setOf("wiener", "frankfurter", "knacker")

        val PORK = lexicon.wordSet(
            "schwein, speck, schinken, schinkli, schüfeli, schäufele, schäufeli, bacon, pancetta, salami, chorizo, " +
                "cervelat, cervelas, servela, schüblig, landjäger, prosciutto, mortadella, lyoner, fleischkäse, " +
                "leberkäse, kassler, kasseler, =haxe, =haxen, =haxn, =stelze, =stelzen, =gnagi, spareribs, =ribs, " +
                "rippli, rippchen, ripperl, schopfbraten, surbraten, wienerli, würst, wurst, schwartenmagen, " +
                "guanciale, =coppa, =lardo, lardons, grammel, =grieben, =brät, *brät, brätkügeli, brätchügeli, " +
                "brätmasse, cipollata, chipolata, salsiz, saucisson, saucisse, geselcht, eisbein, =schmalz, " +
                "griebenschmalz, nduja, salsicc, luganig, frankfurterli, krainer, krakauer, debreziner, " +
                "aufschnitt, hot dog, =pork, pulled pork, =mett, cabanossi, kabanossi, =serrano, =jamon, ferkel, " +
                "*hamme, jambon, =ham, san daniele, culatello, spianata, soppress, sopress, finocchiona, salamett, " +
                "boutefas, kaminwurz, blunzn, sausage, kümmelbraten, selchkar, selchroller, selchfleisch, " +
                "surfleisch, surschnitzel, =schopf, =schwarte, schwarten, lardon, =porc, =cochon, =maiale, =suino, " +
                "cotechino, =wurstel, andouille",
            // Eine Gefluegelwurst ist kein Schwein, und die Palatschinke ein Pfannkuchen.
            except = "palatschinke, speckstein, käseaufschnitt, poulet, geflügel, huhn, hühn, hähnchen, pute, " +
                "trute, truthahn, chicken, *gewürz, *gewürzmischung",
        )

        val LAMB = lexicon.wordSet(
            "=lamm, lamm*, *lamm, gigot, hammel, =schaf, schaffleisch, zicklein, gitzi, =lamb, =mutton, =agneau, " +
                "=agnello, =mouton, =abbacchio",
            except = "=flamm, osterlamm, *gewürz, *gewürzmischung",
        )

        val OFFAL = lexicon.wordSet(
            "=leber, leber*, *leber, =niere, =nieren, =nierli, =nierchen, kalbsniere, kalbsnierli, schweinsniere, " +
                "lammniere, rindsniere, kutteln, =kuttel, kaldaunen, =pansen, milken, =bries, *bries, rindszunge, " +
                "kalbszunge, schweinszunge, ochsenzunge, lammzunge, =zunge, zungenwurst, kalbsherz, rinderherz, " +
                "rindsherz, schweineherz, schweinsherz, hühnerherz, hähnchenherz, pouletherz, geflügelherz, " +
                "entenherz, putenherz, =hirn, kalbshirn, schweinshirn, beuschel, kalbslunge, =lunge, foie gras, " +
                "kalbskopf, ochsenmaul, blutwurst, blunzen, =blunze, saumagen, hühnermagen, entenmagen, " +
                "kalbsmagen, muskelmagen, =innereien, trippa, =haggis",
            except = "leberkäse, kleber, lebertran",
        )

        /** Hackfleisch in seinen Schreibweisen - ohne das blosse "gehackt". */
        val MINCED = lexicon.wordSet(
            "hack*, ghackets, ghackts, faschiert*, =haschee, köttbullar, meatball",
            except = "=hacken, =hacke, =hackt, hackbrett",
        )
        const val MINCED_NOUN = "gehacktes"
        val AFTER_A_NOUN =
            setOf("mit", "vom", "von", "und", "gemischt", "halb", "an", "auf", "im", "in", "zum", "zu", "oder")

        /** Gerichte und Produkte, die nach Fleisch heissen - fuer "vegane Bratwurst" und Verwandte. */
        val MEAT_DISHES = lexicon.wordSet(
            "schnitzel, steak, burger, nuggets, geschnetzeltes, gyros, kebab, döner, frikadelle",
        )

        /**
         * Gerichte, die aus Fleisch sind, solange der Name nichts anderes sagt - siehe [hasMeatDish].
         * Ein Gewuerz heisst nur danach.
         */
        val MEAT_DISH_NAMES = lexicon.wordSet(
            "schnitzel, steak, gulasch, kotelett, geschnetzeltes, gschnetzelt, gschnetzlet, gschnätzlet, " +
                "frikadelle, bulette, =köfte, kofta, piccata, " +
                "saltimbocca, gyros, kebab, =kebap, döner, souvlaki, shawarma, cordon*",
            except = "steakhouse, steakhaus, *gewürz, *gewürzmischung, krautsteak",
        )

        /** Was vor "-frikadellen", "-piccata" oder "-steak" steht, wenn kein Fleisch darin ist. */
        val MEATLESS_BASE = lexicon.wordSet(
            "zucchini*, zucchetti*, aubergine*, melanzan*, sellerie*, kohl*, rotkohl*, weisskohl*, blumenkohl*, " +
                "karfiol*, broccoli*, brokkoli*, wirsing*, wirz*, kürbis*, karotte*, rüebli*, möhre*, rande*, " +
                "=bete, =beete, spinat*, mangold*, lauch*, fenchel*, spargel*, champignon*, *pilz, *pilze, *pilzen, " +
                "pilz*, schwammerl*, parasol*, kartoffel*, erdäpfel*, süsskartoffel*, linse*, kichererbse*, bohne*, " +
                "erbse*, mais*, polenta*, hirse*, quinoa*, hafer*, grünkern*, dinkel*, couscous*, bulgur*, griess*, " +
                "getreide*, nuss*, haselnuss*, walnuss*, baumnuss*, jackfruit*, falafel*, tofu*, seitan*, tempeh*, " +
                "soja*, melone*, halloumi*, käse*, feta*, mozzarella*, camembert*, topfen*, lachs*, thon*, =tuna, " +
                "kabeljau*, dorsch*, zander*, forelle*, saibling*, hecht*, egli*, felchen*, heilbutt*, steinbutt*, " +
                "scholle*, seezunge*, seeteufel*, hering*, matjes*, karpfen*, wels*, waller*, makrele*, sardine*, " +
                "dorade*, steinbeisser*, garnele*, crevette*, scampi*, krabbe*, hummer*, muschel*, thun*, " +
                "schwertfisch*, seelachs*, pangasius*, rotbarsch*, wolfsbarsch*, butterfisch*, gemüse, fisch, " +
                "eierschw*",
        )

        /** Fleisch, das zu keiner der Abneigungen gehoert - es zaehlt fuer "vegetarisch". */
        val OTHER_MEAT = lexicon.wordSet(
            "fleisch*, *fleisch, =wild, hirsch*, reh*, rehrücken, kaninchen, coniglio, =hase, wildhase, feldhase, " +
                "hasenpfeffer, hasenrücken, hasenkeule, hasenfilet, hasenragout, hasenlauf, hasenläuf, " +
                "hasenschlegel, hasenschlögel, hasenschenkel, hasenbraten, =gams, gams*, gäms*, pferde*, " +
                "straussenfilet, bison*, büffelfilet, rentier*, känguru, froschschenkel, wildbret, wildragout, " +
                "wildpfeffer, wildfond, wildjus, voressen, nierstück, rollbraten, schmorbraten, krustenbraten, " +
                "schulterbraten, halsbraten, jungfernbraten, festtagsbraten, markbein, markknochen, suppenknochen, " +
                "knochenbrühe, knochenbouillon, bratenfond, bratensauce, bratensosse, bratenjus, bratensaft*, " +
                "bratenfett, bratlfett, =jus, demi glace, gelatine, lungenbraten, cevapcici, cevapi, pljeskavica, " +
                "sucuk, merguez, =viande, =viandes, =carne, =carni, =macinato, =lapin, =foie, =gesiers, =gibier, " +
                "=cervo, =cinghiale, =sanglier, =chevreuil, filet mignon, filets mignon",
            except = "fruchtfleisch, kürbisfleisch, kokosfleisch, kokosnussfleisch, tomatenfleisch, avocadofleisch, " +
                "mangofleisch, melonenfleisch, krebsfleisch, krabbenfleisch, muschelfleisch, hummerfleisch, " +
                "fischfleisch, orangenfleisch, olivenfleisch, pfirsichfleisch, birnenfleisch, apfelfleisch, " +
                "zitronenfleisch, papayafleisch, ananasfleisch, grapefruitfleisch, fleischtomate, fleischig, " +
                "hirschhornsalz, eiervoressen, reherl, rehling, rehpilz, rehydr, *gewürz, *gewürzmischung, " +
                // Diese haben nur die Form.
                "rentier guetzli, rentier keks, rentier toast, rentier schokolade, =rentiere, känguru keks, " +
                "sin carne, senza carne, non carne, sans viande",
        )

        /** Alles, was ein Tier an Land nennt. */
        val MEAT = POULTRY + BEEF + PORK + LAMB + MINCED + OTHER_MEAT + MEAT_DISH_NAMES

        /** Und was nur so heisst wie Fleisch - daran erkennt man die "vegane Bratwurst". */
        val MEAT_NAMES = POULTRY + BEEF + PORK + LAMB + MINCED + MEAT_DISHES

        /** Worcestersauce zaehlt mit: Sie wird aus Sardellen gemacht. */
        val FISH = lexicon.wordSet(
            "fisch, lachs, =thon, thon*, =tuna, forelle, kabeljau, =skrei, skreifilet, dorsch, pollack, sardel, " +
                "sardine, anchov, anschovi, pangasius, makrele, hering, bückling, matjes, zander, egli*, =felchen, " +
                "felchen*, reinanke, saibling, dorade, =dorada, branzino, *brasse, *brassen, =barsch, barschfilet, " +
                "wolfsbarsch, rotbarsch, seebarsch, viktoriabarsch, flussbarsch, zackenbarsch, =loup, seewolf, " +
                "steinbeisser, snapper, seeteufel, scholle, flunder, seezunge, rotzunge, heilbutt, steinbutt, =butt, " +
                "=rochen, rochenflügel, karpfen, =hecht, hecht*, seehecht, tilapia, =wels, welsfilet, =waller, " +
                "wallerfilet, =aal, aalfilet, räucheraal, =stör, störfilet, kaviar, =rogen, seehasenrogen, surimi, " +
                "sushi, sashimi, bacalhau, bacalao, =salmon, bottarga, sprotte, =renke, renken*, rollmops, =lox, " +
                "gravlax, =graved, bonito, =dashi, worcester, worchester, goldbrasse, meerbrasse, brassenfilet, " +
                "tonno*, tonnato, merlan*, wittling, barramundi, rotbarbe, meerbarbe, meeräsche, =äsche, " +
                "äschenfilet, =huchen, huchenfilet, =hoki, hokifilet, =schlei, =schleie, =schleien, schleienfilet, " +
                "limande*, mahi mahi, escolar, kingklip, steinköhler, köhlerfilet, trüsche, =alici, tobiko, masago, " +
                "ikura, taramas, =fish, fishsauce, nam pla, nuoc mam, =garum, colatura, ikan bilis, goldbutt, " +
                "glattbutt, klieschenfilet, =kliesche, =klieschen, =orata, =turbot, turbotfilet, saint pierre, " +
                "meerwolf, =äschen, =brachse, =brachsen, =albeli, =balchen, rotauge, schwarzfeder, unagi, hamachi, " +
                "pollock, merluz, =merlu, cabillaud, sanderfilet, nilbarsch, =leng, blauleng, =lumb, lumbfilet, " +
                "knurrhahn, gelbschwanz, roter thun, =dentex, kretzer, bodenseefelchen, felchenfilet, lottefilet, " +
                "lottemedaillon, lotte filet, lotte medaillon, " +
                // "Sole" allein ist auch die Lake, in der Feta liegt.
                "solefilet, sole filet, sole meunière, " +
                "=poisson, =poissons, =saumon, =morue, =truite, =truites, =anchois, =maquereau, =maquereaux, " +
                "=hareng, =harengs, =pesce, =salmone, =merluzzo, acciug, =trota, =trote, =sgombro, =spigola, " +
                "=baccala, =sogliola, =platessa, =nasello",
            // Sushi-Reis ist Reis.
            except = "fischerl, tintenfisch, lachsschinken, flachs, auberginenkaviar, veggiekaviar, algenkaviar, " +
                "sushireis, sushiessig, sushimatte, sushiingwer, sushinori, unagi art, spezifisch, pazifisch, " +
                "*gewürz, *gewürzmischung",
        )

        /**
         * "Frutti di Mare" steht als "di Mare" da: Laenger als zwei Woerter kann ein Eintrag nicht sein.
         * Surimi ist Fisch, der nach Krebs schmeckt - meist mit Extrakt aus Krebstieren.
         */
        val SEAFOOD = lexicon.wordSet(
            "garnele, crevette, krevette, scampi, =scampo, muschel, tintenfisch, calamar, kalmar, " +
                "krabbe, hummer, krebs, krustentier, schalentier, meeresfrücht, meeresfrucht, =di mare, seafood, " +
                "=auster, austern*, shrimp, schrimps, prawn, langustine, languste, gamba, oktopus, octopus, pulpo, " +
                "=sepia, sepia*, vongole, =cozze, =krake, kraken*, seeigel, =moules, kaisergranat, saint jacques, " +
                "st jacques, =crab, =crabs, surimi, oyster, xo sauce, =clam, =clams, langostino, krupuk, kroepoek, " +
                "belacan, =terasi, =trassi, wellhornschnecke, meeresschnecke, seeschnecke, weinbergschnecke, " +
                "escargot, " +
                "=huitre, =huitres, =palourde, =palourdes, =homard, =calmar, =calmars, =encornet, =encornets, " +
                "=poulpe, =poulpes, =seiche, =seiches, =crabe, gamber, =polpo, =seppia, =seppie, =totani, " +
                "=aragosta, =astice, =granchio",
            except = "oyster mushroom, austernpilz, austernseitling, =muscheli, muschelnudel, muschelteigwaren, " +
                "muschelpasta",
        )

        val MUSHROOMS = lexicon.wordSet(
            "pilz, champignon, schwammerl, eierschwamm, eierschwämm, stockschwämm, =schwämme, =schwämmli, " +
                "egerling, seitling, shiitake, shitake, morchel, portobello, pfifferling, funghi, =fungi, porcini, " +
                "mushroom, enoki, shimeji, maitake, röhrling, reizker, parasol, judasohr, mu err, totentrompete, " +
                "herbsttrompete, rotkappe, hallimasch, reherl, cremini, crimini, =champis, bovist, pioppini, " +
                "kaiserling, igelstachelbart, =cepes, girolle, =nameko",
            except = "edelpilz",
        )
        val TRUFFLES = lexicon.wordSet("trüffel, tartufo, tartufi")
        val CONFECTIONERY = lexicon.wordSet("schoko, kuvertüre, kakao, praline, nougat, marzipan")

        val ONIONS = lexicon.wordSet(
            "zwiebel, schalotte, =bölle, böllen*, =zibele, cipolla, cipolle, cipollotti, =onion, =onions, " +
                "echalote, schluppe",
            except = "cipollata",
        )

        /** Baerlauch zaehlt mit: Er schmeckt nach Knoblauch und heisst nicht umsonst wilder Knoblauch. */
        val GARLIC = lexicon.wordSet("knoblauch, knobli, aioli, =aglio, garlic, bärlauch, knofel, =knofi")
        val CORIANDER = lexicon.wordSet("koriander, cilantro, coriander")

        /** Olivenoel ist keine Olive. */
        val OLIVES = lexicon.wordSet("olive, tapenade", except = "öl, oil")
        val AUBERGINE = lexicon.wordSet(
            "aubergine, melanzan, eierfrucht, eggplant, baba ganoush, baba ghanoush, moussaka",
        )

        /**
         * Kohl im Sinn von "Kohl & Rosenkohl": Kopfkohl, Blattkohl, Sauerkraut. Blumenkohl,
         * Brokkoli und Kohlrabi sind eigene Gemuese und zaehlen nicht dazu.
         */
        val CABBAGE = lexicon.wordSet(
            "=kohl, kabis, chabis, rosenkohl, weisskohl, rotkohl, grünkohl, spitzkohl, chinakohl, schwarzkohl, " +
                "federkohl, palmkohl, wirsing, wirz, sauerkraut, rotkraut, weisskraut, blaukraut, spitzkraut, " +
                "=kraut, krautsalat, krautwickel, krautfleckerl, krautstrudel, krautkopf, krautroulade, " +
                "krautkrapfen, kohlroulade, kohlsprosse, kohlsuppe, kohleintopf, kohlgemüse, kohlblatt, " +
                "kohlblätter, kohlwickel, kohlkopf, coleslaw, kimchi, pak choi, pak choy, bok choy, cavolo nero",
        )

        val HOT_FOOD = lexicon.wordSet(
            "chili, chilli, peperoncin, jalapeno, cayenne, sambal, harissa, sriracha, tabasco, habanero, gochujang, " +
                "gochugaru, wasabi, pfefferschote, chipotle, piri piri, =piri, currypaste, vindaloo, arrabbiata, " +
                "arrabiata, =diavolo, =diavola, bird eye, kimchi, nduja, pfefferoni",
        )
        val HOT_LABELS = lexicon.wordSet(
            "=scharf, =scharfe, =scharfer, =scharfes, =scharfen, =scharfem, extrascharf, feurig*, =spicy, " +
                "=piccante, =picante",
        )

        val STRONG_CHEESE = lexicon.wordSet(
            "ziegen*, gorgonzola, roquefort, blauschimmel, edelpilz, blue cheese, stilton, limburger, harzer, " +
                "=munster, munsterkäse, taleggio, romadur, handkäse, chevre, schafskäse, schafkäse, cambozola, " +
                "bavaria blu, danablu, cabrales, fourme, epoisses, weisslacker, quargel, =schimmelkäse, " +
                "edelschimmel, grünschimmel, blaukäse",
            except = "ziegenfleisch",
        )

        /** Tofu und Fleischersatz - nicht aber Sojasauce oder Sojamilch. */
        val SUBSTITUTES = lexicon.wordSet(
            "tofu, seitan, tempeh, fleischersatz, sojageschnetzeltes, sojaschnetzel, sojagranulat, sojahack, " +
                "sojamedaillon, sojawürfel, quorn, =planted, veggieburger, vegiburger, =tvp, erbsenprotein, " +
                "hackersatz",
        )

        /**
         * Ausgenommen ist, was nur so heisst - als ganzer Name ("Hafermilch", "Kokosjoghurt"): Stuende
         * hier bloss "kokos", naehme es in "Joghurt (Kokos)" auch den Joghurt aus.
         */
        val DAIRY = lexicon.wordSet(
            "milch, rahm, sahne, butter, käse, quark, joghurt, jogurt, yoghurt, yogurt, mozzarel, mozarel, parmesan, " +
                "parmigiano, =grana, gruyère, greyerzer, sbrinz, comté, mascarpone, ricotta, crème fraîche, " +
                "=fraiche, crème double, double crème, crème légère, sour cream, emmentaler, =edamer, =feta, feta*, " +
                "*feta, halloumi, haloumi, hallumi, schmand, kefir, =ayran, raclette, gorgonzola, pecorino, burrata, " +
                "robiola, =obers, *obers, oberssauce, oberssosse, oberskren, =topfen, topfen*, *topfen, liptauer, " +
                "=skyr, =ghee, molke, =cheese, philadelphia, cheddar, camembert, =brie, gouda, leerdammer, " +
                "maasdamer, tilsiter, appenzeller, vacherin, reblochon, =tomme, =ziger, schabziger, zigerkrapfen, " +
                "taleggio, asiago, roquefort, stilton, cambozola, chèvre, limburger, =munster, provolone, scamorza, " +
                "fontina, manchego, paneer, labne, raita, =lassi, *lassi, tzatziki, tsatsiki, tsatziki, zaziki, " +
                "=cremefine, qimiq, chantilly, nidel*, nidle*, gervais, fromage, formagg, =séré, blanc battu, " +
                "brimsen, bryndza, quargel, romadur, weisslacker, bavaria blu, danablu, cabrales, fourme, epoisses, " +
                "de moine, etivaz, belper, =sérac, moitié, boursin, cantadou, babybel, camenbert, chavroux, " +
                "chaource, morbier, beaufort, saint albray, jarlsberg, havarti, caciocavallo, stracchino, crescenza, " +
                "whey, kasein, casein, de leche, kefalot, graviera, kasseri, mizithra, montello",
            except = "vegan, kokosmilch*, kokosnussmilch*, kokosrahm*, kokossahne*, kokosbutter*, kokosjoghurt*, " +
                "kokosjogurt*, hafermilch*, haferrahm*, hafersahne*, haferjoghurt*, haferjogurt*, mandelmilch*, " +
                "mandelrahm*, mandelsahne*, mandelbutter*, mandeljoghurt*, mandelricotta*, mandelfeta*, " +
                "mandelparmesan*, cashew*, soja*, soya*, tofu*, reismilch*, reissahne*, lupinenjoghurt*, nussmilch, " +
                "erdnussbutter*, peanut butter*, kakaobutter*, sheabutter*, butternuss*, butternut*, butterbohne*, " +
                "leberkäse, fleischkäse, =stopfen, =dinkelmilch, =dinkelsahne, =hanfmilch, =erbsenmilch, " +
                "=lupinenmilch, kokosobers*, kokosschlagobers*, pflanzenmilch*, pflanzensahne*, pflanzenrahm*, " +
                "pflanzenbutter*, pflanzenjoghurt*, pflanzenjogurt*, pflanzenquark*, pflanzenkäse*",
        )

        /**
         * Nur als Zutat - der Titel nennt ein Gericht, das man selber macht, und was darin ist, sagt
         * dann die Zutatenliste: Ein "Baerlauchpesto" kommt oft ohne Kaese aus. "4 EL Pesto" in der
         * Liste kommt dagegen aus dem Glas.
         */
        val DAIRY_AS_INGREDIENT = lexicon.wordSet(
            "=pesto, pesto*, *pesto, nutella, béchamel, hollandaise, béarnaise, =vanillesauce, =vanillesosse, " +
                "=glace, *glace, vanilleeis, schokoladeneis, schokoeis, milcheis, rahmeis, softeis, fonduemischung, " +
                "ice cream, clotted cream, double cream, whipped cream, heavy cream, irish cream, vanillecreme, " +
                "activia, fruchtzwerg, luftschokolade, mönchskopf, =caramels, rahmcaramel, " +
                // Die Streuwuerze mit Milchzucker.
                "=aromat, " +
                "fertigfondue, baileys, weisse schoko, weisser schoko, weisse schoggi, weisse kuvertüre, raffaello, " +
                "toffifee, brioche, *zopf, eiscreme*, kugel eis, kugeln eis, =schlag, =anken, bocconcini, =harzer, " +
                "mutschli, holländische sauce, holländische sosse, caesar dressing, caesardressing, cordon*, " +
                "pfannkuchen, palatschinke, pancake*, crêpe, windbeutel, profiterole, éclair, panettone, pandoro, " +
                "madeleine, shortbread, petit beurre, toblerone, milka, kinderschokolade, hanuta, snickers, =rocher, " +
                "toffee, ovomaltine, cappuccino, " +
                "=lait, =beurre, =yaourt, =yaourts, =brebis, =vache, =emmental, =cantal, =faisselle, crème liquide, " +
                "crème épaisse, crème fleurette, crème entière, =latte, =burro, =panna, =caciotta, =provola, " +
                "=stracciatella, =fiordilatte, =besciamella, =mucca, =bufala",
            // "Lait de coco", "beurre de cacahuète", "latte di mandorla"
            except = "lait de, lait amande, lait avoine, beurre de, latte di, latte mandorla, burro di, panna vegetale",
        )

        /** Die Honigmelone heisst nur so. */
        val HONEY = lexicon.wordSet("honig", except = "honigmelone, honigpomelo, honigtomate")

        val EGG = setOf(
            "ei",
            "eier",
            "eiern",
            "eigelb",
            "eigelbe",
            "eiweiss",
            "eiweisse",
            "eidotter",
            "eischnee",
            "spiegelei",
            "spiegeleier",
            "ruehrei",
            "ruehreier",
            "omelette",
            "omeletten",
            "omelett",
            "omelettes",
            "omeletts",
            "mayonnaise",
            "mayo",
            "eiklar",
            "dotter",
            "dottern",
            "vollei",
            "huehnerei",
            "wachtelei",
            "entenei",
            "gaenseei",
            "straussenei",
            "freilandei",
            "landei",
            "bioei",
            "eigelben",
            "eidottern",
            "eimasse",
            "eipulver",
            "volleipulver",
            "eistich",
            "eiaufstrich",
            "egg",
            "eggs",
        )

        /**
         * Beginnt mit "Eier" oder endet darauf, ist aber keines: Eierschwaemme sind Pilze, die Eierfrucht
         * eine Aubergine, "alkoholfreier" ist ein Beiwort und das Schokoladenei aus Schokolade.
         */
        val EGG_LOOKALIKES = lexicon.wordSet(
            "eierschw*, eierfrucht*, eiersatz*, eiertomat*, *freier, *feier, *feiern, *schleier, *meier, schoko*, " +
                "marzipan*, nougat*, zucker*, überraschung*",
        )

        /** Nur als Zutat, siehe [DAIRY_AS_INGREDIENT]. Spaetzli sind Teigwaren mit Ei, und Quorn haelt mit Eiweiss zusammen. */
        val EGG_AS_INGREDIENT = lexicon.wordSet(
            "mayonnaise, mayonaise, majonnaise, majonaise, majonäse, *mayo, =majo, aioli, remoulade, tartarsauce, " +
                "tartarsosse, tartaresauce, tartaresosse, tatarsauce, tatarsosse, sauce tartare, cocktailsauce, " +
                "cocktailsosse, calypsosauce, miracel, caesar dressing, caesardressing, hollandaise, " +
                "holländische sauce, holländische sosse, béarnaise, meringue, meringe, =baiser, baiser*, biskuit, " +
                "biskott, bisquit*, *bisquit, löffelbisquit, löffelbisc, biscuitboden, tortenboden, kuchenboden, " +
                "wiener boden, savoiardi, madeleine, panettone, pandoro, zabaione, sabayon, lemon curd, spätzl, " +
                "knöpfli, nockerl, egg noodle, crespelle, pfannkuchen, palatschinke, pancake*, crêpe, blini, " +
                "frittaten, flädli, backerbse, windbeutel, profiterole, éclair, krapfen, brioche, =macaron, " +
                "=macarons, schokokuss, schokoküss, schaumkuss, schaumküss, mohrenkopf, mohrenköpf, quorn, surimi, " +
                "=oeuf, =oeufs, =uovo, =uova, =tuorlo, =tuorli, =albume, =albumi, maionese, =meringhe",
            except = "*mehl",
        )

        /**
         * Ausgenommen sind die glutenfreien Mehle und Teigwaren, und zwar jedes fuer sich: Stuende hier
         * bloss "kartoffel" oder "mandel", fielen auch Kartoffelgnocchi und Mandelkekse durch - beide
         * sind mit Weizenmehl gemacht.
         */
        val GLUTEN = lexicon.wordSet(
            "mehl, weizen, nudel, pasta, spaghetti, spaghettoni, penne, hörnli, brot, semmel, semmerl, couscous, " +
                "kuskus, bulgur, bulghur, gerste, graupen, roggen, dinkel, ebly, freekeh, tortilla, =teig, teig*, " +
                "*teig, blätterteig, kuchenteig, mürbteig, mürbeteig, pizzateig, strudelteig, strudelblätter, " +
                "hefeteig, germteig, brandteig, brotteig, gnocchi, lasagne, toast, brötchen, brötli, weggli, bürli, " +
                "weckerl, =bier, bier*, *bier, knödel, spätzle, spätzli, *spatzen, knöpfli, tagliatelle, tagliolini, " +
                "fettuccin, fusilli, maccheroni, makkaroni, macaroni, maccaroni, magronen, ravioli, tortelloni, " +
                "tortellini, panade, zwieback, wrap, croutons, sojasauce, sojasosse, soyasauce, soyasosse, " +
                "soy sauce, ketjap, kecap, seitan, griess, baguette, brösel, brösmel, brosamen, kadayif, =panko, " +
                "panko*, " +
                "cracker, *zopf, croissant, gipfeli, *gipfel, breze, brezn, bretzel, laugen*, biskuit, =udon, " +
                "=ramen, ramen*, =mie, hafer, =malz, malz*, backmalz, *teigwaren, farfalle, linguine, linguini, " +
                "rigatoni, orecchiette, " +
                "cannelloni, =orzo, pappardelle, bucatini, conchigli, casarecce, caserecce, tortiglioni, capellini, " +
                "vermicelli, mafald, trofie, ditali, strozzapreti, risoni, kritharaki, fideli, müscheli, =muscheli, " +
                "grünkern, =emmer, einkorn, kamut, filo*, fillo*, phyllo*, yufka, =pita, =naan, chapati, =bun, " +
                "*buns, keks, guetzli, waffel, spekulatius, lebkuchen",
            except = "glutenfrei, buchweizen, mehlig, maismehl, maisgriess, maistortilla, maisnudel, maisteigwaren, " +
                "linsenteigwaren, erbsenteigwaren, waffeleisen, gibier, " +
                "maiscouscous, maiswaffel, polenta, kichererbsen, kartoffelmehl, kartoffeltortilla, reismehl, " +
                "reisgriess, reisnudel, reisvermicelli, reisteig, reispapier, reiswaffel, reiscracker, glasnudel, " +
                "konjak, shirataki, =zucchininudeln, =zucchettinudeln, =linsennudeln, =linsenpasta, mandelmehl, " +
                "nussmehl, kokosmehl, kastanienmehl, marronimehl, maronimehl, linsenmehl, erbsenmehl, lupinenmehl, " +
                "sojamehl, hirsemehl, hirsegriess, quinoamehl, amaranthmehl, teffmehl, leinmehl, leinsamenmehl, " +
                "johannisbrot, guarkern, tapioka, maniok, *gewürz, *gewürzmischung",
        )

        /**
         * Nur als Zutat, siehe [DAIRY_AS_INGREDIENT]. "Ehl" ist Mehl: ichkoche.at verschluckt bei Zutaten
         * ohne Menge den ersten Buchstaben.
         */
        val GLUTEN_AS_INGREDIENT = lexicon.wordSet(
            "ciabatta, focaccia, parisette, bagel, brioche, pumpernickel, weggen, =pitas, pitatasche, =panini, " +
                "grissini, salzstange, crostini, bruschetta, biscuit, biscotti, cookie, =oreo, =oreos, cantucc, " +
                "müesli, müsli, granola, béchamel, maultasche, crespelle, wan tan, wonton, gyoza, frühlingsrolle, " +
                "pizzaboden, pizzaböden, flammkuchen, tortenboden, kuchenboden, wiener boden, teriyaki, hoisin, " +
                "ponzu, gochujang, =shoyu, surimi, =ehl, " +
                // Teigwaren
                "fleckerl, hörndl, hörnchen, spirelli, krawättli, zöpfli, bavette, trenette, fregola, cavatelli, " +
                "cavatappi, paccheri, calamarata, bigoli, =pici, gemelli, malloreddus, garganelli, campanelle, " +
                "=ziti, tubetti, tubettini, anelletti, radiatori, tagliarini, =pipe, pipe rigate, mezze maniche, " +
                "cappelletti, agnolotti, mezzelune, nockerl, reibgerstl, noodle, =soba, " +
                // Gebaeck und was aus Teig ist
                "backerbse, frittaten, flädli, palatschinke, pfannkuchen, pancake*, crêpe, blini, krapfen, buchtel, " +
                "striezel, kipferl, klöss, *wecken, =wecke, =weck, schrippe, =einback, stangerl, kornspitz, " +
                "mutschli, =fladen, dürüm, =pide, lavash, lawasch, =roti, piadin, =pinsa, pinsaboden, tramezzin, " +
                "english muffin, donut, doughnut, shortbread, gebäck, =plätzchen, butterplätzchen, biskott, " +
                "bisquit*, *bisquit, löffelbisquit, savoiardi, madeleine, panettone, pandoro, stollen, petit beurre, " +
                "läckerli*, *läckerli, leckerli*, *leckerli, printen, oblate, windbeutel, profiterole, éclair, " +
                "tartelett, tortelett, pastetli, königinpastete, au vent, backmischung, kuchenmischung, einbrenn, " +
                "paniert, cordon*, nugget, fischstäbchen, röstzwiebel, schokokuss, schokoküss, schaumkuss, " +
                "schaumküss, mohrenkopf, mohrenköpf, " +
                // Getreide
                "kernotto, triticale, kornflocken, mehrkorn, getreide, =kleie, cornflakes, krispies, ovomaltine, " +
                "kräcker, =tuc, salzstäng, taboulé, =gluten, =pils, pilsner, pilsener, guinness, " +
                "=farine, =blé, =froment, =seigle, =épeautre, =pâte, =pâtes, =pain, =pains, chapelure, biscotte, " +
                "semoule, boulgour, nouille, =orge, =bière, feuilletée, =farina, =grano, =frumento, " +
                "=farro, =segale, semola, semolino, =vermicelle, =pane, pangrattato, sfoglia, =frolla, =birra",
            // "Farine de riz" und "grano saraceno" sind frei davon.
            except = "farine de, farine riz, farine maïs, farina di, farina riso, farina mais, grano saraceno, " +
                "pâte de, pâte amande, " +
                "glutenfrei, getreidefrei, unpaniert, einwecken, maisfladen, linsenfladen, buchweizenfladen, " +
                "kichererbsenfladen, reisfladen, rice noodle, glass noodle, *gewürz, *gewürzmischung",
        )

        /** Die Kalbsnuss ist ein Stueck Fleisch, die Butternuss ein Kuerbis. */
        val NUTS = lexicon.wordSet(
            "nuss, nüsse, erdnüssli, baumnüssli, haselnüssli, cashewnüssli, mandel, cashew, pistazie, pistac, pecan, " +
                "pekan, peanut, marzipan, nutella, pinienkern, =pinien, pignoli, pinoli, macadamia, nougat, krokant, " +
                "gianduja",
            // "Genuss" nur am Wortende: Sonst steckte er auch in "salzige Nussmischung" - dort als Wortpaar.
            except = "muskatnuss, muskatnüsse, kokosnuss, kokosnüsse, kalbsnuss, schweinsnuss, rindsnuss, rehnuss, " +
                "lammnuss, nussschinken, nussschinkli, butternuss, erdmandel, *genuss, nussfrei",
        )

        /** Nur als Zutat, siehe [DAIRY_AS_INGREDIENT]: Im Pesto aus dem Glas sind Pinienkerne oder Cashews. */
        val NUTS_AS_INGREDIENT = lexicon.wordSet(
            "=pesto, pesto*, *pesto, amaretti*, amarettini*, cantucc, satay, =saté, satésauce, studentenfutter, " +
                "dukkah, raffaello, toffifee, baklava, pralinémasse, pralinenmasse, =nüssli, =nüsschen, erdnüsschen, " +
                "läckerli*, *läckerli, leckerli*, *leckerli, =macaron, =macarons, toblerone, hanuta, snickers, " +
                "=rocher, trail mix, " +
                "=noix, noisette, =amande, =amandes, =pistache, =pistaches, cacahuèt, cacahouèt, =cajou, =pignon, " +
                "=pignons, =grenoble, =noci, =noce, nocciol, mandorl, pistacch, pinol, arachid, anacard",
            // "Noix de muscade", "noix de coco" und "noce moscata" - die "noix de cajou" hat ihr eigenes Wort.
            except = "nüsslisalat, noix de, noix muscade, noix coco, noce moscata, noci moscate, noce di, noci di",
        )

        /** "Tamari" als ganzes Wort - die Tamarinde ist etwas anderes. */
        val SOY = lexicon.wordSet(
            "soja, soya, tofu, edamame, tempeh, =miso, miso*, =tamari, tamarisauce, =shoyu, =natto, teriyaki, " +
                "hoisin, ponzu, ketjap, kecap, gochujang, =soy, soysauce, =yuba, doenjang, doubanjiang, =soia",
        )

        /**
         * Was in einem kohlenhydratarmen Rezept nichts verloren hat: Teigwaren, Brot, Kartoffeln, Getreide,
         * Zucker. Blumenkohlreis und Zucchininudeln sind gerade der Ersatz dafuer.
         */
        val CARBS = lexicon.wordSet(
            "nudel, pasta, spaghetti, penne, hörnli, teigwaren, tagliatelle, tagliolini, fettuccin, linguin, " +
                "fusilli, rigatoni, farfalle, makkaroni, maccheroni, macaroni, magronen, ravioli, tortellini, " +
                "tortelloni, lasagne, cannelloni, pappardelle, orecchiette, bucatini, gnocchi, spätzl, knöpfli, " +
                "maultasche, knödel, brot, brötchen, brötli, weggli, bürli, weckerl, semmel, toast, baguette, " +
                "ciabatta, focaccia, bagel, *zopf, tortilla, teig, mehl, griess, polenta, couscous, bulgur, ebly, " +
                "hirse, quinoa, gerste, graupen, haferflocke, reis, kartoffel, härdöpfel, erdäpfel, erdapfel, " +
                "pommes, zucker",
            except = "=zucchininudeln, =zucchettinudeln, konjak, shirataki, spaghettikürbis, blumenkohlreis, " +
                "karfiolreis, brokkolireis, broccolireis, preiselbeer*, erdbeereis, himbeereis, reisessig, " +
                "mandelmehl, kokosmehl, leinmehl, leinsamenmehl, sojamehl, lupinenmehl, nussmehl, zuckerschote, " +
                "zuckererbse, zuckerhut, zuckerfrei, birkenzucker, *gewürz",
        )
        val LOW_CARB = lexicon.wordSet("low carb, kohlenhydratarm")
        val HEAVY = lexicon.wordParts(
            "sahne",
            "rahm",
            "butter",
            "speck",
            "bacon",
            "mascarpone",
            "paniermehl",
            "frittier",
            "oel",
        )
        val FRIED = KeywordTable.anywhere("frittier", "paniert", "ausbacken", "in oel schwimmend")
        val VEGETABLES = lexicon.wordParts(
            "tomate",
            "zucchini",
            "zucchetti",
            "paprika",
            "peperoni",
            "karotte",
            "rueebli",
            "broccoli",
            "brokkoli",
            "spinat",
            "salat",
            "gurke",
            "lauch",
            "kohl",
            "kabis",
            "aubergine",
            "fenchel",
            "kuerbis",
            "bohnen",
            "erbsen",
            "champignon",
            "pilz",
            "sellerie",
            "mangold",
            "spargel",
            "randen",
        )
        val FAMILY = lexicon.wordParts(
            "pasta",
            "spaghetti",
            "hoernli",
            "gnocchi",
            "pizza",
            "burger",
            "gratin",
            "auflauf",
            "nuggets",
            "lasagne",
            "bolognese",
            "carbonara",
            "fischstaebchen",
            "geschnetzelt",
            "roesti",
            "kartoffelstock",
            "pfannkuchen",
            "crepes",
            "omelette",
            "macaroni",
        )
        val COMFORT = lexicon.wordParts(
            "eintopf",
            "suppe",
            "auflauf",
            "gratin",
            "braten",
            "risotto",
            "gulasch",
            "ragout",
            "schmorbraten",
            "chili",
            "curry",
            "kartoffelstock",
            "lasagne",
            "cremig",
            "fondue",
        )
        val TAKEAWAY = lexicon.wordParts(
            "burger",
            "pizza",
            "curry",
            "thai",
            "kebab",
            "doener",
            "wrap",
            "burrito",
            "taco",
            "nasi",
            "ramen",
            "sushi",
            "bowl",
            "nuggets",
            "gebratener",
            "tikka",
            "korma",
            "gyoza",
            "falafel",
            "teriyaki",
            "satay",
            "quesadilla",
            "fajita",
            "shawarma",
            "pommes",
            "wings",
        )
        val GUT = lexicon.wordParts(
            "linsen",
            "kichererbse",
            "bohnen",
            "vollkorn",
            "haferflocken",
            "joghurt",
            "kefir",
            "sauerkraut",
            "chicoree",
            "artischocke",
            "lauch",
            "zwiebel",
            "knoblauch",
            "fenchel",
            "hafer",
            "quinoa",
            "leinsamen",
            "chia",
            "banane",
            "beeren",
            "spargel",
            "pastinake",
            "ingwer",
        )
        val PROTEIN = lexicon.wordParts(
            "huhn",
            "haehnchen",
            "poulet",
            "thunfisch",
            "lachs",
            "quark",
            "linsen",
            "kichererbse",
            "tofu",
            "tempeh",
            "rind",
            "hack",
            "pute",
            "truthahn",
            "eier",
            "garnele",
            "crevette",
            "skyr",
            "edamame",
            "bohnen",
            "kabeljau",
            "forelle",
            "schwein",
        )
        val SWEET = lexicon.wordParts(
            "zucker",
            "honig",
            "ahornsirup",
            "schokolade",
            "kuvertuere",
            "kakao",
            "vanille",
            "marzipan",
            "nutella",
            "konfituere",
            "marmelade",
            "kondensmilch",
            "karamell",
            "caramel",
            "puddingpulver",
            "agavendicksaft",
            "sirup",
            "streusel",
            "kuchenglasur",
            "biskuit",
            "loeffelbiskuit",
        )

        /** Herzhaft ist alles mit Fleisch, Fisch oder Gemuese - und was nach Kochen statt nach Backen klingt. */
        val SAVORY = MEAT + FISH + VEGETABLES + lexicon.wordParts(
            "zwiebel",
            "knoblauch",
            "bouillon",
            "bruehe",
            "senf",
            "kaese",
            "parmesan",
            "gruyere",
            "sbrinz",
            "mozzarella",
            "feta",
            "petersilie",
            "basilikum",
            "thymian",
            "rosmarin",
            "schnittlauch",
            "oregano",
            "sojasauce",
            "tomatenmark",
            "essig",
            "olivenoel",
            "kartoffel",
            "linsen",
            "kichererbsen",
            "pfeffer",
            "tofu",
            "kapern",
            "oliven",
            "curry",
            "paprikapulver",
            "majoran",
            "salbei",
            "dill",
        )
        val STEAMER = KeywordTable.anywhere(
            "dampfgarer",
            "steamer",
            "dampfgarofen",
            "dampfbackofen",
            "combi steam",
            "combisteam",
            "steamgarer",
            "dampfgargeraet",
            "im dampf garen",
            "im dampfgarer",
        )
        val OVEN = KeywordTable.anywhere(
            "backofen",
            "ofen",
            "backblech",
            "ueberbacken",
            "gratinier",
            "backen",
            "backform",
            "auflaufform",
            "oberhitze",
            "umluft",
            "vorheizen",
        )
        val STOVE = KeywordTable.anywhere(
            "pfanne",
            "topf",
            "anbraten",
            "koecheln",
            "herd",
            "kochen",
            "sieden",
            "aufkochen",
        )
    }
}
