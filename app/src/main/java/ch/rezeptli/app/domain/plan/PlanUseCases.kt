package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.shopping.withProgressOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil

/** Die drei Schritte, die beim Bauen des Plans nacheinander angezeigt werden - und wirklich passieren. */
enum class PlanStage {
    FINDING,
    CHOOSING,
    SHOPPING,
}

enum class PlanFailure {
    /** Es liessen sich keine Rezepte laden. */
    NO_RECIPES,

    /** Es gab Rezepte, aber keines passte zu Ernaehrung, Unvertraeglichkeiten und Geraeten. */
    NOTHING_FITS,

    /** Der Plan war gewaehlt, aber das Telefon konnte ihn nicht speichern - es ist voll. */
    NOT_SAVED,
}

sealed interface PlanOutcome {
    data class Built(val draft: PlanDraft) : PlanOutcome

    data class Failed(val reason: PlanFailure) : PlanOutcome
}

/**
 * Schreibt einen Plan in die Datenbank: Rezepte (ohne Dubletten), Eintraege und Einkauf.
 *
 * Ein Rezept, das nur fuer den Plan geholt wird, landet nicht in der Sammlung - der Plan
 * soll "Meine Rezepte" nicht ungefragt fuellen. Es bleibt gespeichert, solange es im Plan
 * steht, und verschwindet danach wieder.
 *
 * Es gibt ihn einmal in der App, denn er haelt auch die Sperre, hinter der alle den Plan aendern -
 * siehe [exclusively].
 */
@Singleton
class PlanPersister @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val planRepository: PlanRepository,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    private val lock = Mutex()

    /**
     * Aendert den Plan, ohne dass jemand dazwischenkommt.
     *
     * Jede Aenderung liest den Plan zuerst und schreibt am Ende Plan und Einkauf neu. Liefen zwei
     * zugleich - ein Tausch, der noch laedt, und ein Neubau -, schriebe die langsamere den Einkauf
     * einer Woche, die es nicht mehr gibt. Darum gehoeren Lesen und Schreiben zusammen hier hinein,
     * samt dem Profil. Nicht hinein gehoert das Laden von Rezeptseiten: Es dauert, und solange
     * koennte sonst niemand etwas am Plan aendern.
     *
     * Gerechnet wird abseits des Hauptfadens, denn ein Plan bewertet ein paar hundert Rezepte.
     */
    suspend fun <T> exclusively(block: suspend () -> T): T = lock.withLock {
        withContext(dispatcher) { block() }
    }

    suspend fun idOf(recipe: Recipe): Long =
        // Zwischen Holen und Einplanen kann ein Rezept geloescht worden sein. Unter seiner alten
        // Nummer gibt es dann nichts mehr, und ein Planeintrag darauf waere ein Absturz.
        recipe.id.takeIf { it != 0L && recipeRepository.getSummaries(listOf(it)).isNotEmpty() }
            ?: recipeRepository.findExisting(recipe.sourceUrl, recipe.title)
            ?: recipeRepository.saveRecipe(recipe.copy(id = 0L, inCollection = false))

    /**
     * Mit [keep] bleibt, was die Woche schon erlebt hat: der Vermerk "gekocht", und was eingekauft
     * oder von der Liste genommen ist, soweit es reicht (siehe [withProgressOf]). Ein ganz neu
     * gebauter Plan faengt ohne all das an.
     *
     * Ist es eine andere Woche ([newWeek]), zaehlt davon nur, was noch sichtbar abgehakt dasteht. Was von
     * der Liste genommen war, gehoerte zur alten: Der Rahm von letzter Woche ist gegessen, und einen
     * Posten, der gar nicht erst erscheint, vermisst man erst am Herd.
     */
    suspend fun save(draft: PlanDraft, keep: Boolean, newWeek: Boolean = false) {
        val ids = draft.meals.map { idOf(it.recipe) }
        // Erst nach dem Speichern der Rezepte gelesen: Ein Vermerk von eben soll nicht verloren gehen.
        val cooked = if (keep) cookedMarks() else emptyMap()
        val writes = draft.meals.zip(ids) { meal, id -> meal.toWrite(id, cooked[meal.place to id]) }
        planRepository.savePlan(writes) { before ->
            when {
                !keep -> draft.basket
                newWeek -> draft.basket.withProgressOf(before.filterNot { it.isRemoved })
                else -> draft.basket.withProgressOf(before)
            }
        }
        recipeRepository.deleteUnusedPlanRecipes()
    }

    suspend fun saveReplacement(meal: PlannedMeal, basket: List<ShoppingItem>) {
        planRepository.replaceEntry(meal.toWrite(idOf(meal.recipe), cookedAt = null)) { before ->
            basket.withProgressOf(before)
        }
        recipeRepository.deleteUnusedPlanRecipes()
    }

    private suspend fun cookedMarks(): Map<Pair<PlanPlace, Long>, Long?> =
        planRepository.currentPlan().associate { (it.place to it.recipeId) to it.cookedAt }

    private fun PlannedMeal.toWrite(recipeId: Long, cookedAt: Long?) = PlanWrite(
        day = day,
        slot = slot,
        recipeId = recipeId,
        servings = servings,
        cost = cost,
        label = label,
        cookedAt = cookedAt,
    )
}

