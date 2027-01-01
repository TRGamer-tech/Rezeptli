package ch.rezeptli.app.domain.deck

import ch.rezeptli.app.domain.profile.Cuisine
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.ranking.SourceOrigin
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Ein Rezept, wie es aus dem Verzeichnis kommt - noch ungeladen.
 *
 * Mehr als das weiss das Verzeichnis nicht. Zutaten und Zubereitung holt die App erst,
 * wenn jemand das Rezept behalten will.
 *
 * Auf dem Stapel liegen auch Karten aus der eigenen Sammlung ([own]). Ihr Rezept ist schon
 * da - zu laden oder zu pruefen gibt es nichts mehr. Ihre [url] ist nur ein Erkennungszeichen:
 * Ein selbst erfasstes Rezept hat keine Adresse.
 */
data class DeckEntry(
    val url: String,
    val title: String,
    val imageUrl: String? = null,
    val sourceId: String,
    val sourceName: String,
    val own: Own? = null,
) {
    val isOwn: Boolean get() = own != null

    /** Was die App ueber ein eigenes Rezept schon weiss. */
    data class Own(
        val recipeId: Long,
        /** Die Seite, von der es einmal kam - `null` bei einem selbst erfassten Rezept. */
        val sourceUrl: String? = null,
        val prepTimeMinutes: Int? = null,
        val cookCount: Int = 0,
    )

    companion object {
        const val OWN_SOURCE = "eigene"

        fun ownUrl(recipeId: Long): String = "rezeptli:rezept/$recipeId"
    }
}

/**
 * Stellt den Stapel zusammen, mit dem die App startet.
 *
 * Gezogen wird zufaellig, aber nicht wahllos: Quellen aus dem eigenen Land und dem
 * eigenen Sprachraum bilden den Grundstock, dazu kommt eine feste kleine Beimischung
 * aus anderen Sprachraeumen - sonst sieht ein Schweizer Haushalt nie ein italienisches
 * Rezept, was der Sinn der Sache waere.
 *
 * Wer Kuechen angegeben hat, bekommt mehr davon: Rund die Haelfte des Stapels kommt aus
 * den gewaehlten Kuechen, Gerichte einer klar anderen Kueche tauchen nur noch ab und zu
 * auf. Es ist eine Vorliebe, kein Filter - und was zu keiner Kueche gehoert, bleibt wie es war.
 *
 * Innerhalb dieser Gruppen ist die Ziehung gleichverteilt. Nichts wird nach Beliebtheit
 * gewichtet, denn Beliebtheit wuesste die App nur, wenn sie das Verhalten ihrer Nutzer
 * auswerten wuerde - und das tut sie nicht.
 */
class CuratedDeckBuilder @Inject constructor() {
    /**
     * [entriesBySource] sind die Verzeichnisse je Quelle, [origins] deren Herkunft.
     *
     * [random] ist einsetzbar, damit sich die Ziehung testen laesst - ohne das waere
     * "zufaellig" nicht pruefbar. [cuisinesOf] nennt die Kuechen, die sich einem Eintrag
     * ansehen lassen; ohne das zaehlt nur der Sprachraum der Quelle.
     *
     * [passt] sagt, ob ein Eintrag ueberhaupt gezeigt werden darf. Gefragt wird das nur bei
     * denen, die an der Reihe sind - siehe [Vorrat].
     */
    fun build(
        entriesBySource: Map<String, List<DeckEntry>>,
        origins: Map<String, SourceOrigin>,
        profile: UserProfile,
        size: Int = DEFAULT_SIZE,
        exclude: Set<String> = emptySet(),
        random: Random = Random.Default,
        passt: (DeckEntry) -> Boolean = { true },
        cuisinesOf: (DeckEntry) -> Set<Cuisine> = { emptySet() },
    ): List<DeckEntry> {
        if (size <= 0) return emptyList()

        val ownRegion = profile.country?.region
        val wantedForeign = profile.cuisines.mapNotNullTo(mutableSetOf()) { it.region } - setOfNotNull(ownRegion)

        val verfuegbar = entriesBySource
            .map { (quelle, eintraege) -> Vorrat(quelle, eintraege, random) { it.url !in exclude && passt(it) } }
            .filter { it.hatPassendes() }
        if (verfuegbar.isEmpty()) return emptyList()

        val (nah, fern) = verfuegbar.partition { vorrat ->
            val region = origins[vorrat.quelle]?.region
            region == null || ownRegion == null || region == ownRegion
        }

        // Wurde im Onboarding eine fremde Kueche angegeben, kommt die Beimischung genau
        // aus deren Sprachraum - sonst waere die Angabe folgenlos.
        val gewuenscht = fern.filter { origins[it.quelle]?.region in wantedForeign }
        val beimischung = gewuenscht.ifEmpty { fern }

        // Fremdsprachige Quellen sind normalerweise nur eine Prise. Wer eine solche
        // Kueche ausdruecklich mag, bekommt mehr davon.
        val fernAnteil = when {
            beimischung.isEmpty() -> 0.0
            nah.isEmpty() -> 1.0
            gewuenscht.isNotEmpty() -> INTERESTED_SHARE
            else -> BASE_SHARE
        }

        val ausFern = (size * fernAnteil).toInt().coerceAtMost(size)
        val ausNah = size - ausFern

        // Quellen aus dem Sprachraum einer gewuenschten Kueche zaehlen ganz als "gemocht":
        // Auf einer italienischen Seite ist jedes Rezept italienisch, auch ohne "Pasta" im Titel.
        val gemochteQuellen = gewuenscht.mapTo(mutableSetOf()) { it.quelle }
        val vorliebe = Vorliebe(profile.cuisines, gemochteQuellen, cuisinesOf)

        val gezogen = ziehe(nah, ausNah, vorliebe) + ziehe(beimischung, ausFern, vorliebe)

        // Fehlt etwas, weil eine Gruppe zu klein war, mit dem Rest auffuellen.
        val fehlend = size - gezogen.size
        val nachschub = if (fehlend > 0) {
            verfuegbar
                .flatMap { it.rest() }
                .shuffled(random)
                .asSequence()
                .filter { it.url !in exclude && passt(it) }
                .take(fehlend)
                .toList()
        } else {
            emptyList()
        }

        return (gezogen + nachschub).shuffled(random)
    }

