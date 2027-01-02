package ch.rezeptli.app.data.web

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.AsyncTimeout
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Fuehrt einen Abruf aus und liest die Antwort mit [read] - und bricht beides ab, sobald
 * niemand mehr darauf wartet.
 *
 * `execute()` blockiert seinen Faden, bis der Server fertig ist; vom Abbruch der Coroutine
 * merkt es nichts. Jede Zeitgrenze darueber lief deshalb ins Leere: Der Wochenplan gab einer
 * Seite zwoelf Sekunden und wartete dann doch, bis sie kam - und wer den Bildschirm verliess,
 * lud im Hintergrund weiter. Ein Interrupt hilft nicht, denn das Lesen aus einem Socket laesst
 * sich davon nicht stoeren. Nur [Call.cancel] schliesst die Verbindung.
 *
 * [read] laeuft auf einem Faden des HTTP-Clients und darf blockieren.
 */
internal suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) =
                waiting.resumeWith(runCatching { response.use(read) })
        },
    )
}

/**
 * Gibt auf, wenn nach [limit] nicht einmal der Anfang einer Antwort da ist.
 *
 * Ein totes Netz soll bald als solches dastehen, eine schmale Leitung aber ihre Zeit bekommen. Eine
 * Grenze fuer den ganzen Abruf kann nicht beides, und connectTimeout zaehlt je Adresse eines Hosts.
 */
internal class FirstAnswerLimit(private val limit: Long, private val unit: TimeUnit) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val watch = object : AsyncTimeout() {
            override fun timedOut() = chain.call().cancel()
        }
        watch.timeout(limit, unit)
        watch.enter()
        return try {
            chain.proceed(chain.request())
        } finally {
            watch.exit()
        }
    }
}

/**
 * Liest den Inhalt - aber hoechstens [limit] Bytes. Ist er groesser, gibt es `null`.
 *
 * Ohne Grenze landete alles im Speicher, was hinter einem Link steckt: ein Kochbuch als PDF
 * mit 200 MB, oder 300 KB, die ausgepackt 300 MB sind. Beides brachte die App zum Absturz.
 */
internal fun ResponseBody.bytesUpTo(limit: Long): ByteArray? {
    if (contentLength() > limit) return null
    val source = source()
    return if (source.request(limit + 1)) null else source.buffer.readByteArray()
}

/** Bricht mit einer [IOException] ab, wenn mehr als [limit] Bytes kommen - fuer Ausgepacktes. */
internal class LimitedInputStream(source: InputStream, private val limit: Long) : FilterInputStream(source) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) counted(1) }

    override fun read(target: ByteArray, offset: Int, length: Int): Int =
        super.read(target, offset, length).also { if (it > 0) counted(it) }

    private fun counted(bytes: Int) {
        count += bytes
        if (count > limit) throw IOException("Mehr als $limit Bytes")
    }
}