class ObservePlanUseCase @Inject constructor(
    private val repository: PlanRepository,
) {
    operator fun invoke(): Flow<List<PlanEntry>> = repository.observePlan()
}

/** Baut den Wochenplan aus Profil und Rezepten neu. */
class GeneratePlanUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val recipeRepository: RecipeRepository,
    private val source: PlanCandidateSource,
    private val generator: PlanGenerator,
    private val persister: PlanPersister,
    private val memory: PlanMemory,
) {
    suspend operator fun invoke(
        now: Long = System.currentTimeMillis(),
        onStage: (PlanStage) -> Unit = {},
    ): PlanOutcome {
        onStage(PlanStage.FINDING)
        val profile = profileRepository.profile.first()
        val candidates = source.candidates(profile, freshNeed(profile, now))
        if (candidates.isEmpty()) return PlanOutcome.Failed(PlanFailure.NO_RECIPES)
        return persister.exclusively { build(candidates, now, onStage) }
    }

    private suspend fun build(candidates: List<PlanCandidate>, now: Long, onStage: (PlanStage) -> Unit): PlanOutcome {
        onStage(PlanStage.CHOOSING)
        // Waehrend des Ladens kann sich das Profil geaendert haben - es gilt, was jetzt dasteht.
        val profile = profileRepository.profile.first()
        val draft = generator.generate(
            candidates = candidates,
            profile = profile,
            cooked = RecentlyCooked(memory.cooked(), now),
            lastPlan = shownBefore(profile, now),
        )
        if (draft.isIncomplete) return PlanOutcome.Failed(PlanFailure.NOTHING_FITS)

        onStage(PlanStage.SHOPPING)
        // Eine neue Woche: Was in der alten verworfen wurde, darf wieder vorgeschlagen werden.
        memory.clearRejected()
        persister.save(draft, keep = false)
        memory.notePlanned(draft.meals.map { it.candidate.key }, now)
        return PlanOutcome.Built(draft)
    }

    /**
     * Reichlich Auswahl, aber nicht mehr: Liegt fuer jede Mahlzeit noch genug Unverbrauchtes im
     * Vorrat, steht der neue Plan sofort. Soll er aus der eigenen Sammlung entstehen, braucht es
     * Neues nur fuer die Mahlzeiten, die sie nicht fuellt.
     */
    private suspend fun freshNeed(profile: UserProfile, now: Long): FreshNeed {
        val shown = shownBefore(profile, now)
        val cooked = RecentlyCooked(memory.cooked(), now)
        val meals = profile.mealsPerWeek
        return FreshNeed(
            wanted = { own ->
                val open = if (profile.recipeChoice.isOwn) meals - generator.countUsable(own, profile) else meals
                ceil(open.coerceAtLeast(0) * FRESH_PER_MEAL).toInt()
            },
            isUnused = { generator.isUsable(it, profile, without = shown, cooked = cooked) },
            suffices = { generator.countUsable(it, profile) >= meals },
        )
    }

    /**
     * Die Gerichte, die es eben erst gab - fuer die Abwechslung: Wer den Plan neu baut, soll nicht
     * dieselben in anderer Reihenfolge bekommen.
     *
     * Nicht nur der Plan von eben zaehlt: Mit ihm allein sprang der Neubau zwischen zwei Wochen hin
     * und her - die zweite brachte Neues, die dritte wieder die erste.
     */
    private suspend fun shownBefore(profile: UserProfile, now: Long): Set<String> {
        val lastPlan = recipeRepository.getRecipes(planRepository.currentPlan().map { it.recipeId })
        val window = if (profile.recipeChoice.isOwn) OWN_SHOWN_WINDOW_MS else SHOWN_WINDOW_MS
        return lastPlan.mapTo(mutableSetOf(), PlanCandidate::keyOf) +
            memory.planned().filterValues { it >= now - window }.keys +
            memory.rejected()
    }

    private companion object {
        /** So viele unverbrauchte neue Gerichte sollen je Mahlzeit zur Wahl stehen. */
        const val FRESH_PER_MEAL = 2.5

        /** So lange kommt ein vorgeschlagenes Gericht erst wieder, wenn Neues nicht reicht. */
        const val SHOWN_WINDOW_MS = 21L * 24 * 60 * 60 * 1_000

        /**
         * Fuer die eigene Sammlung kuerzer - sie ist endlich. Wer in derselben Woche neu baut,
         * sieht anderes. Drei Wochen lang ein Lieblingsgericht zu meiden, das nur geplant und
         * nie gekocht wurde, hiesse dagegen, statt seiner das selten Gekochte zu nehmen.
         */
        const val OWN_SHOWN_WINDOW_MS = 5L * 24 * 60 * 60 * 1_000
    }
}

