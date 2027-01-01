package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import java.io.ByteArrayOutputStream

/**
 * Das Verzeichnis einer Quelle, zum Suchen aufbereitet.
 *
 * Ein Verzeichnis hat bis zu hunderttausend Titel. Frueher wurde jeder davon bei jeder Suche
 * neu geglaettet und in Woerter zerlegt - also nach jeder Tipp-Pause. Hier geschieht das einmal:
 * Die geglaetteten Titel stehen Zeile fuer Zeile in einem einzigen Text, und suchen heisst,
 * einmal darueber zu gehen.
 *
 * Titel und Adresse, wie sie angezeigt werden, liegen gepackt daneben: Gefragt wird nur nach
 * den paar Treffern, die auf den Bildschirm kommen, und als hunderttausend einzelne Objekte
 * naehmen sie deutlich mehr Speicher ein.
 */
internal class TitleIndex(entries: List<SitemapEntry>) {
    /** Ein gefundener Eintrag und wie gut er passt - ueber alle Suchwoerter zusammengezaehlt. */
    data class Hit(val entry: SitemapEntry, val score: Int)

    val size: Int = entries.size

    /** Alle geglaetteten Titel, jeder mit einem Zeilenende dahinter. */
    private val titles: String

    /** Wo die Zeile eines Eintrags beginnt - und am Schluss, wo die naechste begaenne. */
    private val lineStarts = IntArray(size + 1)

    /** Wie lang der Titel ist, den man sieht: Unter gleich guten Treffern kommt der kuerzere zuerst. */
    private val titleLengths = IntArray(size)

    /** Womit alle Adressen der Quelle beginnen - das muss nicht bei jedem Eintrag noch einmal stehen. */
    private val commonStart: String =
        entries.fold(entries.firstOrNull()?.url.orEmpty()) { start, entry -> start.commonPrefixWith(entry.url) }

    /** Rest der Adresse, Tabulator, Titel - Eintrag an Eintrag. */
    private val originals: ByteArray
    private val originalStarts = IntArray(size + 1)

    init {
        val text = StringBuilder(size * TYPICAL_TITLE)
        val packed = ByteArrayOutputStream(size * TYPICAL_ENTRY)
        entries.forEachIndexed { index, entry ->
            text.append(IngredientNameNormalizer.normalize(entry.title)).append(LINE_END)
            packed.write("${entry.url.substring(commonStart.length)}\t${entry.title}".encodeToByteArray())
            lineStarts[index + 1] = text.length
            originalStarts[index + 1] = packed.size()
            titleLengths[index] = entry.title.length
        }
        titles = text.toString()
        originals = packed.toByteArray()
    }

    /**
     * Die besten [limit] Eintraege, in denen alle [tokens] vorkommen - die Suchwoerter, geglaettet
     * wie die Titel. Ein ganzes Wort zaehlt mehr als ein Wortanfang und der mehr als ein Stueck
     * mittendrin; bei Gleichstand gewinnt der kuerzere Titel, dann die Reihenfolge des Verzeichnisses.
     */
    fun search(tokens: List<String>, limit: Int): List<Hit> {
        // Gesucht wird nach dem laengsten Wort - es kommt am seltensten vor. Die anderen muessen
        // nur noch in den Zeilen stehen, die das hergibt.
        val leading = tokens.maxByOrNull { it.length } ?: return emptyList()
        val best = tokens.size * EXACT_WORD_SCORE
        var ranks = LongArray(INITIAL_HITS)
        var hits = 0
        var line = 0
        var position = titles.indexOf(leading)
        while (position >= 0) {
            while (lineStarts[line + 1] <= position) line += 1
            val score = scoreOf(line, tokens)
            if (score > 0) {
                if (hits == ranks.size) ranks = ranks.copyOf(hits * 2)
                ranks[hits] = rankOf(worse = best - score, line = line)
                hits += 1
            }
            position = titles.indexOf(leading, lineStarts[line + 1])
        }
        ranks.sort(0, hits)
        return List(minOf(hits, limit)) {
            Hit(
                entryAt(ranks[it].toInt()),
                best - (ranks[it] shr RANK_SHIFT_SCORE).toInt(),
            )
        }
    }

    /** Alles, wonach geordnet wird, in einer Zahl - die kleinste zuerst: schlechter, laenger, weiter hinten. */
    private fun rankOf(worse: Int, line: Int): Long {
        val length = titleLengths[line].coerceAtMost(MAX_RANKED_LENGTH)
        return (worse.toLong() shl RANK_SHIFT_SCORE) or (length.toLong() shl RANK_SHIFT_LENGTH) or line.toLong()
    }

    /** Die Punkte einer Zeile - `0`, wenn eines der [tokens] darin fehlt. */
    private fun scoreOf(line: Int, tokens: List<String>): Int {
        var total = 0
        for (token in tokens) {
            val score = scoreOf(token, from = lineStarts[line], end = lineStarts[line + 1] - 1)
            if (score == 0) return 0
            total += score
        }
        return total
    }

    private fun scoreOf(token: String, from: Int, end: Int): Int {
        var best = 0
        for (start in from..end - token.length) {
            if (!titles.startsWith(token, start)) continue
            val beginsWord = start == from || titles[start - 1] == ' '
            val endsWord = start + token.length == end || titles[start + token.length] == ' '
            if (beginsWord && endsWord) return EXACT_WORD_SCORE
            best = maxOf(best, if (beginsWord) PREFIX_SCORE else CONTAINED_SCORE)
        }
        return best
    }

    private fun entryAt(index: Int): SitemapEntry {
        val start = originalStarts[index]
        val original = String(originals, start, originalStarts[index + 1] - start)
        return SitemapEntry(url = commonStart + original.substringBefore('\t'), title = original.substringAfter('\t'))
    }

    private companion object {
        const val EXACT_WORD_SCORE = 10
        const val PREFIX_SCORE = 5
        const val CONTAINED_SCORE = 2

        const val LINE_END = '\n'
        const val INITIAL_HITS = 64
        const val RANK_SHIFT_SCORE = 48
        const val RANK_SHIFT_LENGTH = 32
        const val MAX_RANKED_LENGTH = 0xFFFF

        /** So lang ist ein Eintrag im Schnitt - damit der Speicher beim Aufbauen selten wachsen muss. */
        const val TYPICAL_TITLE = 32
        const val TYPICAL_ENTRY = 80
    }
}
