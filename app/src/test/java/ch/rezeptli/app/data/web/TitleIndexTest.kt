package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class TitleIndexTest {
    private fun eintraege(
        vararg titel: String,
    ) = titel.mapIndexed { nummer, it -> SitemapEntry("https://x.ch/$nummer", it) }

    private fun suche(eintraege: List<SitemapEntry>, vararg woerter: String) =
        TitleIndex(eintraege).search(woerter.toList(), limit = 40).map { it.entry.title }

    @Test
    fun `ganzes Wort vor Wortanfang vor Wortteil, dann der kuerzere Titel`() {
        val verzeichnis =
            eintraege("Pilzrisotto", "Risottobällchen", "Risotto Mit Steinpilzen", "Pilz Risotto", "Polenta")

        assertEquals(
            listOf("Pilz Risotto", "Risotto Mit Steinpilzen", "Risottobällchen", "Pilzrisotto"),
            suche(verzeichnis, "risotto"),
        )
    }

    @Test
    fun `jedes Suchwort muss vorkommen - im selben Titel`() {
        val verzeichnis = eintraege("Kürbis", "Suppe", "Kürbissuppe", "Kürbis Gnocchi", "Suppe Aus Kürbis")

        assertEquals(listOf("Suppe Aus Kürbis", "Kürbissuppe"), suche(verzeichnis, "kuerbis", "suppe"))
    }

    @Test
    fun `Titel und Adresse kommen unveraendert zurueck`() {
        val eintrag =
            SitemapEntry(
                "https://x.ch/cr%C3%A8me?a=b",
                "Crème  brûlée à l'orange – 🍊\tmit Tabulator",
                "https://x.ch/bild.jpg",
            )

        val treffer = TitleIndex(listOf(eintrag)).search(listOf("creme"), 5)

        assertEquals(listOf(eintrag.copy(imageUrl = null)), treffer.map { it.entry })
    }

    @Test
    fun `leeres Verzeichnis und leere Anfrage ergeben nichts`() {
        assertTrue(TitleIndex(emptyList()).search(listOf("risotto"), 5).isEmpty())
        assertTrue(TitleIndex(eintraege("Risotto")).search(emptyList(), 5).isEmpty())
        assertTrue(TitleIndex(eintraege("Risotto", "", "!?")).search(listOf("risotto"), 0).isEmpty())
    }

    @Test
    fun `findet und ordnet dasselbe wie der Vergleich Titel fuer Titel`() {
        val random = Random(20270101)

        fun wort() = List(random.nextInt(1, 4)) { SILBEN.random(random) }.joinToString("")
        repeat(400) {
            val verzeichnis = List(random.nextInt(0, 200)) { nummer ->
                val titel = List(random.nextInt(0, 6)) { wort() }.joinToString(listOf(" ", "-", "  ").random(random))
                SitemapEntry("https://x.ch/$nummer", titel.replaceFirstChar { it.uppercase() })
            }
            val aufbereitet = TitleIndex(verzeichnis)
            repeat(20) {
                val woerter = List(random.nextInt(1, 4)) { IngredientNameNormalizer.normalize(wort()) }
                val limit = listOf(1, 5, 40, 1_000).random(random)

                assertEquals(
                    titelFuerTitel(verzeichnis, woerter, limit),
                    aufbereitet.search(woerter, limit),
                ) { "$woerter in $verzeichnis" }
            }
        }
    }

    /** So wurde zuerst gesucht: jeden Titel glaetten, zerlegen, bewerten. Das legt fest, was herauskommen muss. */
    private fun titelFuerTitel(entries: List<SitemapEntry>, tokens: List<String>, limit: Int): List<TitleIndex.Hit> =
        entries
            .mapNotNull { entry -> score(IngredientNameNormalizer.normalize(entry.title), tokens)?.let { it to entry } }
            .sortedWith(compareByDescending<Pair<Int, SitemapEntry>> { it.first }.thenBy { it.second.title.length })
            .take(limit)
            .map { (score, entry) -> TitleIndex.Hit(entry, score) }

    private fun score(haystack: String, tokens: List<String>): Int? {
        val words = haystack.split(' ').filter { it.isNotBlank() }
        var total = 0
        tokens.forEach { token ->
            total += when {
                words.any { it == token } -> 10
                words.any { it.startsWith(token) } -> 5
                haystack.contains(token) -> 2
                else -> return null
            }
        }
        return total
    }

    private companion object {
        val SILBEN = "ri so tto ka kä se sup pe ü ß 1 pilz an na".split(' ')
    }
}
