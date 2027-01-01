package ch.rezeptli.app.swipe

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.deck.DeckScreen
import ch.rezeptli.app.presentation.deck.DeckStep
import ch.rezeptli.app.presentation.deck.DeckUiState
import ch.rezeptli.app.presentation.swipe.SwipeScreen
import ch.rezeptli.app.presentation.swipe.SwipeUiState
import ch.rezeptli.app.smallscreen.KleinesTelefon
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Wischen mit quer gehaltenem Telefon.
 *
 * Zwischen Kopfzeile, Fortschritt, Knoepfen und Leiste blieben fuer die Karte 0 dp: Man sah Ja und
 * Nein, aber nicht, worueber man entscheidet.
 */
@RunWith(AndroidJUnit4::class)
class LandscapeSwipeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun text(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    /** Der Platz ueber der Leiste auf einem quer gehaltenen Telefon. Er darf ueber das Testgeraet hinausragen. */
    private fun zeige(hoehe: Dp, inhalt: @Composable () -> Unit) {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                KleinesTelefon(breite = 720.dp, hoehe = hoehe) {
                    Box(modifier = Modifier.testTag("telefon")) { inhalt() }
                }
            }
        }
        pruefeKarteUndKnoepfe()
    }

    private fun pruefeKarteUndKnoepfe() {
        val telefon = composeTestRule.onNodeWithTag("telefon").getUnclippedBoundsInRoot()
        val karte = composeTestRule
            .onNodeWithContentDescription("Rezept Omas Hackbraten", substring = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Die Karte ist nur ${karte.height} hoch", karte.height >= 120.dp)
        listOf(R.string.swipe_no, R.string.swipe_yes).forEach { knopf ->
            val lage = composeTestRule.onNodeWithContentDescription(text(knopf)).getUnclippedBoundsInRoot()
            assertTrue("Der Knopf liegt ausserhalb: $lage in $telefon", lage.bottom <= telefon.bottom)
            assertTrue("Der Knopf liegt auf der Karte: $lage, $karte", lage.left >= karte.right)
        }
    }

    /** 360 dp ohne Statusleiste (24), Gestenstrich (24) und Tabs (80). */
    @Test
    fun imTabWischenBleibtDieKarteZuSehen() = zeige(hoehe = 232.dp) {
        DeckScreen(
            uiState = DeckUiState(
                step = DeckStep.WISCHEN,
                cards = listOf(
                    DeckEntry(
                        url = DeckEntry.ownUrl(1L),
                        title = "Omas Hackbraten",
                        sourceId = DeckEntry.OWN_SOURCE,
                        sourceName = "",
                        own = DeckEntry.Own(recipeId = 1L, cookCount = 2),
                    ),
                ),
            ),
            onTargetChange = {},
            onCourseChange = {},
            onStart = {},
            onSwiped = { _, _ -> },
            onUndo = {},
            onInfo = {},
            onInfoDismiss = {},
            onFinishEarly = {},
            onRestart = {},
            onKeep = {},
            onTogether = {},
        )
    }

    /** Hier stehen keine Tabs: 360 dp ohne Statusleiste und Gestenstrich. */
    @Test
    fun durchDieEigeneSammlungAuch() = zeige(hoehe = 312.dp) {
        SwipeScreen(
            uiState = SwipeUiState(
                isLoading = false,
                cards = listOf(RecipeSummary(id = 1L, title = "Omas Hackbraten")),
                totalCount = 1,
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onSwiped = { _, _ -> },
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
