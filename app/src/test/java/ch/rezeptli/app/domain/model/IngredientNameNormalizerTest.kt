package ch.rezeptli.app.domain.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.random.Random

class IngredientNameNormalizerTest {
    @ParameterizedTest(name = "\"{0}\" -> \"{1}\"")
    @CsvSource(
        "Rüebli, rueebli",
        "RUEEBLI, rueebli",
        "Grieß, griess",
        "Griess, griess",
        "Weisse Bohnen, weisse bohnen",
        "'  Mehl  ', mehl",
        "Crème fraîche, creme fraiche",
        "Rote-Bete, rote bete",
        "Jalapeños, jalapenos",
        "Aïoli, aioli",
        "Bœuf, boeuf",
        "Salade niçoise, salade nicoise",
        "Jamón, jamon",
        "Smørrebrød, smorrebrod",
    )
    fun `normalisiert Schreibvarianten`(input: String, expected: String) {
        assertEquals(expected, IngredientNameNormalizer.normalize(input))
    }

    @Test
    fun `ein Umlaut aus zwei Zeichen ist derselbe Umlaut`() {
        // Manche Seiten und PDF liefern "ä" als a mit einem Zeichen fuer die Punkte dahinter.
        assertEquals("kaese", IngredientNameNormalizer.normalize("Ka\u0308se"))
        assertEquals("nuesse", IngredientNameNormalizer.normalize("Nu\u0308sse"))
        assertEquals("creme fraiche", IngredientNameNormalizer.normalize("Cre\u0300me frai\u0302che"))
        assertEquals("jalapeno", IngredientNameNormalizer.normalize("Jalapen\u0303o"))
    }

    @Test
    fun `eine unsichtbare Trennstelle trennt kein Wort`() {
        assertEquals("mozzarella", IngredientNameNormalizer.normalize("Moz\u00ADza\u00ADrel\u00ADla"))
        assertEquals("cashewkerne", IngredientNameNormalizer.normalize("Cashew\u200Bkerne"))
    }

    @Test
    fun `erkennt Schweizer Begriffe und liefert die hochdeutsche Normalform`() {
        assertEquals("Karotte", SwissIngredientSynonyms.canonicalFor("Rüebli"))
        assertEquals("Paprika", SwissIngredientSynonyms.canonicalFor("Peperoni"))
        assertEquals("Zucchini", SwissIngredientSynonyms.canonicalFor("Zucchetti"))
        assertEquals("Sahne", SwissIngredientSynonyms.canonicalFor("Rahm"))
        assertEquals("Petersilie", SwissIngredientSynonyms.canonicalFor("Peterli"))
    }

    @Test
    fun `loest auch mehrwortige Angaben ueber das Grundwort auf`() {
        assertEquals("Karotte", SwissIngredientSynonyms.canonicalFor("frische Rüebli"))
    }

    @Test
    fun `liefert null wenn kein Synonym hinterlegt ist`() {
        assertNull(SwissIngredientSynonyms.canonicalFor("Mehl"))
        assertNull(SwissIngredientSynonyms.canonicalFor(""))
    }

    @Test
    fun `zwei Schreibweisen derselben Zutat haben denselben Vergleichsschluessel`() {
        val swiss = Ingredient(name = "Rüebli", canonicalName = SwissIngredientSynonyms.canonicalFor("Rüebli"))
        val german = Ingredient(name = "Karotte")

        assertEquals(german.matchKey, swiss.matchKey)
    }

    @Test
    fun `ein Durchgang ergibt dasselbe wie die schrittweisen Ersetzungen`() {
        val random = Random(20270101)
        repeat(50_000) {
            val name = String(CharArray(random.nextInt(0, 30)) { ZEICHEN.random(random) })

            assertEquals(schrittweise(name), IngredientNameNormalizer.normalize(name)) { "Eingabe: '$name'" }
        }
    }

    /**
     * Die Schluessel stehen in gespeicherten Einkaufslisten - auch in solchen, die halb abgehakt sind.
     * Aendert sich einer, ist der Haken weg. Darum duerfen Buchstaben dazukommen, aber keiner sich aendern.
     */
    @Test
    fun `ohne fremde Buchstaben bleibt jeder Schluessel, wie er gespeichert ist`() {
        val random = Random(20270102)
        repeat(50_000) {
            val name = String(CharArray(random.nextInt(0, 30)) { GEWOEHNLICHE_ZEICHEN.random(random) })

            assertEquals(wieGespeichert(name), IngredientNameNormalizer.normalize(name)) { "Eingabe: '$name'" }
        }
    }

    /** Was seit Fassung 1.2 dazugekommen ist, und danach alles wie zuvor. */
    private fun schrittweise(name: String): String = wieGespeichert(
        name
            .lowercase()
            .replace("a\u0308", "ae")
            .replace("o\u0308", "oe")
            .replace("u\u0308", "ue")
            .replace(Regex("[\u0300-\u036F\u00AD\u200B\u200C\u200D\u2060\uFEFF]"), "")
            .replace("ç", "c")
            .replace("ñ", "n")
            .replace("ë", "e")
            .replace("ï", "i")
            .replace("ı", "i"),
    )

    /** So war die Normalisierung zuerst geschrieben - sie legt fest, was herauskommen muss. */
    private fun wieGespeichert(name: String): String =
        name
            .lowercase()
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .replace("é", "e")
            .replace("è", "e")
            .replace("ê", "e")
            .replace("à", "a")
            .replace("â", "a")
            .replace("î", "i")
            .replace("ô", "o")
            .replace("û", "u")
            .replace("-", " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private companion object {
        /**
         * Was in Zutaten und Titeln vorkommt - und was in der Kleinschreibung Sonderfaelle hat:
         * das grosse Eszett, das tuerkische I, das Kelvin-Zeichen, Sigma, angehaengte Akzente
         * und Zeichen, die aus zwei Haelften bestehen.
         */
        const val ZEICHEN = "aabcdeeeghiklmnoprstuvwxyzABCDEGKMRSZ0123456789    --äöüÄÖÜßẞéèêàâîôûÉÈÊÀÂÎÔÛçñëï" +
            "½¼°,.;:/()'’\"%&+\t\n\u00A0\u2009\u00AD\u200B\u0308\u0301İıſ\u212AΣσς\uD83C\uDF45\uD801\uDC00"

        /** Dasselbe ohne die Zeichen, die erst spaeter lesbar wurden. */
        val GEWOEHNLICHE_ZEICHEN = ZEICHEN.filter { it !in "çñëïİı\u00AD\u200B\u0308\u0301" }
    }
}
