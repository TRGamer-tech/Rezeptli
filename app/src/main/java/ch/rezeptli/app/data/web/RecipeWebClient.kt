package ch.rezeptli.app.data.web

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.timer.MonotonicClock
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Laedt Seiten der Rezeptquellen.
 *
 * Die App meldet sich mit einem ehrlichen User-Agent samt Projektadresse - wer in
 * seinen Logs nachschaut, soll sehen koennen, wer da anklopft. Zwischen zwei Anfragen
 * an denselben Host wird das Crawl-delay seiner robots.txt eingehalten.
 *
 * Was auch immer schiefgeht, kommt als [WebFetchException] heraus - auch eine Verbindung, die
 * mitten im Inhalt abreisst. Andere Ausnahmen kennt niemand, der hier laedt; frueher beendeten
 * sie die App.
 */
@Singleton
class RecipeWebClient @Inject constructor(
    client: Lazy<OkHttpClient>,
    private val robotsParser: RobotsParser,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val clock: MonotonicClock,
) : PageFetcher {
    /**
     * Fuer robots.txt. Die Zeitgrenze gilt dem ganzen Abruf: connectTimeout zaehlt je Adresse eines
     * Hosts und readTimeout je Haeppchen - bei einem Netz, das nur schluckt, ergab das Minuten.
     *
     * Alle drei entstehen erst beim ersten Abruf. Der Plan haengt an diesem Client, und der Plan
     * ist die Startseite: Sonst richtete jeder Start zuerst die Verschluesselung ein, auf dem
     * Hauptfaden, auch wenn niemand etwas laden will.
     */
    private val robotsHttp by lazy {
        client
            .get()
            .newBuilder()
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /** Fuer Seiten. Weiterleitungen geht [fetch] selbst nach, denn jede fuehrt zu neuen Regeln. */
    private val pageHttp by lazy {
        robotsHttp
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** Fuer Sitemaps. Manche haben zehn Megabyte, und auf sie wartet niemand vor dem Bildschirm. */
    private val directoryHttp by lazy {
        pageHttp
            .newBuilder()
            .callTimeout(DIRECTORY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /** Was die App ueber einen Host weiss, seit sie laeuft. */
    private class Host(val origin: String, val robots: HttpUrl) {
        /** Immer nur einer fragt nach der robots.txt; die anderen warten und nehmen seine Antwort. */
        val robotsLock = Mutex()

        @Volatile var rules: RobotsRules? = null

        @Volatile var rulesUntil = 0L

        /** Warum die robots.txt zuletzt nicht zu lesen war - und ab wann wieder gefragt wird. */
        var robotsError: WebFetchError? = null
        var robotsRetryAt = 0L

        /** Wer hier wartet, ist der Reihe nach dran. */
        val turn = Mutex()
        var freeAt = 0L

        /** Bis dahin hat der Host um Ruhe gebeten. */
        @Volatile var pausedUntil = Long.MIN_VALUE
    }

    private val hosts = ConcurrentHashMap<String, Host>()

    /** Was auf einen Abruf zurueckkam: die Seite - oder die Adresse, unter der sie jetzt liegt. */
    private sealed interface Answer {
        class Page(val text: String) : Answer

        class Moved(val to: HttpUrl) : Answer
    }

    override suspend fun fetch(url: String, source: RecipeSource?, byHand: Boolean): WebPage =
        withContext(ioDispatcher) {
            val start = addressOf(url) ?: throw WebFetchException(WebFetchError.NotFound, "Keine Adresse: $url")
            var target = start
            var previous: Host? = null

            repeat(MAX_REDIRECTS + 1) {
                val host = hostOf(target)
                respectPause(host, byHand)
                // Jede Station zaehlt, nicht nur der erste Link: Ein Kurzlink auf eine gesperrte
                // Seite ist immer noch ein Abruf dieser Seite.
                val rules = rulesOf(host, byHand)
                if (!rules.isAllowed(pathOf(target))) {
                    throw WebFetchException(WebFetchError.Disallowed, "robots.txt untersagt $target")
                }
                // Leitet ein Host auf sich selbst weiter, ist das noch derselbe Abruf.
                if (host !== previous) {
                    awaitTurn(host, intervalOf(rules, source?.takeIf { target.host == start.host }), byHand)
                }

                when (val answer = load(target, host)) {
                    is Answer.Page -> return@withContext WebPage(target.toString(), answer.text)
                    is Answer.Moved -> target = answer.to
                }
                previous = host
            }
            throw WebFetchException(WebFetchError.Unexpected(HTTP_FOUND), "$url leitet immer weiter")
        }

    private fun hostOf(url: HttpUrl): Host {
        val origin = "${url.scheme}://${url.host}:${url.port}"
        val robots = url
            .newBuilder()
            .encodedPath("/robots.txt")
            .query(null)
            .fragment(null)
            .build()
        return hosts[origin] ?: Host(origin, robots).let { hosts.putIfAbsent(origin, it) ?: it }
    }

    // ------------------------------------------------------------------ robots.txt

    /**
     * Die Regeln eines Hosts - einmal geholt, danach einen Tag lang aus dem Speicher.
     *
     * Gibt es keine robots.txt (404, auch 403), ist nach der ueblichen Auslegung alles erlaubt.
     * Antwortet der Server aber mit einem Fehler oder gar nicht, weiss die App nicht, was sie
     * darf - dann laedt sie nichts und fragt spaeter noch einmal. Frueher galt auch das als
     * "alles erlaubt", und zwar bis zum Ende des Prozesses: Ein Aussetzer beim ersten Abruf
     * schaltete die Regeln einer Quelle fuer Tage ab.
     */
    private suspend fun rulesOf(host: Host, byHand: Boolean): RobotsRules {
        knownRules(host)?.let { return it }
        return host.robotsLock.withLock {
            knownRules(host)?.let { return it }
            // Sonst klopfte jede Karte eines gestoerten Servers von neuem an. Wer selbst einen
            // Link oeffnet, soll dagegen nicht auf die Minute warten muessen.
            host.robotsError?.takeIf { !byHand && clock.millis() < host.robotsRetryAt }?.let { error ->
                throw WebFetchException(error, "robots.txt von ${host.origin} war eben nicht zu lesen")
            }
            try {
                loadRules(host).also {
                    host.rules = it
                    host.rulesUntil = clock.millis() + ROBOTS_VALID_MS
                }
            } catch (exception: WebFetchException) {
                host.robotsError = exception.error
                host.robotsRetryAt = clock.millis() + ROBOTS_RETRY_MS
                throw exception
            } catch (exception: IOException) {
                // Ist das Telefon gar nicht im Netz, hat der Server nichts gemerkt - dann darf es
                // gleich wieder versucht werden. Nur eine Zeitueberschreitung zaehlt als Antwort.
                if (exception is InterruptedIOException) {
                    host.robotsError = WebFetchError.NoConnection
                    host.robotsRetryAt = clock.millis() + ROBOTS_RETRY_MS
                }
                throw WebFetchException(WebFetchError.NoConnection, exception.message.orEmpty())
            }
        }
    }

    private fun knownRules(host: Host): RobotsRules? = host.rules?.takeIf { clock.millis() < host.rulesUntil }

    private suspend fun loadRules(host: Host): RobotsRules =
        robotsHttp.newCall(requestFor(host.robots)).await { response ->
            when {
                response.isSuccessful -> {
                    val source = response.body?.source()
                    source?.request(MAX_ROBOTS_BYTES)
                    robotsParser.parse(source?.buffer?.readUtf8().orEmpty(), USER_AGENT_TOKEN)
                }

                // "Zu viele Anfragen" heisst nicht, dass es keine Regeln gibt.
                response.code in HTTP_CLIENT_ERRORS && response.code != HTTP_TOO_MANY_REQUESTS ->
                    RobotsRules.PERMISSIVE

                else -> {
                    notePause(host, response)
                    throw WebFetchException(errorOf(response.code), "robots.txt: HTTP ${response.code}")
                }
            }
        }

    // ------------------------------------------------------------------ Abstand und Pausen

    /** Der geforderte Abstand - der groessere Wert aus robots.txt und hinterlegter Quelle. */
    private fun intervalOf(rules: RobotsRules, source: RecipeSource?): Long =
        maxOf(source?.minRequestIntervalMs ?: 0L, rules.crawlDelayMs)

    /**
     * Wartet, bis der Host wieder gefragt werden darf.
     *
     * Gewartet wird in der Schlange und nicht auf einen reservierten Platz: Wer vorher aufgibt,
     * hinterlaesst keine Luecke. Mit Reservierungen wartete der naechste Abruf auf fuenf, die
     * laengst abgebrochen waren.
     *
     * Bittet der Host derweil um Ruhe, gilt das auch fuer die Wartenden. Der Naechste merkt es, wenn er an
     * der Reihe ist, und alle hinter ihm sofort.
     */
    private suspend fun awaitTurn(host: Host, interval: Long, byHand: Boolean) {
        if (interval <= 0L) return
        host.turn.withLock {
            respectPause(host, byHand)
            val wait = host.freeAt - clock.millis()
            if (wait > 0L) delay(wait)
            respectPause(host, byHand)
            host.freeAt = clock.millis() + interval
        }
    }

    /** Hat der Host um Ruhe gebeten, darf nur noch jemand von Hand anklopfen. */
    private fun respectPause(host: Host, byHand: Boolean) {
        if (!byHand && clock.millis() < host.pausedUntil) {
            throw WebFetchException(WebFetchError.Rejected, "${host.origin} hat um eine Pause gebeten")
        }
    }

    /** Merkt sich, wenn ein Host um Ruhe bittet (429, oder 503 mit Retry-After). */
    private fun notePause(host: Host, response: Response) {
        val asked = retryAfterMs(response)
        val pause = when (response.code) {
            HTTP_TOO_MANY_REQUESTS -> asked ?: DEFAULT_PAUSE_MS
            HTTP_UNAVAILABLE -> asked ?: return
            else -> return
        }
        host.pausedUntil = clock.millis() + pause.coerceIn(0L, MAX_PAUSE_MS)
    }

    /** `Retry-After` nennt Sekunden oder einen Zeitpunkt. */
    private fun retryAfterMs(response: Response): Long? {
        response
            .header("Retry-After")
            ?.trim()
            ?.toLongOrNull()
            ?.let { return it.coerceIn(0L, MAX_PAUSE_MS) * 1_000 }
        return response.headers.getDate("Retry-After")?.let { it.time - System.currentTimeMillis() }
    }

    // ------------------------------------------------------------------ Seite

    private suspend fun load(target: HttpUrl, host: Host): Answer = try {
        val http = if (target.encodedPath.isDirectory()) directoryHttp else pageHttp
        http.newCall(requestFor(target)).await { response -> answerOf(response, target, host) }
    } catch (exception: WebFetchException) {
        throw exception
    } catch (exception: IOException) {
        throw WebFetchException(WebFetchError.NoConnection, exception.message.orEmpty())
    }

    private fun requestFor(url: HttpUrl): Request = Request
        .Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept-Language", "de-CH,de;q=0.9")
        .build()

    private fun answerOf(response: Response, target: HttpUrl, host: Host): Answer {
        if (response.isRedirect) {
            val next = response.header("Location")?.let { target.resolve(it) }
                ?: throw WebFetchException(WebFetchError.Unexpected(response.code), "$target leitet ins Leere")
            return Answer.Moved(next.withoutDowngrade(target))
        }
        if (!response.isSuccessful) {
            notePause(host, response)
            throw WebFetchException(errorOf(response.code), "HTTP ${response.code} für $target")
        }
        return Answer.Page(textOf(response, target))
    }

    /**
     * Der Text einer Seite oder eines Verzeichnisses.
     *
     * Ob es ueberhaupt Text ist, sagt der Server, bevor der Inhalt kommt - ein geteilter Link auf
     * ein Video kostet so kein Datenvolumen.
     */
    private fun textOf(response: Response, target: HttpUrl): String {
        val body = response.body ?: return ""
        val type = body.contentType()
        val isDirectory = type.isDirectory() || target.encodedPath.isDirectory()
        if (!isDirectory && !type.isPage()) throw WebFetchException(WebFetchError.NotAPage, "$target ist $type")

        val limit = if (isDirectory) MAX_DIRECTORY_BYTES else MAX_PAGE_BYTES
        val bytes = body.bytesUpTo(limit)
            ?: throw WebFetchException(WebFetchError.NotAPage, "$target ist groesser als $limit Bytes")
        return if (isDirectory) {
            GzipText.unpack(bytes, limit).decodeToString()
        } else {
            PageText.decode(bytes, type?.charset())
        }
    }

    /** Ohne Angabe im Zweifel eine Seite - manche Server sagen nichts dazu. */
    private fun MediaType?.isPage(): Boolean = this == null || type == "text" || subtype.contains("html")

    private fun MediaType?.isDirectory(): Boolean =
        this != null && (subtype == "xml" || subtype.contains("gzip"))

    private fun String.isDirectory(): Boolean = endsWith(".xml") || endsWith(".xml.gz")

    private fun errorOf(code: Int): WebFetchError = when (code) {
        HTTP_FORBIDDEN, HTTP_TOO_MANY_REQUESTS -> WebFetchError.Rejected
        HTTP_NOT_FOUND, HTTP_GONE -> WebFetchError.NotFound
        else -> WebFetchError.Unexpected(code)
    }

    // ------------------------------------------------------------------ Adressen

    /**
     * Die Adresse, die wirklich geladen wird - ohne Anker und Abfrageparameter.
     *
     * Geteilte Links tragen oft Herkunfts-Parameter mit sich, und mehrere Quellen
     * schliessen parametrisierte Adressen in ihrer robots.txt aus, weil es Dubletten
     * derselben Seite sind. Geladen wird deshalb die Seite ohne Beiwerk. Bei einem
     * Verzeichnis gehoert die Abfrage dagegen zur Adresse ("sitemap.xml?page=2").
     */
    private fun addressOf(url: String): HttpUrl? {
        val full = url.toHttpUrlOrNull() ?: return null
        val builder = full.newBuilder().fragment(null)
        if (!full.encodedPath.isDirectory()) builder.query(null)
        return builder.build()
    }

    /**
     * Von einer verschluesselten Seite geht es nie unverschluesselt weiter. Android liesse das
     * ohnehin nicht zu, und fast immer liegt dieselbe Seite auch unter https.
     */
    private fun HttpUrl.withoutDowngrade(from: HttpUrl): HttpUrl {
        val builder = newBuilder().fragment(null)
        return if (from.isHttps && !isHttps) builder.scheme("https").build() else builder.build()
    }

    /** Was robots.txt zu sehen bekommt: Pfad und Abfrage. */
    private fun pathOf(url: HttpUrl): String = url.encodedPath + url.encodedQuery?.let { "?$it" }.orEmpty()

    private companion object {
        /**
         * Rezeptli tritt unter eigenem Namen auf. Es ist kein Suchmaschinen- oder
         * Trainings-Crawler, sondern laedt genau die Seite, die eine Person gerade
         * importieren moechte - und befolgt dabei die Regeln fuer `*`.
         */
        const val USER_AGENT_TOKEN = "Rezeptli"
        const val USER_AGENT =
            "$USER_AGENT_TOKEN/1.0 (Open-Source-Rezept-App; +https://github.com/TRGamer-tech/Rezeptli)"

        /** Laenger wartet niemand auf eine Rezeptseite. */
        const val CALL_TIMEOUT_SECONDS = 25L
        const val DIRECTORY_TIMEOUT_SECONDS = 120L
        const val MAX_REDIRECTS = 5

        /** Eine Rezeptseite hat ein paar hundert Kilobyte. */
        const val MAX_PAGE_BYTES = 10L * 1024 * 1024

        /** Groesser darf eine Sitemap nach ihrem eigenen Standard nicht sein. */
        const val MAX_DIRECTORY_BYTES = 50L * 1024 * 1024

        /** So viel einer robots.txt muss man nach RFC 9309 mindestens lesen - der Rest zaehlt nicht. */
        const val MAX_ROBOTS_BYTES = 512L * 1024

        /** Nach RFC 9309 gilt eine gelesene robots.txt hoechstens einen Tag. */
        const val ROBOTS_VALID_MS = 24L * 60 * 60 * 1_000
        const val ROBOTS_RETRY_MS = 60_000L
        const val DEFAULT_PAUSE_MS = 60_000L
        const val MAX_PAUSE_MS = 60L * 60 * 1_000

        val HTTP_CLIENT_ERRORS = 400..499
        const val HTTP_FOUND = 302
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_GONE = 410
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_UNAVAILABLE = 503
    }
}
