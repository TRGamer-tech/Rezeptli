package ch.rezeptli.app.cooking

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.steps.RecipeStep
import ch.rezeptli.app.domain.timer.TimerState
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.cooking.CookingScreen
import ch.rezeptli.app.presentation.cooking.CookingUiState
import ch.rezeptli.app.presentation.cooking.TimerActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Der Kochmodus, wie er auf der Arbeitsflaeche liegt: lesen, blaettern - und nicht aus Versehen blaettern. */
@RunWith(AndroidJUnit4::class)
class CookingScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var weiter = 0

    private val rezept = Recipe(
        id = 1L,
        title = "Rösti",
        steps = listOf(
            RecipeStep(position = 0, text = SCHRITT, timerMinutes = 5),
            RecipeStep(position = 1, text = "In Butter goldbraun braten."),
        ),
    )

    private fun zeige(timer: TimerState? = null) = composeTestRule.setContent { Kochen(timer) }

    @Composable
    private fun Kochen(timer: TimerState? = null) {
        RezeptliTheme(reduceMotion = true) {
            CookingScreen(
                uiState = CookingUiState(
                    recipe = rezept,
                    isLoading = false,
                    timer = timer,
                    ingredientsByStep = mapOf(
                        0 to listOf(
                            Ingredient(name = "Kartoffeln", amount = 4.0),
                            Ingredient(name = "Salz"),
                            Ingredient(name = "Butter", amount = 50.0, unit = IngredientUnit.GRAMM),
                        ),
                    ),
                ),
                onClose = {},
                onNextStep = { weiter += 1 },
                onPreviousStep = {},
                timerActions = TimerActions(),
                onFinish = {},
            )
        }
    }

    /** Ohne Einheit stand ein Strich dazwischen: "4 – Kartoffeln" und "– Salz". */
    @Test
    fun zutatenOhneEinheitStehenOhneStrichDa() {
        zeige()

        composeTestRule.onNodeWithText("4 Kartoffeln").assertIsDisplayed()
        composeTestRule.onNodeWithText("Salz").assertIsDisplayed()
        composeTestRule.onNodeWithText("50 g Butter").assertIsDisplayed()
    }

    @Test
    fun dieRestzeitWirdMitEinzahlVorgelesen() {
        zeige(
            timer = TimerState(
                recipeId = 1L,
                stepPosition = 0,
                title = "Rösti",
                totalSeconds = 300,
                remainingSeconds = 90,
            ),
        )

        composeTestRule.onNodeWithContentDescription("Noch 1 Minute und 30 Sekunden").assertExists()
    }

    /**
     * Geblaettert wird, wenn der Finger ein Viertel der Karte zurueckgelegt hat. Verglichen wurden
     * dafuer Pixel mit dp - auf einem heutigen Telefon genuegte darum ein Drittel der Strecke.
     *
     * Der Emulator im CI hat einen Pixel je dp, dort faellt eine Verwechslung nicht auf. Darum nennt
     * das Geraet hier die Breite, die ein Telefon mit drei Pixeln je dp angibt.
     */
    @Test
    fun einKleinerSchlenkerBlaettertNichtEinGanzerWischSchon() {
        composeTestRule.setContent {
            val telefon = Configuration(LocalConfiguration.current).apply { screenWidthDp /= 3 }
            CompositionLocalProvider(LocalConfiguration provides telefon) { Kochen() }
        }

        wische(anteil = 0.2f)
        assertEquals("Schon ein kleiner Schlenker hat geblaettert", 0, weiter)

        wische(anteil = 0.5f)
        assertEquals(1, weiter)
    }

    /** Zieht nach links, so weit wie [anteil] der Schrittkarte. */
    private fun wische(anteil: Float) {
        composeTestRule.onNodeWithText(SCHRITT).performTouchInput {
            down(centerRight)
            val strecke = breiteDerKarte() * anteil + viewConfiguration.touchSlop
            repeat(SCHRITTE) { moveBy(Offset(-strecke / SCHRITTE, 0f)) }
            up()
        }
        composeTestRule.waitForIdle()
    }

    /** Der Text fuellt die Karte bis auf ihren Rand - fuer die Strecke zaehlt die ganze Karte. */
    private fun TouchInjectionScope.breiteDerKarte(): Float = width + 2 * KARTENRAND_DP * density

    private companion object {
        const val SCHRITT = "Die Kartoffeln schälen, grob raffeln und mit dem Salz gut mischen, dann ziehen lassen."
        const val SCHRITTE = 10
        const val KARTENRAND_DP = 24
    }
}
