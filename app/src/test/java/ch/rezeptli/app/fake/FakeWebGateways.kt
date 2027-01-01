package ch.rezeptli.app.fake

import ch.rezeptli.app.data.web.PageFetcher
import ch.rezeptli.app.data.web.PrebuiltIndex
import ch.rezeptli.app.data.web.RecipeSource
import ch.rezeptli.app.data.web.SampleEntry
import ch.rezeptli.app.data.web.SitemapEntry
import ch.rezeptli.app.data.web.WebIndexStore
import ch.rezeptli.app.data.web.WebPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Liefert vorgegebene Seiten - und merkt sich, was verlangt und was wieder abgebrochen wurde. */
class FakePageFetcher(private val pages: Map<String, String> = emptyMap()) : PageFetcher {
    val calls = mutableListOf<String>()
    val byHandCalls = mutableListOf<String>()
    val cancelled = mutableListOf<String>()

    /** Wie lange eine Seite braucht - in Tests zaehlt das als gedachte Zeit. */
    var latencyMs: Long = 0

    /** Was statt einer Seite kommt, je Adresse. */
    var errors: Map<String, Exception> = emptyMap()

    /** Wohin eine Adresse weiterleitet. */
    var redirects: Map<String, String> = emptyMap()

    override suspend fun fetch(url: String, source: RecipeSource?, byHand: Boolean): WebPage {
        calls += url
        if (byHand) byHandCalls += url
        try {
            delay(latencyMs)
        } catch (exception: CancellationException) {
            cancelled += url
            throw exception
        }
        errors[url]?.let { throw it }
        val address = redirects[url] ?: url
        return WebPage(address, pages[address] ?: error("Unerwarteter Abruf: $url"))
    }
}

/**
 * Ein Verzeichnisdienst, der standardmaessig nichts liefert.
 *
 * Damit laufen die Tests ueber die Sitemaps - und ein Test kann gezielt Eintraege setzen, um
 * den schnellen Weg zu pruefen.
 */
class FakePrebuiltIndex(
    var entries: List<SitemapEntry>? = null,
    var sample: List<SampleEntry>? = null,
) : PrebuiltIndex {
    var calls = 0
        private set

    /** Wie lange ein Verzeichnis braucht, je Quelle - in Tests zaehlt das als gedachte Zeit. */
    var latencyMs: (sourceId: String) -> Long = { 0L }

    override suspend fun deckSample(): List<SampleEntry>? = sample

    override suspend fun entriesFor(sourceId: String): List<SitemapEntry>? {
        calls += 1
        delay(latencyMs(sourceId))
        return entries
    }
}

class FakeWebIndexStore : WebIndexStore {
    private val entries = mutableMapOf<String, List<SitemapEntry>>()

    /** Was von frueher noch da ist, aber nicht mehr als frisch gilt. */
    var expired: List<SitemapEntry>? = null
    var writes: Int = 0
        private set
    var reads: Int = 0
        private set

    override suspend fun read(sourceId: String): List<SitemapEntry>? {
        reads++
        return entries[sourceId]
    }

    override suspend fun readExpired(sourceId: String): List<SitemapEntry>? = expired

    override suspend fun write(sourceId: String, entries: List<SitemapEntry>) {
        writes++
        this.entries[sourceId] = entries
    }
}
