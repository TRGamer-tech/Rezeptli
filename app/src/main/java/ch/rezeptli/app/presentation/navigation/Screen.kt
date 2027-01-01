package ch.rezeptli.app.presentation.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

/**
 * Ein Bildschirm der App: wie [composable], nur laesst er sich bloss bedienen, solange er vorn ist.
 *
 * Beim Wechsel ist der alte Bildschirm noch einen Moment zu sehen, waehrend er hinausgleitet - und
 * nahm so lange weiter Tipps an. Ein Doppeltipp auf den Rueckpfeil ging deshalb zweimal zurueck:
 * vom Rezept zum Plan und von dort ins Leere. Ein Doppeltipp auf "neu bauen" baute die Woche
 * zweimal. Abgefangen wird das hier statt an jedem Knopf, damit kein Bildschirm daran denken muss.
 */
fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    composable(route = route, arguments = arguments) { entry ->
        Box(modifier = Modifier.fillMaxSize().onlyInFront(entry.lifecycle)) { content(entry) }
    }
}

/**
 * Verschluckt jede Beruehrung, sobald der Bildschirm nicht mehr vorn ist.
 *
 * Vorn ist er auch schon, waehrend er hereingleitet: Wer schnell ist, soll nicht warten muessen.
 */
private fun Modifier.onlyInFront(lifecycle: Lifecycle): Modifier = pointerInput(lifecycle) {
    awaitPointerEventScope {
        while (true) {
            // Der erste Durchgang geht von aussen nach innen - hier kommt noch kein Knopf zuvor.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                event.changes.forEach { it.consume() }
            }
        }
    }
}
