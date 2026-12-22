package ch.rezeptli.app.domain.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Wie oft gekocht wurde - und was dabei nicht doppelt zaehlen darf. */
class CookMarkTest {
    private val stunde = 60L * 60 * 1_000
    private val heute = 1_000L * 24 * stunde

    @Test
    fun `jedes Kochen zaehlt eins dazu`() {
        val nach = CookMark().after(heute).after(heute + 7 * 24 * stunde)

        assertEquals(CookMark(lastCookedAt = heute + 7 * 24 * stunde, count = 2), nach)
    }

    @Test
    fun `dasselbe Essen zweimal vermerkt zaehlt einmal`() {
        // Im Kochmodus fertig gekocht und danach in der Liste noch einmal angetippt.
        val nach = CookMark().after(heute).after(heute + stunde)

        assertEquals(1, nach.count)
    }

    @Test
    fun `mittags und abends dasselbe sind zwei Mahlzeiten`() {
        assertEquals(
            2,
            CookMark()
                .after(heute)
                .after(heute + 7 * stunde)
                .count,
        )
    }

    @Test
    fun `zuruecknehmen zieht den letzten Vermerk wieder ab - und nur einmal`() {
        val zweimal = CookMark(lastCookedAt = heute, count = 2)

        val einmal = zweimal.after(null)
        assertEquals(CookMark(lastCookedAt = null, count = 1), einmal)
        assertEquals(einmal, einmal.after(null))
    }

    @Test
    fun `ein Vermerk aus der Zeit vor dem Zaehler gilt als einmal`() {
        assertEquals(1, CookMark(lastCookedAt = heute, count = 0).after(heute + stunde).count)
        assertEquals(CookMark(lastCookedAt = null, count = 0), CookMark(lastCookedAt = heute, count = 0).after(null))
    }
}
