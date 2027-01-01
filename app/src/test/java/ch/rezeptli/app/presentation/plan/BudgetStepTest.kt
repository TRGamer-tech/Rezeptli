package ch.rezeptli.app.presentation.plan

import ch.rezeptli.app.domain.profile.UserProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Der Regler rechnet mit Kommazahlen - aus 230 wird dabei 229,99998. Das darf niemanden zehn Franken kosten. */
class BudgetStepTest {
    private val betraege = UserProfile.MIN_BUDGET..UserProfile.MAX_BUDGET step 10

    /** So rechnet der Regler von Material: in Anteilen der Strecke, mit einfacher Genauigkeit. */
    private fun zwischen(anfang: Float, ende: Float, anteil: Float): Float = (1 - anteil) * anfang + anteil * ende

    @Test
    fun `jede Stellung des Reglers ergibt ihren Betrag`() {
        val letzte = betraege.count() - 1

        val angekommen = betraege.mapIndexed { stelle, _ ->
            val anteil = stelle.toFloat() / letzte
            budgetAt(zwischen(UserProfile.MIN_BUDGET.toFloat(), UserProfile.MAX_BUDGET.toFloat(), anteil))
        }

        assertEquals(betraege.toList(), angekommen)
    }

    @Test
    fun `auch beim Ziehen ueber eine Strecke in Pixeln`() {
        val letzte = betraege.count() - 1

        // Breiten, wie sie auf Telefonen vorkommen - mit dem halben Griff an beiden Enden.
        listOf(624f, 819f, 936f, 1008f).forEach { breite ->
            val angekommen = betraege.mapIndexed { stelle, _ ->
                val pixel = zwischen(GRIFF, breite - GRIFF, stelle.toFloat() / letzte)
                val anteil = (pixel - GRIFF) / (breite - GRIFF - GRIFF)
                budgetAt(zwischen(UserProfile.MIN_BUDGET.toFloat(), UserProfile.MAX_BUDGET.toFloat(), anteil))
            }

            assertEquals(betraege.toList(), angekommen, "Breite $breite")
        }
    }

    private companion object {
        const val GRIFF = 6f
    }
}
