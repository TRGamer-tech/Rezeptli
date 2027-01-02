package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientNameNormalizer

/**
 * Ein Name, wie er in einem Rezept steht - eine Zutat, eine Notiz dazu oder der Titel -,
 * zerlegt in Woerter.
 *
 * Dazu kommen die Wortpaare: Zwei aufeinanderfolgende Woerter gelten auch als eines. So
 * heisst "Ziegen-Frischkäse" dasselbe wie "Ziegenfrischkäse", "Crème fraîche" laesst sich
 * als ein Begriff erkennen, und "Mu-Err" ebenso.
 *
 * Was der Name ausdruecklich ausschliesst, fehlt hier - siehe [withoutNegated].
 */
internal class Phrase private constructor(val words: List<String>) {
    constructor(text: String) : this(withoutNegated(wordsOf(text)))

    val pairs: List<String> = words.zipWithNext { first, second -> first + second }

    private var askedLexicon: Lexicon? = null
    private var hits = 0L

    /** Welche Listen von [lexicon] hier anschlagen. Gefragt wird oft, nachgeschlagen nur einmal. */
    fun hitsIn(lexicon: Lexicon): Long {
        if (askedLexicon !== lexicon) {
            hits = lexicon.hitsIn(this)
            askedLexicon = lexicon
        }
        return hits
    }

