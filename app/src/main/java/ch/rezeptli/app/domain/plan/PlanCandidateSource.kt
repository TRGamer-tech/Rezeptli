package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.deck.UrlKey
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.profile.LanguageRegion
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.WebImportOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Wie viel Neues gebraucht wird. Davon haengt ab, ob geladen wird - und wann es genug ist. */
class FreshNeed(
    /**
     * So viele unverbrauchte Gerichte sollen im Vorrat liegen - je nachdem, was die eigene Sammlung
     * hergibt. `0` heisst: Es geht ganz ohne.
     */
    val wanted: (own: List<PlanCandidate>) -> Int,
    /** Ist dieses Gericht unverbraucht - passend, noch nicht gezeigt, nicht eben erst gekocht? */
    val isUnused: (PlanCandidate) -> Boolean,
    /** Genuegt zur Not, was da ist? Danach geht es, wenn das Laden zu lange dauert. */
    val suffices: (List<PlanCandidate>) -> Boolean,
)

/**
 * Beschafft die Rezepte, aus denen ein Plan gewaehlt wird.
 *
 * Quellen sind die eigene Sammlung und das taeglich gebaute Verzeichnis. Dessen Eintraege kennen
 * nur Titel und Bild, also werden die Rezeptseiten geladen. Das ist das Einzige, worauf man beim
 * Planen wartet, und darum gilt:
 *
 * - **Zuerst der Vorrat.** Was geladen und noch nicht gebraucht wurde, liegt bereit, auch nach einem
 *   Neustart ([PlanStock]). Geladen wird nur, was daran fehlt.
 * - **Nicht auf alle warten.** Die Seiten zaehlen, wie sie eintreffen, und sobald genug beisammen
 *   ist, hoert das Laden auf. Frueher wartete jeder Plan auf die langsamste von vierzig Seiten.
 *   Spaetestens nach einer halben Minute geht es mit dem weiter, was da ist.
 * - **Niemand haelt die anderen auf.** Je Anbieter laufen hoechstens zwei Abrufe zugleich. Das schont
 *   die Seiten, und wer nicht antwortet, blockiert nur seine eigenen.
 *
 * Welche der beiden Quellen gefragt wird, sagt [UserProfile.recipeChoice]. Soll der Plan aus
 * der eigenen Sammlung entstehen und reicht sie, wird gar nichts geladen - dann steht die
 * Woche sofort, auch ohne Netz.
 */
