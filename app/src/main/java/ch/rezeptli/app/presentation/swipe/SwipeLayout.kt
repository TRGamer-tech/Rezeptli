package ch.rezeptli.app.presentation.swipe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Fortschritt, Stapel und Knoepfe einer Wischrunde.
 *
 * Aufrecht stehen sie untereinander. Liegt das Telefon quer, reicht die Hoehe dafuer nicht:
 * Zwischen Kopfzeile, Fortschritt, Knoepfen und Leiste blieben fuer die Karte 0 dp - man sah Ja und
 * Nein, aber nicht, worueber man entscheidet. Dann steht die Karte links und alles andere daneben.
 */
@Composable
fun SwipeLayout(
    progress: @Composable () -> Unit,
    stack: @Composable (Modifier) -> Unit,
    buttons: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (maxHeight < LOW_HEIGHT && maxWidth >= WIDE_ENOUGH) {
            Row {
                stack(Modifier.fillMaxHeight().weight(1f))
                Column(
                    modifier = Modifier
                        .width(CONTROLS_WIDTH)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    progress()
                    buttons()
                }
            }
        } else {
            Column {
                progress()
                stack(Modifier.fillMaxWidth().weight(1f))
                buttons()
            }
        }
    }
}

/** Darunter bliebe untereinander weniger als die halbe Hoehe fuer die Karte. */
private val LOW_HEIGHT = 360.dp

/** So breit muss es sein, damit neben den Knoepfen noch eine Karte Platz hat. */
private val WIDE_ENOUGH = 560.dp
private val CONTROLS_WIDTH = 280.dp
