package ch.rezeptli.app.domain.deck

import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.Cuisine
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.ranking.SourceOrigin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Der Stapel sieht nur noch die Karten an, die an der Reihe sind. Hier steht, dass sich an der
 * Ziehung dadurch nichts geaendert hat: Verglichen wird mit der frueheren Fassung, die zuerst
 * alle Karten einschaetzte.
 */
class DeckDrawingTest {
    private val kuechen = listOf(Cuisine.ITALIENISCH, Cuisine.ASIATISCH, Cuisine.FRANZOESISCH)

    private fun kuechenVon(eintrag: DeckEntry): Set<Cuisine> =
        kuechen.filterIndexedTo(mutableSetOf()) { index, _ -> eintrag.title.contains("k$index") }

    private fun darf(eintrag: DeckEntry) = !eintrag.title.contains("verboten")

    private class Lage(random: Random) {
        val herkunft = Country.entries.mapIndexed { index, land -> "q$index" to SourceOrigin("q$index", land) }.toMap()
        private val quellen = herkunft.keys.filter { random.nextInt(5) > 0 }
        val karten: Map<String, List<DeckEntry>> = quellen.associateWith { quelle ->
            val seltenVerboten = random.nextInt(1, 6)
            List(random.nextInt(0, 60)) { nummer ->
                val verboten = if (random.nextInt(seltenVerboten) == 0) " verboten" else ""
                val kueche = if (random.nextInt(3) == 0) " k${random.nextInt(3)}" else ""
                DeckEntry("https://$quelle/$nummer", "Karte$kueche$verboten", sourceId = quelle, sourceName = quelle)
            }
        }
        val profil = UserProfile(
            country = Country.entries.random(random).takeIf { random.nextInt(6) > 0 },
            cuisines = listOf(emptySet(), setOf(Cuisine.entries.random(random), Cuisine.ITALIENISCH)).random(random),
        )
        val groesse = random.nextInt(0, 80)
        val gesehen = karten.values
            .flatten()
            .map { it.url }
            .filterTo(mutableSetOf()) { random.nextInt(4) == 0 }
    }

    private fun neu(lage: Lage, random: Random, gefragt: () -> Unit = {}) = CuratedDeckBuilder().build(
        entriesBySource = lage.karten,
        origins = lage.herkunft,
        profile = lage.profil,
        size = lage.groesse,
        exclude = lage.gesehen,
        random = random,
        passt = {
            gefragt()
            darf(it)
        },
        cuisinesOf = ::kuechenVon,
    )

    private fun alt(lage: Lage, random: Random) = ZuerstAlleEinschaetzen().build(
        entriesBySource = lage.karten
            .mapValues { (_, eintraege) ->
                eintraege.filter(::darf)
            }.filterValues { it.isNotEmpty() },
        origins = lage.herkunft,
        profile = lage.profil,
        size = lage.groesse,
        exclude = lage.gesehen,
        random = random,
        cuisinesOf = ::kuechenVon,
    )

    /** Wie viele Karten aus welcher Quelle und welchem Topf kommen. Das steht fest - der Zufall waehlt nur, welche. */
    private fun mischung(lage: Lage, stapel: List<DeckEntry>) = stapel
        .groupingBy { karte ->
            val eigene = lage.profil.country?.region
            val region = lage.herkunft.getValue(karte.sourceId).region
            val gemocht = lage.profil.cuisines
            val topf = when {
                gemocht.isEmpty() -> "alles"
                eigene != null && region != eigene && gemocht.any { it.region == region } -> "gemocht"
                kuechenVon(karte).any { it in gemocht } -> "gemocht"
                kuechenVon(karte).isNotEmpty() -> "anders"
                else -> "neutral"
            }
            karte.sourceId to topf
        }.eachCount()

    /**
     * Reichen die Karten der Gruppen fuer ihren Anteil? Sonst wird zuletzt aus allem Uebrigen
     * frei aufgefuellt - dann ist auch die Mischung Zufall und laesst sich nicht vergleichen.
     */
    private fun gruppenReichen(lage: Lage): Boolean {
        val eigene = lage.profil.country?.region
        val vorrat = lage.karten
            .mapValues { (_, karten) -> karten.count { darf(it) && it.url !in lage.gesehen } }
            .filterValues { it > 0 }
        val (nah, fern) = vorrat.entries.partition { (quelle, _) ->
            eigene == null || lage.herkunft.getValue(quelle).region == eigene
        }
        val gewuenscht = fern.filter { (quelle, _) ->
            lage.profil.cuisines.any { it.region == lage.herkunft.getValue(quelle).region }
        }
        val beimischung = gewuenscht.ifEmpty { fern }
        val anteil = when {
            beimischung.isEmpty() -> 0.0
            nah.isEmpty() -> 1.0
            gewuenscht.isNotEmpty() -> 0.4
            else -> 0.15
        }
        val ausFern = (lage.groesse * anteil).toInt()
        return nah.sumOf { it.value } >= lage.groesse - ausFern && beimischung.sumOf { it.value } >= ausFern
    }

