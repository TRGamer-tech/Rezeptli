package ch.rezeptli.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.presentation.navigation.screen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Waehrend eines Wechsels sind zwei Bildschirme zu sehen - bedienen laesst sich nur der neue.
 *
 * Ohne das ging ein Doppeltipp auf den Rueckpfeil zweimal zurueck und liess eine leere Flaeche
 * uebrig, und ein Doppeltipp auf "neu bauen" baute die Woche zweimal.
 */
@RunWith(AndroidJUnit4::class)
class ScreenChangeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var navController: NavHostController

    private fun zeige() {
        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = PLAN,
                // So lang, dass der zweite Tipp sicher noch in den Wechsel faellt.
                enterTransition = { fadeIn(tween(WECHSEL_MS)) },
                exitTransition = { fadeOut(tween(WECHSEL_MS)) },
            ) {
                screen(PLAN) {
                    Button(onClick = { navController.navigate(BAUEN) }) { Text("Neu bauen") }
                }
                // Wie der echte: Nichts darauf faengt einen Tipp ab.
                screen(BAUEN) { Text("Wir bauen deine Woche", modifier = Modifier.fillMaxSize()) }
                screen(REZEPT) {
                    Button(onClick = { navController.popBackStack() }) { Text("Zurück") }
                }
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun doppeltippAuf(text: String) {
        val knopf = composeTestRule.onNodeWithText(text)
        composeTestRule.mainClock.autoAdvance = false
        knopf.performClick()
        composeTestRule.mainClock.advanceTimeBy(ZWISCHEN_ZWEI_TIPPS_MS)
        knopf.performClick()
        composeTestRule.mainClock.autoAdvance = true
        composeTestRule.waitForIdle()
    }

    @Test
    fun zweimalSchnellZurueckGehtNurEinenSchrittZurueck() {
        zeige()
        composeTestRule.runOnIdle { navController.navigate(REZEPT) }
        composeTestRule.waitForIdle()

        doppeltippAuf("Zurück")

        composeTestRule.runOnIdle { assertEquals(PLAN, navController.currentDestination?.route) }
        composeTestRule.onNodeWithText("Neu bauen").assertIsDisplayed()
    }

    @Test
    fun einDoppeltippOeffnetDenNaechstenBildschirmNurEinmal() {
        zeige()

        doppeltippAuf("Neu bauen")

        composeTestRule.runOnIdle {
            assertEquals(BAUEN, navController.currentDestination?.route)
            navController.popBackStack()
            assertEquals(PLAN, navController.currentDestination?.route)
        }
    }

    private companion object {
        const val PLAN = "plan"
        const val BAUEN = "bauen"
        const val REZEPT = "rezept"
        const val WECHSEL_MS = 1_000
        const val ZWISCHEN_ZWEI_TIPPS_MS = 150L
    }
}
