package ch.rezeptli.app.data.web

import java.io.IOException

/** Eine geladene Seite. [url] ist die Adresse, unter der sie am Ende lag - ein Kurzlink leitet weiter. */
data class WebPage(val url: String, val text: String)

/**
 * Laedt eine Seite. Als Schnittstelle formuliert, damit die Suchlogik ohne Netzwerk
 * und ohne Android getestet werden kann.
 */
interface PageFetcher {
    /**
     * [byHand] heisst: Jemand will gerade genau diese Adresse oeffnen - ein Link, ein Suchtreffer.
     * Alles andere laedt die App von sich aus. Der Unterschied zaehlt, wenn ein Server um eine
     * Pause gebeten hat: Dann bleibt er in Ruhe, aber ein einzelner Versuch von Hand ist erlaubt.
     */
    suspend fun fetch(url: String, source: RecipeSource? = null, byHand: Boolean = false): WebPage
}

/** Ablage fuer das Rezeptverzeichnis einer Quelle. */
interface WebIndexStore {
    /** Das gespeicherte Verzeichnis, oder `null`, wenn es fehlt oder aelter als eine Woche ist. */
    suspend fun read(sourceId: String): List<SitemapEntry>?

    /**
     * Auch ein abgelaufenes Verzeichnis - fuer den Fall, dass kein neues zu bekommen ist. Ein paar
     * Wochen alte Rezeptadressen stimmen fast alle noch, und sie kosten den Anbieter keinen Abruf.
     */
    suspend fun readExpired(sourceId: String): List<SitemapEntry>?

    suspend fun write(sourceId: String, entries: List<SitemapEntry>)
}

/** Was beim Laden einer Seite schiefgehen kann - in Worten, die die UI zeigen kann. */
sealed interface WebFetchError {
    data object NoConnection : WebFetchError

    /** Die Seite weist den Zugriff ab (etwa mit 403) oder hat um eine Pause gebeten. */
    data object Rejected : WebFetchError

    /** Die robots.txt der Seite untersagt den Abruf dieser Adresse. */
    data object Disallowed : WebFetchError

    data object NotFound : WebFetchError

    /** Hinter der Adresse steckt keine Seite, sondern etwa ein PDF, ein Video oder etwas viel zu Grosses. */
    data object NotAPage : WebFetchError

    data class Unexpected(val statusCode: Int) : WebFetchError
}

class WebFetchException(val error: WebFetchError, message: String) : IOException(message)
