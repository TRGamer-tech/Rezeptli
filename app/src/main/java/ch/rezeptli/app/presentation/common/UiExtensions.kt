package ch.rezeptli.app.presentation.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.UriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Oeffnet eine Adresse - und laesst es bleiben, wenn es auf dem Telefon keinen Browser gibt.
 *
 * Android wirft dann einen Fehler. Selten ist das, aber es kommt vor: auf Telefonen fuer Kinder
 * oder im Arbeitsprofil, wo der Browser gesperrt ist. Ein Tipp darf die App nicht abstuerzen lassen.
 */
fun UriHandler.openIfPossible(uri: String) {
    runCatching { openUri(uri) }
}

/**
 * Sammelt einmalige Ereignisse eines ViewModels nur, solange der Screen sichtbar ist.
 *
 * Ohne diese Bindung an den Lebenszyklus koennte eine Snackbar waehrend eines
 * Bildschirmwechsels ins Leere laufen.
 */
@Composable
fun <T> ObserveAsEvents(
    flow: Flow<T>,
    key: Any? = null,
    context: CoroutineContext = EmptyCoroutineContext,
    onEvent: (T) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnEvent by rememberUpdatedState(onEvent)

    LaunchedEffect(flow, lifecycleOwner.lifecycle, key) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(context) {
                flow.collect { currentOnEvent(it) }
            }
        }
    }
}
