package ch.rezeptli.app.recipes

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.recipedetail.RecipeDetailScreen
import ch.rezeptli.app.presentation.recipedetail.RecipeDetailUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Die Etiketten und Links eines Rezepts: Was wie ein Knopf aussieht, tut auch etwas - und stuerzt nicht ab. */
@RunWith(AndroidJUnit4::class)
class RecipeDetailScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val versucht = mutableListOf<String>()

    private val rezept = Recipe(
        id = 1L,
        title = "Rösti",
        ingredients = listOf(Ingredient(name = "Kartoffeln", amount = 4.0)),
        tags = listOf("Vegetarisch", "Beispielküche"),
        sourceUrl = "https://beispiel.ch/roesti",
        sourceName = "Beispielküche",
    )

    private fun text(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun zeige() {
        // Ein Telefon ohne Browser: Android wirft, wenn niemand die Adresse oeffnen kann.
        val ohneBrowser = object : UriHandler {
            override fun openUri(uri: String) {
                versucht += uri
                throw IllegalArgumentException("Can't open $uri.")
            }
        }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides ohneBrowser) {
                RezeptliTheme(reduceMotion = true) {
                    RecipeDetailScreen(
                        uiState = RecipeDetailUiState(isLoading = false, recipe = rezept),
                        snackbarHostState = remember { SnackbarHostState() },
                        onBack = {},
                        onEdit = {},
                        onStartCooking = {},
                        onDeleteRequest = {},
                        onDeleteDismiss = {},
                        onDeleteConfirm = {},
                        onCookedRequest = {},
                        onCookedDismiss = {},
                        onCookedConfirm = {},
                        onCookedClear = {},
                        onKeep = {},
                        onAddToShoppingList = {},
                    )
                }
            }
        }
    }

    private fun rolleZu(text: String) =
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    /** Ein Schlagwort fuehrt nirgends hin. Als Knopf vorgelesen zu werden, verspraeche das aber. */
    @Test
    fun nurDasEtikettDerQuelleIstEinKnopf() {
        zeige()
        rolleZu("Vegetarisch")

        composeTestRule.onNodeWithText("Vegetarisch").assertHasNoClickAction()
        composeTestRule.onNodeWithText("Beispielküche").assertHasClickAction()
    }

    @Test
    fun ohneBrowserStuerztNichtsAb() {
        zeige()

        rolleZu("Beispielküche")
        composeTestRule.onNodeWithText("Beispielküche").performClick()
        rolleZu(text(R.string.rezept_in_bring))
        composeTestRule.onNodeWithText(text(R.string.rezept_in_bring)).performClick()
        composeTestRule.waitForIdle()

        assertEquals(2, versucht.size)
    }
}
