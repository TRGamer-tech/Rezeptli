package ch.rezeptli.app.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.plan.NameField
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Der Vorname in den Vorlieben.
 *
 * Gespeichert wird bei jedem Buchstaben, und der gespeicherte Name kommt verspaetet zurueck. Wer
 * schneller tippt, darf davon nichts merken.
 */
@RunWith(AndroidJUnit4::class)
class NameFieldTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var gespeichert by mutableStateOf("")
    private val abgegeben = mutableListOf<String>()

    private val feld get() = composeTestRule.onNode(hasSetTextAction())

    /** Ohne die Tastatur des Emulators: Sie redet sonst mit und schreibt eigene Vorschlaege ins Feld. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun zeige() = composeTestRule.setContent {
        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
            RezeptliTheme(reduceMotion = true) {
                NameField(name = gespeichert, onChange = { abgegeben += it })
            }
        }
    }

    /** Der Speicher, wie er ist: Er laesst Leerzeichen am Rand weg. */
    private fun speichere(name: String) = composeTestRule.runOnIdle { gespeichert = name.trim() }

    private fun esSteht(text: String) {
        val steht = feld.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)
        assertEquals(text, steht?.text)
    }

    @Test
    fun wasGetipptIstBleibtStehenAuchWennDerSpeicherNachhinkt() {
        zeige()

        feld.performTextInput("Anna ")
        feld.performTextInput("Lena")
        esSteht("Anna Lena")

        // Erst jetzt kommt zurueck, was zuerst getippt wurde - und dann der Rest.
        speichere(abgegeben.first())
        esSteht("Anna Lena")
        speichere(abgegeben.last())
        esSteht("Anna Lena")
        assertEquals(listOf("Anna ", "Anna Lena"), abgegeben)
    }

    @Test
    fun dasLeerzeichenNachEinemVorschlagBleibt() {
        zeige()

        // Ein angetippter Vorschlag kommt am Stueck, samt Leerzeichen.
        feld.performTextInput("Anna ")
        speichere(abgegeben.last())
        esSteht("Anna ")

        feld.performTextInput("Lena")
        speichere(abgegeben.last())
        esSteht("Anna Lena")
    }

    @Test
    fun einNameDenNiemandGetipptHatErscheintImFeld() {
        zeige()
        feld.performTextInput("Anna")
        speichere("Anna")

        // "Angaben zuruecksetzen" - dabei behaelt das Feld den Fokus.
        speichere("")

        esSteht("")
    }
}