@Singleton
class PlanCandidateSource @Inject constructor(
    private val buildDeck: BuildSwipeDeckUseCase,
    private val loadWebRecipe: LoadWebRecipeUseCase,
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
    private val store: PlanStock,
) {
    /** Geladene Rezepte, die juengsten zuletzt. `null`, solange die Datei noch nicht gelesen ist. */
    private val stock = MutableStateFlow<List<PlanCandidate>?>(null)

    /**
     * Die eigene Sammlung, soweit die Wahl sie vorsieht, und der Vorrat - aufgefuellt nach [need].
     *
     * Geladen wird fuer [profile]: Was sich schon am Titel als unpassend erkennen laesst
     * (Getraenke, Desserts, "Lachs" ohne Fisch), wird gar nicht erst geholt.
     */
    suspend fun candidates(profile: UserProfile, need: FreshNeed): List<PlanCandidate> = withContext(dispatcher) {
        val choice = profile.recipeChoice
        val own = when {
            choice == RecipeChoice.NEU -> emptyList()
            choice.isOwn -> saved()
            else -> read(savedIds().shuffled().take(OWN_LIMIT))
        }
        val wanted = need.wanted(own)
        if (choice.isOwn && wanted == 0) return@withContext own

        val savedUrls = recipeRepository.savedSourceUrls()
        // Was inzwischen in der Sammlung liegt, ist nicht mehr neu - auch wenn es noch im Vorrat ist.
        val savedKeys = savedUrls.mapTo(HashSet()) { UrlKey.of(it) }
        val ready = own + stock().filterNot { it.key in savedKeys }

        val missing = wanted - ready.drop(own.size).count(need.isUnused)
        val loaded = if (missing > 0) load(profile, savedUrls, missing, ready, need) else emptyList()
        (ready + loaded).distinctBy { it.key }
    }

    /** Die ganze eigene Sammlung, eingeschaetzt. */
    suspend fun saved(): List<PlanCandidate> = read(savedIds())

    private suspend fun savedIds(): List<Long> = recipeRepository.getFilteredRecipeIds(RecipeFilter())

    private suspend fun read(ids: List<Long>): List<PlanCandidate> = withContext(dispatcher) {
        classified(recipeRepository.getRecipes(ids))
    }

    /** Ein paar hundert Rezepte einzuschaetzen dauert einen Moment - darum auf mehreren Kernen zugleich. */
    private suspend fun classified(recipes: List<Recipe>): List<PlanCandidate> = coroutineScope {
        recipes
            .chunked(CHUNK)
            .map { part -> async { part.map(::candidate) } }
            .awaitAll()
            .flatten()
    }

    private fun candidate(recipe: Recipe) = PlanCandidate(recipe, classifier.classify(recipe))

    private suspend fun stock(): List<PlanCandidate> {
        stock.value?.let { return it }
        val stored = classified(store.read())
        return stock.updateAndGet { it ?: stored }.orEmpty()
    }

    private suspend fun load(
        profile: UserProfile,
        savedUrls: Set<String>,
        missing: Int,
        ready: List<PlanCandidate>,
        need: FreshNeed,
    ): List<PlanCandidate> {
        val entries = buildDeck(
            size = (missing * CARDS_PER_DISH).coerceIn(MIN_DECK, MAX_DECK),
            exclude = stock().mapNotNullTo(savedUrls.toMutableSet()) { it.recipe.sourceUrl },
            onlyRegion = LanguageRegion.DEUTSCH,
            rules = CardRules.of(profile).copy(mainsOnly = true),
        )
        if (entries.isEmpty()) return emptyList()

        val loaded = mutableListOf<PlanCandidate>()
        try {
            coroutineScope {
                val pages = pagesOf(entries)
                withTimeoutOrNull(PATIENCE_MS) { pages.receiveInto(loaded) { loaded.count(need.isUnused) >= missing } }
                // Nach dieser Zeit genuegt, was die Woche fuellt. Kam bis dahin gar nichts, kommt auch nichts mehr.
                // Und passt fast nichts, wird die Woche nie voll - dann ist bald darauf ganz Schluss.
                if (loaded.isNotEmpty()) {
                    withTimeoutOrNull(LAST_CALL_MS) { pages.receiveInto(loaded) { need.suffices(ready + loaded) } }
                }
                coroutineContext.cancelChildren()
            }
        } finally {
            // Auch wer vorher weggeht, hat auf diese Seiten gewartet.
            keep(loaded)
        }
        return loaded
    }

    /** Legt das Geladene in den Vorrat - im Speicher sofort, auf der Platte auch dann noch, wenn niemand mehr wartet. */
    private suspend fun keep(loaded: List<PlanCandidate>) {
        if (loaded.isEmpty()) return
        val all = stock.updateAndGet { before -> (before.orEmpty() + loaded).distinctBy { it.key }.takeLast(MAX_STOCK) }
        withContext(NonCancellable) { store.write(all.orEmpty().map { it.recipe }) }
    }

    /** Liest die Seiten nebeneinander und liefert die Rezepte, wie sie eintreffen. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CoroutineScope.pagesOf(entries: List<DeckEntry>): ReceiveChannel<PlanCandidate> =
        produce(capacity = Channel.UNLIMITED) {
            val overall = Semaphore(PARALLEL)
            val perSource = entries.map { it.sourceId }.distinct().associateWith { Semaphore(PER_SOURCE) }
            entries.forEach { entry ->
                launch {
                    // Erst der Platz beim Anbieter, dann der allgemeine: Sonst belegten die Seiten eines
                    // traegen Anbieters die allgemeinen Plaetze, waehrend sie bloss warten.
                    perSource
                        .getValue(entry.sourceId)
                        .withPermit {
                            overall.withPermit { page(entry) }
                        }?.let { send(it) }
                }
            }
        }

    private suspend fun page(entry: DeckEntry): PlanCandidate? = try {
        val outcome = withTimeoutOrNull(PAGE_TIMEOUT_MS) { loadWebRecipe(entry.url) }
        (outcome as? WebImportOutcome.Loaded)?.recipe?.let(::candidate)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Was auf fremden Seiten steht, hat niemand in der Hand. Eine kaputte darf nicht den Plan kosten.
        null
    }

    private suspend fun ReceiveChannel<PlanCandidate>.receiveInto(
        list: MutableList<PlanCandidate>,
        enough: () -> Boolean,
    ) {
        while (!enough()) list += receiveCatching().getOrNull() ?: return
    }

    private companion object {
        const val OWN_LIMIT = 40

        /** So viele Rezepte schaetzt ein Kern am Stueck ein. */
        const val CHUNK = 16

        /** Ein Teil der Seiten laesst sich nicht laden, ein Teil passt nicht - darum wird mehr gezogen als gebraucht. */
        const val CARDS_PER_DISH = 3
        const val MIN_DECK = 24
        const val MAX_DECK = 64
        const val MAX_STOCK = 160

        /** So viele Seiten werden insgesamt zugleich geladen ... */
        const val PARALLEL = 12

        /** ... und so viele davon hoechstens beim selben Anbieter. */
        const val PER_SOURCE = 2
        const val PAGE_TIMEOUT_MS = 12_000L

        /** So lange wird auf genug Auswahl gewartet. Danach genuegt eine volle Woche. */
        const val PATIENCE_MS = 20_000L

        /** Und so lange noch auf die volle Woche. */
        const val LAST_CALL_MS = 10_000L
    }
}
