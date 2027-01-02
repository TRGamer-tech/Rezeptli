package ch.rezeptli.app.presentation.deck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.domain.multiplayer.SharedRecipe
import ch.rezeptli.app.domain.multiplayer.SharedSelectionHolder
import ch.rezeptli.app.domain.plan.AddToPlanUseCase
import ch.rezeptli.app.domain.plan.CardRules
import ch.rezeptli.app.domain.plan.CheckRecipeCardUseCase
import ch.rezeptli.app.domain.plan.CourseChoice
import ch.rezeptli.app.domain.plan.DietaryFilter
import ch.rezeptli.app.domain.plan.PlanAddMode
import ch.rezeptli.app.domain.plan.PlanAddition
import ch.rezeptli.app.domain.plan.ReadRecipeCardUseCase
import ch.rezeptli.app.domain.profile.LanguageRegion
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.repository.WebRecipeRepository
import ch.rezeptli.app.domain.usecase.BuildOwnDeckUseCase
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.SaveRecipeResult
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.domain.usecase.SwipeDeck
import ch.rezeptli.app.domain.usecase.WebImportOutcome
import ch.rezeptli.app.presentation.common.isDeviceFailure
import ch.rezeptli.app.presentation.swipe.CardInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/** Wo in einer Wischrunde man gerade steht. */
enum class DeckStep {
    /** Wie viele Gerichte sollen es werden, und was wird gesucht? Steht vor jeder Runde. */
    ANZAHL,

    /** Der Stapel wird zusammengestellt. */
    LADEN,

    WISCHEN,

    /** Genug beisammen - die Ausbeute steht. */
    FERTIG,
}

data class DeckUiState(
    val step: DeckStep = DeckStep.ANZAHL,
    /** `null` heisst ohne Ziel - die Runde endet erst, wenn die Person selbst aufhoert. */
    val target: Int? = DEFAULT_TARGET,
    /** Wonach gesucht wird: Essen, Getraenke oder beides. */
    val course: CourseChoice = CourseChoice.ESSEN,
    /** Woraus der Stapel entsteht: aus neuen Rezepten, aus der eigenen Sammlung oder aus beidem. */
    val choice: RecipeChoice = RecipeChoice.NEU,
    val cards: List<DeckEntry> = emptyList(),
    val liked: List<DeckEntry> = emptyList(),
    val isSaving: Boolean = false,
    /** So viele Rezeptseiten muessen dafuer geholt werden ... */
    val toFetch: Int = 0,
    /** ... und so viele sind erledigt. */
    val fetched: Int = 0,
    /** Was mit der Ausbeute schon geschehen ist. */
    val outcome: DeckOutcome = DeckOutcome(),
    val loadFailed: Boolean = false,
    /** Das Verzeichnis ist da, aber nichts darin passt zur Auswahl - oder alles ist schon gespeichert. */
    val nothingFits: Boolean = false,
    /** Die Runde endete, weil zu dieser Auswahl nichts mehr kam - nicht, weil das Ziel erreicht war. */
    val exhausted: Boolean = false,
    /** Was eine Karte erfuellen muss: Essen oder Getraenk, Ernaehrung, Abneigungen, Geraete. */
    val rules: CardRules = CardRules(),
    /** Karten, die die Pruefung ihrer Rezeptseite bestanden haben. Nur von Bedeutung, wenn sie noetig ist. */
    val approved: Set<String> = emptySet(),
    /** Laesst sich die letzte Entscheidung zuruecknehmen? */
    val canUndo: Boolean = false,
    /** Die Angaben zur angetippten Karte, solange das Blatt offen ist. */
    val info: CardInfo? = null,
) {
    /**
     * Die noch offenen Karten, in der Form, die der bestehende Stapel erwartet.
     *
     * Nur Karten mit Bild - eine Wischkarte lebt vom Foto, und eine Karte ohne eins
     * waere nur eine leere Flaeche mit Titel. Karten ohne Bild bleiben im Hintergrund
     * liegen, bis ihr Bild da ist (oder sie ganz herausfallen, wenn keins zu holen war),
     * und tauchen dann von selbst auf.
     *
     * Eigene Rezepte erscheinen auch ohne Foto: Die kennt man am Titel, und wer Omas
     * Hackbraten nie fotografiert hat, soll ihn trotzdem vorgelegt bekommen.
     */
    val remainingCards: List<RecipeSummary>
        get() = cards
            .filter { it.isOwn || (it.imageUrl != null && (!rules.needsPage || it.url in approved)) }
            .map { eintrag ->
                RecipeSummary(
                    id = eintrag.url.hashCode().toLong(),
                    title = eintrag.title,
                    photoUri = eintrag.imageUrl,
                    prepTimeMinutes = eintrag.own?.prepTimeMinutes,
                    cookCount = eintrag.own?.cookCount ?: 0,
                )
            }

    /** Gehoert die Karte mit dieser Nummer (siehe [remainingCards]) zur eigenen Sammlung? */
    fun isOwnCard(cardId: Long): Boolean = cards.any { it.isOwn && it.url.hashCode().toLong() == cardId }

    val foundCount: Int get() = liked.size

    /** Was von der Ausbeute noch nicht in der Sammlung steht. Eigenes muss niemand noch einmal speichern. */
    val likedNew: List<DeckEntry> get() = liked.filterNot { it.isOwn }

    /** In den Wochenplan gehoeren Mahlzeiten - eine Runde nur mit Getraenken bietet das nicht an. */
    val canPlan: Boolean get() = liked.isNotEmpty() && course != CourseChoice.GETRAENKE

    /**
     * Geht beim Verlassen etwas verloren? Nicht mehr, sobald mit der Ausbeute etwas geschehen ist -
     * es sei denn, es wird noch geholt: Was noch unterwegs ist, kaeme dann nie an.
     */
    val hasUnusedFinds: Boolean
        get() = step == DeckStep.FERTIG && liked.isNotEmpty() && (isSaving || !outcome.isUsed)

    /**
     * Wird vor dem Verlassen gefragt? Mitten im Wischen ab der ersten Entscheidung. Vorher gibt es nichts
     * zu verlieren, und "die Karten, die dir gefallen haben" gaebe es auch nicht.
     */
    val asksBeforeLeaving: Boolean
        get() = (step == DeckStep.WISCHEN && (canUndo || liked.isNotEmpty())) || hasUnusedFinds

    /** Wie viel vom Ziel geschafft ist - fuer den Fortschrittsbalken. Ohne Ziel unbenutzt. */
    val progress: Float get() = when (val ziel = target) {
        null -> 0f
        else -> if (ziel <= 0) 0f else (foundCount.toFloat() / ziel).coerceIn(0f, 1f)
    }

    /** Nichts zum Zeigen - entweder ist der Stapel leer, oder alle offenen Karten warten noch auf ihr Bild. */
    val isEmpty: Boolean get() = remainingCards.isEmpty()
}

