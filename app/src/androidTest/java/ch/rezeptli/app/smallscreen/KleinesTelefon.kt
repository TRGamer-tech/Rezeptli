package ch.rezeptli.app.smallscreen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertTrue

/** So gross stellt Android die Schrift hoechstens. */
const val GROESSTE_SCHRIFT = 2f

/**
 * Ein Ausschnitt so gross wie ein kleines Telefon - wenn gewuenscht mit grosser Schrift.
 *
 * Was ueber den Rand ragt, ist auch hier nicht zu sehen: Ein Knopf, der auf dem Bildschirm des
 * Testgeraets daneben noch Platz faende, soll nicht als erreichbar durchgehen.
 *
 * Gemeint ist der Platz, den das Geruest der App einer Seite laesst: 480 dp bleiben von einem Telefon
 * mit 640 dp, wenn Statusleiste (24), drei Tasten (48) und Tabs (80) abgezogen sind. Wie im Geruest
 * (siehe `aboveBarsAndKeyboard`) gelten die Systemleisten darin als erledigt. Ab Android 15 meldet
 * auch das Fenster eines Tests welche, samt einer Titelleiste, die die App nicht hat: 104 dp auf dem
 * Emulator im CI. Jede Seite zoege sie sonst ein zweites Mal ab.
 */
@Composable
fun KleinesTelefon(
    breite: Dp = 320.dp,
    hoehe: Dp = 480.dp,
    schrift: Float = 1f,
    inhalt: @Composable () -> Unit,
) {
    val dichte = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(dichte.density, schrift)) {
        Box(
            modifier = Modifier
                .requiredSize(breite, hoehe)
                .clipToBounds()
                .consumeWindowInsets(WindowInsets.safeDrawing),
        ) { inhalt() }
    }
}

/**
 * Prueft, dass man an etwas herankommt: notfalls durch Rollen ist es ganz zu sehen - nicht
 * abgeschnitten und nicht auf einen Strich zusammengedrueckt.
 */
fun SemanticsNodeInteraction.pruefeErreichbar(mindesthoehe: Dp = 48.dp): SemanticsNodeInteraction {
    // Was ohnehin im Bild steht, liegt vielleicht gar nicht in einem rollbaren Bereich.
    runCatching { performScrollTo() }
    assertIsDisplayed()
    val ganz = getUnclippedBoundsInRoot()
    val zuSehen = getBoundsInRoot()
    assertTrue("Nur ${ganz.height} hoch statt $mindesthoehe", ganz.height >= mindesthoehe - RUNDUNG)
    assertTrue("Abgeschnitten: $ganz, zu sehen ist $zuSehen", zuSehen.height >= ganz.height - RUNDUNG)
    assertTrue("Seitlich abgeschnitten: $ganz, zu sehen ist $zuSehen", zuSehen.width >= ganz.width - RUNDUNG)
    return this
}

private val RUNDUNG = 1.dp
