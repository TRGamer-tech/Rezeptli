package ch.rezeptli.app.data.web

import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.ranking.SourceOrigin

/**
 * Eine Rezeptquelle im Web.
 *
 * [sitemapUrls] sind die Verzeichnisse, die die Seiten selbst fuer Suchmaschinen
 * veroeffentlichen. Die Suche in Rezeptli arbeitet ausschliesslich damit - nicht mit
 * den Suchseiten der Anbieter. Das ist der Weg, den die Betreiber fuer maschinelle
 * Zugriffe vorgesehen haben, und bei Fooby untersagt die robots.txt das Abfragen der
 * eigenen Suche sogar ausdruecklich.
 *
 * [minRequestIntervalMs] setzt das Crawl-delay der jeweiligen robots.txt um.
 *
 * [country] bestimmt, fuer wen die Quelle zuerst vorgeschlagen wird - siehe
 * SourceRankingService.
 */
data class RecipeSource(
    val id: String,
    val name: String,
    val homeUrl: String,
    val urlPattern: Regex,
    val country: Country,
    val sitemapUrls: List<String> = emptyList(),
    val minRequestIntervalMs: Long = 0L,
    val note: String? = null,
) {
    /** Ohne Verzeichnis laesst sich nur ein konkreter Link importieren, aber nicht suchen. */
    val supportsSearch: Boolean get() = sitemapUrls.isNotEmpty()

    fun matches(url: String): Boolean = urlPattern.containsMatchIn(url)

    val origin: SourceOrigin get() = SourceOrigin(sourceId = id, country = country)
}

/**
 * Die unterstuetzten Quellen.
 *
 * Die Angaben stammen aus einer Analyse der Seiten (robots.txt, Sitemaps und
 * strukturierte Daten), nicht aus Vermutungen - siehe docs/adr/0005-web-import.md.
 */
