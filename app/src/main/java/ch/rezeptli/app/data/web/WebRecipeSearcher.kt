package ch.rezeptli.app.data.web

import ch.rezeptli.app.di.ApplicationScope
import ch.rezeptli.app.domain.model.IngredientNameNormalizer
import ch.rezeptli.app.domain.model.WebSearchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sucht Rezepte in den Verzeichnissen der Quellen.
 *
 * Gesucht wird im sprechenden Teil der Adresse - der enthaelt bei allen unterstuetzten
 * Quellen den Rezepttitel. Das ist keine Volltextsuche ueber die Zutaten, findet aber
 * zuverlaessig, was man ueblicherweise sucht ("Aprikosen", "Risotto"), ohne fuer jede
 * Anfrage hunderte Seiten der Anbieter zu laden.
 */
@Singleton
class WebRecipeSearcher @Inject constructor(
    private val fetcher: PageFetcher,
    private val sitemapParser: SitemapParser,
    private val store: WebIndexStore,
    private val prebuiltIndex: PrebuiltIndex,
    @ApplicationScope scope: CoroutineScope,
) {
    /**
     * Je Quelle laedt immer nur einer, und er laedt zu Ende. Vorher holte das Aufwaermen ein
     * Verzeichnis und jede Tipp-Pause dasselbe noch einmal: fuenf Abrufe statt einem, wenn das Netz
     * langsam genug war.
     */
    private val loads = SharedLoads<String, List<SitemapEntry>>(scope, finishUnwatched = true)

    /** Dasselbe fuer das, was ohne die Sitemaps zu haben ist - Suche und Wischstapel holen es gemeinsam. */
    private val readyLoads = SharedLoads<String, List<SitemapEntry>>(scope, finishUnwatched = true)

    private val prepared = ConcurrentHashMap<String, Prepared>()
    private val preparing = ConcurrentHashMap<String, Mutex>()

    /** Gelesen und aufbereitet wird immer nur ein Verzeichnis - siehe [prepare]. */
    private val building = Mutex()

    /** Steht in [query] ueberhaupt etwas, wonach sich suchen laesst? */
    fun isSearchable(query: String): Boolean = tokenize(query).isNotEmpty()

    /**
     * Sucht in [source] nach [query].
     *
     * Beim ersten Mal wird das Verzeichnis der Quelle geladen und zwischengespeichert;
     * danach laeuft die Suche ohne Netzzugriff.
     */
    suspend fun search(source: RecipeSource, query: String, limit: Int = DEFAULT_LIMIT): List<WebSearchResult> =
        if (isSearchable(query)) match(source, titles(source), query, limit) else emptyList()

    /** Sucht in einem schon aufbereiteten Verzeichnis. Die besten Treffer stehen vorn. */
    internal fun match(
        source: RecipeSource,
        titles: TitleIndex,
        query: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<WebSearchResult> = titles.search(tokenize(query), limit).map { (entry, score) ->
        WebSearchResult(
            title = entry.title,
            url = entry.url,
            sourceId = source.id,
            sourceName = source.name,
            country = source.country,
            relevance = score,
        )
    }

    /**
     * Die aufbereiteten Titel einer Quelle - aus dem Speicher, solange sie nicht zu alt sind.
     *
     * Aufbereitet wird je Quelle nur einmal zugleich: Wer zu suchen beginnt, waehrend das
     * Vorbereiten noch laeuft, wartet auf dessen Ergebnis, statt dieselbe Arbeit noch einmal zu tun.
     */
    internal suspend fun titles(source: RecipeSource): TitleIndex {
        prepared[source.id]?.fresh()?.let { return it }
        return preparing.getOrPut(source.id) { Mutex() }.withLock {
            prepared[source.id]?.fresh() ?: prepare(source).also {
                // Ein leeres Verzeichnis heisst, dass gerade nichts zu holen war - das merkt man sich nicht.
                if (it.size > 0) prepared[source.id] = Prepared(it)
            }
        }
    }

    /**
     * Liest ein Verzeichnis und bereitet es auf - eines nach dem andern.
     *
     * Hunderttausend Eintraege belegen dabei ein paar Dutzend Megabyte. Alle Quellen zugleich waren einem
     * kleinen Telefon zu viel, und dann fehlte ausgerechnet die groesste in den Treffern. Geladen wird
     * dagegen nebeneinander: Auf einen traegen Server soll niemand sonst warten.
     */
    private suspend fun prepare(source: RecipeSource): TitleIndex {
        building.withLock { store.read(source.id)?.let { return TitleIndex(it) } }
        val loaded = index(source)
        return building.withLock { TitleIndex(loaded) }
    }

    /**
     * Ein aufbereitetes Verzeichnis und seit wann es gilt.
     *
     * Nur weich festgehalten: Wird der Speicher knapp, darf Android es wegwerfen - dann wird es
     * aus der abgelegten Datei neu gebaut.
     */
    private class Prepared(titles: TitleIndex) {
        private val titles = SoftReference(titles)
        private val since = System.currentTimeMillis()

        fun fresh(): TitleIndex? = titles.get()?.takeIf { System.currentTimeMillis() - since in 0..MAX_AGE_MS }
    }

    /**
     * Das Verzeichnis einer Quelle - das fertige ([readyIndex]), und wenn es keines gibt, eines aus ihren
     * Sitemaps. Das sind bis zu hundert Abrufe, deshalb zuletzt.
     */
    suspend fun index(source: RecipeSource): List<SitemapEntry> =
        loads.get(source.id) { readyIndex(source).ifEmpty { crawl(source) } }

    /**
     * Das Verzeichnis einer Quelle, soweit es fertig zu haben ist - leer, wenn keiner dieser Wege eines
     * bringt:
     *
     * 1. Der eigene Zwischenspeicher - kein Netzzugriff.
     * 2. Das taeglich gebaute Verzeichnis - ein einziger Abruf.
     * 3. Das abgelaufene aus dem Zwischenspeicher.
     */
    suspend fun readyIndex(source: RecipeSource): List<SitemapEntry> =
        store.read(source.id) ?: readyLoads.get(source.id) { loadReady(source) }

    private suspend fun loadReady(source: RecipeSource): List<SitemapEntry> {
        // Zwischen dem Nachsehen und hier kann ein anderer fertig geworden sein.
        store.read(source.id)?.let { return it }

        prebuiltIndex.entriesFor(source.id)?.let { prebuilt ->
            store.write(source.id, prebuilt)
            return prebuilt
        }
        return store.readExpired(source.id).orEmpty()
    }

    private suspend fun crawl(source: RecipeSource): List<SitemapEntry> {
        val entries = mutableListOf<SitemapEntry>()
        source.sitemapUrls.forEach { sitemapUrl ->
            entries += loadSitemap(sitemapUrl, source, depth = 0)
        }

        val distinct = entries.distinctBy { it.url }
        if (distinct.isNotEmpty()) store.write(source.id, distinct)
        return distinct
    }

    private suspend fun loadSitemap(url: String, source: RecipeSource, depth: Int): List<SitemapEntry> {
        if (depth > MAX_INDEX_DEPTH) return emptyList()

        val xml = runCatching { fetcher.fetch(url, source).text }.getOrElse { return emptyList() }

        if (!sitemapParser.isIndex(xml)) {
            return sitemapParser.recipeEntries(xml, source)
        }

        // Ein Sitemap-Index verweist auf weitere Sitemaps. Es werden nur so viele
        // Unterverzeichnisse geladen, wie noetig - nicht das halbe Archiv der Seite.
        return sitemapParser
            .locations(xml)
            .take(MAX_CHILD_SITEMAPS)
            .flatMap { child -> loadSitemap(child, source, depth + 1) }
    }

    private fun tokenize(query: String): List<String> =
        IngredientNameNormalizer
            .normalize(query)
            .split(' ')
            .filter { it.length >= MIN_TOKEN_LENGTH }

    private companion object {
        const val DEFAULT_LIMIT = 40
        const val MAX_INDEX_DEPTH = 2
        const val MAX_CHILD_SITEMAPS = 12
        const val MIN_TOKEN_LENGTH = 2

        /** So lange gilt, was im Speicher liegt. Die abgelegte Datei wird danach neu befragt - sie hat ihr eigenes Alter. */
        const val MAX_AGE_MS = 6L * 60 * 60 * 1_000
    }
}