/** Wie weit jede Auswahl fuer eine Woche reicht - bevor der Plan gebaut wird. */
data class PlanOffer(
    /** So viele Mahlzeiten hat die Woche. */
    val meals: Int,
    /** So viele passende Hauptgerichte liegen in der Sammlung ... */
    val saved: Int,
    /** ... und so viele davon wurden schon gekocht. */
    val cooked: Int,
) {
    /** Wie viele Gerichte die Wahl hergibt - `null`, wo das Verzeichnis im Netz dahintersteht. */
    fun reach(choice: RecipeChoice): Int? = when (choice) {
        RecipeChoice.HAEUFIG_GEKOCHT -> cooked
        RecipeChoice.GESPEICHERT -> saved
        RecipeChoice.GEMISCHT, RecipeChoice.NEU -> null
    }

    /** Gibt es dafuer ueberhaupt etwas? */
    fun isAvailable(choice: RecipeChoice): Boolean = reach(choice) != 0

    /** Reicht die Wahl allein nicht fuer die ganze Woche? Dann wird aufgefuellt - und das soll dastehen. */
    fun isShort(choice: RecipeChoice): Boolean = reach(choice)?.let { it in 1..<meals } == true
}

/** Zaehlt nach, wie viele Wochenplaetze die eigene Sammlung fuellen kann. */
class GetPlanOfferUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val source: PlanCandidateSource,
    private val generator: PlanGenerator,
) {
    suspend operator fun invoke(): PlanOffer {
        val profile = profileRepository.profile.first()
        val usable = generator.usable(source.saved(), profile)
        return PlanOffer(
            meals = profile.mealsPerWeek,
            saved = usable.size,
            cooked = usable.count { it.recipe.wasCooked },
        )
    }
}

/**
 * Findet die Mahlzeiten des Plans, die nicht (mehr) zu den Vorlieben passen.
 *
 * Der Plan bleibt stehen, wenn sich die Vorlieben aendern - das Antippen einer Abneigung soll
 * einem nicht die Woche unter den Fuessen wegziehen. Nur: Wer "keine Pilze" waehlt und am
 * Mittwoch weiter das Pilzrisotto stehen hat, haelt den Filter fuer kaputt. Darum sagt die
 * Plan-Seite bei solchen Mahlzeiten, dass sie nicht mehr passen; tauschen kann man sie dort
 * mit einem Tipp.
 *
 * Was schon gekocht ist, wird nicht mehr beanstandet. Dasselbe gilt fuer Mahlzeiten, die man
 * selbst eingeplant hat, nicht: Der Hinweis stimmt auch dann, und er aendert nichts.
 */
