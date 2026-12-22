package ch.rezeptli.app.domain.model

/**
 * Wann ein Rezept zuletzt gekocht wurde - und wie oft schon.
 *
 * Gezaehlt wird, was als gekocht vermerkt ist: im Kochmodus, im Plan oder in der Liste. Ein
 * Essen kann dabei an zwei Orten vermerkt werden, etwa im Kochmodus und danach noch einmal in
 * der Liste. Das ist dieselbe Mahlzeit und zaehlt einmal.
 */
data class CookMark(
    val lastCookedAt: Long? = null,
    val count: Int = 0,
) {
    /** Der Stand nach einem neuen Vermerk - oder, mit `null`, nachdem der letzte zurueckgenommen wurde. */
    fun after(cookedAt: Long?): CookMark = when {
        cookedAt != null -> {
            val sameMeal = lastCookedAt != null && cookedAt - lastCookedAt < SAME_MEAL_MS
            CookMark(lastCookedAt = cookedAt, count = if (sameMeal) count.coerceAtLeast(1) else count + 1)
        }

        // Es gibt keinen Vermerk, der sich zuruecknehmen liesse.
        lastCookedAt == null -> this

        else -> CookMark(lastCookedAt = null, count = (count - 1).coerceAtLeast(0))
    }

    private companion object {
        /** Zwischen Mittag- und Abendessen liegen mehr als vier Stunden, zwischen zwei Vermerken desselben Essens nicht. */
        const val SAME_MEAL_MS = 4L * 60 * 60 * 1_000
    }
}
