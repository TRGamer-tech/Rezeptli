package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.Weekday
import kotlinx.coroutines.flow.Flow

/** Eine Mahlzeit im Plan, so wie die Karte sie zeigt. */
data class PlanEntry(
    val day: Weekday,
    val slot: MealSlot = MealSlot.ABEND,
    val recipeId: Long,
    val title: String,
    val photoUri: String?,
    val prepTimeMinutes: Int?,
    val servings: Int,
    val cost: Double,
    val label: MealLabel,
    /** Wann diese Mahlzeit gekocht wurde - `null`, solange sie noch aussteht. */
    val cookedAt: Long? = null,
    /** Steht das Rezept in der eigenen Sammlung - oder wurde es nur fuer den Plan geholt? */
    val isSaved: Boolean = true,
    /** Wie oft das Rezept schon gekocht wurde. */
    val cookCount: Int = 0,
) {
    val place: PlanPlace get() = PlanPlace(day, slot)
    val isCooked: Boolean get() = cookedAt != null
}

/** Was beim Speichern eines Planeintrags festgehalten wird. */
data class PlanWrite(
    val day: Weekday,
    val slot: MealSlot,
    val recipeId: Long,
    val servings: Int,
    val cost: Double,
    val label: MealLabel,
    val cookedAt: Long? = null,
)

/** Zugriff auf den Wochenplan. */
interface PlanRepository {
    /** Die Mahlzeiten in Wochentagsreihenfolge, mittags vor abends. */
    fun observePlan(): Flow<List<PlanEntry>>

    suspend fun currentPlan(): List<PlanEntry>

    /**
     * Ersetzt den Plan und seinen Einkauf in einem Zug; von Hand ergaenzte Posten bleiben.
     *
     * [basket] bekommt den bisherigen Einkauf des Plans, auch was von der Liste genommen wurde, und
     * liefert den neuen.
     */
    suspend fun savePlan(entries: List<PlanWrite>, basket: (before: List<ShoppingItem>) -> List<ShoppingItem>)

    /** Tauscht die Mahlzeit eines Platzes und setzt den Einkauf neu - siehe [savePlan]. */
    suspend fun replaceEntry(entry: PlanWrite, basket: (before: List<ShoppingItem>) -> List<ShoppingItem>)

    /** Vermerkt an den Mahlzeiten mit diesem Rezept, dass gekocht wurde - `null` nimmt es zurueck. */
    suspend fun markCooked(recipeId: Long, cookedAt: Long?)
}

/**
 * Was der Plan sich merkt: verworfene Vorschlaege, was zuletzt vorgeschlagen und was zuletzt
 * gekocht wurde.
 *
 * Wer eine Mahlzeit tauscht, will dieses Rezept in dieser Woche nicht - also darf es beim
 * naechsten Tausch nicht wiederkommen. Ohne dieses Gedaechtnis drehte sich das Ersetzen im
 * Kreis: Das eben Verworfene war sofort wieder der beste freie Kandidat.
 *
 * Dasselbe gilt fuer den ganzen Plan: Wer ihn ein paar Mal neu baut, soll nicht zwischen
 * denselben zwei Wochen hin und her springen - darum zaehlt nicht nur der Plan von eben.
 *
 * Und was gerade gekocht wurde, soll nicht gleich wieder im Plan stehen - auch dann nicht,
 * wenn das Rezept nur fuer den Plan geholt und inzwischen weggeraeumt wurde.
 */
interface PlanMemory {
    suspend fun rejected(): Set<String>

    suspend fun reject(key: String)

    /** Ein neuer Plan vergisst, was im alten verworfen wurde. Was gekocht wurde, bleibt. */
    suspend fun clearRejected()

    /** Erkennungszeichen gekochter Gerichte (siehe [RecentlyCooked.keysOf]) und wann zuletzt gekocht wurde. */
    suspend fun cooked(): Map<String, Long>

    /** Vermerkt die Gerichte [keys] als um [at] gekocht - `null` nimmt den Vermerk zurueck. */
    suspend fun noteCooked(keys: Collection<String>, at: Long?)

    /** Erkennungszeichen der Gerichte, die zuletzt in einem Plan standen ([PlanCandidate.key]), und wann. */
    suspend fun planned(): Map<String, Long>

    /** Vermerkt die Gerichte [keys] als um [at] in den Plan genommen. */
    suspend fun notePlanned(keys: Collection<String>, at: Long)
}