object RecipeSourceCatalog {
    val BETTY_BOSSI = RecipeSource(
        id = "bettybossi",
        country = Country.SCHWEIZ,
        name = "Betty Bossi",
        homeUrl = "https://www.bettybossi.ch",
        urlPattern = Regex("bettybossi\\.ch/de/rezepte/rezept/", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.bettybossi.ch/sitemap.xml"),
    )

    val SWISSMILK = RecipeSource(
        id = "swissmilk",
        country = Country.SCHWEIZ,
        name = "Swissmilk",
        homeUrl = "https://www.swissmilk.ch",
        urlPattern = Regex("swissmilk\\.ch/de/rezepte-kochideen/rezepte/", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.swissmilk.ch/de/sitemap.xml"),
    )

    val GUTEKUECHE = RecipeSource(
        id = "gutekueche",
        country = Country.SCHWEIZ,
        name = "Gutekueche",
        homeUrl = "https://www.gutekueche.ch",
        urlPattern = Regex("gutekueche\\.ch/[^/]+-rezept-\\d+", RegexOption.IGNORE_CASE),
        // Die robots.txt verweist auf das CDN; unter www liegt die Datei nicht.
        // Mit der falschen Adresse lieferte die Quelle gar nichts.
        sitemapUrls = listOf("https://cdn.gutekueche.ch/sitemaps/sitemap.xml.gz"),
    )

    val MIGUSTO = RecipeSource(
        id = "migusto",
        country = Country.SCHWEIZ,
        name = "Migusto",
        homeUrl = "https://migusto.migros.ch",
        urlPattern = Regex("migusto\\.migros\\.ch/de/rezepte/", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://migusto.migros.ch/de/sitemap.xml"),
    )

    val BETTYS_KUECHENSCHAETZE = RecipeSource(
        id = "bettyskuechenschaetze",
        country = Country.SCHWEIZ,
        name = "Bettys Küchenschätze",
        homeUrl = "https://bettyskuechenschaetze.ch",
        urlPattern = Regex("bettyskuechenschaetze\\.ch/[^/]+/?$", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://bettyskuechenschaetze.ch/sitemap_index.xml"),
    )

    /**
     * Die Rezeptseite von Lidl Schweiz. Analysiert am 21. Dezember 2026: Die robots.txt
     * sperrt nur /snap-and-cook/, ohne Crawl-delay; das Verzeichnis nennt rund tausend
     * Rezepte unter /rezepte/ (daneben Zutaten-Seiten unter /recipe-components/, die das
     * Muster bewusst auslaesst). Jede Rezeptseite liefert ein vollstaendiges JSON-LD
     * `Recipe` mit Zutaten, Schritten, Portionen und Bild.
     *
     * Es gibt dieselben Rezepte auch auf Franzoesisch (recettes.lidl.ch) und Italienisch
     * (ricette.lidl.ch). Aufgenommen ist nur die deutsche Seite - eine Schweizer Quelle
     * gilt hier als deutschsprachig, wie Betty Bossi, Swissmilk und Migusto auch.
     */
    val LIDL = RecipeSource(
        id = "lidl",
        country = Country.SCHWEIZ,
        name = "Lidl",
        homeUrl = "https://rezepte.lidl.ch",
        urlPattern = Regex("rezepte\\.lidl\\.ch/rezepte/[^/?#]+", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://rezepte.lidl.ch/sitemap.xml"),
    )

    /**
     * Fooby untersagt in der robots.txt das Abfragen der eigenen Suche und verlangt
     * 10 Sekunden Abstand zwischen Anfragen. Ein Verzeichnis mit Rezeptlinks liess sich
     * nicht finden, deshalb hier nur Import ueber einen konkreten Link.
     */
    val FOOBY = RecipeSource(
        id = "fooby",
        country = Country.SCHWEIZ,
        name = "Fooby",
        homeUrl = "https://fooby.ch",
        urlPattern = Regex("fooby\\.ch/de/rezepte/", RegexOption.IGNORE_CASE),
        minRequestIntervalMs = 10_000L,
        note = "nur ueber einen Link",
    )

    /**
     * Chefkochs robots.txt erlaubt Rezeptseiten ausdruecklich; ausgenommen sind unter
     * anderem Kommentare, Bewertungen und Adressen mit Abfrageparametern. Letztere
     * entfernt der Client ohnehin, bevor er laedt.
     *
     * Aus Rechenzentren beantwortet Chefkoch Anfragen teilweise mit 403. Vom Handy aus
     * klappt der Import in der Regel; wenn nicht, meldet die App das sauber.
     */
    val CHEFKOCH = RecipeSource(
        id = "chefkoch",
        country = Country.DEUTSCHLAND,
        name = "Chefkoch",
        homeUrl = "https://www.chefkoch.de",
        urlPattern = Regex("chefkoch\\.de/rezepte/\\d+", RegexOption.IGNORE_CASE),
        note = "nur ueber einen Link",
    )

    // ------------------------------------------------------------- Deutschland

    val EINFACH_KOCHEN = RecipeSource(
        id = "einfachkochen",
        country = Country.DEUTSCHLAND,
        name = "Einfach Kochen",
        homeUrl = "https://www.einfachkochen.de",
        urlPattern = Regex("einfachkochen\\.de/rezepte/", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.einfachkochen.de/sitemap.xml"),
    )

    // --------------------------------------------------------------- Oesterreich

    val ICHKOCHE = RecipeSource(
        id = "ichkoche",
        country = Country.OESTERREICH,
        name = "ichkoche.at",
        homeUrl = "https://www.ichkoche.at",
        urlPattern = Regex("ichkoche\\.at/[^/]+-rezept-\\d+", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.ichkoche.at/sitemap.xml"),
    )

    /**
     * Seit dem 9. Dezember 2026 weist Kochrezepte.at den Indexdienst ab: Sitemap und sogar
     * die robots.txt antworten mit 403. Das ist eine Absage an automatisierte Abrufe, und die
     * wird respektiert - weder der Dienst noch die Handys gehen das Verzeichnis darum noch
     * durch. Ein einzelnes Rezept laesst sich weiterhin ueber seinen Link holen, so wie man
     * es im Browser oeffnen wuerde.
     */
    val KOCHREZEPTE_AT = RecipeSource(
        id = "kochrezepte",
        country = Country.OESTERREICH,
        name = "Kochrezepte.at",
        homeUrl = "https://www.kochrezepte.at",
        urlPattern = Regex("kochrezepte\\.at/[^/]+-rezept-\\d+", RegexOption.IGNORE_CASE),
        note = "nur ueber einen Link",
    )

    // ------------------------------------------------------------- Frankreich

    val CUISINE_AZ = RecipeSource(
        id = "cuisineaz",
        country = Country.FRANKREICH,
        name = "CuisineAZ",
        homeUrl = "https://www.cuisineaz.com",
        urlPattern = Regex("cuisineaz\\.com/recettes/[^/]+-\\d+\\.aspx", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.cuisineaz.com/xml/sitemap.xml"),
    )

    val PTITCHEF = RecipeSource(
        id = "ptitchef",
        country = Country.FRANKREICH,
        name = "Ptitchef",
        homeUrl = "https://www.ptitchef.com",
        // Nur mit Nummer am Ende: "/recettes/aperitif" ist eine Themenseite, kein Rezept. Davon
        // standen knapp dreitausend im Verzeichnis.
        urlPattern = Regex("ptitchef\\.com/recettes/.+-fid-\\d+", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.ptitchef.com/sitemap.xml"),
    )

    // ---------------------------------------------------------------- Italien

    val COOKAROUND = RecipeSource(
        id = "cookaround",
        country = Country.ITALIEN,
        name = "Cookaround",
        homeUrl = "https://www.cookaround.com",
        urlPattern = Regex("cookaround\\.com/ricetta/", RegexOption.IGNORE_CASE),
        sitemapUrls = listOf("https://www.cookaround.com/sitemap/ricette.xml"),
    )

    val ALL: List<RecipeSource> = listOf(
        BETTY_BOSSI,
        SWISSMILK,
        GUTEKUECHE,
        MIGUSTO,
        BETTYS_KUECHENSCHAETZE,
        LIDL,
        FOOBY,
        CHEFKOCH,
        EINFACH_KOCHEN,
        ICHKOCHE,
        KOCHREZEPTE_AT,
        CUISINE_AZ,
        PTITCHEF,
        COOKAROUND,
    )

    val SEARCHABLE: List<RecipeSource> = ALL.filter { it.supportsSearch }

    fun byId(id: String): RecipeSource? = ALL.firstOrNull { it.id == id }

    /** Findet die Quelle zu einem Link - fuer den Import ueber "Teilen". */
    fun forUrl(url: String): RecipeSource? = ALL.firstOrNull { it.matches(url) }
}