    /** Was jemand gern isst - und woran sich das bei einem Eintrag erkennen laesst. */
    private class Vorliebe(
        val kuechen: Set<Cuisine>,
        val gemochteQuellen: Set<String>,
        val kuechenVon: (DeckEntry) -> Set<Cuisine>,
    ) {
        val aktiv: Boolean get() = kuechen.isNotEmpty()

        fun topfFuer(quelle: String, eintrag: DeckEntry): Int {
            if (!aktiv || quelle in gemochteQuellen) return GEMOCHT
            val kuechen = kuechenVon(eintrag)
            return when {
                kuechen.any { it in this.kuechen } -> GEMOCHT
                kuechen.isNotEmpty() -> ANDERS
                else -> NEUTRAL
            }
        }
    }

    /**
     * Die Eintraege einer Quelle, gemischt - und erst angesehen, wenn sie an der Reihe sind.
     *
     * Was eine Karte ist und ob sie passt, liest die App aus dem Titel. Das fuer die paar
     * tausend Karten des Verzeichnisses zu tun, um dreissig davon zu ziehen, war der groesste
     * Teil der Wartezeit vor der ersten Karte. Darum wird zuerst gemischt und dann der Reihe
     * nach gelesen, bis genug beisammen ist. An der Ziehung aendert das nichts: Der Zufall
     * steckt in der Reihenfolge, nicht im Aussortieren.
     */
    private class Vorrat(
        val quelle: String,
        eintraege: List<DeckEntry>,
        random: Random,
        private val passt: (DeckEntry) -> Boolean,
    ) {
        private val gemischt = eintraege.shuffled(random)
        private var gelesen = 0

        /** Was beim Suchen nach einem anderen Topf schon in der Hand war, aber noch nicht geprueft ist. */
        private val beiseite = List(TOEPFE) { ArrayDeque<DeckEntry>() }

        /** Gibt es hier ueberhaupt etwas, das gezeigt werden darf? Gelesen wird nur bis zum ersten. */
        fun hatPassendes(): Boolean = gemischt.any(passt)

        /** Die naechste passende Karte aus [topf] - oder `null`, wenn es keine mehr gibt. */
        fun ziehe(topf: Int, vorliebe: Vorliebe): DeckEntry? {
            while (true) {
                val eintrag = beiseite[topf].removeFirstOrNull() ?: liesBis(topf, vorliebe) ?: return null
                if (passt(eintrag)) return eintrag
            }
        }

        private fun liesBis(topf: Int, vorliebe: Vorliebe): DeckEntry? {
            while (gelesen < gemischt.size) {
                val eintrag = gemischt[gelesen]
                gelesen += 1
                val gefunden = vorliebe.topfFuer(quelle, eintrag)
                if (gefunden == topf) return eintrag
                beiseite[gefunden].addLast(eintrag)
            }
            return null
        }

        /** Alles, was noch nicht gezogen oder aussortiert ist. */
        fun rest(): List<DeckEntry> = beiseite.flatten() + gemischt.drop(gelesen)
    }

