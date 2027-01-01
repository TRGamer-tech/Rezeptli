package ch.rezeptli.app.multiplayer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.multiplayer.SharedRecipe
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.multiplayer.MultiplayerActions
import ch.rezeptli.app.presentation.multiplayer.MultiplayerScreen
import ch.rezeptli.app.presentation.multiplayer.MultiplayerStep
import ch.rezeptli.app.presentation.multiplayer.MultiplayerUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Die Datenschutzseite verspricht, dass sich eine Runde sofort loeschen laesst. Also muss es dafuer
 * einen Knopf geben - auch am Ende, wenn beim Dienst am meisten liegt.
 */
class DeleteRoundTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val treffer = listOf(SharedRecipe(recipeId = 11L, title = "Rösti"))
    private var geloescht = 0

    private fun text(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun zeige(stand: MultiplayerUiState) {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                MultiplayerScreen(uiState = stand, actions = MultiplayerActions(onDelete = { geloescht += 1 }))
            }
        }
    }

    @Test
    fun amEndeLoeschtWerEroeffnetHatErstNachEinerRueckfrage() {
        zeige(MultiplayerUiState(step = MultiplayerStep.TREFFER, isHost = true, matches = treffer))

        composeTestRule.onNodeWithText(text(R.string.zuzweit_loeschen)).performScrollTo().performClick()
        assertEquals(0, geloescht)
        composeTestRule.onNodeWithText(text(R.string.zuzweit_loeschen_text)).assertIsDisplayed()

        // Derselbe Wortlaut steht jetzt zweimal da - gemeint ist der Knopf in der Rueckfrage.
        composeTestRule
            .onAllNodes(hasText(text(R.string.zuzweit_loeschen)) and hasClickAction())
            .let { it[it.fetchSemanticsNodes().lastIndex] }
            .performClick()
        assertEquals(1, geloescht)
    }

    @Test
    fun dieEingeladenePersonSiehtKeinenKnopfDenDerDienstAblehnenWuerde() {
        zeige(MultiplayerUiState(step = MultiplayerStep.TREFFER, isHost = false, matches = treffer))

        composeTestRule.onNodeWithText(text(R.string.zuzweit_loeschen)).assertDoesNotExist()
    }

    @Test
    fun nachDemLoeschenStehtEsDa() {
        zeige(MultiplayerUiState(step = MultiplayerStep.TREFFER, isHost = true, isDeleted = true, matches = treffer))

        composeTestRule.onNodeWithText(text(R.string.zuzweit_geloescht)).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText(text(R.string.zuzweit_loeschen)).assertDoesNotExist()
    }
}
