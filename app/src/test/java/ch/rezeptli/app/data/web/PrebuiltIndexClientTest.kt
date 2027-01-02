package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.timer.MonotonicClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    /** So lange laesst sich das Verzeichnis mit einer Antwort Zeit. */
    private var dauer = 0L

    /** Was geschieht, bevor eine Datei ausgeliefert wird. */
    private var vorher: (Interceptor.Chain) -> Unit = {}

    private val client = OkHttpClient
        .Builder()
        .addInterceptor(
            Interceptor { chain ->
                vorher(chain)
                abrufe += 1
                jetzt += dauer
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
        val index = PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr)

        index.deckSample()
        jetzt += 2 * stunde
        val zweites = index.deckSample()

        assertEquals(listOf("Rösti"), titelIn(zweites))
        assertEquals(1, abrufe)
    }

    @Test
    fun `am naechsten Tag kommt die neue Auswahl - nicht die vom ersten Start`() = runTest {
        val index = PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr)
        index.deckSample()

        titel = "Gulasch"
        jetzt += 24 * stunde

        assertEquals(listOf("Gulasch"), titelIn(index.deckSample()))
    }

    @Test
    fun `ohne Netz bleibt die alte Auswahl - und es wird nicht bei jedem Aufruf neu versucht`() = runTest {
        val index = PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr)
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
        val index = PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr)

        assertEquals(null, index.deckSample())
    }

    @Test
    fun `ein kurzer Aussetzer bekommt eine zweite Chance, ein totes Netz nicht`() = runTest {
        titel = null
        PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr).deckSample()
        assertEquals(2, abrufe, "Schnell gescheitert: noch einmal versuchen")

        abrufe = 0
        dauer = 30_000
        PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr).deckSample()
        assertEquals(1, abrufe, "Nach einer halben Minute Schweigen wartet niemand noch einmal so lange")
    }

    /** Je Host laufen fuenf Abrufe zugleich, und fuenf Verzeichnisse brauchen auf einer schmalen Leitung Minuten. */
    @Test
    fun `die Stapeldatei steht nicht hinter den Verzeichnissen an`() = runBlocking {
        val unterwegs = CountDownLatch(5)
        val weiter = CountDownLatch(1)
        vorher = { chain ->
            if (!chain
                    .request()
                    .url.encodedPath
                    .endsWith("stapel.tsv.gz")
            ) {
                unterwegs.countDown()
                weiter.await(10, TimeUnit.SECONDS)
            }
        }
        val index = PrebuiltIndexClient({ client }, Dispatchers.IO, uhr)
        val verzeichnisse = List(8) { launch(Dispatchers.IO) { index.entriesFor("quelle$it") } }
        assertTrue(unterwegs.await(5, TimeUnit.SECONDS))

        val stapel = withTimeoutOrNull(5_000) { index.deckSample() }
        weiter.countDown()
        verzeichnisse.joinAll()

        assertEquals(listOf("Rösti"), titelIn(stapel))
    }

    @Test
    fun `auch mit gedrosseltem Netz reicht die Zeit fuer die Stapeldatei`() = runTest {
        var grenze = 0L
        vorher = { grenze = TimeUnit.NANOSECONDS.toSeconds(it.call().timeout().timeoutNanos()) }

        PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr).deckSample()

        // Ist das Datenvolumen aufgebraucht, bleiben 32 kbit/s. Die Datei hat rund 170 KB.
        assertTrue(grenze * 4 > 170, "In $grenze s kommen nur ${grenze * 4} KB")
    }

    @Test
    fun `liest das Verzeichnis einer Quelle - ohne Netz gibt es keins`() = runTest {
        val index = PrebuiltIndexClient({ client }, UnconfinedTestDispatcher(testScheduler), uhr)

        assertEquals(listOf(SitemapEntry("https://a.example/1", "Rösti")), index.entriesFor("a"))

        titel = null
        assertEquals(null, index.entriesFor("a"))
    }
}
