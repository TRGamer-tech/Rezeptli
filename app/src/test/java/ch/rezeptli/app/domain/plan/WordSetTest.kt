package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class WordSetTest {
    private val random = Random(20270101)

    @Test
    fun `jede Schreibweise eines Stichworts passt genau dort, wo sie soll`() {
        val liste = Lexicon().wordSet("=ente, lamm*, *leber, champignon", except = "lammzunge")

        assertTrue(liste.matches("ente"))
        assertFalse(liste.matches("dente"))
        assertTrue(liste.matches("lammkotelett"))
        assertFalse(liste.matches("flammkuchen"))
        assertTrue(liste.matches("kalbsleber"))
        assertFalse(liste.matches("leberwurst"))
        assertTrue(liste.matches("rahmchampignons"))
        assertFalse(liste.matches("lammzunge"))
        assertFalse(liste.matches(""))
    }

    @Test
    fun `eine Ausnahme auf einem Wortpaar nimmt beide Woerter aus`() {
        val oliven = Lexicon().wordSet("olive", except = "öl")

        assertFalse(oliven.isIn(Phrase("Oliven-Öl")))
        assertTrue(oliven.isIn(Phrase("Brot mit Oliven")))
        assertTrue(Lexicon().wordSet("ziegenfrischkäse").isIn(Phrase("Ziegen-Frischkäse")))
    }

    @Test
    fun `ein einzelner Buchstabe ist auch ein Stichwort`() {
        assertTrue(KeywordTable.anywhere("x").isIn("mixer"))
        assertTrue(KeywordTable.endings("x").isIn("mix"))
        assertFalse(KeywordTable.endings("x").isIn("mixer"))
        assertFalse(KeywordTable.anywhere("x").isIn(""))
    }

    @Test
    fun `gemeinsam nachgeschlagen gilt dasselbe wie Liste fuer Liste gefragt`() {
        repeat(300) {
            val lexikon = Lexicon()
            val listen = List(random.nextInt(1, 65)) {
                val include = spec(random.nextInt(1, 25))
                val except = if (random.nextBoolean()) spec(random.nextInt(1, 8)) else ""
                Triple(lexikon.wordSet(include, except), Reihum(include, except), "'$include' ohne '$except'")
            }

            repeat(40) {
                val text = List(random.nextInt(0, 6)) { wort() }.joinToString(if (random.nextBoolean()) " " else "-")
                val phrase = Phrase(text)
                listen.forEach { (neu, alt, liste) ->
                    assertEquals(alt.isIn(phrase), neu.isIn(phrase)) { "'$text' in $liste" }
                    phrase.words.forEach { assertEquals(alt.matches(it), neu.matches(it)) { "'$it' in $liste" } }
                }
            }
        }
    }

    @Test
    fun `zusammengefasste Listen treffen, was eine von ihnen trifft - jede mit ihren Ausnahmen`() {
        val lexikon = Lexicon()
        val lamm = lexikon.wordSet("lamm", except = "flammkuchen")
        val rind = lexikon.wordSet("rind", except = "rinde")
        val beide = lamm + rind

        assertTrue(beide.matches("lammkotelett"))
        assertTrue(beide.isIn(Phrase("Rindsbraten")))
        assertFalse(beide.matches("flammkuchen"))
        assertFalse(beide.isIn(Phrase("Zitronenrinde")))
        assertEquals(2, WordHits(lexikon, setOf("lammkeule", "rind", "rinde", "salz")).count(beide))
        assertFalse(WordHits(lexikon, emptySet()).any(beide))
    }

    @Test
    fun `mehr Listen als Bits lehnt das Lexikon ab`() {
        val lexikon = Lexicon()
        repeat(64) { lexikon.wordSet("wort$it") }

        assertThrows(IllegalStateException::class.java) { lexikon.wordSet("eins zu viel") }
    }

    @Test
    fun `auch in ganzen Texten findet die Ablage dasselbe`() {
        repeat(3_000) {
            val teile = List(random.nextInt(1, 12)) { List(random.nextInt(1, 3)) { wort() }.joinToString(" ") }
            val text = List(random.nextInt(0, 60)) { wort() }.joinToString(" ")

            assertEquals(
                teile.any { text.contains(it) },
                KeywordTable.anywhere(*teile.toTypedArray()).isIn(text),
            ) { "$teile in '$text'" }
            assertEquals(teile.any { text.endsWith(it) }, KeywordTable.endings(*teile.toTypedArray()).isIn(text))
        }
    }

    /** Wenige Silben, damit sich Stichwort und Text oft treffen - auch knapp daneben. */
    private fun wort(): String = List(random.nextInt(1, 4)) { SILBEN.random(random) }.joinToString("")

    private fun spec(anzahl: Int): String = List(anzahl) {
        when (random.nextInt(5)) {
            0 -> "=" + wort()
            1 -> wort() + "*"
            2 -> "*" + wort()
            else -> wort()
        }
    }.joinToString(", ")

    /** So waren die Listen zuerst geschrieben: jedes Stichwort einzeln gefragt. Sie legen fest, was gilt. */
    private class Reihum(include: String, except: String) {
        private val wanted = patternsOf(include)
        private val unwanted = patternsOf(except)

        fun matches(word: String): Boolean = wanted.any { it(word) } && unwanted.none { it(word) }

        fun isIn(phrase: Phrase): Boolean {
            val words = phrase.words
            val excepted = BooleanArray(words.size) { index -> unwanted.any { it(words[index]) } }
            phrase.pairs.forEachIndexed { index, pair ->
                if (unwanted.any { it(pair) }) {
                    excepted[index] = true
                    excepted[index + 1] = true
                }
            }
            words.forEachIndexed { index, word ->
                if (!excepted[index] && wanted.any { it(word) }) return true
            }
            phrase.pairs.forEachIndexed { index, pair ->
                if (!excepted[index] && !excepted[index + 1] && wanted.any { it(pair) }) return true
            }
            return false
        }

        private fun patternsOf(list: String): List<(String) -> Boolean> = list
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { spec ->
                val text = IngredientNameNormalizer.normalize(spec.trim('=', '*')).replace(" ", "")
                val passt: (String) -> Boolean = when {
                    spec.startsWith("=") -> { word -> word == text }
                    spec.endsWith("*") -> { word -> word.startsWith(text) }
                    spec.startsWith("*") -> { word -> word.endsWith(text) }
                    else -> { word -> word.contains(text) }
                }
                passt
            }
    }

    private companion object {
        val SILBEN = "la am lamm ente en te le ber öl ol ive a x ei reis ß".split(' ')
    }
}
