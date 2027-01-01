package ch.rezeptli.app.domain.plan

/** Ein Stichwort und wie es in einem Wort stehen muss, damit es zaehlt - siehe [WordSet]. */
internal open class Keyword(
    val text: String,
    val mode: Mode,
) {
    enum class Mode { WHOLE, START, END, ANYWHERE }

    /** Steht das Stichwort in [word] genau an der Stelle [start] - und darf es dort stehen? */
    fun isAt(word: String, start: Int): Boolean {
        if (!word.startsWith(text, start)) return false
        return when (mode) {
            Mode.WHOLE -> start == 0 && word.length == text.length
            Mode.START -> start == 0
            Mode.END -> start + text.length == word.length
            Mode.ANYWHERE -> true
        }
    }
}

/**
 * Sucht viele Stichwoerter auf einmal.
 *
 * Die Einstufung kennt weit ueber tausend Stichwoerter. Frueher wurde jedes einzeln gefragt, ob
 * es im Wort steckt; bei den paar tausend Karten der Stapeldatei verging damit spuerbar Zeit,
 * bevor die erste Wischkarte lag. Hier sind die Stichwoerter nach ihren ersten drei Buchstaben
 * abgelegt: An jeder Stelle eines Wortes kommen nur die in Frage, die so anfangen - und das ist
 * fast immer keines.
 */
internal class KeywordTable<K : Keyword>(keywords: Collection<K>) {
    private val mask: Int = (keywords.size * SLOTS_PER_KEYWORD).coerceAtLeast(MIN_SLOTS).takeHighestOneBit() * 2 - 1

    private val bySlot: Array<List<K>?> = arrayOfNulls<List<K>>(mask + 1).also { slots ->
        keywords
            .filter { it.text.length >= PREFIX }
            .groupBy { slotOf(it.text, 0) }
            .forEach { (slot, sharing) -> slots[slot] = sharing }
    }

    /** Kuerzere haben keine drei Buchstaben, nach denen sie sich ablegen liessen. */
    private val short: List<K> = keywords.filter { it.text.length in 1..<PREFIX }

    /** Kommt eines der Stichwoerter in [text] vor? Das darf ein Wort sein oder ein ganzer Text. */
    fun isIn(text: String): Boolean {
        forEachIn(text) { return true }
        return false
    }

    /** Ruft [found] fuer jedes Stichwort auf, das in [text] steht - bei mehreren Stellen mehrmals. */
    inline fun forEachIn(text: String, found: (K) -> Unit) {
        for (start in 0..text.length - PREFIX) {
            val candidates = bySlot[slotOf(text, start)] ?: continue
            for (index in candidates.indices) {
                val keyword = candidates[index]
                if (keyword.isAt(text, start)) found(keyword)
            }
        }
        for (index in short.indices) {
            val keyword = short[index]
            for (start in text.indices) if (keyword.isAt(text, start)) found(keyword)
        }
    }

    private fun slotOf(text: String, start: Int): Int =
        ((text[start].code * 31 + text[start + 1].code) * 31 + text[start + 2].code) and mask

    companion object {
        private const val PREFIX = 3
        private const val SLOTS_PER_KEYWORD = 2
        private const val MIN_SLOTS = 32

        /** Stichwoerter, die irgendwo stehen duerfen - geschrieben in der geglaetteten Form. */
        fun anywhere(vararg parts: String) = KeywordTable(parts.map { Keyword(it, Keyword.Mode.ANYWHERE) })

        /** Stichwoerter, mit denen ein Wort enden muss - geschrieben in der geglaetteten Form. */
        fun endings(vararg ends: String) = KeywordTable(ends.map { Keyword(it, Keyword.Mode.END) })
    }
}
