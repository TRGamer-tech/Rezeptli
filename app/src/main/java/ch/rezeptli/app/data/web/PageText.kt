package ch.rezeptli.app.data.web

import java.nio.charset.Charset

/**
 * Macht aus den Bytes einer Seite Text - im richtigen Zeichensatz.
 *
 * Fast alle Seiten sind UTF-8, aber eben nicht alle. Wer jede so liest, macht aus den Umlauten
 * einer aelteren Seite Fragezeichen - und so stand ihr Rezept dann in der Sammlung.
 *
 * UTF-8 wird trotzdem zuerst versucht, und zwar streng: Umlaute aus einem anderen Zeichensatz
 * ergeben praktisch nie gueltiges UTF-8. Was aufgeht, ist es also auch - selbst wenn der Server
 * etwas anderes behauptet. Erst danach zaehlt, was er sagt, dann, was die Seite selbst sagt.
 */
internal object PageText {
    fun decode(bytes: ByteArray, declared: Charset?): String {
        val utf8 = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        val text = utf8 ?: String(bytes, (declared ?: declaredIn(bytes)).orWestern())
        return text.removePrefix(BYTE_ORDER_MARK)
    }

    /** Die Angabe im Kopf der Seite: `<meta charset="...">` oder die aeltere Form mit `content`. */
    private fun declaredIn(bytes: ByteArray): Charset? {
        val head = String(bytes, 0, minOf(bytes.size, HEAD_BYTES), Charsets.ISO_8859_1)
        val name = CHARSET.find(head)?.groupValues?.get(1) ?: return null
        return runCatching { Charset.forName(name) }.getOrNull()
    }

    /**
     * Ohne Angabe gilt windows-1252, wie im Browser. Und wer ISO-8859-1 sagt, meint es auch:
     * Dort fehlen nur das Euro-Zeichen und die Gaensefuesschen, die solche Seiten gern benutzen.
     */
    private fun Charset?.orWestern(): Charset = when {
        this != null && this != Charsets.ISO_8859_1 && this != Charsets.US_ASCII -> this
        Charset.isSupported(WESTERN) -> Charset.forName(WESTERN)
        else -> Charsets.ISO_8859_1
    }

    private val CHARSET = Regex("charset\\s*=\\s*[\"']?\\s*([a-z0-9_:.-]+)", RegexOption.IGNORE_CASE)
    private const val HEAD_BYTES = 4_096
    private const val WESTERN = "windows-1252"
    private const val BYTE_ORDER_MARK = "\uFEFF"
}
