package ch.rezeptli.app.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.presentation.common.components.WholeWordText
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.smallscreen.GROESSTE_SCHRIFT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Mit der groessten Schrift stand "Vegetarisc" in der einen Zeile einer Kachel und "h" in der naechsten. */
@RunWith(AndroidJUnit4::class)
class WholeWordTextTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun zeige(breite: Dp, vararg texte: String) = composeTestRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, GROESSTE_SCHRIFT)) {
            RezeptliTheme(reduceMotion = true) {
                Box(modifier = Modifier.width(breite)) {
                    texte.forEach { WholeWordText(text = it, style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }

    private fun masse(text: String) = composeTestRule.onNodeWithText(text).getBoundsInRoot()

    @Test
    fun einLangesWortBleibtInEinerZeile() {
        zeige(breite = 110.dp, "Vegetarisch", "Hell")

        // So hoch wie ein kurzes Wort - oder niedriger, weil kleiner. Zwei Zeilen waeren viel hoeher.
        assertTrue("${masse("Vegetarisch")}", masse("Vegetarisch").height <= masse("Hell").height)
        assertTrue("${masse("Vegetarisch")}", masse("Vegetarisch").width <= 110.dp)
    }

    @Test
    fun zwischenDenWoerternBrichtEsWeiterhinUm() {
        zeige(breite = 110.dp, "Keine besondere Ernährung", "Hell")

        assertTrue(
            "${masse("Keine besondere Ernährung")}",
            masse("Keine besondere Ernährung").height > masse("Hell").height,
        )
    }

    @Test
    fun wasPasstBleibtWieEsIst() {
        zeige(breite = 300.dp, "Vegetarisch", "Hell")

        assertEquals(masse("Hell").height, masse("Vegetarisch").height)
    }
}
