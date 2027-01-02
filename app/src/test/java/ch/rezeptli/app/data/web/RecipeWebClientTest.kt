package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.timer.MonotonicClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * Laedt von einem echten, aber lokalen Server: Ob eine Zeitgrenze haelt oder eine abgerissene
 * Verbindung die App mitreisst, laesst sich mit einer Attrappe nicht pruefen.
 */
class RecipeWebClientTest {
    private val servers = mutableListOf<MockWebServer>()

    private val http = OkHttpClient
        .Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(400, TimeUnit.MILLISECONDS)
        .build()

    /** Wie weit der Test die Uhr vorgestellt hat - dazu laeuft sie ganz normal weiter. */
    private var vorgestellt = 0L
    private val uhr = MonotonicClock { System.nanoTime() / 1_000_000 + vorgestellt }

    private val web = RecipeWebClient({ http }, RobotsParser(), Dispatchers.IO, uhr)

    @AfterEach
    fun aufraeumen() = servers.forEach { it.shutdown() }

    /** Ein Server, der sich merkt, wonach er gefragt wurde. */
    private inner class Host(
        var robots: () -> MockResponse = { MockResponse().setResponseCode(404) },
        var seite: (RecordedRequest) -> MockResponse = { seite("<h1>Rösti</h1>") },
    ) {
        val anfragen: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val seiten: List<String> get() = anfragen.toList() - "/robots.txt"

        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    anfragen += request.path.orEmpty()
                    return if (request.path == "/robots.txt") robots() else seite(request)
                }
            }
            start()
            servers += this
        }

        fun url(path: String): String = server.url(path).toString()
    }

    private fun seite(text: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(text)

    private fun robots(text: String): () -> MockResponse = { MockResponse().setBody(text) }

    /** Der Fehler, mit dem ein Abruf scheitert - jede andere Ausnahme laesst den Test platzen. */
    private suspend fun fehlerBei(url: String, byHand: Boolean = false): WebFetchError? = try {
        web.fetch(url, byHand = byHand)
        null
    } catch (exception: WebFetchException) {
        exception.error
    }

    @Nested
    inner class Netzfehler {
        @Test
        fun `eine Verbindung, die mitten in der Seite abreisst, ist ein Netzfehler und kein Absturz`() = runBlocking {
            val host = Host(seite = {
                seite("x".repeat(400_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            })

            assertEquals(WebFetchError.NoConnection, fehlerBei(host.url("/rezept")))
        }

        @Test
        fun `eine Seite, die mittendrin stockt, auch`() = runBlocking {
            val host = Host(seite = { seite("x".repeat(400_000)).throttleBody(1_000, 1, TimeUnit.SECONDS) })

            assertEquals(WebFetchError.NoConnection, fehlerBei(host.url("/rezept")))
        }

        @ParameterizedTest
        @ValueSource(strings = ["https://", "https://fooby.ch Mein Rezept", "https://a..b/x", "Rösti", "mailto:a@b.ch"])
        fun `was keine Adresse ist, gibt es nicht`(text: String) = runBlocking {
            assertEquals(WebFetchError.NotFound, fehlerBei(text))
        }

        @Test
        fun `auch eine Adresse aus lauter Zahlen bringt die App nicht zum Absturz`() = runBlocking {
            val gefragt = Collections.synchronizedList(mutableListOf<String>())
            val ohneNetz = http
                .newBuilder()
                .addInterceptor { chain ->
                    gefragt += chain.request().url.toString()
                    throw IOException("kein Netz")
                }.build()
            val client = RecipeWebClient({ ohneNetz }, RobotsParser(), Dispatchers.IO, uhr)

            val fehler = runCatching { client.fetch("https://[2001:db8::1]/rezept") }.exceptionOrNull()

            assertEquals(WebFetchError.NoConnection, (fehler as? WebFetchException)?.error)
            assertEquals(listOf("https://[2001:db8::1]/robots.txt"), gefragt)
        }

        @Test
        fun `meldet, warum ein Server nichts herausgibt`() = runBlocking {
            val codes = mapOf(
                403 to WebFetchError.Rejected,
                404 to WebFetchError.NotFound,
                500 to WebFetchError.Unexpected(500),
            )
            val host = Host(seite = {
                MockResponse().setResponseCode(
                    it.path
                        .orEmpty()
                        .drop(1)
                        .toInt(),
                )
            })

            codes.forEach { (code, fehler) -> assertEquals(fehler, fehlerBei(host.url("/$code"))) }
        }
    }

    @Nested
    inner class Abbruch {
        @Test
        fun `eine Zeitgrenze haelt, und die Verbindung ist danach frei`() = runBlocking {
            val geduldig = RecipeWebClient(
                { http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build() },
                RobotsParser(),
                Dispatchers.IO,
                uhr,
            )
            val host = Host(seite = { seite("spaet").setHeadersDelay(1_500, TimeUnit.MILLISECONDS) })
            val beginn = System.nanoTime()

            withTimeoutOrNull(300) { geduldig.fetch(host.url("/langsam")) }

            val dauer = (System.nanoTime() - beginn) / 1_000_000
            assertTrue(dauer < 1_200, "Die Grenze lag bei 300 ms, gewartet wurde $dauer ms")
            delay(200)
            assertEquals(0, http.dispatcher.runningCallsCount(), "Niemand wartet mehr - auch das Netz nicht")
        }

        @Test
        fun `wer aufgibt, haelt die Schlange nicht auf`() = runBlocking {
            val host = Host(robots = robots("User-agent: *\nCrawl-delay: 0.5"))
            web.fetch(host.url("/0"))
            coroutineScope {
                repeat(5) { launch { withTimeoutOrNull(50) { web.fetch(host.url("/abgebrochen")) } } }
            }
            val beginn = System.nanoTime()

            web.fetch(host.url("/1"))

            val dauer = (System.nanoTime() - beginn) / 1_000_000
            assertTrue(dauer < 1_200, "Hoechstens einmal der Abstand von 500 ms, nicht fuenfmal: $dauer ms")
            assertEquals(listOf("/0", "/1"), host.seiten)
        }
    }

    @Nested
    inner class Inhalt {
        @Test
        fun `liest nichts, was den Speicher sprengen wuerde`() = runBlocking {
            val gepackt = ByteArrayOutputStream()
            GZIPOutputStream(gepackt).use { ziel -> repeat(12) { ziel.write(ByteArray(1024 * 1024)) } }
            val host = Host(seite = {
                seite("").setHeader("Content-Encoding", "gzip").setBody(Buffer().write(gepackt.toByteArray()))
            })

            assertEquals(WebFetchError.NotAPage, fehlerBei(host.url("/bombe")))
        }

        @Test
        fun `laedt kein PDF herunter`() = runBlocking {
            val host = Host(seite = {
                // Der Inhalt tropft: Wuerde er gelesen, liefe der Abruf in die Zeitgrenze.
                MockResponse()
                    .setHeader("Content-Type", "application/pdf")
                    .setBody("x".repeat(100_000))
                    .throttleBody(100, 1, TimeUnit.SECONDS)
            })

            assertEquals(WebFetchError.NotAPage, fehlerBei(host.url("/kochbuch.pdf")))
        }

        @Test
        fun `liest Umlaute auch in alten Zeichensaetzen`() = runBlocking {
            val alt = Charset.forName("windows-1252")

            fun antwort(typ: String, kopf: String) = MockResponse()
                .setHeader("Content-Type", typ)
                .setBody(Buffer().write("$kopf<h1>Käsekuchen „à la Oma“</h1>".toByteArray(alt)))

            val host = Host(seite = {
                when (it.path) {
                    "/kopfzeile" -> antwort("text/html; charset=ISO-8859-1", "")
                    "/meta" -> antwort("text/html", "<meta charset=\"iso-8859-1\">")
                    else -> antwort("text/html", "")
                }
            })

            listOf("/kopfzeile", "/meta", "/nichts").forEach { pfad ->
                assertTrue(web.fetch(host.url(pfad)).text.endsWith("<h1>Käsekuchen „à la Oma“</h1>"), pfad)
            }
        }

        @Test
        fun `glaubt dem Inhalt mehr als einer falschen Angabe`() = runBlocking {
            val host = Host(seite = {
                MockResponse().setHeader("Content-Type", "text/html; charset=ISO-8859-1").setBody("Gemüse")
            })

            assertEquals("Gemüse", web.fetch(host.url("/")).text)
        }

        @Test
        fun `laesst Anhaengsel weg - ausser bei einem Verzeichnis`() = runBlocking {
            val host = Host(seite = { MockResponse().setHeader("Content-Type", "text/xml").setBody("<urlset/>") })

            web.fetch(host.url("/rezept?fbclid=abc#kommentare"))
            web.fetch(host.url("/sitemap.xml?page=2"))

            assertEquals(listOf("/rezept", "/sitemap.xml?page=2"), host.seiten)
        }
    }

    @Nested
    inner class Regeln {
        @Test
        fun `laedt nicht, was die robots txt untersagt`() = runBlocking {
            val host = Host(robots = robots("User-agent: *\nDisallow: /privat"))

            assertEquals(WebFetchError.Disallowed, fehlerBei(host.url("/privat/rezept")))
            assertEquals(null, fehlerBei(host.url("/rezept")))
            assertEquals(listOf("/robots.txt", "/rezept"), host.anfragen.toList())
        }

        /** Windows schreibt sie gern an den Anfang einer Textdatei. Mit ihr ging die erste Gruppe verloren. */
        @Test
        fun `uebersieht keine Regel, wenn davor eine unsichtbare Kennung steht`() = runBlocking {
            val host = Host(robots = robots("\uFEFFUser-agent: *\nDisallow: /privat"))

            assertEquals(WebFetchError.Disallowed, fehlerBei(host.url("/privat/rezept")))
            assertEquals(null, fehlerBei(host.url("/rezept")))
        }

        @ParameterizedTest
        @ValueSource(ints = [403, 404, 410])
        fun `ohne robots txt ist alles erlaubt`(code: Int) = runBlocking {
            val host = Host(robots = { MockResponse().setResponseCode(code) })

            web.fetch(host.url("/a"))
            web.fetch(host.url("/b"))

            assertEquals(listOf("/robots.txt", "/a", "/b"), host.anfragen.toList())
        }

        @Test
        fun `eine gestoerte robots txt erlaubt nichts, und nach einer Minute wird wieder gefragt`() = runBlocking {
            val host = Host(robots = { MockResponse().setResponseCode(500) })
            assertEquals(WebFetchError.Unexpected(500), fehlerBei(host.url("/a")))
            assertEquals(WebFetchError.Unexpected(500), fehlerBei(host.url("/b")))
            assertEquals(listOf("/robots.txt"), host.anfragen.toList(), "Gleich noch einmal zu fragen hilft niemandem")

            host.robots = robots("User-agent: *\nDisallow: /a")
            vorgestellt += 61_000

            assertEquals(WebFetchError.Disallowed, fehlerBei(host.url("/a")))
            assertEquals(null, fehlerBei(host.url("/b")))
        }

        @Test
        fun `wer den Link selbst oeffnet, muss die Minute nicht abwarten`() = runBlocking {
            val host = Host(robots = { MockResponse().setResponseCode(503) })
            fehlerBei(host.url("/a"))

            host.robots = robots("")

            assertEquals(null, fehlerBei(host.url("/a"), byHand = true))
        }

        @Test
        fun `eine robots txt gilt einen Tag`() = runBlocking {
            val host = Host(robots = robots(""))
            web.fetch(host.url("/a"))

            vorgestellt += 25L * 60 * 60 * 1_000
            web.fetch(host.url("/a"))

            assertEquals(2, host.anfragen.count { it == "/robots.txt" })
        }
    }

    @Nested
    inner class Weiterleitung {
        private fun nach(url: () -> String): (RecordedRequest) -> MockResponse =
            { MockResponse().setResponseCode(302).setHeader("Location", url()) }

        @Test
        fun `folgt ihr und nennt die Adresse, unter der die Seite liegt`() = runBlocking {
            val ziel = Host()
            val kurz = Host(seite = nach { ziel.url("/rezept/roesti?id=5") })

            val seite = web.fetch(kurz.url("/k"))

            assertEquals(ziel.url("/rezept/roesti?id=5"), seite.url)
            assertEquals("<h1>Rösti</h1>", seite.text)
        }

        @Test
        fun `fragt auch am Ziel nach den Regeln`() = runBlocking {
            val ziel = Host(robots = robots("User-agent: *\nDisallow: /"))
            val kurz = Host(seite = nach { ziel.url("/geheim") })

            assertEquals(WebFetchError.Disallowed, fehlerBei(kurz.url("/k")))
            assertEquals(emptyList<String>(), ziel.seiten)
        }

        @Test
        fun `endet, auch wenn sie im Kreis fuehrt`() = runBlocking {
            val host = Host(seite = { MockResponse().setResponseCode(301).setHeader("Location", it.path.orEmpty()) })

            assertEquals(WebFetchError.Unexpected(302), fehlerBei(host.url("/kreis")))
            assertEquals(6, host.seiten.size)
        }

        @Test
        fun `oeffnet nichts, was kein Netzlink ist`() = runBlocking {
            val host = Host(seite = nach { "intent://rezept#Intent;end" })

            assertEquals(WebFetchError.Unexpected(302), fehlerBei(host.url("/app")))
        }
    }

    @Nested
    inner class Pause {
        private val ueberlastet = MockResponse().setResponseCode(429).setHeader("Retry-After", "600")

        @Test
        fun `bittet ein Server um Ruhe, bekommt er sie - nur ein Link von Hand darf es versuchen`() = runBlocking {
            val host = Host(seite = { ueberlastet })
            assertEquals(WebFetchError.Rejected, fehlerBei(host.url("/1")))

            repeat(10) { assertEquals(WebFetchError.Rejected, fehlerBei(host.url("/$it"))) }
            assertEquals(listOf("/1"), host.seiten, "Zehn weitere Karten duerfen nicht weiterfragen")

            assertEquals(WebFetchError.Rejected, fehlerBei(host.url("/link"), byHand = true))
            assertEquals(listOf("/1", "/link"), host.seiten)

            host.seite = { seite("wieder da") }
            vorgestellt += 601_000
            assertEquals(null, fehlerBei(host.url("/2")))
        }

        @Test
        fun `wer schon in der Schlange steht, wenn ein Server um Ruhe bittet, fragt auch nicht mehr`() = runBlocking {
            val host = Host(robots = robots("User-agent: *\nCrawl-delay: 0.4"), seite = { ueberlastet })

            val fehler = coroutineScope { List(6) { async { fehlerBei(host.url("/$it")) } }.awaitAll() }

            assertEquals(List(6) { WebFetchError.Rejected }, fehler)
            assertEquals(1, host.seiten.size, "Gefragt hat nur der Erste")
        }

        @Test
        fun `laenger als eine Stunde dauert keine Pause`() = runBlocking {
            val host = Host(seite = { MockResponse().setResponseCode(503).setHeader("Retry-After", "864000") })
            fehlerBei(host.url("/1"))
            host.seite = { seite("wieder da") }

            vorgestellt += 59L * 60 * 1_000
            assertEquals(WebFetchError.Rejected, fehlerBei(host.url("/2")))
            vorgestellt += 2L * 60 * 1_000
            assertEquals(null, fehlerBei(host.url("/2")))
        }

        @Test
        fun `ein Serverfehler ohne Bitte um Geduld ist keine Pause`() = runBlocking {
            val host = Host(seite = { MockResponse().setResponseCode(503) })
            fehlerBei(host.url("/1"))
            host.seite = { seite("wieder da") }

            assertEquals(null, fehlerBei(host.url("/2")))
        }
    }
}
