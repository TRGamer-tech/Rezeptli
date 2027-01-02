package ch.rezeptli.app.swipe

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.swipe.SwipeScreen
import ch.rezeptli.app.presentation.swipe.SwipeUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Wer eine Karte zurueckholt, will gleich neu entscheiden - die Meldung dazu darf nicht auf den Knoepfen liegen. */
@RunWith(AndroidJUnit4::class)
class UndoMessageTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val karte = RecipeSummary(id = 1L, title = "Omas Hackbraten")
    private val entschieden = mutableListOf<Pair<Long, Boolean>>()

    @Test
    fun waehrendDieMeldungStehtLaesstSichEntscheiden() {
        val meldungen = SnackbarHostState()
        lateinit var scope: CoroutineScope
        composeTestRule.setContent {
            scope = rememberCoroutineScope()
            RezeptliTheme(reduceMotion = true) {
                SwipeScreen(
                    uiState = SwipeUiState(isLoading = false, cards = listOf(karte), totalCount = 1),
                    snackbarHostState = meldungen,
                    onSwiped = { rezept, mag -> entschieden += rezept.id to mag },
                    onUndo = {},
                    onInfo = {},
                    onInfoDismiss = {},
                    onShowResults = {},
                    onExitRequest = {},
                    onExitDismiss = {},
                    onExitConfirm = {},
                )
            }
        }
        composeTestRule.runOnIdle {
            scope.launch { meldungen.showSnackbar("Zurückgenommen", duration = SnackbarDuration.Indefinite) }
        }

        val nein = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.swipe_no)
        composeTestRule.onNodeWithContentDescription(nein).performClick()
        composeTestRule.waitUntil { entschieden.isNotEmpty() }

        assertEquals(listOf(1L to false), entschieden)
    }
}