class FindUnfittingMealsUseCase @Inject constructor(
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {
    suspend operator fun invoke(meals: List<PlanEntry>, profile: UserProfile): Set<PlanPlace> {
        val rules = CardRules.of(profile)
        if (!rules.filter.isActive && rules.kitchen.isEmpty()) return emptySet()

        // Ein Dutzend Rezepte einzuschaetzen, darf den Start der App nicht aufhalten.
        return withContext(dispatcher) {
            val open = meals.filterNot { it.isCooked }
            val unfitting = recipeRepository
                .getRecipes(open.map { it.recipeId })
                .filterNot { rules.allows(classifier.classify(it)) }
                .mapTo(mutableSetOf()) { it.id }
            open.filter { it.recipeId in unfitting }.mapTo(mutableSetOf()) { it.place }
        }
    }
}

/**
 * Tauscht eine Mahlzeit gegen ein anderes passendes Rezept.
 *
 * Das verworfene Rezept merkt sich der Plan: Es kommt in dieser Woche nicht wieder. Geht
 * der Vorrat an unverbrauchten Vorschlaegen zur Neige, wird aus dem Verzeichnis nachgeladen, was
 * fehlt - so findet das Ersetzen wirklich Neues, statt zwischen denselben paar Rezepten zu kreisen.
 */
class ReplaceMealUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val recipeRepository: RecipeRepository,
    private val source: PlanCandidateSource,
    private val classifier: RecipeClassifier,
    private val generator: PlanGenerator,
    private val persister: PlanPersister,
    private val memory: PlanMemory,
) {
    /**
     * `false`, wenn es keine Alternative gab.
     *
     * Bekam der Platz waehrend des Ladens ein anderes Gericht, weil jemand die Woche neu gebaut
     * hat, bleibt es dabei: Was getauscht werden sollte, ist ja weg.
     */
    suspend operator fun invoke(day: Weekday, slot: MealSlot, now: Long = System.currentTimeMillis()): Boolean {
        val place = PlanPlace(day, slot)
        val before = persister.exclusively { situationAt(place, now) } ?: return false
        val pool = poolFor(before)
        return persister.exclusively {
            val situation = situationAt(place, now)
            if (situation?.current?.recipe?.id == before.current.recipe.id) replace(situation, pool, now) else true
        }
    }

    /** Alles, was beim Tauschen zaehlt. Das Laden dauert, darum wird es danach noch einmal gelesen. */
    private class Situation(
        val profile: UserProfile,
        val draft: PlanDraft,
        val current: PlannedMeal,
        /** Was diese Woche nicht mehr kommen soll: Verworfenes, und das Gericht, das jetzt weicht. */
        val avoid: Set<String>,
        val cooked: RecentlyCooked,
    ) {
        /** Dazu, was schon im Plan steht. */
        val unavailable: Set<String> = avoid + draft.meals.map { it.candidate.key }
    }

    private suspend fun situationAt(place: PlanPlace, now: Long): Situation? {
        val profile = profileRepository.profile.first()
        val draft = currentDraft(profile)
        val current = draft.meals.firstOrNull { it.place == place } ?: return null
        return Situation(
            profile = profile,
            draft = draft,
            current = current,
            avoid = memory.rejected() + current.candidate.key,
            cooked = RecentlyCooked(memory.cooked(), now),
        )
    }

    private suspend fun poolFor(situation: Situation): List<PlanCandidate> {
        val profile = situation.profile
        val unavailable = situation.unavailable
        val cooked = situation.cooked
        return source.candidates(
            profile,
            FreshNeed(
                wanted = { own ->
                    // Kommt der Plan aus der eigenen Sammlung, genuegt ein freies Gericht daraus - auch eines
                    // von neulich. Erst wenn die Sammlung ausgeschoepft ist, wird geladen.
                    val ownIsEnough =
                        profile.recipeChoice.isOwn && generator.countUsable(own, profile, unavailable) > 0
                    val missing = CHOICES - generator.countUsable(own, profile, unavailable, cooked)
                    if (ownIsEnough) 0 else missing.coerceAtLeast(0)
                },
                isUnused = { generator.isUsable(it, profile, unavailable, cooked) },
                suffices = { generator.countUsable(it, profile, unavailable) > 0 },
            ),
        )
    }

    private suspend fun replace(situation: Situation, pool: List<PlanCandidate>, now: Long): Boolean {
        val place = situation.current.place
        val draft = situation.draft
        val replaced =
            generator.replace(draft, place, pool, situation.profile, situation.avoid, cooked = situation.cooked)
        if (replaced === draft) return false

        memory.reject(situation.current.candidate.key)
        val replacement = replaced.meals.first { it.place == place }
        persister.saveReplacement(replacement, replaced.basket)
        memory.notePlanned(listOf(replacement.candidate.key), now)
        return true
    }

    private suspend fun currentDraft(profile: UserProfile): PlanDraft {
        val meals = planRepository.currentPlan().mapNotNull { entry ->
            val recipe = recipeRepository.getRecipe(entry.recipeId) ?: return@mapNotNull null
            PlannedMeal(
                day = entry.day,
                slot = entry.slot,
                candidate = PlanCandidate(recipe, classifier.classify(recipe)),
                servings = entry.servings,
                cost = entry.cost,
            )
        }
        return PlanDraft(meals, basket = emptyList(), budget = profile.budget)
    }

    private companion object {
        /** So viele unverbrauchte Gerichte sollen zur Wahl stehen - gelost wird unter den besten vier. */
        const val CHOICES = 4
    }
}

