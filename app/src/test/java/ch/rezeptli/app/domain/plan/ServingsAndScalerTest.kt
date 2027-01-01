package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ServingsAndScalerTest {
    @Test
    fun `liest die Portionszahl aus Freitext`() {
        assertEquals(4, ServingsParser.parse("4"))
        assertEquals(4, ServingsParser.parse("Für 4 Personen"))
        assertEquals(6, ServingsParser.parse("6-8 Portionen"))
    }

    @Test
    fun `unbrauchbare Angaben ergeben nichts`() {
        assertNull(ServingsParser.parse(null))
        assertNull(ServingsParser.parse("nach Belieben"))
        assertNull(ServingsParser.parse("0"))
        assertNull(ServingsParser.parse("48 Kekse"))
    }

    @Test
    fun `was herauskommt, ist keine Angabe, fuer wie viele es reicht`() {
        // "1 Blech" fuer vier Personen ergaebe sonst die vierfache Menge.
        assertNull(ServingsParser.parse("1 Blech"))
        assertNull(ServingsParser.parse("12 Stück"))
        assertNull(ServingsParser.parse("ca. 20 Stuecke"))
        assertNull(ServingsParser.parse("4 Gläser à 250 ml"))
        assertNull(ServingsParser.parse("1 Springform (26 cm)"))
        assertNull(ServingsParser.parse("2 Brote"))
        // Ein Pfannkuchen pro Person ist dagegen eine Portion - "Kuchen" steckt nur im Wort.
        assertEquals(4, ServingsParser.parse("4 Pfannkuchen-Portionen"))
        assertEquals(2, ServingsParser.parse("2 Personen"))
        assertEquals(4, ServingsParser.parse("4 servings"))
    }

    @Test
    fun `auch in Zusammensetzungen ist eine Form kein Esser`() {
        // Kaesewaehe, Gratin, Lasagne: So nennen die Seiten, was herauskommt. Als "eine Portion"
        // gelesen, kaufte eine vierkoepfige Familie das Vierfache ein.
        listOf(
            "1 Auflaufform",
            "1 Backblech",
            "1 Wähenblech von ca. 28 cm Ø",
            "1 Gratinform",
            "1 Quicheform (26 cm)",
            "2 Kuchenbleche",
            "2 Gratinformen",
            "1 Brotlaib",
            "1 Apfelkuchen",
            "1 Topf",
            "1 kg",
        ).forEach { assertNull(ServingsParser.parse(it), it) }
    }

    @Test
    fun `stehen Esser dabei, zaehlt ihre Zahl - nicht einfach die erste`() {
        assertEquals(4, ServingsParser.parse("1 Auflaufform für 4 Personen"))
        assertEquals(8, ServingsParser.parse("1 Blech, ca. 8 Portionen"))
        assertEquals(6, ServingsParser.parse("1 Kuchen (6-8 Portionen)"))
        assertEquals(4, ServingsParser.parse("Ergibt 12 Stück, reicht für 4 Personen"))
        assertEquals(4, ServingsParser.parse("4 Pers."))
        assertEquals(4, ServingsParser.parse("4 bis 6 Personen"))
        assertEquals(2, ServingsParser.parse("2 grosse Portionen"))
        assertEquals(1, ServingsParser.parse("1 Portion"))
        assertEquals(1, ServingsParser.parse("1 Person"))
        assertNull(ServingsParser.parse("50 Portionen"))
    }

    @Test
    fun `ohne Angabe der Quelle wird von vier Portionen ausgegangen`() {
        assertEquals(0.5, IngredientScaler.factor(target = 2, original = null))
        assertEquals(2.0, IngredientScaler.factor(target = 4, original = 2))
    }

    @Test
    fun `skaliert Mengen und rundet so, wie man abmisst`() {
        val zutaten = listOf(
            Ingredient(name = "Mehl", amount = 250.0, unit = IngredientUnit.GRAMM),
            Ingredient(name = "Zwiebel", amount = 1.0, unit = IngredientUnit.STUECK),
            Ingredient(name = "Salz", amount = 1.0, unit = IngredientUnit.TEELOEFFEL),
            Ingredient(name = "Pfeffer"),
        )

        val ergebnis = IngredientScaler.scale(zutaten, factor = 0.5)

        assertEquals(125.0, ergebnis[0].amount)
        assertEquals(0.5, ergebnis[1].amount)
        assertEquals(0.5, ergebnis[2].amount)
        assertNull(ergebnis[3].amount)
    }

    private fun umgerechnet(menge: Double, einheit: IngredientUnit, factor: Double) = IngredientScaler
        .scale(listOf(Ingredient(name = "Zutat", amount = menge, unit = einheit)), factor)
        .single()
        .let { it.amount to it.unit }

    @Test
    fun `Kilogramm und Liter lassen sich so fein teilen wie Gramm und Milliliter`() {
        // Ein Viertelliter Milch fuer vier ist fuer zwei gut ein Deziliter - nicht wieder ein Viertelliter.
        assertEquals(1.25 to IngredientUnit.DEZILITER, umgerechnet(0.25, IngredientUnit.LITER, 0.5))
        assertEquals(150.0 to IngredientUnit.GRAMM, umgerechnet(0.3, IngredientUnit.KILOGRAMM, 0.5))
        assertEquals(125.0 to IngredientUnit.GRAMM, umgerechnet(0.5, IngredientUnit.KILOGRAMM, 0.25))
        assertEquals(1.5 to IngredientUnit.KILOGRAMM, umgerechnet(1.0, IngredientUnit.KILOGRAMM, 1.5))
        assertEquals(0.2, umgerechnet(0.4, IngredientUnit.DEZILITER, 0.5).first!!, 0.001)
    }

    @Test
    fun `gleich viele Esser heisst gleiche Menge - auch eine krumme bleibt, wie das Rezept sie nennt`() {
        val zutaten = listOf(
            Ingredient(name = "Gelatine", amount = 7.0, unit = IngredientUnit.GRAMM),
            Ingredient(name = "Mehl", amount = 333.0, unit = IngredientUnit.GRAMM),
            Ingredient(name = "Milch", amount = 0.125, unit = IngredientUnit.LITER),
        )

        assertEquals(zutaten, IngredientScaler.scale(zutaten, factor = 1.0))
    }

    @Test
    fun `eine Menge wird nie zu null`() {
        assertEquals(0.25, IngredientScaler.nice(0.01, IngredientUnit.PRISE))
    }
}
