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
internal class Phrase(text: String) {
    val words: List<String> =
        withoutNegated(IngredientNameNormalizer.normalize(text).split(' ').filter { it.length >= MIN_LENGTH })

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

    private companion object {
        const val MIN_LENGTH = 2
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
