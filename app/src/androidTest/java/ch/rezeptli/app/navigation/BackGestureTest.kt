package ch.rezeptli.app.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.presentation.common.form.RecipeFormActions
import ch.rezeptli.app.presentation.common.form.RecipeFormState
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.recipeedit.RecipeEditScreen
import ch.rezeptli.app.presentation.recipeedit.RecipeEditUiState
import ch.rezeptli.app.presentation.recipeimport.RecipeImportScreen
import ch.rezeptli.app.presentation.recipeimport.RecipeImportUiState
import ch.rezeptli.app.presentation.swipe.SwipeScreen
import ch.rezeptli.app.presentation.swipe.SwipeUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Die Zurueck-Geste tut dasselbe wie der Pfeil oben links.
 *
 * Gefragt hat bisher nur der Pfeil. Mit der Geste - und die nimmt man meistens - war das halb
 * getippte Rezept oder die Wischrunde ohne ein Wort weg.
 */
@RunWith(AndroidJUnit4::class)
class BackGestureTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    /** Wie oft der Bildschirm selbst gefragt wurde - und wie oft die Geste an ihm vorbeiging. */
    private var gefragt = 0
    private var vorbei = 0

    private val formular = RecipeFormActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {})

    private fun zurueckAuf(bildschirm: @Composable () -> Unit) {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                BackHandler { vorbei += 1 }
                bildschirm()
            }
        }
        composeTestRule.waitForIdle()
        Espresso.pressBack()
        composeTestRule.waitForIdle()
    }

    private fun bearbeiten(geaendert: Boolean) = zurueckAuf {
        RecipeEditScreen(
            uiState = RecipeEditUiState(
                form = RecipeFormState(title = "Omas Hackbraten"),
                hasUnsavedChanges = geaendert,
            ),
            actions = formular,
            onPhotoSelected = {},
            onPhotoRemove = {},
            onSave = {},
            onBack = { gefragt += 1 },
            onDiscardDismiss = {},
            onDiscardConfirm = {},
        )
    }

    @Test
    fun einGeaendertesRezeptVerschwindetNichtOhneRueckfrage() {
        bearbeiten(geaendert = true)
        assertEquals(1 to 0, gefragt to vorbei)
    }

    @Test
    fun ohneAenderungenGehtEsOhneRueckfrageHinaus() {
        bearbeiten(geaendert = false)
        assertEquals(0 to 1, gefragt to vorbei)
    }

    @Test
    fun ausDerVorschauDesImportsGehtEsZurueckZumText() {
        zurueckAuf {
            RecipeImportScreen(
                uiState = RecipeImportUiState(rawText = "Rösti", form = RecipeFormState(title = "Rösti")),
                actions = formular,
                onTextChange = {},
                onClearText = {},
                onAnalyse = {},
                onBack = { gefragt += 1 },
                onSave = {},
            )
        }
        assertEquals(1 to 0, gefragt to vorbei)
    }

    @Test
    fun eineAngefangeneWischrundeEndetNichtOhneRueckfrage() {
        zurueckAuf {
            SwipeScreen(
                uiState = SwipeUiState(isLoading = false, sessionId = 1L, decidedCount = 3, totalCount = 20),
                snackbarHostState = SnackbarHostState(),
                onSwiped = { _, _ -> },
                onUndo = {},
                onInfo = {},
                onInfoDismiss = {},
                onShowResults = {},
                onExitRequest = { gefragt += 1 },
                onExitDismiss = {},
                onExitConfirm = {},
            )
        }
        assertEquals(1 to 0, gefragt to vorbei)
    }
}