    @Test
    fun `zieht dieselbe Mischung wie frueher`() {
        var verglichen = 0
        repeat(20_000) { nummer ->
            val lage = Lage(Random(nummer))
            val vorher = alt(lage, Random(1))
            val jetzt = neu(lage, Random(nummer))

            assertEquals(vorher.size, jetzt.size) { "Lage $nummer" }
            assertEquals(jetzt.size, jetzt.map { it.url }.toSet().size) { "Lage $nummer zieht doppelt" }
            assertTrue(jetzt.all { darf(it) && it.url !in lage.gesehen }) { "Lage $nummer" }

            if (gruppenReichen(lage)) {
                assertEquals(mischung(lage, vorher), mischung(lage, jetzt)) { "Lage $nummer" }
                verglichen += 1
            }
        }
        assertTrue(verglichen > 5_000) { "nur $verglichen Lagen verglichen" }
    }

    @Test
    fun `jede Karte einer Quelle kommt gleich oft dran`() {
        val karten =
            List(50) { DeckEntry("https://q/$it", "Karte ${if (it % 5 == 0) "verboten" else ""}", null, "q", "q") }
        val gezogen = IntArray(50)
        val runden = 20_000
        repeat(runden) { runde ->
            CuratedDeckBuilder()
                .build(
                    mapOf("q" to karten),
                    emptyMap(),
                    UserProfile(),
                    size = 10,
                    random = Random(runde),
                    passt = ::darf,
                ).forEach { gezogen[it.url.substringAfterLast('/').toInt()] += 1 }
        }
        val erwartet = runden * 10 / 40.0
        gezogen.forEachIndexed { index, anzahl ->
            if (index % 5 == 0) {
                assertEquals(0, anzahl)
            } else {
                assertTrue(
                    abs(anzahl - erwartet) < 5 * sqrt(erwartet),
                ) { "Karte $index kam $anzahl Mal, erwartet $erwartet" }
            }
        }
    }

    @Test
    fun `schaetzt nur ein, was an der Reihe ist`() {
        val karten = (1..11).associate { quelle ->
            "q$quelle" to
                List(400) { DeckEntry("https://q$quelle/$it", "Karte", sourceId = "q$quelle", sourceName = "") }
        }
        var gefragt = 0
        val stapel = CuratedDeckBuilder().build(karten, emptyMap(), UserProfile(), size = 30, passt = {
            gefragt += 1
            true
        })

        assertEquals(30, stapel.size)
        assertTrue(gefragt < 100) { "$gefragt von 4400 Karten angesehen" }
    }

    /** Die fruehere Fassung: bekommt nur passende Karten und schaetzt fuer die Vorliebe jede davon ein. */
    private class ZuerstAlleEinschaetzen {
        fun build(
            entriesBySource: Map<String, List<DeckEntry>>,
            origins: Map<String, SourceOrigin>,
            profile: UserProfile,
            size: Int,
            exclude: Set<String> = emptySet(),
            random: Random = Random.Default,
            cuisinesOf: (DeckEntry) -> Set<Cuisine> = { emptySet() },
        ): List<DeckEntry> {
            if (size <= 0) return emptyList()

            val ownRegion = profile.country?.region
            val wantedForeign = profile.cuisines.mapNotNullTo(mutableSetOf()) { it.region } - setOfNotNull(ownRegion)

            val verfuegbar = entriesBySource
                .mapValues { (_, eintraege) -> eintraege.filterNot { it.url in exclude } }
                .filterValues { it.isNotEmpty() }
            if (verfuegbar.isEmpty()) return emptyList()

            val (nah, fern) = verfuegbar.entries.partition { (quelle, _) ->
                val region = origins[quelle]?.region
                region == null || ownRegion == null || region == ownRegion
            }
            val gewuenscht = fern.filter { origins[it.key]?.region in wantedForeign }
            val beimischung = gewuenscht.ifEmpty { fern }
            val fernAnteil = when {
                beimischung.isEmpty() -> 0.0
                nah.isEmpty() -> 1.0
                gewuenscht.isNotEmpty() -> INTERESTED_SHARE
                else -> BASE_SHARE
            }

            val ausFern = (size * fernAnteil).toInt().coerceAtMost(size)
            val ausNah = size - ausFern
            val gemochteQuellen = gewuenscht.mapTo(mutableSetOf()) { it.key }
            val vorliebe = Vorliebe(profile.cuisines, gemochteQuellen, cuisinesOf)

            val gezogen = ziehe(nah, ausNah, random, vorliebe) + ziehe(beimischung, ausFern, random, vorliebe)
            val fehlend = size - gezogen.size
            val nachschub = if (fehlend > 0) {
                verfuegbar.values
                    .flatten()
                    .filterNot { eintrag -> gezogen.any { it.url == eintrag.url } }
                    .shuffled(random)
                    .take(fehlend)
            } else {
                emptyList()
            }

            return (gezogen + nachschub).shuffled(random)
        }