    /**
     * Zieht [anzahl] Eintraege aus den Quellen einer Gruppe.
     *
     * Ohne Kuechen-Vorliebe gleichmaessig reihum. Mit Vorliebe in drei Toepfen: gemocht,
     * klar anders, ohne Zuordnung. Reicht ein Topf nicht, fuellen die anderen auf - eine
     * Vorliebe soll den Stapel faerben, nicht verkleinern.
     */
    private fun ziehe(gruppe: List<Vorrat>, anzahl: Int, vorliebe: Vorliebe): List<DeckEntry> {
        if (anzahl <= 0 || gruppe.isEmpty()) return emptyList()
        // Ohne Vorliebe liegt alles im selben Topf.
        if (!vorliebe.aktiv) return reihum(gruppe, GEMOCHT, anzahl, vorliebe)

        val ausGemocht = reihum(gruppe, GEMOCHT, (anzahl * LIKED_SHARE).roundToInt(), vorliebe)
        val ausAnderen = reihum(gruppe, ANDERS, (anzahl * OTHER_SHARE).toInt(), vorliebe)
        val ausNeutral = reihum(gruppe, NEUTRAL, anzahl - ausGemocht.size - ausAnderen.size, vorliebe)
        val gezogen = ausGemocht + ausAnderen + ausNeutral

        // Ein Topf war zu klein: erst mehr Gemochtes, dann Neutrales, zuletzt anderes.
        return gezogen + nacheinander(gruppe, anzahl - gezogen.size, vorliebe)
    }

    /**
     * Zieht reihum aus allen Quellen.
     *
     * Reihum, damit nicht eine grosse Quelle den ganzen Stapel fuellt: Gutekueche hat
     * 17'000 Rezepte, Bettys Kuechenschaetze 16 - bei reiner Gleichverteilung ueber alle
     * Eintraege kaeme die kleine Quelle praktisch nie vor.
     */
    private fun reihum(quellen: List<Vorrat>, topf: Int, anzahl: Int, vorliebe: Vorliebe): List<DeckEntry> {
        val ergebnis = mutableListOf<DeckEntry>()
        var offen = quellen
        while (ergebnis.size < anzahl && offen.isNotEmpty()) {
            // Wer nichts mehr hergibt, wird in der naechsten Runde nicht mehr gefragt.
            offen = offen.filter { vorrat ->
                if (ergebnis.size >= anzahl) return@filter true
                val eintrag = vorrat.ziehe(topf, vorliebe)
                if (eintrag != null) ergebnis += eintrag
                eintrag != null
            }
        }
        return ergebnis
    }

    /** Leert die Toepfe der Reihe nach - fuer das Auffuellen, wo die Reihenfolge der Toepfe zaehlt. */
    private fun nacheinander(quellen: List<Vorrat>, anzahl: Int, vorliebe: Vorliebe): List<DeckEntry> {
        val ergebnis = mutableListOf<DeckEntry>()
        for (topf in listOf(GEMOCHT, NEUTRAL, ANDERS)) {
            for (vorrat in quellen) {
                while (ergebnis.size < anzahl) ergebnis += vorrat.ziehe(topf, vorliebe) ?: break
            }
        }
        return ergebnis
    }

    companion object {
        /** So viele Karten, dass man eine Weile wischen kann, ohne endlos zu laden. */
        const val DEFAULT_SIZE = 30

        /** Pro gesuchtem Gericht ein paar Karten - abgelehnt wird oefter als behalten. */
        private const val CARDS_PER_TARGET = 6
        private const val MIN_DECK = 12

        /** Anteil fremdsprachiger Quellen ohne besonderes Interesse. */
        private const val BASE_SHARE = 0.15

        /** Anteil, wenn im Onboarding eine solche Kueche angegeben wurde. */
        private const val INTERESTED_SHARE = 0.4

        /** So viel des Stapels kommt aus den gewaehlten Kuechen, wenn es genug davon gibt. */
        private const val LIKED_SHARE = 0.5

        /** Gerichte einer klar anderen Kueche tauchen nur noch ab und zu auf. */
        private const val OTHER_SHARE = 0.1

        private const val GEMOCHT = 0
        private const val ANDERS = 1
        private const val NEUTRAL = 2
        private const val TOEPFE = 3

        /**
         * Wie gross ein Stapel fuer ein gegebenes Ziel sein sollte.
         *
         * Gemeinsam fuer den Alleingang und die gemeinsame Runde - beide ziehen aus
         * demselben Verzeichnis, und "wie viele Karten fuer wie viele Gerichte" ist
         * dieselbe Frage in beiden Faellen.
         */
        fun deckSizeFor(target: Int): Int = (target * CARDS_PER_TARGET).coerceAtLeast(MIN_DECK)
    }
}
