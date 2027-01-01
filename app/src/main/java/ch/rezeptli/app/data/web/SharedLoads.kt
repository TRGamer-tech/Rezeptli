package ch.rezeptli.app.data.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Laedt dasselbe nur einmal, auch wenn mehrere gleichzeitig danach fragen.
 *
 * Der Abruf laeuft in [scope] und nicht bei dem, der ihn zuerst wollte: Gibt der auf, bekommen
 * die anderen ihr Ergebnis trotzdem. Was geschieht, wenn gar niemand mehr wartet, haengt daran,
 * was geladen wird ([finishUnwatched]): Eine Rezeptseite braucht dann niemand mehr. Ein
 * Verzeichnis dagegen schon - beim Tippen gibt jede Suche auf, sobald der naechste Buchstabe
 * kommt, und keine davon bekaeme es je zu Ende.
 */
internal class SharedLoads<K : Any, V>(
    private val scope: CoroutineScope,
    private val finishUnwatched: Boolean,
) {
    private class Running<V>(val result: Deferred<V>) {
        var waiting = 0
    }

    private val running = mutableMapOf<K, Running<V>>()

    suspend fun get(key: K, load: suspend () -> V): V {
        val mine = synchronized(running) {
            running.getOrPut(key) { start(key, load) }.also { it.waiting += 1 }
        }
        try {
            return mine.result.await()
        } finally {
            synchronized(running) {
                mine.waiting -= 1
                if (mine.waiting == 0 && !finishUnwatched) {
                    forget(key, mine)
                    mine.result.cancel()
                }
            }
        }
    }

    private fun start(key: K, load: suspend () -> V): Running<V> {
        // Erst beim ersten await() losgelaufen - vorher steht der Abruf noch nicht in der Liste.
        val load = Running(scope.async(start = CoroutineStart.LAZY) { load() })
        load.result.invokeOnCompletion { synchronized(running) { forget(key, load) } }
        return load
    }

    private fun forget(key: K, load: Running<V>) {
        if (running[key] === load) running.remove(key)
    }
}
