package ch.rezeptli.app.shopping

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.profile.Currency
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.shoppinglist.ShoppingListScreen
import ch.rezeptli.app.presentation.shoppinglist.ShoppingListUiState
import ch.rezeptli.app.smallscreen.GROESSTE_SCHRIFT
import ch.rezeptli.app.smallscreen.KleinesTelefon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Die Einkaufsliste: was oben steht, wie eine Zeile vorgelesen wird und wie etwas dazukommt. */
@RunWith(AndroidJUnit4::class)
class ShoppingListScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val posten = listOf(
        ShoppingItem(id = 1L, name = "Milch", matchKey = "milch", packText = "1 l", price = 1.8, fromPlan = true),
        ShoppingItem(id = 2L, name = "Mehl", matchKey = "mehl", packText = "1 kg", price = 2.4, isChecked = true),
    )

    private var stand by mutableStateOf(ShoppingListUiState(isLoading = false, items = posten))
    private val abgehakt = mutableListOf<Pair<String, Boolean>>()
    private val dazu = mutableListOf<String>()
    private val meldungen = SnackbarHostState()

    private fun zeige() = composeTestRule.setContent { RezeptliTheme(reduceMotion = true) { Liste() } }

    @Composable
    private fun Liste() {
        ShoppingListScreen(
            uiState = stand,
            snackbarHostState = meldungen,
            onCopy = {},
            onShare = {},
            onCheckedChange = { item, checked -> abgehakt += item.name to checked },
            onDelete = {},
            onNewItemNameChange = { stand = stand.copy(newItemName = it) },
            onAddItem = {
                dazu += stand.newItemName
                stand = stand.copy(newItemName = "")
            },
            onRemoveChecked = {},
            onClearRequest = {},
            onClearDismiss = {},
            onClearConfirm = {},
        )
    }

    /** "Rueckgaengig" lag genau auf dem Plus: Wer gleich das Naechste eintrug, holte das Entfernte zurueck. */
    @Test
    fun eineMeldungVerdecktDasFeldFuerNeuesNicht() {
        lateinit var scope: CoroutineScope
        composeTestRule.setContent {
            scope = rememberCoroutineScope()
            RezeptliTheme(reduceMotion = true) { Liste() }
        }

        composeTestRule.runOnIdle {
            scope.launch { meldungen.showSnackbar("Milch entfernt", "Zurück", duration = SnackbarDuration.Indefinite) }
        }

        val knopf = composeTestRule.onNodeWithText("Zurück").assertIsDisplayed().getBoundsInRoot()
        val feld = composeTestRule.onNode(hasSetTextAction()).assertIsDisplayed().getBoundsInRoot()
        assertTrue("Meldung bis ${knopf.bottom}, Feld ab ${feld.top}", knopf.bottom <= feld.top)
    }

    @Test
    fun dieWaehrungStehtNurEinmalDa() {
        zeige()
        composeTestRule.onNodeWithText("ca. CHF 4.20").assertIsDisplayed()

        stand = stand.copy(currency = Currency.EUR)
        composeTestRule.onNodeWithText("ca. 4,20 €").assertIsDisplayed()
    }

    /** In einer Zeile blieb dem Preis ein Buchstabe Breite, und die Liste darunter rutschte aus dem Bild. */
    @Test
    fun mitGrosserSchriftBleibtDieListeImBild() {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) { KleinesTelefon(schrift = GROESSTE_SCHRIFT) { Liste() } }
        }

        val hoehe = composeTestRule.onNodeWithText("ca. CHF 4.20").getUnclippedBoundsInRoot().height
        assertTrue("Der Preis ist umgebrochen und $hoehe hoch", hoehe < 45.dp)
        composeTestRule.onNodeWithText("Milch").assertIsDisplayed()
    }

    /**
     * Eine Zeile, ein Halt: Der Screenreader hielt zweimal - auf einer Zeile, die nicht sagte, ob sie
     * abgehakt ist, und auf einem Kaestchen, das nicht sagte, wofuer es steht.
     */
    @Test
    fun jedeZeileIstEinKaestchenMitNamen() {
        zeige()

        composeTestRule.onAllNodes(isToggleable()).assertCountEquals(posten.size)
        composeTestRule.onNode(isToggleable() and hasText("Mehl")).assertIsOn()
        composeTestRule.onNode(isToggleable() and hasText("Milch")).assertIsOff().performClick()

        assertEquals(listOf("Milch" to true), abgehakt)
    }

    /** Wer mehrere Dinge eintippt, soll die Tastatur nicht jedes Mal verlassen muessen. */
    @Test
    fun fertigAufDerTastaturSetztDenPostenAufDieListe() {
        zeige()
        val feld = composeTestRule.onNode(hasSetTextAction())

        feld.performTextInput("Butter")
        feld.performImeAction()
        feld.performTextInput("Salz")
        feld.performImeAction()

        assertEquals(listOf("Butter", "Salz"), dazu)
    }
}
