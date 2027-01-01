package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.UrlKey
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.multiplayer.PairingError
import ch.rezeptli.app.domain.multiplayer.PairingResult
import ch.rezeptli.app.domain.multiplayer.RoundKeys
import ch.rezeptli.app.domain.multiplayer.RoundOffer
import ch.rezeptli.app.domain.multiplayer.RoundPhase
import ch.rezeptli.app.domain.multiplayer.RoundPoll
import ch.rezeptli.app.domain.multiplayer.RoundSource
import ch.rezeptli.app.domain.multiplayer.RoundState
import ch.rezeptli.app.domain.multiplayer.SharedRecipe
import ch.rezeptli.app.domain.plan.CardRules
import ch.rezeptli.app.domain.plan.CheckRecipeCardUseCase
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.profile.LanguageRegion
import ch.rezeptli.app.domain.repository.PairingRepository
import ch.rezeptli.app.domain.repository.RecipeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Fragt den Stand der Runde regelmaessig ab.
 *
 * Zuegig nur, solange jemand hinschaut ([watched]). Liegt die App im Hintergrund oder ist ein
 * anderer Tab offen, geht es gemaechlicher weiter - so kommen die eigenen Karten auch dann in den
 * Stapel, wenn die andere Person startet, waehrend man ihr gerade den Code schickt. Nach zehn
 * Minuten ruht es ganz, bis wieder jemand hinschaut: Eine vergessene Runde soll nicht die halbe
 * Nacht lang Akku und Dienst beschaeftigen.
 *
 * Kennt das Geraet den Stand schon, antwortet der Dienst nur mit "unveraendert". Antwortet er gar
 * nicht, wird der Abstand groesser.
 *
 * Anders als frueher wird ein Fehler nicht verschluckt: Wer wartet, soll erfahren, dass
 * die Verbindung weg ist - und dass die Runde nicht mehr existiert, statt ewig zu warten.
 *
 * [known] nennt, was das Geraet schon hat: die Nummer des letzten Stands und die Runde,
 * deren Stapel es haelt. Die Angabe wird vor jeder Abfrage neu gelesen, weil auch die
 * Antworten auf eigene Aktionen (eine Stimme, ein Beitrag) den Stand weiterdrehen.
 */
class ObserveRoundUseCase @Inject constructor(
    private val pairingRepository: PairingRepository,
) {
    data class Known(val revision: Int?, val round: Int)

    operator fun invoke(
        code: String,
        watched: StateFlow<Boolean> = MutableStateFlow(true),
        known: () -> Known,
    ): Flow<RoundPoll> = flow {
        var failures = 0
        var unwatchedPolls = 0
        while (true) {
            val bekannt = known()
            when (val result = pairingRepository.roundState(code, bekannt.revision, bekannt.round)) {
                is PairingResult.Success -> {
                    failures = 0
                    val state = result.value
                    emit(if (state == null) RoundPoll.Quiet else RoundPoll.Changed(state))
                    // Ist die Runde zu Ende, aendert sich nichts mehr - dann hoert das
                    // Nachfragen auf, statt den Dienst weiter zu beschaeftigen.
                    if (state?.phase == RoundPhase.BEENDET) return@flow
                }

                is PairingResult.Failure -> {
                    failures += 1
                    emit(RoundPoll.Problem(result.error))
                    // Die Runde gibt es nicht mehr, oder die App ist zu alt: Weiterfragen aendert daran nichts.
                    if (result.error in FATAL) return@flow
                }
            }

            if (watched.value) {
                unwatchedPolls = 0
                delay(pauseAfter(failures))
            } else {
                unwatchedPolls += 1
                // Wer zurueckkommt, wartet nicht auf den naechsten langsamen Takt.
                if (unwatchedPolls < UNWATCHED_POLLS) {
                    withTimeoutOrNull(UNWATCHED_INTERVAL_MS) { watched.first { it } }
                } else {
                    watched.first { it }
                }
            }
        }
    }

    /** Ein einzelner Aussetzer aendert nichts; danach verdoppelt sich die Pause bis auf zehn Sekunden. */
    private fun pauseAfter(failures: Int): Long = POLL_INTERVAL_MS shl (failures - 1).coerceIn(0, MAX_DOUBLINGS)

    private companion object {
        const val POLL_INTERVAL_MS = 2_500L
        const val MAX_DOUBLINGS = 2

        /** Langsam genug fuer den Akku, schnell genug fuer die Minute, die der Dienst auf Karten wartet. */
        const val UNWATCHED_INTERVAL_MS = 15_000L

        /** Zehn Minuten. */
        const val UNWATCHED_POLLS = 40
        val FATAL = setOf(PairingError.UNKNOWN_CODE, PairingError.EXPIRED, PairingError.OUTDATED)
    }
}

