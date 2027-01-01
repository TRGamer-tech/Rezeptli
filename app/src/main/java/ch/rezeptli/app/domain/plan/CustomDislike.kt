package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import ch.rezeptli.app.domain.model.SwissIngredientSynonyms
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.Intolerance

/**
 * Ein eigenes Stichwort unter "Mag ich nicht" - etwa "Rosinen".
 *
 * Frueher traf ein Stichwort nur, wenn es Buchstabe fuer Buchstabe in einem Wort des Rezepts
 * stand: "Pilze" traf weder "Steinpilz" noch "Champignons", "Nüsse" nicht die "Haselnuss" und
 * "Rüebli" kein Rezept, das "Karotten" schreibt. Jetzt wird grosszuegiger verglichen:
 *
 * - Einzahl und Mehrzahl sind dasselbe ("Rosinen" trifft "Rosine", "Nüsse" die "Haselnuss").
 * - Schweizer, hochdeutsche und oesterreichische Namen sind dasselbe ("Rüebli" trifft "Karotten",
 *   "Kartoffeln" die "Erdäpfel").
 * - Wer eine ganze Gruppe eintippt, fuer die es einen Knopf gibt ("Pilze", "Fisch", "Eier"),
 *   meint die Gruppe - samt Champignons, Schwammerl und Thon. Siehe [category] und [allergen].
 *
 * Grosszuegig heisst nicht blind. Ein kurzes Wort steckt zufaellig in vielen anderen: im "Hasenfilet"
 * der Senf, im "Herbsteintopf" die Erbse. Je kuerzer das Stichwort, desto genauer muss es darum
 * stehen - siehe [names]. Und manchmal heisst etwas gleich und ist doch etwas anderes: Wer keinen
 * Lauch mag, will auf Knoblauch nicht verzichten. Solche Namen stehen in [LOOKALIKES].
 */
internal class CustomDislike(text: String) {
    private val key: String = IngredientNameNormalizer.normalize(text)

    /** Die Schreibweisen, unter denen das Stichwort gesucht wird - jede als Liste von Wortstaemmen. */
    private val variants: List<List<String>> = buildList {
        add(stemsOf(key))
        SwissIngredientSynonyms.canonicalFor(text)?.let { add(stemsOf(IngredientNameNormalizer.normalize(it))) }
        addAll(SAME_THING.filter { names -> any { it in names } }.flatten())
    }.filter { it.isNotEmpty() }.distinct()

    val isEmpty: Boolean get() = variants.isEmpty()

    /** Die Abneigung, die gemeint ist, wenn das Stichwort eine ganze Gruppe nennt. */
    val category: Dislike? = CATEGORIES[stemOf(fold(key))]

    /** Ebenso fuer das, was in der App unter den Unvertraeglichkeiten steht: "Eier", "Nüsse". */
    private val allergen: Intolerance? = ALLERGENS[stemOf(fold(key))]

    /**
     * Steckt das Stichwort in diesem Rezept?
     *
     * Nennt es eine Gruppe mit eigenem Knopf, entscheidet dieselbe Einstufung wie beim Knopf - und nur
     * sie: Sie weiss, dass Olivenoel keine Olive ist und Flammkuchen kein Lamm. Die Wurst ist die
     * Ausnahme, denn ihr Knopf heisst Schwein, und gemeint ist auch die aus Poulet.
     */
    fun isIn(traits: RecipeTraits): Boolean {
        val named = category in traits.dislikes || allergen in traits.allergens
        if (named || (category != null && key !in SAUSAGE)) return named
        return isIn(traits.words)
    }

    /**
     * Steht das Stichwort im Rezept? [words] sind die Woerter aus Titel, Zutaten und Notizen.
     *
     * Bei mehreren Woertern ("rote bete") muessen alle vorkommen.
     */
    fun isIn(words: Set<String>): Boolean {
        if (variants.isEmpty()) return false
        val folded = words.map(::fold)
        return variants.any { stems -> stems.all { stem -> folded.any { it.names(stem) } } }
    }