/**
 * Rechnet den bestehenden Plan auf die geltenden Angaben um: Personenzahl, Preise und Rezepte.
 *
 * Die Gerichte bleiben, wo sie sind - nur Mengen, Kosten und der Einkauf folgen dem Profil.
 * Wer den Hauptladen wechselt oder fuer eine Person mehr kocht, soll das sofort sehen, ohne
 * dafuer die ganze Woche neu wuerfeln zu muessen. Was gekocht ist, bleibt gekocht, und was
 * eingekauft ist, bleibt abgehakt - ausser es reicht nicht mehr, weil mehr gebraucht wird.
 */
class AdjustPlanUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    private val generator: PlanGenerator,
    private val persister: PlanPersister,
) {
    /** `true`, wenn es einen Plan gab, der umgerechnet wurde. */
    suspend operator fun invoke(): Boolean = persister.exclusively {
        // Das Profil wird erst im Schutz der Sperre gelesen: Von zwei schnellen Aenderungen
        // hintereinander zaehlt die letzte, nicht die, deren Rechnung laenger dauert.
        val profile = profileRepository.profile.first()
        val persons = profile.persons

        val meals = planRepository.currentPlan().mapNotNull { entry ->
            val recipe = recipeRepository.getRecipe(entry.recipeId) ?: return@mapNotNull null
            PlannedMeal(
                day = entry.day,
                slot = entry.slot,
                candidate = PlanCandidate(recipe, classifier.classify(recipe)),
                servings = persons,
                cost = generator.mealCostOf(generator.scaledRecipe(recipe, persons), profile),
            )
        }
        if (meals.isEmpty()) return@exclusively false

        val basket = generator.basketFor(meals.map { it.candidate to it.cost }, persons, profile)
        persister.save(PlanDraft(meals, basket, profile.budget), keep = true)
        true
    }

    /** Dasselbe, nachdem sich das Rezept [recipeId] geaendert hat - sofern es im Plan steht. */
    suspend fun ifPlanned(recipeId: Long) {
        if (planRepository.currentPlan().any { it.recipeId == recipeId }) invoke()
    }
}

/** Wie mit einer vollen Woche umgegangen wird, wenn neue Gerichte in den Plan sollen. */
enum class PlanAddMode {
    /** Nur auf freie Plaetze - was nicht passt, bleibt draussen. */
    FREE_ONLY,

    /** Reichen die freien Plaetze nicht, weichen geplante Mahlzeiten, die noch nicht gekocht sind. */
    REPLACE_UNCOOKED,
}

/** Was aus den Gerichten wurde, die in den Plan sollten. */
data class PlanAddition(
    /** Auf freie Plaetze gelegt. */
    val added: Int = 0,
    /** An die Stelle einer geplanten, noch nicht gekochten Mahlzeit gesetzt. */
    val replaced: Int = 0,
    /** Standen schon im Plan. */
    val alreadyPlanned: Int = 0,
    /** Fanden keinen Platz. */
    val noRoom: List<Recipe> = emptyList(),
) {
    val placed: Int get() = added + replaced
}

