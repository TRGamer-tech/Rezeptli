package ch.rezeptli.app.smallscreen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.plan.MealLabel
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.plan.PlanFailure
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.presentation.common.components.AmountStepper
import ch.rezeptli.app.presentation.common.components.EmptyState
import ch.rezeptli.app.presentation.common.components.PortionDialog
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.plan.PlanBuildScreen
import ch.rezeptli.app.presentation.plan.PlanBuildUiState
import ch.rezeptli.app.presentation.plan.PlanScreen
import ch.rezeptli.app.presentation.plan.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Kleine Telefone, grosse Schrift, quer gehalten: Was nicht ins Bild passt, muss rollen.
 *
 * Gefunden wurden diese Stellen beim Nachrechnen mit den Schriften der App. Auf einem Telefon mit
 * 360 x 640 dp hatte die leere Sammlung schon bei normaler Schrift keinen Knopf mehr.
 */
@RunWith(AndroidJUnit4::class)
class SmallScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun text(id: Int, vararg werte: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *werte)

    private fun zeige(inhalt: @Composable () -> Unit) =
        composeTestRule.setContent { RezeptliTheme(reduceMotion = true) { inhalt() } }

    @Composable
    private fun Plan(stand: PlanUiState) = PlanScreen(
        uiState = stand,
        snackbarHostState = remember { SnackbarHostState() },
        onOpenRecipe = {},
        onOpenShoppingList = {},
        onReplace = { _, _ -> },
        onBuildRequest = {},
        onChoiceSelect = {},
        onBuildConfirm = {},
        onBuildDismiss = {},
    )

    @Test
    fun inDerLeerenSammlungKommtManAnBeideKnoepfe() {
        zeige {
            // So viel bleibt auf 360 x 640 dp zwischen Suchfeld und Leiste.
            KleinesTelefon(hoehe = 352.dp) {
                EmptyState(
                    icon = Icons.Filled.Search,
                    title = text(R.string.recipes_empty_title),
                    message = text(R.string.recipes_empty_message),
                    primaryActionLabel = text(R.string.recipes_empty_action_create),
                    onPrimaryAction = {},
                    secondaryActionLabel = text(R.string.websearch_open),
                    onSecondaryAction = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeTestRule.onNodeWithText(text(R.string.recipes_empty_action_create)).pruefeErreichbar()
        composeTestRule.onNodeWithText(text(R.string.websearch_open)).pruefeErreichbar(mindesthoehe = 40.dp)
    }

    @Test
    fun querGehaltenLaesstSichDerErsteplanBauen() {
        zeige { KleinesTelefon(hoehe = 232.dp) { Plan(PlanUiState(isLoading = false)) } }

        composeTestRule.onNodeWithText(text(R.string.plan_leer_aktion)).pruefeErreichbar()
    }

    @Test
    fun nachEinemGescheitertenBauFuehrtAuchMitGrosserSchriftEinWegWeiter() {
        zeige {
            KleinesTelefon(schrift = GROESSTE_SCHRIFT) {
                PlanBuildScreen(
                    uiState = PlanBuildUiState(failure = PlanFailure.NOTHING_FITS),
                    onRetry = {},
                    onEditPreferences = {},
                    onSkip = {},
                )
            }
        }

        listOf(R.string.bauen_nochmal, R.string.bauen_vorlieben, R.string.bauen_ohne_plan).forEach { knopf ->
            composeTestRule.onNodeWithText(text(knopf)).pruefeErreichbar()
        }
    }

    /** Die Zahl in der Mitte nahm sich die ganze Breite - fuer das Plus blieb mit grosser Schrift nichts. */
    @Test
    fun mitGrosserSchriftBleibtDasPlusAmZaehlerStehen() {
        zeige {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, GROESSTE_SCHRIFT),
            ) {
                // So breit ist ein Dialog auf einem Telefon mit 320 dp.
                Box(modifier = Modifier.requiredWidth(232.dp)) {
                    AmountStepper(
                        value = 4,
                        caption = text(R.string.portionen_im_rezept),
                        range = 1..24,
                        onChange = {},
                    )
                }
            }
        }

        listOf(R.string.portionen_weniger, R.string.portionen_mehr).forEach { knopf ->
            composeTestRule.onNodeWithContentDescription(text(knopf)).assertWidthIsAtLeast(48.dp).pruefeErreichbar()
        }
    }

    @Test
    fun dieFrageNachDenPortionenRollt() {
        var bestaetigt: Pair<Int, Int?>? = null
        zeige {
            PortionDialog(
                defaultPersons = 2,
                recipeServings = null,
                onConfirm = { personen, basis -> bestaetigt = personen to basis },
                onDismiss = {},
            )
        }

        // Der zweite Zaehler steht zuunterst. Ohne Rollen kaeme man mit grosser Schrift nicht an ihn heran.
        composeTestRule
            .onAllNodesWithContentDescription(
                text(R.string.portionen_mehr),
            )[1]
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithText(text(R.string.portionen_bestaetigen)).performClick()

        assertEquals(2 to 5, bestaetigt)
    }

    @Test
    fun mitGrosserSchriftBleibtDerPreisEinerMahlzeitLesbar() {
        val mahlzeit = PlanEntry(
            day = Weekday.MONTAG,
            recipeId = 1L,
            title = "Rösti",
            photoUri = null,
            prepTimeMinutes = 45,
            servings = 2,
            cost = 12.5,
            label = MealLabel.FAMILIE,
        )
        zeige {
            KleinesTelefon(schrift = GROESSTE_SCHRIFT) {
                Plan(PlanUiState(isLoading = false, meals = listOf(mahlzeit), expectedMeals = 1))
            }
        }
        composeTestRule.onNode(hasScrollToKeyAction()).performScrollToKey("MONTAG-ABEND")

        val preis = composeTestRule.onNodeWithText("CHF 12.50", useUnmergedTree = true)
        preis.assertIsDisplayed()
        // In einer Zeile, nicht Buchstabe unter Buchstabe.
        val hoehe = preis.getUnclippedBoundsInRoot().height
        assertTrue("Der Preis ist umgebrochen und $hoehe hoch", hoehe < 45.dp)
    }
}
