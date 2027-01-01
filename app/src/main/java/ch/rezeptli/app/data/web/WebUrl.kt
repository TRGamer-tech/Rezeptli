package ch.rezeptli.app.data.web

/**
 * Macht aus einer Adresse, wie jemand sie teilt oder eine Seite sie schreibt, eine brauchbare.
 *
 * Seiten schreiben Bildadressen selten vollstaendig aus. Kochrezepte.at etwa liefert
 * `//img2.kochrezepte.at/…` - gueltig im Browser, der das Protokoll der Seite ergaenzt,
 * aber unbrauchbar fuer einen Bildlader, der eine echte Adresse erwartet. Genau daran
 * sind dort die Bilder gescheitert.
 */
internal object WebUrl {
    fun absolute(value: String?, pageUrl: String): String? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed

            // "//host/pfad" uebernimmt das Protokoll der Seite.
            trimmed.startsWith("//") -> schemeOf(pageUrl) + ":" + trimmed

            // "/pfad" haengt an der Wurzel der Seite.
            trimmed.startsWith("/") -> originOf(pageUrl)?.let { it + trimmed }

            // Alles andere ist relativ zum Verzeichnis der Seite.
            !trimmed.contains(":") -> directoryOf(pageUrl)?.let { it + trimmed }

            // Unbekanntes Schema (data:, javascript: …) - lieber nichts als etwas Falsches.
            else -> null
        }
    }

    /**
     * Ein Link, wie er am Rezept stehen soll: verschluesselt und ohne die Kennungen, die soziale
     * Netze und Newsletter anhaengen.
     *
     * Unverschluesselt laedt Android gar nichts, und die App meldete dann "Keine Verbindung". Die
     * Kennungen wiederum sagen, wer den Link wo geoeffnet hat - sie gehoeren nicht in eine
     * Sammlung, die man weitergibt.
     */
    fun clean(link: String): String {
        val trimmed = link.trim()
        val secure = if (trimmed.startsWith(HTTP, ignoreCase = true)) {
            "https://" + trimmed.substring(HTTP.length)
        } else {
            trimmed
        }
        val anchorAt = secure.indexOf('#').let { if (it < 0) secure.length else it }
        val address = secure.substring(0, anchorAt)
        if ('?' !in address) return secure

        val query = address
            .substringAfter('?')
            .split('&')
            .filterNot { isTracking(it.substringBefore('=').lowercase()) }
            .joinToString("&")
        return address.substringBefore('?') + (if (query.isEmpty()) "" else "?$query") + secure.substring(anchorAt)
    }

    private fun isTracking(name: String): Boolean = name.startsWith("utm_") || name in TRACKING

    private const val HTTP = "http://"
    private val TRACKING = setOf(
        "fbclid",
        "gclid",
        "gbraid",
        "wbraid",
        "msclkid",
        "srsltid",
        "igsh",
        "igshid",
        "mc_cid",
        "mc_eid",
    )

    private fun schemeOf(pageUrl: String): String =
        if (pageUrl.startsWith("http://")) "http" else "https"

    private fun originOf(pageUrl: String): String? {
        val schemeEnd = pageUrl.indexOf("://")
        if (schemeEnd < 0) return null
        val hostEnd = pageUrl.indexOf('/', schemeEnd + 3)
        return if (hostEnd < 0) pageUrl else pageUrl.substring(0, hostEnd)
    }

    private fun directoryOf(pageUrl: String): String? {
        val ohneAbfrage = pageUrl.substringBefore('?').substringBefore('#')
        val letzterSchraegstrich = ohneAbfrage.lastIndexOf('/')
        if (letzterSchraegstrich <= ohneAbfrage.indexOf("://") + 2) {
            return originOf(pageUrl)?.let { "$it/" }
        }
        return ohneAbfrage.substring(0, letzterSchraegstrich + 1)
    }
}