/**
 * Nimmt Rezepte in den Wochenplan auf - etwa die Treffer einer gemeinsamen Runde.
 *
 * Sie kommen zuerst auf die freien Plaetze der Kochtage, dann auf irgendeinen freien Platz
 * der Woche - die Abende vor den Mittagen, und jeweils ab heute: Wer am Freitag etwas einplant,
 * will es nicht am vergangenen Montag sehen. Ist die Woche voll, bleibt der Rest draussen und kommt in [PlanAddition.noRoom]
 * zurueck: Ein Plan ersetzt nichts ungefragt. Erst mit [PlanAddMode.REPLACE_UNCOOKED] - also
 * nach einer Rueckfrage - weichen geplante Mahlzeiten, die noch nicht gekocht sind; zuerst
 * die ab heute, denn was vom Wochenanfang uebrig ist, kocht niemand mehr nach.
 */
class AddToPlanUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    private val generator: PlanGenerator,
    private val persister: PlanPersister,
) {
    private val meals = PlanMeals(classifier, generator)

    suspend operator fun invoke(
        recipes: List<Recipe>,
        mode: PlanAddMode = PlanAddMode.FREE_ONLY,
        today: Weekday = Weekday.today(),
    ): PlanAddition {
        if (recipes.isEmpty()) return PlanAddition()
        return persister.exclusively { add(recipes, mode, today) }
    }

    private suspend fun add(recipes: List<Recipe>, mode: PlanAddMode, today: Weekday): PlanAddition {
        val profile = profileRepository.profile.first()
        val planned = planRepository.currentPlan().mapNotNull { entry ->
            recipeRepository.getRecipe(entry.recipeId)?.let { entry to it }
        }
        val known = planned.mapTo(mutableSetOf()) { (_, recipe) -> PlanCandidate.keyOf(recipe) }

        // Was schon im Plan steht, kommt kein zweites Mal hinein.
        val fresh = recipes.filter { known.add(PlanCandidate.keyOf(it)) }
        val alreadyPlanned = recipes.size - fresh.size
        if (fresh.isEmpty()) return PlanAddition(alreadyPlanned = alreadyPlanned)

        fun daysUntil(day: Weekday) = (day.ordinal - today.ordinal + DAYS) % DAYS

        val occupied = planned.mapTo(mutableSetOf()) { (entry, _) -> entry.place }
        val everywhere = MealSlot.entries.flatMap { slot -> Weekday.entries.map { day -> PlanPlace(day, slot) } }
        val eveningsFromToday = compareBy<PlanPlace>({ it.slot != MealSlot.ABEND }, { daysUntil(it.day) })
        val free = listOf(generator.placesOf(profile), everywhere)
            .flatMap { it.sortedWith(eveningsFromToday) }
            .distinct()
            .filter { it !in occupied }

        // Wer weichen kann: noch nicht gekocht, die naechsten Tage zuerst.
        val replaceable = if (mode == PlanAddMode.REPLACE_UNCOOKED) {
            planned
                .map { (entry, _) -> entry }
                .filterNot { it.isCooked }
                .sortedWith(compareBy({ daysUntil(it.day) }, { it.slot.ordinal }))
                .map { it.place }
        } else {
            emptyList()
        }

        val onFree = fresh.take(free.size).zip(free)
        val onReplaced = fresh.drop(free.size).take(replaceable.size).zip(replaceable)
        val noRoom = fresh.drop(free.size + replaceable.size)
        if (onFree.isEmpty() &&
            onReplaced.isEmpty()
        ) {
            return PlanAddition(alreadyPlanned = alreadyPlanned, noRoom = noRoom)
        }

        val taken = onReplaced.mapTo(mutableSetOf()) { (_, place) -> place }
        val kept = planned
            .filterNot { (entry, _) -> entry.place in taken }
            .map { (entry, recipe) -> meals.kept(entry, recipe) }
        val added = (onFree + onReplaced).map { (recipe, place) -> meals.fresh(recipe, place, profile) }

        persister.save(meals.draft(kept + added, profile), keep = true)
        return PlanAddition(
            added = onFree.size,
            replaced = onReplaced.size,
            alreadyPlanned = alreadyPlanned,
            noRoom = noRoom,
        )
    }

    private companion object {
        const val DAYS = 7
    }
}

/** Ein Rezept und der Platz der Woche, auf den es soll. */
data class PlacedRecipe(
    val recipe: Recipe,
    val place: PlanPlace,
)

