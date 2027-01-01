package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.shopping.UnitConverter
import ch.rezeptli.app.domain.shopping.UnitConverter.dimension
import kotlin.math.round

/**
 * Rechnet Zutatenmengen auf eine andere Personenzahl um.
 *
 * Gerundet wird so, wie man einkauft und abmisst: Gramm auf 5, Stueck auf halbe, Loeffel
 * auf Viertel. "187.5 g" ist keine Angabe, die jemand abwiegt.
 */
object IngredientScaler {
    fun factor(target: Int, original: Int?): Double {
        val basis = original?.takeIf { it > 0 } ?: DEFAULT_SERVINGS
        return target.coerceAtLeast(1).toDouble() / basis
    }

    fun scale(ingredients: List<Ingredient>, factor: Double): List<Ingredient> {
        // Gleich viele Esser: Dann stimmt, was dasteht - auch "333 g", das sonst gerundet wuerde.
        if (factor == 1.0) return ingredients
        return ingredients.map { ingredient ->
            val amount = ingredient.amount ?: return@map ingredient
            val (scaled, unit) = scaled(amount * factor, ingredient.unit)
            ingredient.copy(amount = scaled, unit = unit)
        }
    }

    /**
     * Kilogramm und Liter werden in Gramm und Milliliter gerundet und bekommen danach die Einheit,
     * in der man sie aufschriebe. In Kilogramm gerundet, liess sich "¼ l Milch" nicht halbieren.
     */
    private fun scaled(value: Double, unit: IngredientUnit): Pair<Double, IngredientUnit> {
        val fine = when (unit) {
            IngredientUnit.KILOGRAMM -> IngredientUnit.GRAMM
            IngredientUnit.LITER -> IngredientUnit.MILLILITER
            else -> return nice(value, unit) to unit
        }
        return UnitConverter.fromBase(nice(UnitConverter.toBase(value, unit), fine), unit.dimension, unit)
    }

    fun nice(value: Double, unit: IngredientUnit): Double = when (unit) {
        IngredientUnit.GRAMM, IngredientUnit.MILLILITER ->
            (if (value < SMALL) roundTo(value, 1.0) else roundTo(value, FIVE)).coerceAtLeast(MIN_AMOUNT)
        IngredientUnit.DEZILITER -> roundTo(value, DECILITRE_STEP).coerceAtLeast(DECILITRE_STEP)
        IngredientUnit.TEELOEFFEL, IngredientUnit.ESSLOEFFEL, IngredientUnit.KAFFEELOEFFEL,
        IngredientUnit.TASSE, IngredientUnit.MESSERSPITZE, IngredientUnit.PRISE,
        -> roundTo(value, 0.25).coerceAtLeast(MIN_AMOUNT)
        else -> roundTo(value, 0.5).coerceAtLeast(MIN_AMOUNT)
    }

    private fun roundTo(value: Double, step: Double): Double = round(value / step) * step

    /** Wofuer ein Rezept gedacht ist, das es nicht sagt: die uebliche Menge fuer vier. */
    const val DEFAULT_SERVINGS = 4
    private const val SMALL = 20.0
    private const val FIVE = 5.0
    private const val DECILITRE_STEP = 0.05
    private const val MIN_AMOUNT = 0.25
}
