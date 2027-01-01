package ch.rezeptli.app.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.plan.NameField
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

    private fun zeige() = composeTestRule.setContent {
        RezeptliTheme(reduceMotion = true) {
            NameField(name = gespeichert, onChange = { abgegeben += it })
        }
    }

    private fun esSteht(text: String) {
        feld.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))
    }

    @Test
    fun wasGetipptIstBleibtStehenAuchWennDerSpeicherNachhinkt() {
        zeige()

        feld.performTextInput("Anna ")
        feld.performTextInput("Lena")
        esSteht("Anna Lena")

        // Erst jetzt kommt zurueck, was zuerst getippt wurde - und dann der Rest.
        composeTestRule.runOnIdle { gespeichert = abgegeben.first() }
        esSteht("Anna Lena")
        composeTestRule.runOnIdle { gespeichert = abgegeben.last() }
        esSteht("Anna Lena")
        assertEquals(listOf("Anna ", "Anna Lena"), abgegeben)
    }

    @Test
    fun einNameDenNiemandGetipptHatErscheintImFeld() {
        zeige()
        feld.performTextInput("Anna")
        composeTestRule.runOnIdle { gespeichert = "Anna" }

        // "Angaben zuruecksetzen" - dabei behaelt das Feld den Fokus.
        composeTestRule.runOnIdle { gespeichert = "" }

        esSteht("")
    }
}
