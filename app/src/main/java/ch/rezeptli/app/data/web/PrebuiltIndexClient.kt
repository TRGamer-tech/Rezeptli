package ch.rezeptli.app.data.web

import ch.rezeptli.app.BuildConfig
import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.timer.MonotonicClock
import dagger.Lazy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Laedt das fertig gebaute Verzeichnis einer Quelle.
 *
 * Die Datei ist gepackt und enthaelt eine Zeile je Rezept: Adresse, Tabulator, Titel.
 * Ein Format ohne Schnoerkel, weil es zehntausende Zeilen sind und jedes Byte auf dem
 * Mobilfunk bezahlt wird.
 */
@Singleton
class PrebuiltIndexClient @Inject constructor(
    client: Lazy<OkHttpClient>,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val clock: MonotonicClock,
) : PrebuiltIndex {
    /**
     * Auf die Stapeldatei wartet jemand vor einem leeren Bildschirm. Darum hat sie ihre eigene Schlange:
     * OkHttp laesst je Host nur fuenf Abrufe zugleich laufen, und hinter den Verzeichnissen stand sie
     * auf einer schmalen Leitung minutenlang an.
     *
     * Sie ist klein, aber mit gedrosseltem Netz braucht auch sie eine Dreiviertelminute. Bei einer halben
     * Minute abgebrochen, kam sie nie - so oft man es auch versuchte. Schweigt das Netz dagegen ganz,
     * ist nach [FIRST_ANSWER_SECONDS] Schluss.
     */
    private val sampleHttp by lazy {
        client
            .get()
            .newBuilder()
            .dispatcher(Dispatcher())
            .addInterceptor(FirstAnswerLimit(FIRST_ANSWER_SECONDS, TimeUnit.SECONDS))
            .build()
            .withLimit(SAMPLE_TIMEOUT_SECONDS)
    }

    /** Ein ganzes Verzeichnis hat bis zu drei Megabyte - mit schwachem Netz dauert das. */
    private val indexHttp by lazy { client.get().withLimit(INDEX_TIMEOUT_SECONDS) }

    /** Erst beim ersten Abruf gebraucht - warum, steht bei [RecipeWebClient]. */
    private fun OkHttpClient.withLimit(seconds: Long): OkHttpClient =
        newBuilder().callTimeout(seconds, TimeUnit.SECONDS).build()

    override suspend fun entriesFor(sourceId: String): List<SitemapEntry>? =
        lade(indexHttp, "$sourceId.tsv.gz") { spalten ->
            SitemapEntry(
                url = spalten[0],
                title = spalten[1],
                imageUrl = spalten.getOrNull(2)?.takeIf { it.isNotBlank() },
            )
        }

    /** Die zuletzt geladene Stapeldatei und wann sie geladen wurde ([MonotonicClock]). */
    private class Stapel(val eintraege: List<SampleEntry>, val geladenUm: Long)

    private var stapelCache: Stapel? = null
    private val stapelMutex = Mutex()

    /**
     * Die Stapeldatei ist der einzige Weg, mit dem der Wischstapel nicht auf die
     * Verzeichnisse aller Quellen zurueckfaellt (siehe [entriesFor]s Dokumentation). Ohne
     * Zwischenspeicher hier hiesse "der Stapel legt nach" oder "die gemeinsame Runde
     * zieht einen eigenen Vorschlag": dieselben paar hundert Kilobyte noch einmal vom
     * Netz holen und neu einlesen - und das mehrmals in derselben Sitzung.
     *
     * Fuer immer gilt sie aber nicht: Sie wird jeden Tag neu gezogen, und Android laesst
     * eine App gern tagelang im Hintergrund leben. Galt die erste Datei fuer den ganzen
     * Prozess, sah der Wochenplan noch nach einer Woche die Auswahl vom ersten Tag. Nach
     * [MAX_ALTER_MS] wird darum neu geladen - und klappt das nicht, bleibt die alte: Sie
     * taugt immer noch mehr als der lange Weg ueber alle Quellen.
     */
    override suspend fun deckSample(): List<SampleEntry>? {
        frischerStapel()?.let { return it }

        return stapelMutex.withLock {
            frischerStapel()?.let { return@withLock it }

            // Ein einzelner verlorener Abruf soll nicht gleich den langen Weg ueber alle Quellen
            // ausloesen. Hat schon der erste bis zur Zeitgrenze geschwiegen, lohnt ein zweiter nicht:
            // Davor sitzt jemand und wartet auf die erste Karte.
            val beginn = clock.millis()
            val geladen = deckSampleVomNetz()
                ?: if (clock.millis() - beginn < SCHNELL_GESCHEITERT_MS) deckSampleVomNetz() else null
            val alt = stapelCache
            when {
                geladen != null -> {
                    stapelCache = Stapel(geladen, clock.millis())
                    geladen
                }
                alt != null -> {
                    // Erst nach einer Weile wieder versuchen - sonst wartete jedes Nachlegen des
                    // Stapels auf ein Netz, das gerade nicht da ist.
                    stapelCache = Stapel(alt.eintraege, clock.millis() - MAX_ALTER_MS + NEUER_VERSUCH_MS)
                    alt.eintraege
                }
                else -> null
            }
        }
    }

    private fun frischerStapel(): List<SampleEntry>? =
        stapelCache?.takeIf { clock.millis() - it.geladenUm < MAX_ALTER_MS }?.eintraege

    /** Ein einzelner Versuch, die Stapeldatei zu laden. */
    private suspend fun deckSampleVomNetz(): List<SampleEntry>? = lade(sampleHttp, "stapel.tsv.gz") { spalten ->
        val quelle = spalten.getOrNull(3)?.takeIf { it.isNotBlank() } ?: return@lade null
        SampleEntry(
            url = spalten[0],
            title = spalten[1],
            imageUrl = spalten.getOrNull(2)?.takeIf { it.isNotBlank() },
            sourceId = quelle,
        )
    }

    /**
     * Holt eine Datei des Verzeichnisses und liest sie Zeile fuer Zeile.
     *
     * Kein Netz, kein Index, oder die Datei ist beschaedigt - alles drei bedeutet dasselbe
     * (`null`): den anderen Weg nehmen.
     */
    private suspend fun <T> lade(http: OkHttpClient, datei: String, zeileLesen: (List<String>) -> T?): List<T>? {
        val request = Request
            .Builder()
            .url("$BASE_URL/$datei")
            .header("Accept-Encoding", "identity")
            .build()

        return withContext(ioDispatcher) {
            try {
                http.newCall(request).await { response ->
                    if (response.isSuccessful) response.body?.let { gelesen(it, zeileLesen) } else null
                }
            } catch (exception: IOException) {
                null
            }
        }
    }

    private fun <T> gelesen(body: ResponseBody, zeileLesen: (List<String>) -> T?): List<T>? =
        LimitedInputStream(GZIPInputStream(body.byteStream()), MAX_BYTES).bufferedReader().useLines { lines ->
            lines
                .mapNotNull { line ->
                    val spalten = line.split('\t')
                    if (spalten.size < 2 || spalten[0].isBlank()) null else zeileLesen(spalten)
                }.toList()
                .takeIf { it.isNotEmpty() }
        }

    private companion object {
        val BASE_URL = BuildConfig.INDEX_URL.trimEnd('/')

        /** Die Datei kommt einmal am Tag frisch; ein paar Stunden alt darf sie sein. */
        const val MAX_ALTER_MS = 6L * 60 * 60 * 1_000

        /** Ging das Neuladen schief, so lange bis zum naechsten Versuch. */
        const val NEUER_VERSUCH_MS = 15L * 60 * 1_000

        const val SAMPLE_TIMEOUT_SECONDS = 90L
        const val FIRST_ANSWER_SECONDS = 30L
        const val INDEX_TIMEOUT_SECONDS = 180L

        /** Scheitert ein Abruf so schnell, war es ein Aussetzer und kein totes Netz. */
        const val SCHNELL_GESCHEITERT_MS = 5_000L

        /** Ausgepackt. Das groesste Verzeichnis hat heute 18 MB. */
        const val MAX_BYTES = 80L * 1024 * 1024
    }
}
