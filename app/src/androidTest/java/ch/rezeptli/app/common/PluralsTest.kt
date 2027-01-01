package ch.rezeptli.app.common

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** "1 Rezepte haben es geschafft": Wo eine Zahl im Satz steht, braucht es auch die Einzahl. */
@RunWith(AndroidJUnit4::class)
class PluralsTest {
    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Test
    fun mitEinerEinsStehtDieEinzahl() {
        val saetze = mapOf(
            R.plurals.results_count to "1 Rezept hat es geschafft",
            R.plurals.swipe_setup_pool to "1 Rezept auf dem Stapel",
            R.plurals.import_ingredients_found to "1 Zutat erkannt",
            R.plurals.setup_tage_anzahl to "1 Mahlzeit pro Woche",
            R.plurals.karte_portionen to "1 Portion",
            R.plurals.shopping_open_badge to "1 offener Posten auf der Einkaufsliste",
            R.plurals.kochmodus_timer_sekunden to "1 Sekunde",
        )

        saetze.forEach { (id, satz) -> assertEquals(satz, resources.getQuantityString(id, 1, 1)) }
    }
}
