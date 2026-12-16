package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.timer.MonotonicClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

/**
 * Die Stapeldatei wird zwischengespeichert - aber nicht fuer immer: Sie wird jeden Tag neu
 * gezogen, und ein Handy laesst die App gern tagelang im Hintergrund leben.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrebuiltIndexClientTest {
    private val stunde = 60L * 60 * 1_000
    private var jetzt = 0L
    private val uhr = MonotonicClock { jetzt }

    /** Was das Verzeichnis gerade ausliefert - `null` heisst: kein Netz. */
    private var titel: String? = "Rösti"
    private var abrufe = 0

    private val client = OkHttpClient
        .Builder()
        .addInterceptor(
            Interceptor { chain ->
                abrufe += 1
                val aktuell = titel ?: throw IOException("Kein Netz")
                val zeile = gepackt("https://a.example/1\t$aktuell\t\ta\n")
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(zeile.toResponseBody("application/gzip".toMediaType()))
                    .build()
            },
        ).build()

    private fun gepackt(text: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.toByteArray()) }
        return bytes.toByteArray()
    }

    private fun titelIn(stapel: List<SampleEntry>?): List<String>? = stapel?.map { it.title }

    @Test
    fun `innerhalb weniger Stunden wird die Datei nur einmal geladen`() = runTest {
        val index = PrebuiltIndexClient(client, UnconfinedTestDispatcher(testScheduler), uhr)

        index.deckSample()
        jetzt += 2 * stunde
        val zweites = index.deckSample()

        assertEquals(listOf("Rösti"), titelIn(zweites))
        assertEquals(1, abrufe)
    }

    @Test
    fun `am naechsten Tag kommt die neue Auswahl - nicht die vom ersten Start`() = runTest {
        val index = PrebuiltIndexClient(client, UnconfinedTestDispatcher(testScheduler), uhr)
        index.deckSample()

        titel = "Gulasch"
        jetzt += 24 * stunde

        assertEquals(listOf("Gulasch"), titelIn(index.deckSample()))
    }

    @Test
    fun `ohne Netz bleibt die alte Auswahl - und es wird nicht bei jedem Aufruf neu versucht`() = runTest {
        val index = PrebuiltIndexClient(client, UnconfinedTestDispatcher(testScheduler), uhr)
        index.deckSample()

        titel = null
        jetzt += 24 * stunde
        val ohneNetz = index.deckSample()
        val versuche = abrufe
        index.deckSample()

        assertEquals(listOf("Rösti"), titelIn(ohneNetz))
        assertEquals(versuche, abrufe)
    }

    @Test
    fun `ohne Netz und ohne alte Auswahl gibt es keinen Stapel`() = runTest {
        titel = null
        val index = PrebuiltIndexClient(client, UnconfinedTestDispatcher(testScheduler), uhr)

        assertEquals(null, index.deckSample())
    }
}
