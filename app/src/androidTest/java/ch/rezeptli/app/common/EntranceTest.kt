package ch.rezeptli.app.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.presentation.common.components.entrance
import ch.rezeptli.app.presentation.common.components.rememberEntranceState
import ch.rezeptli.app.presentation.common.theme.LocalMotion
import ch.rezeptli.app.presentation.common.theme.MotionScheme
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.results.ResultsScreen
import ch.rezeptli.app.presentation.results.ResultsUiState
import ch.rezeptli.app.smallscreen.KleinesTelefon
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Eintraege einer Liste steigen beim Aufgehen nacheinander auf. Wer danach hereingescrollt wird,
 * steht an keiner Schlange mehr an.
 *
 * Gewartet wurde nach der Nummer in der Liste: Ab dem neunten blieb jeder Eintrag 360 ms lang leer,
 * auch wenn er allein hereinkam - beim Durchblaettern der Sammlung lief man in eine weisse Flaeche.
 *
 * Gemessen wird die Lage: Ein Eintrag, der noch nicht hereingekommen ist, steht 28 dp zu tief.
 */
@RunWith(AndroidJUnit4::class)
class EntranceTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun dieUhrStellenWir() {
        composeTestRule.mainClock.autoAdvance = false
    }

    /** Mit Bewegung - auch auf einem Testgeraet, das Animationen abgeschaltet hat. */
    private fun zeige(inhalt: @Composable () -> Unit) {
        composeTestRule.setContent {
            RezeptliTheme {
                CompositionLocalProvider(LocalMotion provides MotionScheme.Full) { KleinesTelefon { inhalt() } }
            }
        }
        composeTestRule.mainClock.advanceTimeBy(BIS_ALLES_STEHT)
    }

    private fun rolleZu(index: Int) {
        composeTestRule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
        repeat(2) { composeTestRule.mainClock.advanceTimeByFrame() }
    }

    private fun SemanticsNodeInteraction.oberkante(): Dp = getUnclippedBoundsInRoot().top

    /** Wie weit ein Eintrag jetzt von dort weg ist, wo er am Ende steht. */
    private fun abstandVomZiel(eintrag: SemanticsNodeInteraction): Dp {
        val jetzt = eintrag.oberkante()
        composeTestRule.mainClock.advanceTimeBy(BIS_ALLES_STEHT)
        return jetzt - eintrag.oberkante()
    }

    @Test
    fun werHereingescrolltWirdWartetNicht() {
        zeige {
            val eintritt = rememberEntranceState()
            LazyColumn {
                items(60) { nummer ->
                    Box(modifier = Modifier.entrance(nummer, eintritt, nummer).fillMaxWidth().height(60.dp)) {
                        Text("Eintrag $nummer")
                    }
                }
            }
        }

        rolleZu(30)
        composeTestRule.mainClock.advanceTimeBy(KURZ)

        val abstand = abstandVomZiel(composeTestRule.onNodeWithText("Eintrag 33"))
        assertTrue("Nach $KURZ ms fehlen noch $abstand", abstand < 10.dp)
    }

    @Test
    fun imErgebnisFliegtBeimZurueckscrollenNichtsNocheinmalHerein() {
        val treffer = (1L..30L).map { RecipeSummary(id = it, title = "Rezept $it") }
        zeige {
            ResultsScreen(
                uiState = ResultsUiState(isLoading = false, matches = treffer),
                snackbarHostState = remember { SnackbarHostState() },
                onBackToRecipes = {},
                onRecipeClick = {},
                onNewSession = {},
                onAddToShoppingList = {},
            )
        }

        rolleZu(20)
        composeTestRule.mainClock.advanceTimeBy(BIS_ALLES_STEHT)
        rolleZu(0)

        val abstand = abstandVomZiel(composeTestRule.onNodeWithText("Rezept 2"))
        assertTrue("Der Eintrag kam noch einmal herein, es fehlten $abstand", abstand < 2.dp)
    }

    private companion object {
        const val BIS_ALLES_STEHT = 3_000L

        /** Laenger als die Feder braucht, kuerzer als die alte Wartezeit. */
        const val KURZ = 200L
    }
}