/**
 * Stellt zusammen, was dieses Geraet zum gemeinsamen Stapel beisteuert.
 *
 * Jedes Geraet steuert nur Karten bei, die zu den Angaben BEIDER passen - die stehen
 * vereinigt im Stand der Runde. Deshalb sehen beide exakt denselben Stapel: Niemand muss
 * still ueberspringen, was die andere Person ausgeschlossen hat, und "kein Fisch" der einen
 * gilt wirklich fuer beide.
 *
 * Zuerst kommen die eigenen gespeicherten Rezepte, und zwar alle - deren Zutaten kennt das
 * Geraet, die Pruefung ist also verlaesslich und braucht kein Netz. Danach neue aus dem Verzeichnis,
 * genau wie beim Wischen allein: am Titel vorsortiert und, sobald Ernaehrung,
 * Unvertraeglichkeiten oder Abneigungen im Spiel sind, an der Rezeptseite geprueft.
 *
 * Die Geraete der Kueche bleiben hier aussen vor: Sie gehoeren zu einer Person, und zu
 * zweit steht nicht fest, in wessen Kueche gekocht wird.
 */
class BuildRoundContributionUseCase @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    private val buildDeck: BuildSwipeDeckUseCase,
    private val checkCard: CheckRecipeCardUseCase,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    /**
     * [selection] sind Karten, die gerade in einer eigenen Wischrunde gefallen haben - sie
     * kommen mit in den Stapel, auch wenn sie noch nicht gespeichert sind.
     */
    suspend operator fun invoke(
        round: RoundState,
        selection: List<SharedRecipe> = emptyList(),
    ): List<RoundOffer> = coroutineScope {
        val rules = CardRules(course = round.course, filter = round.restrictions)
        val slots = PageSlots()
        // Zugleich, nicht nacheinander: Der Dienst wartet eine Minute auf diesen Beitrag, und
        // jede der beiden Pruefungen darf davon die Haelfte brauchen.
        val chosen = async { fromSelection(selection, rules, slots) }
        val rest = when (round.source) {
            RoundSource.GESPEICHERT -> saved(rules)
            RoundSource.NEU -> fresh(rules, missing = round.target - round.matchCount, slots)
        }
        (chosen.await() + rest).distinctBy { it.key }.take(MAX_OFFERS)
    }

    /**
     * Die ganze eigene Sammlung, in zufaelliger Reihenfolge - soweit sie zu den Angaben beider passt.
     *
     * Ganz heisst ganz: Frueher steuerte ein Telefon hoechstens sechzig gespeicherte Rezepte bei.
     * Wer mit den gespeicherten Rezepten beginnt, will aber aus allem waehlen, was beide haben -
     * erst danach kommen neue. Die Grenze ist nur noch die des Dienstes.
     */
    private suspend fun saved(rules: CardRules): List<RoundOffer> = withContext(dispatcher) {
        recipeRepository
            .getRecipes(recipeRepository.getFilteredRecipeIds(RecipeFilter()))
            .asSequence()
            .filter { rules.allows(classifier.classify(it)) }
            .take(MAX_OFFERS)
            .map { it.toOffer() }
            .toList()
    }

    /**
     * Zieht neue Karten aus dem Verzeichnis.
     *
     * Ohne Angaben genuegt der Titel. Sonst wird Seite um Seite geprueft, bis genug
     * beisammen sind - siehe [checked].
     *
     * Jedes Geraet bringt den ganzen Stapel mit, nicht bloss seinen halben Anteil: Die Runde
     * soll Auswahl haben. Schneller wird das Laden deshalb nicht ueber weniger Karten,
     * sondern ueber die Art, wie geprueft wird.
     */
    private suspend fun fresh(rules: CardRules, missing: Int, slots: PageSlots): List<RoundOffer> {
        val wanted = CuratedDeckBuilder.deckSizeFor(missing.coerceAtLeast(1))
        val drawn = buildDeck(
            size = wanted * if (rules.needsPage) DRAW_FACTOR_CHECKED else DRAW_FACTOR,
            exclude = recipeRepository.savedSourceUrls(),
            // Zutaten lassen sich nur auf Deutsch pruefen.
            onlyRegion = if (rules.needsPage) LanguageRegion.DEUTSCH else null,
            rules = rules,
        )

        val offers = drawn.map { entry ->
            RoundOffer(
                key = RoundKeys.forUrl(entry.url),
                title = entry.title,
                sourceUrl = entry.url,
                imageUrl = entry.imageUrl,
            )
        }
        return if (rules.needsPage) {
            checked(offers, rules, wanted, slots, needsImage = true)
        } else {
            // Ohne Bild keine Karte - anders als allein gibt es hier kein Nachladen im Hintergrund.
            offers.filter { it.imageUrl != null }.take(wanted)
        }
    }

    /**
     * Prueft Karten an ihrer Rezeptseite, bis [wanted] bestanden haben.
     *
     * Frueher lief das in Schueben: sechs Seiten laden, auf die langsamste warten, dann die
     * naechsten sechs. Eine einzige traege Seite pro Schub hielt alle anderen auf - daher die
     * Viertelminute Wartezeit. Jetzt gibt es keine Schuebe mehr: Sobald eine Pruefung fertig
     * ist, beginnt die naechste, und sobald genug Karten bestanden haben, ist Schluss - was
     * noch unterwegs ist, wird nicht mehr abgewartet.
     *
     * Je Anbieter laufen hoechstens [CHECK_PER_SOURCE] Abrufe zugleich. Das schont die Seiten,
     * und ein Anbieter, der sich Zeit laesst oder Abstand zwischen den Abrufen verlangt, haelt
     * so nur seine eigenen Karten auf statt alle.
     *
     * Die Zeitgrenze bleibt als Notbremse: Lieber ein kleinerer Stapel als zwei Leute, die
     * auf einen Ladebalken schauen.
     */
    private suspend fun checked(
        offers: List<RoundOffer>,
        rules: CardRules,
        wanted: Int,
        slots: PageSlots,
        needsImage: Boolean,
    ): List<RoundOffer> {
        val passing = mutableMapOf<Int, RoundOffer>()
        val lock = Mutex()

        withTimeoutOrNull(CHECK_BUDGET_MS) {
            coroutineScope {
                val checks = this
                offers.forEachIndexed { index, offer ->
                    val url = offer.sourceUrl ?: return@forEachIndexed
                    launch {
                        slots.use(url) {
                            val check = withTimeoutOrNull(PAGE_TIMEOUT_MS) { checkCard(url, rules) }
                            val image = offer.imageUrl ?: check?.imageUrl
                            if (check?.allowed == true && (image != null || !needsImage)) {
                                val enough = lock.withLock {
                                    passing[index] = offer.copy(imageUrl = image)
                                    passing.size >= wanted
                                }
                                // Genug beisammen: Was noch unterwegs ist, braucht niemand mehr.
                                if (enough) checks.coroutineContext.cancelChildren()
                            }
                        }
                    }
                }
            }
        }
        // In der gezogenen Reihenfolge, nicht in der des Eintreffens - sonst laege immer vorn,
        // wer am schnellsten antwortet.
        return passing.toSortedMap().values.take(wanted)
    }

    /**
     * Karten aus der eigenen Wischrunde. Sie haben dort nur die eigenen Vorlieben bestanden -
     * hier muessen sie auch zu denen der anderen Person passen.
     */
    private suspend fun fromSelection(
        selection: List<SharedRecipe>,
        rules: CardRules,
        slots: PageSlots,
    ): List<RoundOffer> {
        val offers = selection.mapNotNull { card ->
            card.sourceUrl?.let { url ->
                RoundOffer(
                    key = RoundKeys.forUrl(url),
                    title = card.title,
                    sourceUrl = url,
                    imageUrl = card.imageUrl,
                    prepTimeMinutes = card.prepTimeMinutes,
                )
            }
        }
        return if (rules.needsPage) {
            checked(offers, rules, wanted = offers.size, slots, needsImage = false)
        } else {
            offers.filter { rules.allows(classifier.classifyTitle(it.title)) }
        }
    }

    /**
     * Die Plaetze fuer gleichzeitige Seitenabrufe - EIN Vorrat fuer den ganzen Beitrag, damit je
     * Anbieter auch dann hoechstens [CHECK_PER_SOURCE] laufen, wenn die eigene Auswahl und neue
     * Karten zugleich geprueft werden.
     */
    private class PageSlots {
        private val overall = Semaphore(CHECK_PARALLEL)
        private val perSource = ConcurrentHashMap<String, Semaphore>()

        suspend fun use(url: String, block: suspend () -> Unit) {
            val source = perSource.getOrPut(UrlKey.of(url).substringBefore('/')) { Semaphore(CHECK_PER_SOURCE) }
            // Erst der Platz beim Anbieter, dann der allgemeine: Sonst wuerden Karten eines
            // traegen Anbieters die allgemeinen Plaetze belegen, waehrend sie warten.
            source.withPermit { overall.withPermit { block() } }
        }
    }

    private fun Recipe.toOffer(): RoundOffer = RoundOffer(
        // Ein selbst erfasstes Rezept hat keine Adresse - es wird am Titel wiedererkannt. So
        // liegt es nur einmal im Stapel, wenn beide es haben.
        key = sourceUrl?.let(RoundKeys::forUrl) ?: RoundKeys.forTitle(title),
        title = title,
        sourceUrl = sourceUrl,
        // Ein Foto vom eigenen Telefon nuetzt dem anderen nichts - geteilt wird nur ein Bild aus dem Netz.
        imageUrl = photoUri?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
        prepTimeMinutes = prepTimeMinutes,
    )

    private companion object {
        /**
         * So viele Karten nimmt der Pairing-Dienst von einer Person an (dort MAX_BEITRAG) - genug
         * fuer jede Sammlung, durch die sich an einem Abend wischen laesst.
         */
        const val MAX_OFFERS = 500

        /** Es wird mehr gezogen als gebraucht: Karten ohne Bild fallen heraus. */
        const val DRAW_FACTOR = 2

        /** Mit Pruefung faellt zusaetzlich heraus, was nicht passt oder sich nicht laden laesst. */
        const val DRAW_FACTOR_CHECKED = 4

        /** So viele Rezeptseiten werden insgesamt gleichzeitig geprueft. */
        const val CHECK_PARALLEL = 12

        /** ... und so viele davon hoechstens beim selben Anbieter. */
        const val CHECK_PER_SOURCE = 2

        const val PAGE_TIMEOUT_MS = 10_000L
        const val CHECK_BUDGET_MS = 30_000L
    }
}