    companion object {
        private const val MIN_LENGTH = 2

        private fun wordsOf(text: String): List<String> =
            IngredientNameNormalizer.normalize(text).split(' ').filter { it.length >= MIN_LENGTH }

        /**
         * Eine Zutatenzeile als Ganzes - und dazu jeder Teil fuer sich, wenn sie mehreres nennt.
         *
         * "Butter oder vegane Margarine" galt frueher als vegan: Der Vermerk nahm die ganze Zeile aus, auch
         * die Butter davor. Nun zaehlt jeder Teil, und in einem davon steckt Milch. Lieber fehlt jemandem ein
         * Rezept, das sich auch ohne kochen liesse, als dass er isst, was er nicht vertraegt.
         *
         * Die Zeile als Ganzes bleibt dabei: Was bisher auffiel, faellt damit weiterhin auf.
         *
         * [translation] ist der hochdeutsche Name ihres letzten Worts. Er steht an dessen Stelle, denn was
         * davor steht, gilt auch fuer ihn: "Veganer Rahm" ist vegane Sahne.
         */
        fun readingsOf(line: String, translation: String? = null): List<Phrase> {
            val text = withoutDishInPurpose(line)
            val parts = partsOf(text)
            val readings = if (parts.size > 1) listOf(Phrase(text)) + parts else listOf(Phrase(text))
            if (translation == null) return readings

            // Fehlt das letzte Wort, war es ausgeschlossen: "Nudeln ohne Eier".
            val last = parts.lastOrNull()?.words?.takeIf { it.lastOrNull() == wordsOf(text).lastOrNull() }
            return readings + listOfNotNull(last?.let { Phrase(it.dropLast(1) + wordsOf(translation)) })
        }

        private fun partsOf(line: String): List<Phrase> {
            val parts = mutableListOf(mutableListOf<String>())
            var isReplaced = false
            withoutNegated(wordsOf(spelledOut(line))).forEach { word ->
                if (word in JOINTS) {
                    // "Ei-Ersatz für 2 Eier" enthaelt keine.
                    val before = parts.last().lastOrNull()
                    isReplaced = word == "fuer" && before != null && before.endsWith("ersatz")
                    parts += mutableListOf<String>()
                } else if (!isReplaced) {
                    parts.last() += word
                }
            }
            return parts.filter { it.isNotEmpty() }.map { Phrase(it) }
        }

        /** Schreibt als "oder" aus, was die Zeile mit Zeichen sagt - nach dem Glaetten sind sie weg. */
        private fun spelledOut(line: String): String {
            var text = line
            if ('/' in text) text = SLASH.replace(text, OR)
            if (" o." in text) text = SHORT_OR.replace(text, OR)
            if (text.any { it in "(,;–:" }) {
                text = SOMETHING_ELSE.replace(text, OR)
                // "Hackfleisch (Rind oder Lamm)": Was vor der Klammer steht, gilt fuer jede Wahl darin.
                text = CHOICE.replace(text) { match ->
                    val (head, choices) = match.destructured
                    choices.split(BETWEEN_CHOICES).joinToString(OR) { "$head $it" } + OR
                }
            }
            return text
        }

        /**
         * Nimmt das Gericht heraus, fuer das eine Zutat gedacht ist: "Öl für die Pancakes" ist nur Oel, und
         * "Für die Bolognese" ist bloss eine Ueberschrift.
         *
         * Ein Rezept fuer vegane Pancakes verschwand sonst wegen seines Oels. Was wirklich darin steckt, hat
         * seine eigene Zeile. Alles andere hinter "für" zaehlt weiterhin, und nach einem Doppelpunkt beginnt
         * etwas Neues. Auch eine Mischung oder ein Teig "für Pancakes" bleibt, was er ist.
         */
        private fun withoutDishInPurpose(line: String): String {
            if (!line.contains("für ", ignoreCase = true)) return line
            return PURPOSE.replace(line) { match ->
                val before = line.take(match.range.first)
                val isReadyMade = READY_MADE.containsMatchIn(before) && !before.contains("gewürz", ignoreCase = true)
                if (isReadyMade) match.value else HOME_MADE_DISH.replace(match.value, "")
            }
        }

        private const val OR = " oder "

        private val PURPOSE = Regex("""(?<!\p{L})für\s+[^:;,()\d]+""", RegexOption.IGNORE_CASE)
        private val READY_MADE = Regex("""mischung|mix|teig|boden|böden|fertig|pulver""", RegexOption.IGNORE_CASE)

        /** Gerichte, die man selber macht und deren Name noch nichts darueber sagt, was in dieser Zeile steht. */
        private val HOME_MADE_DISH = Regex(
            "[\\p{L}-]*(?:pancake|pfannkuchen|palatschinke|cr[eê]pe|crespelle|omelett|blini|frittaten|flädli|waffel|" +
                "krapfen|buchtel|striezel|kipferl|klöss|knödel|muffin|cookie|guetzli|plätzchen|kekse|brownie|donut|" +
                "windbeutel|profiterole|éclair|madeleine|lasagne|maultasche|frühlingsroll|gyoza|flammkuchen|" +
                "bruschetta|crostini|bolognese|ragout|ragù|roulade|medaillon|plätzli|schnitzel|steak|gulasch|" +
                "kotelett|geschnetzelt|frikadelle|bulette|köfte|kofta|piccata|saltimbocca|gyros|keba[bp]|döner|" +
                "souvlaki|shawarma|cordon bleu|béchamel)\\p{L}*",
            RegexOption.IGNORE_CASE,
        )

        /** Hier faengt in einer Zutatenzeile etwas Neues an. */
        private val JOINTS: Set<String> = setOf("oder", "od", "und", "sowie", "mit", "in", "fuer") +
            "bzw beziehungsweise resp respektive alternativ wahlweise ersatzweise notfalls".split(' ') +
            "ev evt evtl eventuell allenfalls ggf gegebenenfalls falls wenn bedarf wunsch".split(' ') +
            "auch gern gerne optional".split(' ')

        /** "Milch/Hafermilch" - aber nicht "1/2". */
        private val SLASH = Regex("""(?<!\d)/|/(?!\d)""")
        private val SHORT_OR = Regex("""(?<=\s)o\.(?=\s)""", RegexOption.IGNORE_CASE)

        private const val FREE_OF = "vegan|vegetarisch|pflanzlich|fleischlos|la[kc]tosefrei|glutenfrei"

        /** Zeichen, nach denen nicht dasselbe naeher beschrieben wird, sondern etwas anderes kommt. */
        private val SOMETHING_ELSE = listOf(
            // "2 Eier (vegan: Leinsamen)" und "Butter vegan: Margarine"
            """[(,;–](?=[^(),;:]*:)""",
            """\b(?=(?:$FREE_OF)\s*:)""",
            // "Butter (Margarine geht auch)"
            """[(,;–](?=[^)]*\b(?:auch|geht|gehen|möglich|klappt|funktioniert)\b)""",
            // "Poulet, Tofu oder Seitan" und "Rahm, veganer Rahm" - aber nicht "Rahm, vegan"
            """[,;–](?=\s*(?:tofu|soja|seitan|planted|\p{L}+[- ]?ersatz\b))""",
            """[,;–](?=\s*(?:$FREE_OF)e[rsnm]?\s+\p{L})""",
            // "Zuckerersatz, 2 Eier" - aber nicht "Milch, 3,5 % Fett"
            """[,;](?=\s+\d+\s+\p{L}{2})""",
        ).joinToString("|").toRegex(RegexOption.IGNORE_CASE)

        /** Kopf und Auswahl: "Hackfleisch (Rind oder Lamm)", "Milch, laktosefrei oder normal". */
        private val CHOICE = Regex(
            """^([^(,]+)[(,](?!\s*(?:ohne|statt|anstatt)\b)([^)]*\b(?:oder|bzw)\b[^)]*)\)?""",
            RegexOption.IGNORE_CASE,
        )
        private val BETWEEN_CHOICES = Regex("""[,;]|\b(?:oder|bzw)\b\.?""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Laesst weg, was nicht im Rezept steckt, weil es dasteht: "Tiramisu ohne Ei", "Margarine statt Butter".
 *
 * Sonst verstecken sich genau die Rezepte vor jemandem, die fuer ihn gemacht sind - das Tiramisu ohne Ei
 * vor allen, die keine Eier vertragen. Weggelassen wird nur das eine Wort danach und, was mit "und" oder
 * "oder" daran haengt ("ohne Ei und Milch"): Lieber bleibt ein Wort zu viel stehen als eines zu wenig.
 */
internal fun withoutNegated(words: List<String>): List<String> {
    if (words.none { it in NEGATIONS }) return words
    val kept = mutableListOf<String>()
    var index = 0
    while (index < words.size) {
        if (words[index] !in NEGATIONS) {
            kept += words[index++]
            continue
        }
        index += 2
        // "ohne Ei und Milch" - aber "ohne Backen und mit Banane".
        while (words.getOrNull(index) in LISTING && words.getOrNull(index + 1) !in ENDS_A_LIST) index += 2
    }
    return kept
}

private val NEGATIONS = setOf("ohne", "statt", "anstatt")
private val LISTING = setOf("und", "oder")
private val ENDS_A_LIST = setOf(null, "mit", "auf", "an", "in", "im", "aus", "vom", "von", "dafuer", "trotzdem")

/**
 * Eine Liste von Stichwoertern, an der eine Einstufung haengt - samt Ausnahmen.
 *
 * Deutsche Zutaten sind Zusammensetzungen, und nicht jede meint, was in ihr steckt: In
 * "Flammkuchen" steckt "Lamm", in "Zitronenrinde" das "Rind", in "garnieren" die "Niere" und
 * in "Sauerteigansatz" die "Gans". Frueher galt jedes Stichwort irgendwo im Wort - an echten
 * Rezeptseiten gemessen machte das aus Flammkuchen ein Lammgericht und aus gehackten Tomaten
 * Hackfleisch. Darum sagt jedes Stichwort, wie es passen muss:
 *
 * - `=wort` nur als ganzes Wort ("=ente" passt nicht auf "al dente"),
 * - `wort*` am Wortanfang ("lamm*" passt auf "Lammkotelett", nicht auf "Flammkuchen"),
 * - `*wort` am Wortende ("*leber" passt auf "Kalbsleber"),
 * - sonst irgendwo im Wort ("champignon" passt auf "Champignonsuppe").
 *
 * Geschrieben werden die Stichwoerter, wie man sie liest - mit Umlauten; verglichen wird in
 * der geglaetteten Form der Zutatennamen.
 */
internal class WordSet(
    private val lexicon: Lexicon,
    /** Das Bit der Liste im [Lexicon] - oder mehrere, wenn sie mehrere Listen zusammenfasst. */
    private val bits: Long,
) {
    /** Trifft die Liste dieses eine Wort? */
    fun matches(word: String): Boolean = isAmong(lexicon.hitsAt(word))

    /** Kommt eines der Stichwoerter in [phrase] vor? */
    fun isIn(phrase: Phrase): Boolean = isAmong(phrase.hitsIn(lexicon))

    /** Ist die Liste unter denen, die das [Lexicon] als Treffer gemeldet hat? */
    fun isAmong(hits: Long): Boolean = hits and bits != 0L

    /** Beide Listen in einer - jede mit ihren eigenen Ausnahmen. */
    operator fun plus(other: WordSet): WordSet = WordSet(lexicon, bits or other.bits)
}

/** Verschiedene Woerter und was die Listen zu ihnen sagen - einmal nachgeschlagen, oft gefragt. */
internal class WordHits(lexicon: Lexicon, words: Set<String>) {
    private val hits: LongArray = LongArray(words.size).also { found ->
        words.forEachIndexed { index, word -> found[index] = lexicon.hitsAt(word) }
    }

    /** Wie viele der Woerter trifft [list]? */
    fun count(list: WordSet): Int = hits.count(list::isAmong)

    fun any(list: WordSet): Boolean = hits.any(list::isAmong)
}

/**
 * Alle Wortlisten der Einstufung, gemeinsam nachgeschlagen.
 *
 * Jede Zutat wird gegen ueber dreissig Listen gehalten. Statt sie fuer jede Liste neu zu lesen,
 * wird sie einmal gelesen: Jedes Stichwort weiss, in welchen Listen es steht - je Liste ein Bit.
 * Was ein Name bedeutet, ist danach eine einzige Zahl, und eine Liste zu fragen heisst, in ihr
 * ein Bit anzusehen.
 */
internal class Lexicon {
    /** Ein Stichwort und die Listen, in denen es steht - als Stichwort oder als Ausnahme. */
    private class Entry(keyword: Keyword) : Keyword(keyword.text, keyword.mode) {
        var wanted = 0L
        var excepted = 0L
    }

    private val entries = mutableMapOf<Pair<String, Keyword.Mode>, Entry>()
    private var lists = 0

    /** Gebaut beim ersten Nachschlagen - dann muessen alle Listen da sein. */
    private val table: KeywordTable<Entry> by lazy { KeywordTable(entries.values) }

    /** Nimmt eine Liste auf; wie ihre Stichwoerter geschrieben werden, steht bei [WordSet]. */
    fun wordSet(include: String, except: String = ""): WordSet {
        check(lists < Long.SIZE_BITS) { "Je Liste ein Bit - mehr als ${Long.SIZE_BITS} haben nicht Platz." }
        val bit = 1L shl lists
        lists += 1
        keywordsOf(include).forEach { it.wanted = it.wanted or bit }
        keywordsOf(except).forEach { it.excepted = it.excepted or bit }
        return WordSet(this, bit)
    }

    /** Nimmt eine Liste von Wortteilen auf, die irgendwo im Wort stehen duerfen. */
    fun wordParts(vararg parts: String): WordSet = wordSet(parts.joinToString(","))

    /** Die Listen, die dieses eine Wort treffen. */
    fun hitsAt(word: String): Long {
        var wanted = 0L
        var excepted = 0L
        table.forEachIn(word) {
            wanted = wanted or it.wanted
            excepted = excepted or it.excepted
        }
        return wanted and excepted.inv()
    }

    /**
     * Die Listen, die in [phrase] anschlagen - an einem Wort oder an einem Wortpaar.
     *
     * Ein Wort, auf das eine Ausnahme passt, zaehlt nicht - auch nicht als Teil eines Paars.
     * Und eine Ausnahme, die auf ein Wortpaar passt, nimmt beide Woerter aus: In "Oliven-Öl"
     * zaehlt "Oliven" nicht, und ein "Eierschwammerl-Gulasch" ist kein Gulasch.
     */
    fun hitsIn(phrase: Phrase): Long {
        val words = phrase.words
        val pairs = phrase.pairs
        val wanted = LongArray(words.size)
        val wantedPairs = LongArray(pairs.size)
        val excepted = LongArray(words.size)
        for (index in words.indices) {
            table.forEachIn(words[index]) {
                wanted[index] = wanted[index] or it.wanted
                excepted[index] = excepted[index] or it.excepted
            }
        }
        for (index in pairs.indices) {
            table.forEachIn(pairs[index]) {
                wantedPairs[index] = wantedPairs[index] or it.wanted
                excepted[index] = excepted[index] or it.excepted
                excepted[index + 1] = excepted[index + 1] or it.excepted
            }
        }

        var hits = 0L
        for (index in words.indices) hits = hits or (wanted[index] and excepted[index].inv())
        for (index in pairs.indices) {
            hits = hits or (wantedPairs[index] and (excepted[index] or excepted[index + 1]).inv())
        }
        return hits
    }

    private fun keywordsOf(list: String): List<Entry> = list
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map(::keywordOf)
        .filterNot { it.text.isEmpty() }
        .map { keyword -> entries.getOrPut(keyword.text to keyword.mode) { Entry(keyword) } }

    private fun keywordOf(spec: String) = Keyword(
        text = IngredientNameNormalizer.normalize(spec.trim('=', '*')).replace(" ", ""),
        mode = when {
            spec.startsWith("=") -> Keyword.Mode.WHOLE
            spec.endsWith("*") -> Keyword.Mode.START
            spec.startsWith("*") -> Keyword.Mode.END
            else -> Keyword.Mode.ANYWHERE
        },
    )
}
