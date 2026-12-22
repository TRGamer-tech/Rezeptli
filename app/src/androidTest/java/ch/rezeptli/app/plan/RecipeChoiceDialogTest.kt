package ch.rezeptli.app.plan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.plan.PlanOffer
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.plan.BuildQuestion
import ch.rezeptli.app.presentation.plan.PlanScreen
import ch.rezeptli.app.presentation.plan.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Die Frage vor dem Bauen: woraus soll die Woche entstehen?
 *
 * Gewuenscht war, den Zufall lenken zu koennen. Dazu gehoert, vorher zu sehen, wie weit eine
 * Auswahl reicht - sonst waere ein neues Rezept in "haeufig gekocht" eine boese Ueberraschung.
 */
@RunWith(AndroidJUnit4::class)
class RecipeChoiceDialogTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var frage by mutableStateOf(BuildQuestion(replacesPlan = true, selected = RecipeChoice.GEMISCHT))
    private var gebaut = 0

    private fun text(id: Int, vararg werte: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *werte)

    private fun auswahl(id: Int) = composeTestRule.onNode(isSelectable() and hasText(text(id), substring = true))

    private fun zeige(offer: PlanOffer?) {
        frage = frage.copy(offer = offer)
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                PlanScreen(
                    uiState = PlanUiState(isLoading = false, buildQuestion = frage),
                    snackbarHostState = SnackbarHostState(),
                    onOpenRecipe = {},
                    onOpenShoppingList = {},
                    onReplace = { _, _ -> },
                    onBuildRequest = {},
                    onChoiceSelect = { frage = frage.copy(selected = it) },
                    onBuildConfirm = { gebaut += 1 },
                    onBuildDismiss = {},
                )
            }
        }
    }

    @Test
    fun wasNichtFuerDieWocheReichtSagtWomitAufgefuelltWird() {
        zeige(PlanOffer(meals = 10, saved = 23, cooked = 4))
        val hinweis = text(R.string.auswahl_reicht_nicht_gekocht, 4, 10)
        composeTestRule.onNode(hasText(hinweis, substring = true)).assertDoesNotExist()

        auswahl(R.string.auswahl_gekocht).performScrollTo().performClick()

        assertEquals(RecipeChoice.HAEUFIG_GEKOCHT, frage.selected)
        auswahl(R.string.auswahl_gekocht).assertIsSelected()
        // Der Satz steht in der gewaehlten Zeile - nicht irgendwo weiter unten.
        composeTestRule.onNode(isSelectable() and hasText(hinweis, substring = true)).assertExists()

        composeTestRule.onNodeWithText(text(R.string.plan_neu_bauen_bestaetigen)).performClick()
        assertEquals(1, gebaut)
    }

    @Test
    fun wasNichtsHergibtLaesstSichNichtWaehlen() {
        zeige(PlanOffer(meals = 10, saved = 3, cooked = 0))

        auswahl(R.string.auswahl_gekocht).performScrollTo().assertIsNotEnabled()
        auswahl(R.string.auswahl_gespeichert).performScrollTo().assertIsEnabled()
        auswahl(R.string.auswahl_neu).performScrollTo().assertIsEnabled()
    }
}
