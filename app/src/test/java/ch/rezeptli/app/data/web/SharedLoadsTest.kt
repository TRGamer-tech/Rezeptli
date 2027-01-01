package ch.rezeptli.app.data.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SharedLoadsTest {
    private var begonnen = 0
    private var beendet = 0

    private fun TestScope.loads(finishUnwatched: Boolean) = SharedLoads<String, Int>(
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
        finishUnwatched,
    )

    private suspend fun laden(): Int {
        begonnen += 1
        delay(1_000)
        beendet += 1
        return begonnen
    }

    @Test
    fun `wer gleichzeitig dasselbe will, teilt sich einen Abruf`() = runTest {
        val loads = loads(finishUnwatched = false)

        val ergebnisse = List(5) { async { loads.get("a") { laden() } } }.awaitAll()

        assertEquals(List(5) { 1 }, ergebnisse)
        assertEquals(2, loads.get("a") { laden() }, "Danach ist es ein neuer Abruf - gemerkt wird hier nichts")
    }

    @Test
    fun `gibt der Erste auf, bekommt der Zweite sein Ergebnis trotzdem`() = runTest {
        val loads = loads(finishUnwatched = false)
        val erster = launch { loads.get("a") { laden() } }
        val zweiter = async {
            delay(100)
            loads.get("a") { laden() }
        }
        delay(500)
        erster.cancel()

        assertEquals(1, zweiter.await())
    }

    @Test
    fun `wartet niemand mehr, hoert der Abruf auf - oder laeuft zu Ende, wenn er das soll`() = runTest {
        listOf(false to 0, true to 1).forEach { (zuEnde, fertig) ->
            beendet = 0
            val loads = loads(finishUnwatched = zuEnde)
            val job = launch { loads.get("a") { laden() } }
            delay(500)
            job.cancel()
            advanceUntilIdle()

            assertEquals(fertig, beendet)
        }
    }

    @Test
    fun `ein Fehler erreicht alle, die warten, und der naechste versucht es neu`() = runTest {
        val loads = loads(finishUnwatched = false)
        val fehler = List(2) {
            async {
                runCatching {
                    loads.get("a") {
                        delay(10)
                        throw IOException("weg")
                    }
                }.exceptionOrNull()?.message
            }
        }.awaitAll()

        assertEquals(listOf<String?>("weg", "weg"), fehler)
        assertEquals(1, loads.get("a") { laden() })
    }
}
