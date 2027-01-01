package ch.rezeptli.app.domain.plan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Steht in den Wortlisten etwas, das nie treffen kann?
 *
 * "fruttidimare" stand monatelang in der Liste der Meeresfruechte und fand keine einzige "Pizza
 * Frutti di Mare": Verglichen werden Woerter und Wortpaare, drei Woerter am Stueck nie. Ein solcher
 * Eintrag sieht aus wie ein Schutz und ist keiner. Darum gilt: Mehrteilige Namen stehen in der Liste,
 * wie man sie schreibt ("crème fraîche"), und dieser Test liest sie dort und sucht sie.
 *
 * Gelesen wird der Quelltext, denn die Listen sind mit Absicht von aussen nicht zu sehen.
 */
class WordListsTest {
    private class NamedList(val name: String, val include: List<String>, val except: List<String>) {
        val set = Lexicon().wordSet(include.joinToString(), except.joinToString())
    }

    private val lists: List<NamedList> = run {
        val source = File("src/main/java/ch/rezeptli/app/domain/plan/RecipeClassifier.kt").readText()
        // Die Zeilenkommentare zuerst: In ihnen stehen Klammern und Anfuehrungszeichen.
        val code = source.replace(Regex("//.*"), "")
        Regex("""val (\w+) = lexicon\.wordSet\(([^()]*)\)""").findAll(code).toList().map { match ->
            val arguments = match.groupValues[2].split("except =")
            NamedList(match.groupValues[1], entriesIn(arguments[0]), entriesIn(arguments.getOrElse(1) { "" }))
        }
    }

    private fun entriesIn(argument: String): List<String> = Regex("\"([^\"]*)\"")
        .findAll(argument)
        .joinToString("") { it.groupValues[1] }
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    /** Der Name, wie er in einem Rezept stuende: ohne die Zeichen, die sagen, wie er passen muss. */
    private fun written(entry: String): Phrase = Phrase(entry.trim('=', '*'))

    @Test
    fun `der Test findet die Listen`() {
        assertTrue(lists.size > 25, "nur ${lists.size} Listen gelesen")
        assertTrue(lists.any { it.name == "GLUTEN" && "mehl" in it.include && "glutenfrei" in it.except })
    }

    @Test
    fun `jedes Stichwort trifft, was es nennt`() {
        val dead = lists.flatMap { list ->
            list.include.filterNot { list.set.isIn(written(it)) }.map { "${list.name}: $it" }
        }

        assertEquals(emptyList<String>(), dead)
    }

    @Test
    fun `jede Ausnahme trifft, was sie nennt`() {
        val dead = lists.flatMap { list ->
            list.except.filterNot { Lexicon().wordSet(it).isIn(written(it)) }.map { "${list.name}: $it" }
        }

        assertEquals(emptyList<String>(), dead)
    }

    @Test
    fun `kein Stichwort steht zweimal in derselben Liste`() {
        val twice = lists.flatMap { list ->
            (list.include.groupBy { it } + list.except.groupBy { it })
                .filterValues { it.size > 1 }
                .keys
                .map { "${list.name}: $it" }
        }

        assertEquals(emptyList<String>(), twice)
    }
}
