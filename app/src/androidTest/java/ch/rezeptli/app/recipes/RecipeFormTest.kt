package ch.rezeptli.app.recipes

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.presentation.common.form.IngredientDraft
import ch.rezeptli.app.presentation.common.form.RecipeFormActions
import ch.rezeptli.app.presentation.common.form.RecipeFormState
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.recipeedit.RecipeEditScreen
import ch.rezeptli.app.presentation.recipeedit.RecipeEditUiState
import ch.rezeptli.app.presentation.recipeimport.RecipeImportScreen
import ch.rezeptli.app.presentation.recipeimport.RecipeImportUiState
import ch.rezeptli.app.smallscreen.KleinesTelefon
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Das Formular fuer ein Rezept - beim Bearbeiten und nach einem Import dasselbe. */
@RunWith(AndroidJUnit4::class)
class RecipeFormTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var schlagworte = 0

    private val actions = RecipeFormActions(
        onTitleChange = {},
        onInstructionsChange = {},
        onPrepTimeChange = {},
        onTagInputChange = {},
        onTagAdd = { schlagworte += 1 },
        onTagRemove = {},
        onIngredientChange = { _, _ -> },
        onIngredientRemove = {},
        onIngredientAdd = {},
    )

    private val ohneTitel = RecipeFormState(
        ingredients = (1L..6L).map { IngredientDraft(key = it, name = "Zutat $it") },
        titleError = true,
    )

    private fun text(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun zeigeBearbeiten(form: RecipeFormState) = composeTestRule.setContent {
        RezeptliTheme(reduceMotion = true) {
            KleinesTelefon {
                RecipeEditScreen(
                    uiState = RecipeEditUiState(form = form),
                    actions = actions,
                    onPhotoSelected = {},
                    onPhotoRemove = {},
                    onSave = {},
                    onBack = {},
                    onDiscardDismiss = {},
                    onDiscardConfirm = {},
                )
            }
        }
    }

    private fun zeigeImport(stand: RecipeImportUiState) = composeTestRule.setContent {
        RezeptliTheme(reduceMotion = true) {
            KleinesTelefon {
                RecipeImportScreen(
                    uiState = stand,
                    actions = actions,
                    onTextChange = {},
                    onClearText = {},
                    onAnalyse = {},
                    onBack = {},
                    onSave = {},
                )
            }
        }
    }

    /**
     * Der Titel steht ganz oben, "Speichern" ganz unten. Fehlte der Titel, geschah beim Tippen
     * scheinbar nichts - die Meldung stand drei Bildschirme weiter oben.
     */
    @Test
    fun amKnopfUntenStehtWarumNichtGespeichertWurde() {
        zeigeBearbeiten(ohneTitel)

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToKey("save")

        composeTestRule.onNodeWithText(text(R.string.edit_error_title_blank)).assertIsDisplayed()
    }

    @Test
    fun auchNachDemImportStehtAmKnopfWasFehlt() {
        zeigeImport(RecipeImportUiState(form = ohneTitel))

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToKey("save")

        composeTestRule.onNodeWithText(text(R.string.edit_error_title_blank)).assertIsDisplayed()
    }

    @Test
    fun fertigAufDerTastaturFuegtDasSchlagwortHinzu() {
        zeigeBearbeiten(RecipeFormState(tagInput = ""))
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToKey("tags")

        val feld = composeTestRule.onNode(hasSetTextAction() and hasText(text(R.string.edit_field_tags_hint)))
        feld.performTextInput("schnell")
        feld.performImeAction()

        assertEquals(1, schlagworte)
    }

    /** "Bewegung reduzieren" heisst: nichts, was endlos laeuft - auch kein Kreisel (docs/adr/0007). */
    @Test
    fun beimLadenDrehtSichKeinKreisel() {
        zeigeImport(RecipeImportUiState(rawText = "https://beispiel.ch/roesti", isLoadingFromWeb = true))

        composeTestRule.onNodeWithText(text(R.string.import_loading_web)).assertExists()
        composeTestRule.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertCountEquals(0)
    }
}
