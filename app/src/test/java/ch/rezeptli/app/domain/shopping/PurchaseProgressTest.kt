package ch.rezeptli.app.domain.shopping

import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.ShoppingItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Was mit dem Einkauf schon geschehen ist, wenn sich der Plan aendert. */
class PurchaseProgressTest {
    private fun posten(
        name: String,
        menge: Double?,
        einheit: IngredientUnit,
        packung: String?,
        id: Long = 0L,
        gekauft: Boolean = false,
        weg: Boolean = false,
    ) = ShoppingItem(
        id = id,
        name = name,
        matchKey = name.lowercase(),
        amount = menge,
        unit = einheit,
        packText = packung,
        fromPlan = true,
        isChecked = gekauft,
        isRemoved = weg,
    )

    private val vorher = posten("Hackfleisch", 400.0, IngredientUnit.GRAMM, "400 g", id = 7L, gekauft = true)

    private fun danach(menge: Double, packung: String, war: ShoppingItem = vorher) =
        listOf(posten("Hackfleisch", menge, IngredientUnit.GRAMM, packung)).withProgressOf(listOf(war)).single()

    @Test
    fun `reicht dieselbe Packung, bleibt sie gekauft - auch wenn es etwas mehr braucht`() {
        val vorrat = posten("Mehl", 200.0, IngredientUnit.GRAMM, "1 kg", id = 3L, gekauft = true)
        val jetzt = listOf(posten("Mehl", 700.0, IngredientUnit.GRAMM, "1 kg")).withProgressOf(listOf(vorrat)).single()

        assertTrue(jetzt.isChecked)
        assertEquals(700.0, jetzt.amount)
        assertEquals(3L, jetzt.id, "Es ist dieselbe Zeile")
    }

    @Test
    fun `braucht es weniger, ist auf jeden Fall genug da`() {
        assertTrue(danach(200.0, "200 g").isChecked)
    }

    @Test
    fun `braucht es mehr, steht der Posten wieder offen da - mit der ganzen Menge`() {
        val jetzt = danach(800.0, "2 × 400 g")

        assertFalse(jetzt.isChecked)
        assertEquals(800.0, jetzt.amount)
    }

    @Test
    fun `verglichen wird in derselben Einheit`() {
        val kilo = posten("Hackfleisch", 1.2, IngredientUnit.KILOGRAMM, "3 × 400 g")

        assertFalse(listOf(kilo).withProgressOf(listOf(vorher)).single().isChecked, "1,2 kg sind mehr als 400 g")
    }

    @Test
    fun `was von der Liste genommen wurde, bleibt weg - bis es nicht mehr reicht`() {
        val weg = vorher.copy(isRemoved = true)

        assertTrue(danach(400.0, "400 g", weg).isRemoved)
        assertFalse(danach(800.0, "2 × 400 g", weg).isRemoved)
        assertFalse(danach(800.0, "2 × 400 g", weg).isChecked)
    }

    @Test
    fun `ein Haken bei den Gramm sagt nichts ueber die Stueck`() {
        val gramm = posten("Tomaten", 250.0, IngredientUnit.GRAMM, "500 g", id = 1L, gekauft = true)
        val stueck = posten("Tomaten", 3.0, IngredientUnit.NONE, "500 g", id = 2L)

        val jetzt = listOf(
            gramm.copy(id = 0L, isChecked = false),
            stueck.copy(id = 0L),
        ).withProgressOf(listOf(stueck, gramm))

        assertEquals(listOf(1L to true, 2L to false), jetzt.map { it.id to it.isChecked })
    }

    @Test
    fun `Salz ist Salz, mit und ohne Menge - aber jede Zeile behaelt ihre eigene Nummer`() {
        val salz = posten("Salz", null, IngredientUnit.NONE, "500 g", id = 5L, weg = true)
        val jetzt = listOf(
            posten("Salz", 1.0, IngredientUnit.TEELOEFFEL, "500 g"),
            posten("Salz", 1.0, IngredientUnit.PRISE, "500 g"),
        ).withProgressOf(listOf(salz))

        assertEquals(listOf(5L to true, 0L to true), jetzt.map { it.id to it.isRemoved })
    }

    @Test
    fun `was neu dazukommt, ist offen`() {
        val neu = posten("Reis", 300.0, IngredientUnit.GRAMM, "1 kg")

        assertEquals(listOf(neu), listOf(neu).withProgressOf(listOf(vorher)))
    }
}
