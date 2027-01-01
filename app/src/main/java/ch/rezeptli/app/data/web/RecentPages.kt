package ch.rezeptli.app.data.web

import ch.rezeptli.app.data.web.StructuredRecipeExtractor.PageContent
import ch.rezeptli.app.domain.timer.MonotonicClock

/**
 * Die zuletzt gelesenen Rezeptseiten.
 *
 * Dieselbe Seite wird kurz nacheinander fuer mehreres gebraucht: das Bild der Karte, die Angaben
 * beim Antippen, und wenn sie gefaellt, das ganze Rezept. Jedes davon lud sie von neuem. Behalten
 * wird nur das Gelesene, nicht das HTML, und nur so lange, wie man ungefaehr wischt - ein
 * Rezept, das morgen noch einmal importiert wird, soll auf dem Stand von morgen sein.
 */
internal class RecentPages(private val clock: MonotonicClock) {
    private class Entry(val page: PageContent, val readAt: Long)

    private val entries = object : LinkedHashMap<String, Entry>(MAX_PAGES, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Entry>): Boolean = size > MAX_PAGES
    }

    operator fun get(url: String): PageContent? = synchronized(entries) {
        entries[url]?.takeIf { clock.millis() - it.readAt < MAX_AGE_MS }?.page
    }

    operator fun set(url: String, page: PageContent) = synchronized(entries) {
        entries[url] = Entry(page, clock.millis())
    }

    private companion object {
        const val MAX_PAGES = 48
        const val MAX_AGE_MS = 15L * 60 * 1_000
        const val LOAD_FACTOR = 0.75f
    }
}
