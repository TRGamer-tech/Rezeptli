package ch.rezeptli.app.swipe

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.deck.DeckScreen
import ch.rezeptli.app.presentation.deck.DeckStep
import ch.rezeptli.app.presentation.deck.DeckUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Durch die eigenen Rezepte wischen - im selben Tab wie durch neue. */
@RunWith(AndroidJUnit4::class)
class OwnDeckTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var stand by mutableStateOf(DeckUiState())
    private var gestartet = 0
    private var eingeplant = 0

    private fun text(id: Int, vararg werte: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *werte)

    private fun eigenes(id: Long, titel: String, gekocht: Int) = DeckEntry(
        url = DeckEntry.ownUrl(id),
        title = titel,
        sourceId = DeckEntry.OWN_SOURCE,
        sourceName = "",
        own = DeckEntry.Own(recipeId = id, cookCount = gekocht),
    )

    private fun zeige(stand: DeckUiState) {
        this.stand = stand
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                // Ein kleines Telefon: Hier faellt auf, wenn etwas Wichtiges aus dem Bild rutscht.
                Box(modifier = Modifier.requiredSize(width = 340.dp, height = 480.dp)) {
                    DeckScreen(
                        uiState = this@OwnDeckTest.stand,
                        onTargetChange = {},
                        onCourseChange = {},
                        onStart = { gestartet += 1 },
                        onSwiped = { _, _ -> },
                        onUndo = {},
                        onInfo = {},
                        onInfoDismiss = {},
                        onFinishEarly = {},
                        onRestart = {},
                        onKeep = {},
                        onTogether = {},
                        onChoiceChange = { this@OwnDeckTest.stand = this@OwnDeckTest.stand.copy(choice = it) },
                        onPlan = { eingeplant += 1 },
                    )
                }
            }
        }
    }

    @Test
    fun dieAuswahlSagtWasKommtUndLosgehtsBleibtInSicht() {
        zeige(DeckUiState())
        composeTestRule.onNodeWithText(text(R.string.stapel_nur_neues)).assertIsDisplayed()

        composeTestRule.onNodeWithText(text(R.string.auswahl_gekocht)).performClick()

        assertEquals(RecipeChoice.HAEUFIG_GEKOCHT, stand.choice)
        composeTestRule.onNodeWithText(text(R.string.stapel_nur_gekochte)).assertIsDisplayed()
        // Drei Fragen passen nicht auf ein kleines Telefon - der Knopf steht trotzdem da.
        composeTestRule.onNodeWithText(text(R.string.stapel_losgehts)).assertIsDisplayed().performClick()
        assertEquals(1, gestartet)
    }

    @Test
    fun eineEigeneKarteErscheintAuchOhneFotoUndSagtWieOftSieGekochtWurde() {
        zeige(
            DeckUiState(
                step = DeckStep.WISCHEN,
                choice = RecipeChoice.GESPEICHERT,
                cards = listOf(eigenes(1L, "Omas Hackbraten", gekocht = 5)),
            ),
        )

        composeTestRule.onNodeWithText(text(R.string.herkunft_gekocht, 5)).assertExists()
    }

    @Test
    fun wasNurAusDerSammlungKommtWirdEingeplantUndNichtNochEinmalGespeichert() {
        zeige(DeckUiState(step = DeckStep.FERTIG, liked = listOf(eigenes(1L, "Omas Hackbraten", gekocht = 0))))

        composeTestRule.onNodeWithText(text(R.string.stapel_speichern)).assertDoesNotExist()
        composeTestRule.onNodeWithText(text(R.string.stapel_in_den_plan)).performClick()
        assertEquals(1, eingeplant)
    }
}