/**
 * Was nach der Runde mit den Rezepten geschehen ist, die gefallen haben.
 *
 * Behalten und einplanen schliessen sich nicht aus - darum bleibt die Ausbeute stehen, bis
 * jemand eine neue Runde beginnt.
 */
data class DeckOutcome(
    /** So viele stehen jetzt in der Sammlung. */
    val kept: Int = 0,
    val planned: PlanAddition? = null,
    /** So viele Rezeptseiten liessen sich nicht laden. */
    val notLoaded: Int = 0,
    /** So viele Gerichte fanden keinen freien Platz - die Frage, ob sie etwas ersetzen sollen, ist offen. */
    val askToReplace: Int = 0,
    /** Das Telefon liess das letzte Speichern nicht zu, meistens, weil kein Platz mehr frei ist. */
    val notSaved: Boolean = false,
) {
    /** So viele stehen im Wochenplan - neu dazugekommen oder schon vorher dort. */
    val inPlan: Int get() = planned?.let { it.placed + it.alreadyPlanned } ?: 0

    val isUsed: Boolean get() = kept > 0 || inPlan > 0
}

/** Vorschlaege fuer die Anzahl - die meisten Haushalte planen in dieser Groessenordnung. */
val TARGET_OPTIONS = listOf(1, 2, 3, 4, 5, 7)

const val DEFAULT_TARGET = 3

/**
 * Fuehrt durch eine Wischrunde - durch neue Rezepte, durch die eigenen oder durch beide.
 *
 * Die Runde beginnt mit drei Fragen - woraus der Stapel entsteht, wie viele Gerichte es
 * werden sollen, und ob Essen, Getraenke oder beides - jedes Mal, nicht einmalig in den
 * Einstellungen: Das haengt an der Woche und an der Laune, nicht an der Person. Alle drei
 * sind vorbelegt; wer nichts aendern will, tippt auf "Losgehts".
 *
 * Vorgewaehlt ist Neues ([RecipeChoice]): Was schon in der Sammlung steht, muss niemand noch
 * einmal entdecken. Wer aber wissen will, worauf er diese Woche Lust hat, wischt durch die
 * eigenen Rezepte - und legt die Treffer gleich in den Wochenplan. Ist die Anzahl erreicht,
 * endet die Runde von selbst.
 */
