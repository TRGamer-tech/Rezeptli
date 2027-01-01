package ch.rezeptli.app.data.web

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/**
 * Packt eine heruntergeladene Antwort aus, falls sie gepackt ankommt.
 *
 * Manche Quellen veroeffentlichen ihre Sitemap als `.xml.gz`. Der Server schickt so
 * eine Datei als Inhalt, nicht als gepackte Uebertragung: `Content-Encoding` fehlt,
 * also packt der HTTP-Client sie auch nicht aus. Ohne diesen Schritt landet
 * Binaermuell im Parser, und die Quelle liefert scheinbar einfach nichts.
 *
 * Erkannt wird am Inhalt, nicht am Dateinamen: Die Kennung 0x1f 0x8b steht am Anfang
 * jedes Gzip-Stroms. Das greift auch dort, wo die Adresse nicht auf `.gz` endet.
 */
object GzipText {
    private const val MAGIC_FIRST = 0x1f.toByte()
    private const val MAGIC_SECOND = 0x8b.toByte()

    /**
     * Der ausgepackte Inhalt - oder [bytes] selbst, wenn nichts gepackt oder der Strom kaputt
     * ist. Ausgepackt wird hoechstens bis [limit] Bytes; was darueber geht, gilt als kaputt.
     */
    fun unpack(bytes: ByteArray, limit: Long): ByteArray =
        if (isGzip(bytes)) {
            runCatching {
                LimitedInputStream(GZIPInputStream(ByteArrayInputStream(bytes)), limit).use { it.readBytes() }
            }.getOrDefault(bytes)
        } else {
            bytes
        }

    fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == MAGIC_FIRST && bytes[1] == MAGIC_SECOND
}
