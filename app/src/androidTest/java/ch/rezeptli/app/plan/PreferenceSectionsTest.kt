package ch.rezeptli.app.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.profile.Currency
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.plan.BudgetSlider
import ch.rezeptli.app.presentation.plan.DayPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Bausteine der Vorlieben - mit dem Finger und mit dem Screenreader.
 *
 * Der Regler fuer das Wochenbudget schnitt ab, statt zu runden: Aus 230 kam als Kommazahl
 * 229,99998 an, und daraus wurden 220. Wer ihn Schritt fuer Schritt bedient, kam darum nie ueber
 * 220 Franken hinaus.
 */
@RunWith(AndroidJUnit4::class)
class PreferenceSectionsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val gespeichert = mutableListOf<Int>()

    private val regler
        get() = composeTestRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun zeige(budget: Int) {
        composeTestRule.setContent {
            var wert by remember { mutableIntStateOf(budget) }
            RezeptliTheme(reduceMotion = true) {
                BudgetSlider(
                    budget = wert,
                    currency = Currency.CHF,
                    persons = 2,
                    meals = 5,
                    onChange = {
                        gespeichert += it
                        wert = it
                    },
                )
            }
        }
    }

    @Test
    fun schrittFuerSchrittKommtManAnJedenBetrag() {
        zeige(budget = 200)

        (210..260 step 10).forEach { betrag ->
            // So schiebt ihn der Screenreader: immer um einen Schritt.
            regler.performSemanticsAction(SemanticsActions.SetProgress) { it(betrag.toFloat()) }
            composeTestRule.waitForIdle()

            assertEquals(betrag, gespeichert.last())
            composeTestRule.onNodeWithText("CHF $betrag").assertIsDisplayed()
        }
    }

    @Test
    fun beimZiehenWirdErstBeimLoslassenGespeichert() {
        zeige(budget = 100)

        regler.performTouchInput { down(Offset(width * 0.2f, centerY)) }
        repeat(20) { regler.performTouchInput { moveBy(Offset(width * 0.03f, 0f)) } }
        composeTestRule.waitForIdle()
        assertTrue("Schon waehrend des Ziehens gespeichert: $gespeichert", gespeichert.isEmpty())

        regler.performTouchInput { up() }
        composeTestRule.waitForIdle()

        assertEquals("Einmal loslassen, einmal speichern: $gespeichert", 1, gespeichert.size)
        assertTrue("Der Betrag ist nicht gestiegen: $gespeichert", gespeichert.single() > 300)
        composeTestRule.onNodeWithText("CHF ${gespeichert.single()}").assertIsDisplayed()
    }

    @Test
    fun vorgelesenWirdDerBetragStattEinerProzentzahl() {
        zeige(budget = 150)

        regler.assert(hasStateDescription("CHF 150"))
    }

    /** "Mo" liest eine Sprachausgabe vor, wie es dasteht. */
    @Test
    fun dieKochtageWerdenAusgeschriebenVorgelesen() {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) { DayPicker(selected = setOf(Weekday.MONTAG), onToggle = {}) }
        }

        Weekday.entries.forEach { tag -> composeTestRule.onNodeWithContentDescription(tag.label).assertExists() }
    }
}
