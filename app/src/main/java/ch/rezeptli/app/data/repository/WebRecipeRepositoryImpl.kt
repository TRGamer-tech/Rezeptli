package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.web.PageFetcher
import ch.rezeptli.app.data.web.PrebuiltIndex
import ch.rezeptli.app.data.web.RecentPages
import ch.rezeptli.app.data.web.RecipeSource
import ch.rezeptli.app.data.web.RecipeSourceCatalog
import ch.rezeptli.app.data.web.SampleEntry
import ch.rezeptli.app.data.web.SharedLoads
import ch.rezeptli.app.data.web.SitemapEntry
import ch.rezeptli.app.data.web.StructuredRecipeExtractor
import ch.rezeptli.app.data.web.StructuredRecipeExtractor.PageContent
import ch.rezeptli.app.data.web.WebFetchError
import ch.rezeptli.app.data.web.WebFetchException
import ch.rezeptli.app.data.web.WebRecipeSearcher
import ch.rezeptli.app.data.web.WebUrl
import ch.rezeptli.app.di.ApplicationScope
import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.deck.RecipeTitles
import ch.rezeptli.app.domain.model.WebSearchResult
import ch.rezeptli.app.domain.repository.DeckPool
import ch.rezeptli.app.domain.repository.WebImportError
import ch.rezeptli.app.domain.repository.WebRecipeRepository
import ch.rezeptli.app.domain.repository.WebRecipeResult
import ch.rezeptli.app.domain.repository.WebSearchUpdate
import ch.rezeptli.app.domain.timer.MonotonicClock
import ch.rezeptli.app.domain.translate.SourceLanguage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebRecipeRepositoryImpl @Inject constructor(
    private val searcher: WebRecipeSearcher,
    private val prebuiltIndex: PrebuiltIndex,
    private val fetcher: PageFetcher,
    private val extractor: StructuredRecipeExtractor,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope scope: CoroutineScope,
    clock: MonotonicClock,
) : WebRecipeRepository {
    private val recentPages = RecentPages(clock)

    /** Seiten, die gerade unterwegs sind. Wartet niemand mehr darauf, wird der Abruf abgebrochen. */
    private val pageLoads = SharedLoads<Pair<String, Boolean>, PageContent>(scope, finishUnwatched = false)

    /**
     * Fragt alle gewaehlten Quellen gleichzeitig und meldet jeden Zwischenstand.
     *
     * Vorher lief das nacheinander: Drei Quellen bedeuteten drei Wartezeiten
     * hintereinander, und angezeigt wurde erst, wenn die letzte fertig war.
     */
    override fun search(query: String, sourceIds: Set<String>): Flow<WebSearchUpdate> = channelFlow {
        val sources = RecipeSourceCatalog.SEARCHABLE.filter { it.id in sourceIds }
        if (sources.isEmpty() || !searcher.isSearchable(query)) {
            send(WebSearchUpdate())
            return@channelFlow
        }

        send(WebSearchUpdate(totalSources = sources.size))

        val collected = mutableListOf<WebSearchResult>()
        val mutex = Mutex()
        var finished = 0
        var unreachable = 0

        coroutineScope {
            sources.forEach { source ->
                launch(ioDispatcher) {
                    // Eine nicht erreichbare Quelle darf die Suche in den anderen nicht kippen. Sie
                    // soll aber auch nicht aussehen wie eine, bei der es nichts gibt.
                    val titles = runCatching { searcher.titles(source) }.getOrNull()
                    ensureActive()
                    val hits = titles?.let { searcher.match(source, it, query) }.orEmpty()

                    mutex.withLock {
                        collected += hits
                        finished += 1
                        if (titles == null || titles.size == 0) unreachable += 1
                        send(
                            WebSearchUpdate(
                                // Ueber alle Quellen zaehlt zuerst, wie gut es passt. Nur nach der Laenge
                                // sortiert stand bei "Ei" der Eistee vor jedem Gericht mit Ei.
                                results = collected.sortedWith(BEST_FIRST),
                                finishedSources = finished,
                                totalSources = sources.size,
                                unreachableSources = unreachable,
                            ),
                        )
                    }
                }
            }
        }
    }

    override suspend fun warmUp(sourceIds: Set<String>) {
        coroutineScope {
            RecipeSourceCatalog.SEARCHABLE
                .filter { it.id in sourceIds }
                .forEach { source ->
                    launch(ioDispatcher) {
                        // Fehler sind hier bedeutungslos: Klappt es nicht, laedt die
                        // Suche das Verzeichnis spaeter eben doch selbst.
                        runCatching { searcher.titles(source) }
                    }
                }
        }
    }

    /** Der Vorrat aus einer Stapeldatei - gemerkt, denn jedes Nachlegen fragt nach demselben. */
    private class SamplePool(val sample: List<SampleEntry>, val pool: DeckPool)

    @Volatile private var samplePool: SamplePool? = null

    /**
     * Der Vorrat fuer den Wischstapel.
     *
     * Erst die kleine Stapeldatei: ein Abruf von ein paar hundert Kilobyte statt
     * der Verzeichnisse aller Quellen. Vorher lud der Stapel ueber 300'000
     * Adressen, bevor die erste Karte erschien - das dauerte am Handy Minuten.
     */
    override suspend fun deckPool(): DeckPool = withContext(ioDispatcher) {
        val sample = prebuiltIndex.deckSample() ?: return@withContext poolFromIndexes()
        samplePool?.takeIf { it.sample === sample }?.let { return@withContext it.pool }

        val namen = RecipeSourceCatalog.SEARCHABLE.associate { it.id to it.name }
        val pool = DeckPool(
            entriesBySource = sample
                .filter { it.sourceId in namen }
                .map { deckEntry(it.url, it.title, it.imageUrl, it.sourceId, namen.getValue(it.sourceId)) }
                .groupBy { it.sourceId },
            origins = origins,
        )
        if (pool.isEmpty) return@withContext poolFromIndexes()
        samplePool = SamplePool(sample, pool)
        pool
    }

    /**
     * Der lange Weg: die Verzeichnisse aller durchsuchbaren Quellen, soweit sie fertig zu haben sind.
     *
     * Ihre Sitemaps geht die App fuer den Stapel nie durch. Ist unser Index einmal weg, klopften sonst
     * alle Telefone zugleich bei elf Anbietern an, und jedes lud Dutzende Megabytes - auch noch, wenn
     * laengst niemand mehr zusah. Dann steht besser da, dass das Verzeichnis nicht zu erreichen ist.
     *
     * Die Quellen werden gleichzeitig gefragt, und eine ausgefallene Quelle laesst die
     * anderen stehen: Ein Stapel aus zehn Quellen statt elf faellt niemandem auf, ein
     * leerer Bildschirm schon. Deshalb auch die Zeitgrenze - was bis dahin da ist, genuegt, und
     * wo das Netz nur schluckt, soll das nach einer halben Minute dastehen und nicht nach zehn.
     */
    private suspend fun poolFromIndexes(): DeckPool {
        val entries = ConcurrentHashMap<String, List<DeckEntry>>()
        withTimeoutOrNull(LONG_WAY_LIMIT_MS) {
            RecipeSourceCatalog.SEARCHABLE.forEach { source ->
                launch {
                    val found = runCatching { searcher.readyIndex(source) }.getOrDefault(emptyList())
                    if (found.isNotEmpty()) entries[source.id] = found.toDeck(source)
                }
            }
        }
        return DeckPool(entriesBySource = entries.toMap(), origins = origins)
    }

    /** So viele je Quelle, wie auch die Stapeldatei hat - hunderttausend Karten braucht kein Stapel. */
    private fun List<SitemapEntry>.toDeck(source: RecipeSource): List<DeckEntry> = asSequence()
        .shuffled()
        .take(MAX_PER_SOURCE)
        .map { deckEntry(it.url, it.title, it.imageUrl, source.id, source.name) }
        .toList()

    private fun deckEntry(url: String, title: String, imageUrl: String?, sourceId: String, sourceName: String) =
        DeckEntry(
            url = url,
            title = RecipeTitles.clean(title, url, sourceName),
            imageUrl = imageUrl,
            sourceId = sourceId,
            sourceName = sourceName,
        )

    override suspend fun cardImage(url: String): String? = try {
        contentOf(url, byHand = false).let { it.previewImage ?: it.recipe?.imageUrl }
    } catch (_: WebFetchException) {
        null
    }

    override suspend fun loadRecipe(url: String, byHand: Boolean): WebRecipeResult = try {
        contentOf(url, byHand).recipe?.let { WebRecipeResult.Loaded(it) }
            ?: WebRecipeResult.Failed(WebImportError.NO_RECIPE_FOUND)
    } catch (exception: WebFetchException) {
        WebRecipeResult.Failed(exception.error.toDomain())
    }

    /**
     * Was auf einer Seite steht - geladen einmal, auch wenn Karte, Angaben und Import sie brauchen.
     *
     * Gelesen wird im Hintergrund. Vorher geschah das dort, wo jemand fragte, und das ist der
     * Hauptfaden: Waehrend man wischte, zerlegte er nebenbei die naechsten drei Seiten.
     */
    private suspend fun contentOf(link: String, byHand: Boolean): PageContent {
        val url = WebUrl.clean(link)
        recentPages[url]?.let { return it }
        return pageLoads.get(url to byHand) {
            read(url, byHand).also { if (it.recipe != null) recentPages[url] = it }
        }
    }

    private suspend fun read(url: String, byHand: Boolean): PageContent {
        val known = RecipeSourceCatalog.forUrl(url)
        val page = fetcher.fetch(url, known, byHand)
        // Ein Kurzlink sagt nicht, wohin er fuehrt - dann zaehlt die Adresse, unter der die Seite am
        // Ende lag. Eine bekannte Adresse bleibt dagegen, wie sie ist: An ihr erkennt der Stapel,
        // was schon in der Sammlung steht.
        val address = if (known != null) url else page.url
        val source = known ?: RecipeSourceCatalog.forUrl(address)
        val content = extractor.read(
            html = page.text,
            sourceUrl = address,
            sourceName = source?.name ?: address.substringAfter("//").substringBefore('/'),
        )
        // Die Sprache steht am Land der Quelle, nicht im Text: Eine Erkennung liegt
        // bei kurzen Zutatenzeilen oft daneben.
        val recipe = content.recipe?.copy(sourceLanguage = SourceLanguage.forCountry(source?.country))
        return PageContent(recipe, content.previewImage)
    }

    private fun WebFetchError.toDomain(): WebImportError = when (this) {
        WebFetchError.NoConnection -> WebImportError.NO_CONNECTION
        WebFetchError.Rejected -> WebImportError.REJECTED
        WebFetchError.Disallowed -> WebImportError.DISALLOWED
        WebFetchError.NotFound -> WebImportError.NOT_FOUND
        WebFetchError.NotAPage -> WebImportError.NO_RECIPE_FOUND
        is WebFetchError.Unexpected -> WebImportError.UNKNOWN
    }

    private companion object {
        val origins = RecipeSourceCatalog.SEARCHABLE.associate { it.id to it.origin }
        val BEST_FIRST = compareByDescending<WebSearchResult> { it.relevance }.thenBy { it.title.length }

        const val LONG_WAY_LIMIT_MS = 30_000L
        const val MAX_PER_SOURCE = 400
    }
}