    /** Nennt dieses Wort den Wortstamm - oder stehen seine Buchstaben bloss zufaellig darin? */
    private fun String.names(stem: String): Boolean = when {
        LOOKALIKES[stem].orEmpty().any { it in this } -> false
        // Fuenf Buchstaben am Stueck sind kein Zufall mehr: "Gaenseleberpastete".
        stem.length > MIN_STEM -> stem in this
        // Vorn oder hinten: "Senfsauce" und "Dijonsenf" - aber nicht das "Hasenfilet".
        stem.length == MIN_STEM -> startsWith(stem) || WORD_ENDS.any { endsWith(stem + it) }
        // Hinten geht auch nicht mehr: "Eis" endet wie "Reis" und "Rum" wie "Durum".
        stem.length == MIN_STEM - 1 -> startsWith(stem)
        // "Ei" steckt in Reis, Weizen und Fleisch.
        else -> this == stem
    }

    internal companion object {
        /** Kuerzer wird kein Wortstamm - sonst traefe "Eier" jeden "Reis". */
        private const val MIN_STEM = 4

        /**
         * Die Endungen der Mehrzahl. "-er" fehlt mit Absicht: Es ist selten eine Mehrzahl und
         * meist Teil des Worts - aus "Butter" wuerde sonst "Butt", und der ist ein Fisch.
         */
        private val ENDINGS = listOf("en", "e", "n", "s")

        /** Dasselbe am Ende eines Worts - dort auch verkleinert: "Essiggürkli", "Essiggurkerl". */
        private val WORD_ENDS = ENDINGS + listOf("", "li", "erl", "erln")

        /** Endet wie eine Mehrzahl und ist keine: Aus "Topfen" wuerde "Topf", und der steckt in jedem Eintopf. */
        private val NO_PLURAL = setOf("topfen", "kuchen")

        private val SAUSAGE = setOf("wurst", "wuerste")

        /**
         * Glaettet die Umlaute ganz weg: "nuesse" und "nuss" haben danach denselben Stamm.
         * Verglichen wird immer Geglaettetes mit Geglaettetem.
         */
        fun fold(word: String): String = word.replace("ae", "a").replace("oe", "o").replace("ue", "u")

        /** Der Wortstamm ohne Mehrzahl-Endung - soweit danach genug uebrig bleibt. */
        fun stemOf(word: String): String {
            if (word in NO_PLURAL) return word
            val ending = ENDINGS.firstOrNull { word.endsWith(it) && word.length - it.length >= MIN_STEM }
            return if (ending == null) word else word.dropLast(ending.length)
        }

        private fun stemsOf(normalized: String): List<String> =
            normalized.split(' ').filter { it.isNotEmpty() }.map { stemOf(fold(it)) }

        /** Ein Name, wie man ihn liest, als Wortstaemme. */
        private fun read(name: String): List<String> = stemsOf(IngredientNameNormalizer.normalize(name))

        private fun names(list: String): List<String> = list.split(',').map { it.trim() }

        /** Wer das eintippt, meint die ganze Gruppe - geschrieben als geglaetteter Wortstamm. */
        private val CATEGORIES: Map<String, Dislike> = mapOf(
            Dislike.PILZE to "Pilze, Pilz, Schwammerl, Schwämme",
            Dislike.FISCH to "Fisch, Fische",
            Dislike.MEERESFRUECHTE to "Meeresfrüchte, Schalentiere, Krustentiere",
            Dislike.POULET to "Geflügel, Poulet, Huhn, Hähnchen, Hühnchen, Hendl",
            Dislike.RIND to "Rind, Rindfleisch, Kalb, Kalbfleisch",
            Dislike.SCHWEIN to "Schwein, Schweinefleisch, Schweinsfleisch, Wurst, Würste",
            Dislike.LAMM to "Lamm, Lammfleisch",
            Dislike.INNEREIEN to "Innereien",
            Dislike.ZWIEBELN to "Zwiebel, Zwiebeln",
            Dislike.KNOBLAUCH to "Knoblauch, Knobli",
            Dislike.KORIANDER to "Koriander",
            Dislike.OLIVEN to "Olive, Oliven",
            Dislike.AUBERGINE to "Aubergine, Auberginen, Melanzane",
            Dislike.KOHL to "Kohl, Kabis",
            Dislike.SCHARF to "Scharf, Scharfes",
            Dislike.TOFU to "Tofu, Fleischersatz",
        ).byStem()

        private val ALLERGENS: Map<String, Intolerance> = mapOf(
            Intolerance.EIER to "Ei, Eier",
            Intolerance.NUESSE to "Nuss, Nüsse",
            Intolerance.GLUTEN to "Gluten",
            Intolerance.LAKTOSE to "Laktose, Milchprodukte",
            Intolerance.SOJA to "Soja",
        ).byStem()

        private fun <T> Map<T, String>.byStem(): Map<String, T> = flatMap { (group, list) ->
            names(list).map { stemOf(fold(IngredientNameNormalizer.normalize(it))) to group }
        }.toMap()

        /**
         * Dasselbe unter verschiedenen Namen. Zwei Drittel der deutschsprachigen Karten kommen aus
         * Oesterreich: Wer "Kartoffeln" ausschliesst, meint auch die Erdaepfel.
         *
         * Die Liste steht hier und nicht bei [SwissIngredientSynonyms]: An deren Namen haengt, welche
         * Zeilen einer Einkaufsliste zusammengehoeren - auch bei Listen, die schon abgehakt sind.
         */
        private val SAME_THING: List<List<List<String>>> = listOf(
            "Kartoffel, Erdäpfel, Härdöpfel",
            "Tomate, Paradeiser",
            "Aprikose, Marille",
            "Blumenkohl, Karfiol",
            "Rosenkohl, Kohlsprossen",
            "Bohnen, Fisolen",
            "Mais, Kukuruz",
            "Quark, Topfen",
            "Sahne, Rahm, Obers",
            "Meerrettich, Kren",
            "Johannisbeere, Ribisel",
            "Zwetschge, Zwetschke",
            "Feldsalat, Nüsslisalat, Vogerlsalat",
            "Rosinen, Sultaninen, Weinbeeren",
            "Rote Bete, Rote Beete, Rote Rüben, Randen",
        ).map { list -> names(list).map(::read) }

        /**
         * Was denselben Namen traegt und etwas anderes ist - zu jedem Stichwort, woran es sich in den
         * echten Titeln verfing.
         */
        private val LOOKALIKES: Map<String, List<String>> = mapOf(
            "Lauch" to "Knoblauch, Bärlauch, Schnittlauch",
            "Apfel" to "Erdapfel, Granatapfel, Apfelsine",
            "Nuss" to "Muskatnuss, Kokosnuss, Butternuss, Kalbsnuss, Schweinsnuss, Rindsnuss, Rehnuss, Nüssli, " +
                "Nüssler, Genuss",
            "Erbse" to "Kichererbse, Backerbse",
            "Bohne" to "Tonkabohne, Kaffeebohne",
            "Kartoffel" to "Süsskartoffel",
            "Kürbis" to "Kürbiskern",
            "Kümmel" to "Kreuzkümmel, Schwarzkümmel",
            "Paprika" to "Paprikapulver, Rosenpaprika",
            "Kraut" to "Kräuter, Krautstiel, Bohnenkraut",
            "Mandel" to "Erdmandel",
            "Kirsche" to "Kirschtomate",
            "Hirse" to "Hirsch",
            "Mais" to "Maispoularde, Maispoulet, Maishuhn, Maishendl, Maishähnchen",
            "Obers" to "Oberschale, Oberseite, Oberste",
            "Kuchen" to "Küchenkräuter, Küchenkraut",
            "Tee" to "Teewurst, Teelöffel",
            "Milch" to "Kokosmilch, Kokosnussmilch, Mandelmilch, Hafermilch, Sojamilch, Reismilch",
            "Butter" to "Buttermilch, Butternuss, Butternut, Erdnussbutter, Kakaobutter",
            "Käse" to "Leberkäse, Fleischkäse",
            "Zucker" to "Zuckerschote, Zuckererbse, Zuckermelone, Zuckermais, Zuckerhut",
            "Pfeffer" to "Pfefferminz, Pfefferoni",
            "Wein" to "Schwein, Weintraube, Weinbeere, Weinblatt, Weinblätter, Weinstein",
            "Reis" to "Erdbeereis, Himbeereis, Heidelbeereis, Wassereis",
            "Schinken" to "Palatschinke",
            "Leber" to "Leberkäse, Kleber",
            "Ente" to "Dente, Segmente",
            "Hase" to "Haselnuss",
            "Wild" to "Wildreis, Wildkräuter",
            "Eis" to "Eisberg, Eisbein, Eiswürfel",
            "Rum" to "Rumpsteak",
        ).entries.associate { (name, others) ->
            read(name).single() to names(others).map { fold(IngredientNameNormalizer.normalize(it)) }
        }
    }
}