@HiltViewModel
class DeckViewModel @Inject constructor(
    private val buildDeck: BuildSwipeDeckUseCase,
    private val buildOwnDeck: BuildOwnDeckUseCase,
    private val selectionHolder: SharedSelectionHolder,
    private val webRepository: WebRecipeRepository,
    private val loadWebRecipe: LoadWebRecipeUseCase,
    private val saveRecipe: SaveRecipeUseCase,
    private val profileRepository: UserProfileRepository,
    private val recipeRepository: RecipeRepository,
    private val checkCard: CheckRecipeCardUseCase,
    private val readCard: ReadRecipeCardUseCase,
    private val addToPlan: AddToPlanUseCase,
) : ViewModel() {
    private val _uiState = MutableStateFlow(DeckUiState())
    val uiState: StateFlow<DeckUiState> = _uiState.asStateFlow()

    /** Schon gesehene Adressen - damit ein Nachschlag keine Wiederholung wird. */
    private val gesehen = mutableSetOf<String>()

    /**
     * Eigene Karten, die in dieser Runde schon gezogen sind. Anders als bei Neuem gilt das nur
     * fuer eine Runde: Die eigene Sammlung ist klein, und naechste Woche hat man auf anderes Lust.
     */
    private val eigeneGesehen = mutableSetOf<String>()

    /** Die Adressen der Sammlung, beim Start der Runde gelesen. */
    private var gespeichert: Set<String> = emptySet()

    /** Adressen, fuer die ein Bild schon versucht wurde - erfolgreich oder nicht. */
    private val bildVersucht = mutableSetOf<String>()

    /** Adressen, deren Pruefung schon laeuft oder lief. */
    private val pruefungVersucht = mutableSetOf<String>()

    /** Nicht zu viele Rezeptseiten auf einmal - die Quellen sollen nicht ueberrannt werden. */
    private val pruefSchranke = Semaphore(PARALLEL_CHECKS)

    /** Die Entscheidungen dieser Runde in ihrer Reihenfolge - die letzte laesst sich zuruecknehmen. */
    private val verlauf = ArrayDeque<Entscheidung>()

    private data class Entscheidung(val eintrag: DeckEntry, val gemocht: Boolean)

    /** `null` waehlt die endlose Runde ohne Ziel. */
    fun onTargetChange(value: Int?) {
        _uiState.update { it.copy(target = value?.coerceAtLeast(1)) }
    }

    fun onCourseChange(course: CourseChoice) {
        _uiState.update { it.copy(course = course) }
    }

    fun onChoiceChange(choice: RecipeChoice) {
        _uiState.update { it.copy(choice = choice, loadFailed = false, nothingFits = false) }
    }

    fun onStart() {
        val target = _uiState.value.target
        val course = _uiState.value.course
        val meineRunde = neueRunde()
        eigeneGesehen.clear()
        _uiState.update {
            it.copy(
                step = DeckStep.LADEN,
                liked = emptyList(),
                outcome = DeckOutcome(),
                loadFailed = false,
                nothingFits = false,
                exhausted = false,
                canUndo = false,
            )
        }

        viewModelScope.launch {
            // Ernaehrung, Abneigungen und Geraete aus den Vorlieben gelten auch beim Entdecken.
            // Was die Rezeptseite braucht, laesst sich nur auf Deutsch pruefen - fremdsprachige
            // Quellen bleiben dann draussen.
            val rules = CardRules.of(profileRepository.profile.first(), course)
            _uiState.update { it.copy(rules = rules, approved = emptySet()) }
            region = if (rules.needsPage) LanguageRegion.DEUTSCH else null
            gespeichert = recipeRepository.savedSourceUrls()

            // Etwas mehr Karten als Ziele: Es wird ja auch abgelehnt. Ohne Ziel gibt es
            // keine Zahl, von der sich das ableiten liesse - dann ein fester Vorrat.
            val groesse = target?.let { CuratedDeckBuilder.deckSizeFor(it) } ?: ENDLESS_INITIAL_SIZE
            val deck = ziehen(groesse, rules)
            if (meineRunde != runde) return@launch
            merken(deck.cards)

            // Ein leerer Stapel hat zwei moegliche Gruende, und die Person soll den richtigen
            // erfahren: kein Netz - oder ein Verzeichnis, in dem nichts (mehr) zur Auswahl passt.
            val leer = deck.cards.isEmpty()
            val ohneVerzeichnis = leer && deck.directoryMissing
            _uiState.update {
                it.copy(
                    step = if (leer) DeckStep.ANZAHL else DeckStep.WISCHEN,
                    cards = deck.cards,
                    loadFailed = ohneVerzeichnis,
                    nothingFits = leer && !ohneVerzeichnis,
                )
            }
            nachladenOderPruefen()
        }
    }

    /**
     * Zieht die naechsten Karten - je nach Auswahl aus der Sammlung, aus dem Verzeichnis oder
     * aus beidem.
     *
     * Aus der eigenen Sammlung kommt gleich alles, was passt: Es ist schon da, und erst so
     * liegt bei "haeufig gekocht" wirklich das Haeufigste oben. Gemischt ist halb und halb;
     * gibt eine Seite weniger her, fuellt die andere auf.
     */
    private suspend fun ziehen(groesse: Int, rules: CardRules): SwipeDeck {
        val choice = _uiState.value.choice
        val eigene = buildOwnDeck(choice, rules, exclude = eigeneGesehen)
        if (choice.isOwn) return SwipeDeck(eigene)

        val halb = eigene.size.coerceAtMost(groesse / 2)
        val neue = buildDeck.draw(
            size = groesse - halb,
            exclude = gesehen + gespeichert,
            onlyRegion = region,
            rules = rules,
        )
        if (eigene.isEmpty()) return neue
        return SwipeDeck((neue.cards + eigene.take(groesse - neue.cards.size)).shuffled())
    }

    private fun merken(karten: List<DeckEntry>) {
        val (eigene, neue) = karten.partition { it.isOwn }
        eigeneGesehen += eigene.map { it.url }
        gesehen += neue.map { it.url }
    }

    /**
     * Beginnt eine neue Runde und gibt ihre Nummer zurueck.
     *
     * Was noch fuer die vorige Runde unterwegs ist - ein Nachschub, eine Pruefung -, erkennt
     * an der Nummer, dass es zu spaet kommt, und legt nichts mehr in den neuen Stapel.
     */
    private fun neueRunde(): Int {
        runde += 1
        verlauf.clear()
        eingeplant.clear()
        behalten.clear()
        ohnePlatz = emptyMap()
        vorratLeer = false
        nachschubLaeuft = false
        return runde
    }

    private var runde = 0

    /** Sprachraum, auf den der Stapel beschraenkt ist - nur gesetzt, wenn Rezeptseiten geprueft werden. */
    private var region: LanguageRegion? = null

    fun onSwiped(entry: DeckEntry, liked: Boolean) {
        val state = _uiState.value
        val rest = state.cards.filterNot { it.url == entry.url }
        val neuGemocht = if (liked) state.liked + entry else state.liked
        verlauf.addLast(Entscheidung(entry, liked))

        // Ohne Ziel (target == null) ist keine Anzahl je "erreicht" - die Runde endet
        // nur, wenn die Person selbst auf "Fertig" tippt.
        val ziel = state.target
        val fertig = ziel != null && neuGemocht.size >= ziel
        _uiState.update {
            it.copy(
                cards = rest,
                liked = neuGemocht,
                step = if (fertig) DeckStep.FERTIG else it.step,
                canUndo = !fertig,
            )
        }

        if (!fertig) {
            nachladenOderPruefen()
            refillWennNoetig()
        }
    }

    /**
     * Nimmt die letzte Entscheidung zurueck: Die Karte liegt wieder oben auf dem Stapel,
     * und war sie gemocht, ist sie es nicht mehr.
     */
    fun onUndo() {
        if (_uiState.value.step != DeckStep.WISCHEN) return
        val letzte = verlauf.removeLastOrNull() ?: return
        _uiState.update { state ->
            state.copy(
                cards = listOf(letzte.eintrag) + state.cards.filterNot { it.url == letzte.eintrag.url },
                liked = if (letzte.gemocht) state.liked.filterNot { it.url == letzte.eintrag.url } else state.liked,
                // Die Karte war schon geprueft - sie darf sofort wieder erscheinen.
                approved = state.approved + letzte.eintrag.url,
                canUndo = verlauf.isNotEmpty(),
            )
        }
    }

    /** Auch ohne erreichtes Ziel darf man aufhoeren - mit dem, was man hat. */
    fun onFinishEarly() {
        _uiState.update { it.copy(step = DeckStep.FERTIG, canUndo = false) }
    }

    fun onRestart() {
        neueRunde()
        eigeneGesehen.clear()
        _uiState.update { DeckUiState(target = it.target, course = it.course, choice = it.choice) }
    }

    /**
     * Zeigt, woher das Rezept einer Karte kommt und was hineingehoert.
     *
     * Titel und Quelle stehen sofort da, die Zutaten kommen von der Rezeptseite nach. War
     * die Seite schon fuer die Pruefung geladen, kostet das keinen zweiten Abruf.
     */
    fun onInfoRequest(cardId: Long) {
        val eintrag = _uiState.value.cards.firstOrNull { it.url.hashCode().toLong() == cardId } ?: return
        eintrag.own?.let { eigenes ->
            viewModelScope.launch {
                val rezept = recipeRepository.getRecipe(eigenes.recipeId) ?: return@launch
                _uiState.update { it.copy(info = CardInfo.of(rezept)) }
            }
            return
        }
        val anfang = CardInfo(
            title = eintrag.title,
            sourceName = eintrag.sourceName,
            sourceUrl = eintrag.url,
            isLoading = true,
        )
        _uiState.update { it.copy(info = anfang) }

        viewModelScope.launch {
            val seite = readCard(eintrag.url)
            _uiState.update { state ->
                // Das Blatt kann inzwischen geschlossen oder fuer eine andere Karte offen sein.
                if (state.info?.sourceUrl != eintrag.url) return@update state
                state.copy(
                    info = if (seite == null) {
                        anfang.copy(isLoading = false, failed = true)
                    } else {
                        anfang.copy(
                            isLoading = false,
                            minutes = seite.totalMinutes,
                            servings = seite.servings,
                            lines = seite.ingredientLines,
                            isForeign = seite.isForeign,
                            nutrition = seite.nutrition,
                        )
                    },
                )
            }
        }
    }

    fun onInfoDismiss() {
        _uiState.update { it.copy(info = null) }
    }

    /**
     * Holt die gemochten Rezepte wirklich und legt sie in die Sammlung - jedes, sobald seine Seite
     * da ist. Wuerde erst am Ende gespeichert, hielte eine traege Seite alle anderen auf, und wer
     * derweil die App verlaesst, haette nichts.
     *
     * Erst hier wird pro Rezept eine Seite geladen. Waehrend des Wischens waere das
     * verschwendet: Die meisten Karten werden abgelehnt.
     */
    fun onKeepLiked() = nutzen { runde ->
        val offen = _uiState.value.likedNew.filterNot { it.url in behalten }
        holen(offen).collect { (karte, rezept) ->
            val gespeichert = rezept != null && inSammlung(rezept)
            if (!gespeichert || runde != this.runde) return@collect
            behalten += karte.url
            _uiState.update { it.copy(outcome = it.outcome.copy(kept = behalten.size)) }
        }
        if (runde != this.runde) return@nutzen
        // Ob die Seite nicht antwortet oder ihr Rezept sich nicht speichern laesst: Es fehlt.
        val fehlt = offen.count { it.url !in behalten }
        _uiState.update { it.copy(outcome = it.outcome.copy(notLoaded = fehlt)) }
    }

    /** `false`, wenn sich [rezept] nicht speichern laesst - etwa, weil es keinen Titel hat. */
    private suspend fun inSammlung(rezept: Recipe): Boolean {
        // Steht das Rezept schon auf dem Geraet, etwa im Plan, gehoert es ab jetzt zur Sammlung.
        if (rezept.id != 0L) {
            recipeRepository.setInCollection(rezept.id, inCollection = true)
            return true
        }
        return saveRecipe(rezept) is SaveRecipeResult.Saved
    }

    /**
     * Legt die Ausbeute in den Wochenplan - Eigenes und Neues.
     *
     * Zuerst auf freie Plaetze. Ist die Woche voll, wird gefragt, bevor etwas weicht: Ein Plan
     * ersetzt nichts von selbst (siehe [AddToPlanUseCase]). Liess sich eine Seite nicht laden,
     * holt ein zweiter Anlauf nur das nach, was noch fehlt.
     */
    fun onPlanLiked() = nutzen { runde ->
        val offen = _uiState.value.liked.filterNot { it.url in eingeplant }
        val da = holen(offen).toList().toMap()
        // In der Reihenfolge des Wischens, nicht des Eintreffens: Sie sagt, was zuerst an die Reihe kommt.
        val geholt = offen.mapNotNull { karte -> da[karte]?.let { karte.url to it } }.toMap()
        if (runde == this.runde) {
            _uiState.update { it.copy(outcome = it.outcome.copy(notLoaded = offen.size - geholt.size)) }
        }
        einplanen(geholt, PlanAddMode.FREE_ONLY, runde)
    }

    private suspend fun einplanen(gerichte: Map<String, Recipe>, mode: PlanAddMode, runde: Int) {
        if (gerichte.isEmpty()) return
        val ergebnis = addToPlan(gerichte.values.toList(), mode)
        if (runde != this.runde) return

        ohnePlatz = gerichte.filterValues { it in ergebnis.noRoom }
        eingeplant += gerichte.keys - ohnePlatz.keys
        _uiState.update { state ->
            val bisher = state.outcome.planned ?: PlanAddition()
            state.copy(
                outcome = state.outcome.copy(
                    planned = PlanAddition(
                        added = bisher.added + ergebnis.added,
                        replaced = bisher.replaced + ergebnis.replaced,
                        alreadyPlanned = bisher.alreadyPlanned + ergebnis.alreadyPlanned,
                        noRoom = ergebnis.noRoom,
                    ),
                    // Wer schon Ja gesagt hat, wird nicht noch einmal gefragt: Dann ist alles gekocht.
                    askToReplace = if (mode == PlanAddMode.FREE_ONLY) ergebnis.noRoom.size else 0,
                ),
            )
        }
    }

    /** Die Woche ist voll, und die Antwort war Ja: Geplantes, das noch nicht gekocht ist, weicht. */
    fun onReplaceInPlan() {
        val wartend = ohnePlatz
        _uiState.update { it.copy(outcome = it.outcome.copy(askToReplace = 0)) }
        nutzen { runde -> einplanen(wartend, PlanAddMode.REPLACE_UNCOOKED, runde) }
    }

    /** Die Woche bleibt, wie sie ist. */
    fun onKeepPlanAsIs() {
        _uiState.update { it.copy(outcome = it.outcome.copy(askToReplace = 0)) }
    }

    /** Karten dieser Runde, deren Gericht schon im Wochenplan steht ([DeckEntry.url]). */
    private val eingeplant = mutableSetOf<String>()

    /** Gerichte, die in der Woche keinen Platz fanden - fuer die Frage, ob sie etwas ersetzen sollen. */
    private var ohnePlatz: Map<String, Recipe> = emptyMap()

    /** Karten dieser Runde, deren Rezept schon in der Sammlung steht ([DeckEntry.url]). */
    private val behalten = mutableSetOf<String>()

    /**
     * Fuehrt eine Aktion mit der Ausbeute aus - immer nur eine zur Zeit.
     *
     * Ist auf dem Telefon kein Platz mehr, steht das danach da, und der Knopf laesst sich wieder
     * druecken. Was bis dahin gespeichert war, bleibt.
     */
    private fun nutzen(aktion: suspend (runde: Int) -> Unit) {
        if (_uiState.value.isSaving) return
        _uiState.update {
            it.copy(isSaving = true, toFetch = 0, fetched = 0, outcome = it.outcome.copy(notSaved = false))
        }
        val meineRunde = runde
        viewModelScope.launch {
            try {
                aktion(meineRunde)
            } catch (e: Exception) {
                if (!e.isDeviceFailure()) throw e
                if (meineRunde == runde) _uiState.update { it.copy(outcome = it.outcome.copy(notSaved = true)) }
            } finally {
                if (meineRunde == runde) _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    /**
     * Die ganzen Rezepte zu [karten], jedes, sobald es da ist - oder `null`, wenn es sich nicht
     * holen liess.
     *
     * Mehrere Seiten zugleich: Gewartet wird fast nur auf fremde Rechner. Aber nicht beliebig
     * viele, sie sollen nicht ueberrannt werden.
     */
    private fun holen(karten: List<DeckEntry>): Flow<Pair<DeckEntry, Recipe?>> = channelFlow {
        _uiState.update { it.copy(toFetch = karten.count { karte -> !karte.isOwn }) }
        val schranke = Semaphore(PARALLEL_FETCHES)
        karten.forEach { karte ->
            launch {
                val rezept = schranke.withPermit { rezeptZu(karte) }
                if (!karte.isOwn) _uiState.update { it.copy(fetched = it.fetched + 1) }
                send(karte to rezept)
            }
        }
    }

    /** Das Rezept zu einer Karte - vom Geraet, wenn es schon dort ist, sonst von seiner Seite. */
    private suspend fun rezeptZu(karte: DeckEntry): Recipe? {
        val bekannt = karte.own?.recipeId ?: recipeRepository.findIdBySourceUrl(karte.url)
        if (bekannt != null) return recipeRepository.getRecipe(bekannt)
        return (loadWebRecipe(karte.url) as? WebImportOutcome.Loaded)?.recipe
    }

    /**
     * Legt die gemochten Karten fuer eine gemeinsame Runde bereit.
     *
     * Geteilt wird, was auf den Karten stand - die Rezepte muessen dafuer nicht erst
     * geholt und gespeichert werden.
     */
    fun prepareTogether() {
        selectionHolder.set(
            _uiState.value.liked.map { eintrag ->
                SharedRecipe(
                    recipeId = eintrag.url.hashCode().toLong(),
                    title = eintrag.title,
                    // Ein Foto vom eigenen Telefon nuetzt dem anderen nichts.
                    imageUrl = eintrag.imageUrl?.takeIf { it.startsWith("http") },
                    // Ein selbst erfasstes Rezept hat keine Adresse - die Runde erkennt es am Titel.
                    sourceUrl = if (eintrag.own != null) eintrag.own.sourceUrl else eintrag.url,
                    prepTimeMinutes = eintrag.own?.prepTimeMinutes,
                )
            },
        )
    }

    /**
     * Holt Bilder fuer die naechsten Karten nach, die keins mitbringen.
     *
     * Manche Quellen nennen in ihrem Verzeichnis kein Bild; ihre Karten bleiben deshalb
     * unsichtbar (siehe [DeckUiState.remainingCards]), bis das Bild da ist. Geholt wird
     * nur fuer die naechsten paar Karten und immer im Hintergrund - keine Karte wartet
     * darauf, und fuer abgelehnte Karten wird nichts geladen, was niemand sieht.
     *
     * Ist gar kein Bild zu bekommen, faellt die Karte ganz aus dem Stapel - sie wuerde
     * sonst fuer immer unsichtbar herumliegen, ohne dass jemals nachgelegt wird.
     */
    private fun bilderNachladen() {
        val offen = _uiState.value.cards
            .take(VORAUSLADEN)
            .filter { !it.isOwn && it.imageUrl == null && it.url !in bildVersucht }
        if (offen.isEmpty()) return

        bildVersucht += offen.map { it.url }

        val meineRunde = runde
        offen.forEach { eintrag ->
            viewModelScope.launch {
                val bild = webRepository.cardImage(eintrag.url)
                if (meineRunde != runde) return@launch

                _uiState.update { state ->
                    val karten = if (bild != null) {
                        state.cards.map { karte ->
                            if (karte.url == eintrag.url) karte.copy(imageUrl = bild) else karte
                        }
                    } else {
                        state.cards.filterNot { it.url == eintrag.url }
                    }
                    state.copy(cards = karten)
                }

                if (bild == null) refillWennNoetig()
            }
        }
    }

    /** Laeuft schon ein Nachschub-Abruf? Verhindert, dass mehrere gleichzeitig starten. */
    private var nachschubLaeuft = false

    /** Hat der letzte Nachschub nichts mehr gebracht? Dann ist der Vorrat fuer diese Auswahl erschoepft. */
    private var vorratLeer = false

    /**
     * Legt nach, wenn zu wenige sichtbare (bebilderte) Karten uebrig sind.
     *
     * Gezaehlt werden nur Karten mit Bild - eine Karte, die noch auf ihres wartet,
     * zaehlt hier nicht mit. Sonst saehe der Stapel voll aus, waere aber leer.
     */
    private fun refillWennNoetig() {
        if (nachschubLaeuft || vorratLeer) return
        // Werden Rezeptseiten geprueft, zaehlen auch Karten, die noch geprueft werden: Sie
        // kommen wahrscheinlich bald dazu. Sonst wuerde waehrend jeder Pruefung nachgelegt.
        val state = _uiState.value
        val sichtbar = if (state.rules.needsPage) {
            state.cards.size
        } else {
            state.cards.count { it.isOwn || it.imageUrl != null }
        }
        if (sichtbar > REFILL_THRESHOLD) return

        nachschubLaeuft = true
        val meineRunde = runde
        viewModelScope.launch {
            val nachschub = ziehen(REFILL_SIZE, state.rules).cards
            if (meineRunde != runde) return@launch
            merken(nachschub)
            if (nachschub.isNotEmpty()) {
                _uiState.update { it.copy(cards = it.cards + nachschub) }
            } else {
                // Nichts mehr da, was passt - etwa wenn nur Getraenke gesucht werden. Ohne diese
                // Merke wuerde nach jeder Karte wieder vergeblich gefragt.
                vorratLeer = true
                beendenWennNichtsMehrKommt()
            }
            nachschubLaeuft = false
            nachladenOderPruefen()
        }
    }

    /**
     * Ist der Vorrat erschoepft und der Stapel leer, endet die Runde mit dem, was da ist -
     * statt mit einem Topf, der fuer immer brodelt.
     */
    private fun beendenWennNichtsMehrKommt() {
        _uiState.update { state ->
            if (state.step == DeckStep.WISCHEN && vorratLeer && state.cards.isEmpty()) {
                state.copy(step = DeckStep.FERTIG, canUndo = false, exhausted = true)
            } else {
                state
            }
        }
    }

    private fun nachladenOderPruefen() {
        if (_uiState.value.rules.needsPage) kartenPruefen() else bilderNachladen()
        beendenWennNichtsMehrKommt()
    }

    /**
     * Prueft die naechsten Karten gegen die Regeln der Runde, bevor sie erscheinen.
     *
     * Die Pruefung laedt die Rezeptseite und bringt damit auch gleich das Bild mit. Eine
     * Karte, die nicht passt oder sich nicht pruefen laesst, faellt aus dem Stapel.
     */
    private fun kartenPruefen() {
        val state = _uiState.value
        val offen = state.cards
            .filterNot { it.isOwn || it.url in state.approved || it.url in pruefungVersucht }
            .take(PRUEF_VORAUS)
        if (offen.isEmpty()) return
        pruefungVersucht += offen.map { it.url }

        val meineRunde = runde
        offen.forEach { eintrag ->
            viewModelScope.launch {
                val ergebnis = pruefSchranke.withPermit { checkCard(eintrag.url, state.rules) }
                if (meineRunde != runde) return@launch
                val passt = ergebnis.allowed && (eintrag.imageUrl != null || ergebnis.imageUrl != null)
                _uiState.update { aktuell ->
                    if (passt) {
                        aktuell.copy(
                            approved = aktuell.approved + eintrag.url,
                            cards = aktuell.cards.map { karte ->
                                if (karte.url == eintrag.url && karte.imageUrl == null) {
                                    karte.copy(imageUrl = ergebnis.imageUrl)
                                } else {
                                    karte
                                }
                            },
                        )
                    } else {
                        aktuell.copy(cards = aktuell.cards.filterNot { it.url == eintrag.url })
                    }
                }
                if (!passt) {
                    refillWennNoetig()
                    kartenPruefen()
                    beendenWennNichtsMehrKommt()
                }
            }
        }
    }

    /**
     * Zieht den Stapel neu, wenn sich die Vorlieben geaendert haben, waehrend eine Runde laeuft.
     *
     * Gemeldet war: Pilzgerichte trotz "keine Pilze". Die Regeln einer Runde wurden nur beim
     * Start gelesen - und dieser Stapel bleibt liegen, wenn man zum Tab "Vorlieben" wechselt.
     * Wer mitten in der Runde etwas ausschloss, sah es danach weiter.
     *
     * Was schon gefallen hat, bleibt. Die offenen Karten gehen zurueck in den Vorrat und werden
     * nach den neuen Regeln neu gezogen und geprueft: Eine Karte, die unter den alten Regeln
     * bestanden hat, gilt damit nicht als bestanden.
     */
    private suspend fun vorliebenUebernehmen() {
        val state = _uiState.value
        if (state.step != DeckStep.WISCHEN && state.step != DeckStep.LADEN) return
        val rules = CardRules.of(profileRepository.profile.first(), state.course)
        if (rules == state.rules) return

        if (state.step == DeckStep.LADEN) {
            // Der Stapel wird gerade erst gezogen - dann gleich mit den neuen Angaben.
            onStart()
            return
        }

        neueRunde()
        val offen = state.cards.map { it.url }.toSet()
        gesehen -= offen
        eigeneGesehen -= offen
        pruefungVersucht.clear()
        region = if (rules.needsPage) LanguageRegion.DEUTSCH else null
        _uiState.update { it.copy(rules = rules, approved = emptySet(), cards = emptyList(), canUndo = false) }
        refillWennNoetig()
    }

    // Steht am Ende der Klasse, damit beim ersten Wert alle Felder oben schon bereit sind.
    init {
        viewModelScope.launch {
            profileRepository.profile
                .map { DietaryFilter.of(it) to it.appliances }
                .distinctUntilChanged()
                .collect { vorliebenUebernehmen() }
        }
    }

    private companion object {
        const val REFILL_SIZE = 15
        const val REFILL_THRESHOLD = 4

        /** Anfangsgroesse ohne Ziel - danach legt refillWennNoetig() laufend nach. */
        const val ENDLESS_INITIAL_SIZE = 20

        /** Fuer so viele Karten im Voraus wird ein fehlendes Bild geholt. */
        const val VORAUSLADEN = 5

        /** So viele Karten werden im Voraus gegen die Regeln der Runde geprueft. */
        const val PRUEF_VORAUS = 6

        /** So viele Rezeptseiten werden gleichzeitig geladen. */
        const val PARALLEL_CHECKS = 3

        /** So viele sind es, wenn am Ende die Ausbeute geholt wird - dann wartet jemand darauf. */
        const val PARALLEL_FETCHES = 4
    }
}
