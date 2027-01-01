package ch.rezeptli.app.recipes

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.recipelist.RecipeListScreen
import ch.rezeptli.app.presentation.recipelist.RecipeListUiState
import ch.rezeptli.app.smallscreen.KleinesTelefon
import ch.rezeptli.app.smallscreen.pruefeErreichbar
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Die eigene Sammlung auf einem kleinen Telefon: Was es gibt, muss man auch erreichen. */
@RunWith(AndroidJUnit4::class)
class RecipeListScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val gewischt = mutableListOf<String>()
    private var gesucht = 0

    private fun text(id: Int, vararg werte: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *werte)

    private fun rezepte(anzahl: Int, titel: String = "Rezept") =
        (1..anzahl).map { RecipeSummary(id = it.toLong(), title = "$titel %02d".format(it), prepTimeMinutes = 30) }

    private fun seite(rezepte: List<RecipeSummary>, laedt: Boolean = false) = PagingData.from(
        data = rezepte,
        sourceLoadStates = LoadStates(
            refresh = if (laedt) LoadState.Loading else FERTIG,
            prepend = FERTIG,
            append = FERTIG,
        ),
    )

    private val seiten = MutableStateFlow(seite(rezepte(3)))

    private fun zeige(anfang: RecipeListUiState = RecipeListUiState(totalRecipeCount = 3)) {
        composeTestRule.setContent {
            var stand by remember { mutableStateOf(anfang) }
            RezeptliTheme(reduceMotion = true) {
                KleinesTelefon {
                    RecipeListScreen(
                        uiState = stand,
                        recipes = seiten.collectAsLazyPagingItems(),
                        snackbarHostState = remember { SnackbarHostState() },
                        onQueryChange = {},
                        onToggleTag = {},
                        onMaxPrepTimeChange = {},
                        onCookedFilterChange = {},
                        onFilterVisibilityChange = { stand = stand.copy(isFilterVisible = it) },
                        onResetFilter = {},
                        onRecipeClick = {},
                        onCreateRecipe = {},
                        onImportRecipe = {},
                        onSearchWeb = { gesucht += 1 },
                        onRemoveRequest = { gewischt += "entfernen ${it.title}" },
                        onCookedRequest = { gewischt += "gekocht ${it.title}" },
                        onStartSwipe = {},
                    )
                }
            }
        }
    }

    /**
     * Importierte Rezepte bringen Dutzende Schlagworte mit. Aufgeklappt fuellten sie den
     * Bildschirm, und weil nichts rollte, war alles darunter weg - auch der Knopf zum Einklappen.
     */
    @Test
    fun mitAllenSchlagwortenBleibtDerRestDesFiltersUndDieListeErreichbar() {
        val tags = (1..60).map { "Stichwort %02d".format(it) }
        zeige(RecipeListUiState(totalRecipeCount = 3, availableTags = tags, isFilterVisible = true))

        composeTestRule.onNodeWithText(text(R.string.tags_alle_anzeigen, 60)).pruefeErreichbar().performClick()

        composeTestRule.onNodeWithText("Stichwort 60").pruefeErreichbar()
        composeTestRule.onNodeWithText(text(R.string.tags_weniger_anzeigen)).pruefeErreichbar()
        composeTestRule.onNodeWithText(text(R.string.filter_time_minutes, 60)).pruefeErreichbar()
        composeTestRule.onNodeWithText("Rezept 01").assertIsDisplayed()
    }

    /** Ohne Rezepte fuehrte "Swipen" ins Leere - und lag auf einem kleinen Telefon auf dem Knopf, der weiterhilft. */
    @Test
    fun inDerLeerenSammlungStehtKeinWischknopfImWeg() {
        seiten.value = seite(emptyList())
        zeige(RecipeListUiState())
        val wischen = composeTestRule.onNodeWithContentDescription(text(R.string.recipes_start_swipe))

        composeTestRule.onNodeWithText(text(R.string.recipes_empty_action_create)).pruefeErreichbar()
        wischen.assertDoesNotExist()

        seiten.value = seite(rezepte(1))
        wischen.assertExists()
    }

    /** Die Suche stand nur da, solange die Sammlung leer war - nach dem ersten Rezept war sie weg. */
    @Test
    fun dieSucheImWebGibtEsAuchMitEigenenRezepten() {
        zeige()

        composeTestRule
            .onNodeWithContentDescription(text(R.string.websearch_open))
            .pruefeErreichbar(mindesthoehe = SYMBOLKNOPF)
            .performClick()

        assertEquals(1, gesucht)
    }

    /**
     * Nach jeder Aenderung an der Sammlung - etwa "gekocht" - laedt die Liste neu. Stuende so lange
     * der Topf da, finge sie danach wieder ganz oben an.
     */
    @Test
    fun beimNeuladenBleibtDieListeWoSieWar() {
        seiten.value = seite(rezepte(40))
        zeige(RecipeListUiState(totalRecipeCount = 40))
        composeTestRule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        composeTestRule.onNodeWithText("Rezept 30").assertIsDisplayed()

        seiten.value = seite(rezepte(40), laedt = true)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Rezept 30").assertIsDisplayed()

        seiten.value = seite(rezepte(40))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Rezept 30").assertIsDisplayed()
    }

    /** Der Screenreader haelt auf der Karte. Die Aktionen lagen auf dem Rahmen darum, den er nicht anspringt. */
    @Test
    fun gekochtUndEntfernenGibtEsAlsAktionAnDerKarte() {
        zeige()

        val karte = composeTestRule.onNode(hasText("Rezept 02") and hasClickAction()).fetchSemanticsNode()
        val aktionen = karte.config[SemanticsActions.CustomActions]
        assertEquals(
            listOf(text(R.string.rezept_gekocht_bestaetigen), text(R.string.rezept_entfernen)),
            aktionen.map { it.label },
        )

        composeTestRule.runOnUiThread { aktionen.forEach { it.action() } }
        assertEquals(listOf("gekocht Rezept 02", "entfernen Rezept 02"), gewischt)
    }

    private companion object {
        val FERTIG = LoadState.NotLoading(endOfPaginationReached = true)

        /** So gross zeichnet Material ihn; tippen laesst er sich auf 48 dp. */
        val SYMBOLKNOPF = 40.dp
    }
}
