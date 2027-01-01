package ch.rezeptli.app.domain.shopping

import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.shopping.UnitConverter.dimension

/** Weder Menge noch Einheit - etwa "Salz" oder "Pfeffer". */
internal val ShoppingItem.isUnspecified: Boolean
    get() = amount == null && unit == IngredientUnit.NONE

/**
 * Meinen beide Posten denselben Bedarf, so dass sich ihre Mengen zusammenzaehlen und vergleichen
 * lassen? "250 g Tomaten" und "3 Tomaten" tun das nicht.
 */
internal fun ShoppingItem.measuresLike(other: ShoppingItem): Boolean =
    matchKey == other.matchKey &&
        unit.dimension == other.unit.dimension &&
        (unit.dimension != UnitDimension.DISCRETE || unit == other.unit)

/**
 * Der neue Einkauf des Plans - mit dem, was mit dem bisherigen ([before]) schon geschehen ist.
 *
 * Wer unter der Woche eine Mahlzeit tauscht, hat vieles laengst gekauft und abgehakt, oder von der
 * Liste genommen, weil es zu Hause steht. Beides gilt weiter, solange es reicht: dieselben
 * Packungen, oder eine Menge, die nicht groesser ist als vorher. Braucht der neue Plan mehr davon,
 * steht der Posten wieder offen da, mit der ganzen Menge. Sonst staende man im Laden vor einem Haken
 * und haette zu Hause zu wenig.
 */
internal fun List<ShoppingItem>.withProgressOf(before: List<ShoppingItem>): List<ShoppingItem> {
    val taken = mutableSetOf<Long>()
    return map { need ->
        val known = before.firstOrNull { it.measuresLike(need) }
            // "Salz" ohne Menge gilt fuer jedes Salz - wie beim Zusammenfassen der Zutaten auch.
            ?: before.firstOrNull { it.matchKey == need.matchKey && (it.isUnspecified || need.isUnspecified) }
            ?: return@map need
        val covered = known.covers(need)
        need.copy(
            // Dieselbe Zeile behaelt ihre Nummer, damit sie auf dem Bildschirm dieselbe bleibt.
            id = if (taken.add(known.id)) known.id else 0L,
            isChecked = known.isChecked && covered,
            isRemoved = known.isRemoved && covered,
        )
    }
}

/** Reicht, was fuer diesen Posten gekauft wurde, auch fuer [need]? */
private fun ShoppingItem.covers(need: ShoppingItem): Boolean {
    if (packText != null && packText == need.packText) return true
    val needed = need.amount?.let { UnitConverter.toBase(it, need.unit) } ?: return true
    val bought = amount?.let { UnitConverter.toBase(it, unit) } ?: return false
    return needed <= bought + TOLERANCE
}

private const val TOLERANCE = 0.01