        private class Vorliebe(
            val kuechen: Set<Cuisine>,
            val gemochteQuellen: Set<String>,
            val kuechenVon: (DeckEntry) -> Set<Cuisine>,
        ) {
            val aktiv: Boolean get() = kuechen.isNotEmpty()
        }

        private fun ziehe(
            gruppen: List<Map.Entry<String, List<DeckEntry>>>,
            anzahl: Int,
            random: Random,
            vorliebe: Vorliebe,
        ): List<DeckEntry> {
            if (anzahl <= 0 || gruppen.isEmpty()) return emptyList()
            if (!vorliebe.aktiv) return reihum(gruppen.map { it.value }, anzahl, random)

            val gemocht = mutableListOf<List<DeckEntry>>()
            val anders = mutableListOf<List<DeckEntry>>()
            val neutral = mutableListOf<List<DeckEntry>>()
            gruppen.forEach { (quelle, eintraege) ->
                val jeTopf = eintraege.groupBy { eintrag ->
                    val kuechen = vorliebe.kuechenVon(eintrag)
                    when {
                        quelle in vorliebe.gemochteQuellen || kuechen.any { it in vorliebe.kuechen } -> GEMOCHT
                        kuechen.isNotEmpty() -> ANDERS
                        else -> NEUTRAL
                    }
                }
                jeTopf[GEMOCHT]?.let { gemocht += it }
                jeTopf[ANDERS]?.let { anders += it }
                jeTopf[NEUTRAL]?.let { neutral += it }
            }

            val ausGemocht = reihum(gemocht, (anzahl * LIKED_SHARE).roundToInt(), random)
            val ausAnderen = reihum(anders, (anzahl * OTHER_SHARE).toInt(), random)
            val ausNeutral = reihum(neutral, anzahl - ausGemocht.size - ausAnderen.size, random)
            val gezogen = ausGemocht + ausAnderen + ausNeutral

            val fehlend = anzahl - gezogen.size
            if (fehlend <= 0) return gezogen
            val schon = gezogen.mapTo(mutableSetOf()) { it.url }
            val rest = (gemocht + neutral + anders).map { topf -> topf.filterNot { it.url in schon } }
            return gezogen + nacheinander(rest, fehlend, random)
        }

        private fun reihum(quellen: List<List<DeckEntry>>, anzahl: Int, random: Random): List<DeckEntry> {
            if (anzahl <= 0 || quellen.isEmpty()) return emptyList()

            val vorraete = quellen
                .map { eintraege -> eintraege.shuffled(random).toMutableList() }
                .toMutableList()

            val ergebnis = mutableListOf<DeckEntry>()
            var index = 0
            while (ergebnis.size < anzahl && vorraete.any { it.isNotEmpty() }) {
                val vorrat = vorraete[index % vorraete.size]
                if (vorrat.isNotEmpty()) ergebnis += vorrat.removeAt(vorrat.lastIndex)
                index += 1
            }
            return ergebnis
        }

        private fun nacheinander(toepfe: List<List<DeckEntry>>, anzahl: Int, random: Random): List<DeckEntry> =
            toepfe.flatMap { it.shuffled(random) }.take(anzahl)

        private companion object {
            const val BASE_SHARE = 0.15
            const val INTERESTED_SHARE = 0.4
            const val LIKED_SHARE = 0.5
            const val OTHER_SHARE = 0.1
            const val GEMOCHT = 0
            const val ANDERS = 1
            const val NEUTRAL = 2
        }
    }
}