/**
 * Ersetzt den Wochenplan durch von Hand verteilte Gerichte - etwa die Treffer einer
 * gemeinsamen Runde, fuer die jemand "Woche ueberschreiben" gewaehlt hat.
 *
 * Anders als bei [AddToPlanUseCase] sucht hier niemand nach freien Plaetzen und fragt nach:
 * Wer die Woche ueberschreibt, hat gesagt, was an welchem Tag auf den Tisch kommt, und dass
 * der bisherige Plan dafuer weicht - auch das, was schon gekocht ist. Der Einkauf wird neu
 * gerechnet; was schon abgehakt war und weiterhin reicht, bleibt abgehakt. Was von der Liste
 * genommen war, steht wieder offen da - siehe [PlanPersister.save].
 *
 * Mit [keepOthers] bleibt stehen, was sonst im Plan ist. Das braucht der zweite Anlauf: Liess
 * sich ein Rezept beim Ueberschreiben nicht laden, kommt es spaeter allein auf seinen Platz -
 * die Woche soll dabei nicht noch einmal leer geraeumt werden.
 */
class OverwritePlanUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val recipeRepository: RecipeRepository,
    private val classifier: RecipeClassifier,
    private val generator: PlanGenerator,
    private val persister: PlanPersister,
) {
    private val meals = PlanMeals(classifier, generator)

    /** Gibt zurueck, wie viele Gerichte damit neu im Plan stehen. */
    suspend operator fun invoke(dishes: List<PlacedRecipe>, keepOthers: Boolean = false): Int {
        // Ein Platz traegt ein Gericht, und ein Gericht steht nur einmal in der Woche.
        val wanted = dishes.distinctBy { it.place }.distinctBy { PlanCandidate.keyOf(it.recipe) }
        if (wanted.isEmpty()) return 0
        return persister.exclusively { overwrite(wanted, keepOthers) }
    }

    private suspend fun overwrite(wanted: List<PlacedRecipe>, keepOthers: Boolean): Int {
        val profile = profileRepository.profile.first()
        val kept = if (keepOthers) {
            val taken = wanted.mapTo(mutableSetOf()) { it.place }
            val moving = wanted.mapTo(mutableSetOf()) { PlanCandidate.keyOf(it.recipe) }
            planRepository.currentPlan().mapNotNull { entry ->
                val recipe = recipeRepository.getRecipe(entry.recipeId) ?: return@mapNotNull null
                // Der Platz wird neu belegt - oder das Gericht zieht auf seinen neuen Platz um.
                val gone = entry.place in taken || PlanCandidate.keyOf(recipe) in moving
                if (gone) null else meals.kept(entry, recipe)
            }
        } else {
            emptyList()
        }
        val fresh = wanted.map { (recipe, place) -> meals.fresh(recipe, place, profile) }

        persister.save(meals.draft(kept + fresh, profile), keep = true, newWeek = !keepOthers)
        return fresh.size
    }
}

/**
 * Was die Anwendungsfaelle teilen, die Gerichte von aussen in den Plan bringen: aus einem
 * Rezept eine Mahlzeit fuer den Haushalt machen, und aus den Mahlzeiten Plan und Einkauf.
 */
private class PlanMeals(
    private val classifier: RecipeClassifier,
    private val generator: PlanGenerator,
) {
    /** Eine Mahlzeit, die schon im Plan steht - mit den Portionen und Kosten, die dort gelten. */
    fun kept(entry: PlanEntry, recipe: Recipe) = PlannedMeal(
        day = entry.day,
        slot = entry.slot,
        candidate = PlanCandidate(recipe, classifier.classify(recipe)),
        servings = entry.servings,
        cost = entry.cost,
    )

    /** Eine neue Mahlzeit - gerechnet fuer so viele Personen, wie im Haushalt essen. */
    fun fresh(recipe: Recipe, place: PlanPlace, profile: UserProfile): PlannedMeal {
        val scaled = generator.scaledRecipe(recipe, profile.persons)
        return PlannedMeal(
            day = place.day,
            slot = place.slot,
            candidate = PlanCandidate(recipe, classifier.classify(recipe)),
            servings = profile.persons,
            cost = generator.mealCostOf(scaled, profile),
        )
    }

    fun draft(meals: List<PlannedMeal>, profile: UserProfile): PlanDraft {
        val sorted = meals.sortedWith(compareBy({ it.day.ordinal }, { it.slot.ordinal }))
        val basket = generator.basketFor(sorted.map { it.candidate to it.cost }, profile.persons, profile)
        return PlanDraft(sorted, basket, profile.budget)
    }
}
