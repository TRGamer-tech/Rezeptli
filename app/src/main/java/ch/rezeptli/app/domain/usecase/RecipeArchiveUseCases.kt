package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.archive.ArchiveError
import ch.rezeptli.app.domain.archive.ArchiveException
import ch.rezeptli.app.domain.archive.ArchivedPreferences
import ch.rezeptli.app.domain.archive.DocumentAccess
import ch.rezeptli.app.domain.archive.PhotoFiles
import ch.rezeptli.app.domain.archive.RecipeArchiveReader
import ch.rezeptli.app.domain.archive.RecipeArchiveWriter
import ch.rezeptli.app.domain.archive.ownPhoto
import ch.rezeptli.app.domain.deck.TitleKey
import ch.rezeptli.app.domain.deck.UrlKey
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.plan.AdjustPlanUseCase
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.domain.repository.UserProfileRepository
import ch.rezeptli.app.domain.settings.AppearanceRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ExportResult {
    data class Done(
        val recipes: Int,
        val photos: Int,
        /** Stehen auch die Vorlieben in der Datei? */
        val preferences: Boolean = false,
        /** So viele eigene Fotos fehlen in der Datei. */
        val missingPhotos: Int = 0,
    ) : ExportResult

    /** Die Sammlung ist leer und die Vorlieben sollten nicht mit - es gibt nichts zu sichern. */
    data object Nothing : ExportResult

    /** Die Datei liess sich nicht schreiben. */
    data object Failed : ExportResult
}

sealed interface ImportResult {
    /**
     * [skipped] gab es schon - sie wurden nicht ein zweites Mal angelegt.
     *
     * [preferences] sind die Vorlieben aus der Datei, sofern sie von den jetzigen abweichen.
     * Uebernommen sind sie damit noch nicht: Das entscheidet die Person, siehe
     * [ApplyPreferencesUseCase].
     *
     * [restoredPhotos] Rezepte gab es schon, aber ihr Foto fehlte auf dem Telefon. Es ist wieder da.
     */
    data class Done(
        val imported: Int,
        val skipped: Int,
        val preferences: ArchivedPreferences? = null,
        val restoredPhotos: Int = 0,
    ) : ImportResult

    data class Failed(
        val reason: ArchiveError,
    ) : ImportResult
}

/**
 * Schreibt die ganze Sammlung in eine Datei, die die Person gewaehlt hat.
 *
 * Mit gehen die Rezepte aus "Meine Rezepte" samt eigenen Fotos und - wenn gewuenscht - die
 * Vorlieben: Wer das Telefon wechselt, soll nicht alle Fragen der Einrichtung noch einmal
 * beantworten muessen. Nicht mit gehen der Wochenplan und die Einkaufsliste - das ist der
 * Stand einer Woche auf einem Telefon, keine Sammlung.
 *
 * Die Vorlieben lassen sich weglassen: Wer die Datei jemandem gibt, will vielleicht seine
 * Rezepte teilen, aber nicht, was er nicht vertraegt.
 *
 * Der Export laeuft zu Ende, auch wenn der Bildschirm dabei zugeht. Sonst laege an der gewaehlten Stelle
 * eine leere Datei, die aussieht wie eine Sicherung.
 */
class ExportRecipesUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val photos: PhotoFiles,
    private val documents: DocumentAccess,
    private val writer: RecipeArchiveWriter,
    private val profileRepository: UserProfileRepository,
    private val appearanceRepository: AppearanceRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend operator fun invoke(
        target: String,
        includePreferences: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ): ExportResult =
        withContext(io + NonCancellable) {
            val recipes = repository
                .getRecipes(repository.getFilteredRecipeIds(RecipeFilter()))
                .sortedBy { it.title.lowercase() }
            val preferences = if (includePreferences) currentPreferences() else null
            if (recipes.isEmpty() && preferences == null) {
                // Der Dateidialog hat die Datei schon angelegt - leer soll sie nicht liegen bleiben.
                documents.discard(target)
                return@withContext ExportResult.Nothing
            }

            try {
                val out = documents.openForWriting(target) ?: return@withContext ExportResult.Failed
                val summary = writer.write(out, recipes, now, photos, preferences)
                ExportResult.Done(
                    recipes = summary.recipes,
                    photos = summary.photos,
                    preferences = preferences != null,
                    missingPhotos = summary.leftOut,
                )
            } catch (_: IOException) {
                // Speicher voll, Karte entfernt: Eine halbe Datei waere schlimmer als keine -
                // sie saehe aus wie eine Sicherung und waere keine.
                documents.discard(target)
                ExportResult.Failed
            }
        }

    private suspend fun currentPreferences() = ArchivedPreferences(
        profile = profileRepository.profile.first(),
        theme = appearanceRepository.theme.first(),
        reduceMotion = appearanceRepository.reduceMotion.first(),
    )
}

/**
 * Liest Rezepte aus einer Exportdatei in die Sammlung.
 *
 * Es kommt nur dazu, was noch fehlt: Ein Rezept mit derselben Quelle, oder ein selbst
 * erfasstes mit demselben Titel und denselben Zutaten, gibt es schon und wird uebergangen.
 * So laesst sich dieselbe Datei gefahrlos zweimal einlesen - und bestehende Rezepte, die
 * seither bearbeitet wurden, werden nicht ueberschrieben.
 *
 * Stehen in der Datei auch Vorlieben, werden sie hier nur gemeldet, nicht uebernommen. Die
 * Datei kann von jemand anderem stammen - und wer keine Nuesse vertraegt, soll diese Angabe
 * nicht verlieren, weil er ein paar Rezepte einliest.
 *
 * Das Einlesen laeuft zu Ende, auch wenn der Bildschirm dabei zugeht. Frueher brach "Zurueck" es ab, und
 * zwar nachdem alle Fotos schon abgelegt waren: Uebrig blieben hunderte Bilder und kein einziges Rezept.
 */
@Singleton
class ImportRecipesUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val photos: PhotoFiles,
    private val documents: DocumentAccess,
    private val reader: RecipeArchiveReader,
    private val profileRepository: UserProfileRepository,
    private val appearanceRepository: AppearanceRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /**
     * Immer nur eine Datei aufs Mal: Wer waehrend des Einlesens hinausgeht und es gleich noch einmal
     * anstoesst, bekaeme sonst jedes Rezept doppelt.
     */
    private val lock = Mutex()

    suspend operator fun invoke(source: String): ImportResult = withContext(io + NonCancellable) {
        lock.withLock { import(source) }
    }

    private suspend fun import(source: String): ImportResult {
        val archive = try {
            val input = documents.openForReading(source) ?: return ImportResult.Failed(ArchiveError.UNREADABLE)
            input.use { reader.read(it, photos) }
        } catch (e: ArchiveException) {
            return ImportResult.Failed(e.error)
        } catch (_: IOException) {
            return ImportResult.Failed(ArchiveError.UNREADABLE)
        }
        // Eine Datei nur mit Vorlieben ist in Ordnung - leer ist sie erst ohne beides.
        if (archive.recipes.isEmpty() && archive.preferences == null) return ImportResult.Failed(ArchiveError.EMPTY)

        // Die Fotos liegen schon auf dem Telefon, gehoeren aber noch keinem Rezept. Was am Ende uebrig ist -
        // weil es das Rezept schon gab oder weil etwas schiefging -, verschwindet wieder.
        val unclaimed = archive.recipes.mapNotNullTo(mutableSetOf()) { it.ownPhoto() }
        try {
            val done = merge(archive.recipes) { saved -> saved.ownPhoto()?.let(unclaimed::remove) }
            return done.copy(preferences = archive.preferences?.takeIf { differsFromCurrent(it) })
        } finally {
            unclaimed.forEach(photos::delete)
        }
    }

    /** Legt an, was fehlt. [onSaved] meldet jedes Rezept, das jetzt so gespeichert ist. */
    private suspend fun merge(recipes: List<Recipe>, onSaved: (Recipe) -> Unit): ImportResult.Done {
        val known = repository
            .getRecipes(repository.getFilteredRecipeIds(RecipeFilter()))
            .associateByTo(mutableMapOf(), ::keyOf)

        // Was nur im Wochenplan steht, erkennt man ebenfalls an der Adresse. Nachgesehen wird einmal
        // fuer alle: Jedes Rezept einzeln nachzuschlagen hiess, die Sammlung jedes Mal neu zu lesen.
        val stored = repository.findIdsBySourceUrl(recipes.mapNotNull { it.sourceUrl })

        var imported = 0
        var skipped = 0
        var restoredPhotos = 0
        recipes.forEach { recipe ->
            val existing = known[keyOf(recipe)]
            val address = recipe.sourceUrl
            val planned = if (existing != null || address == null) null else stored[address]

            val saved = when {
                existing != null -> {
                    skipped += 1
                    // Das Rezept bleibt, wie es ist. Fehlt aber die Datei seines Fotos - Androids eigene Sicherung
                    // nimmt Fotos nicht mit -, ist das hier die Gelegenheit, es zurueckzubekommen.
                    if (recipe.ownPhoto() == null || !existing.lostItsPhoto()) return@forEach
                    restoredPhotos += 1
                    existing.copy(photoUri = recipe.photoUri)
                }

                planned != null -> {
                    imported += 1
                    recipe.inPlaceOf(planned)
                }

                else -> {
                    imported += 1
                    recipe.copy(id = 0L, inCollection = true)
                }
            }
            val id = repository.saveRecipe(saved)
            onSaved(saved)
            known[keyOf(saved)] = saved.copy(id = id)
        }
        return ImportResult.Done(imported = imported, skipped = skipped, restoredPhotos = restoredPhotos)
    }

    /**
     * Das Rezept steht bisher nur im Wochenplan, so wie die Webseite es nennt. Die Fassung aus der Datei ist
     * die eigene, mit Notizen, Foto und Schlagworten - sie tritt an dessen Stelle. Die Nummer bleibt, denn
     * auf sie verweist der Plan, und gekocht ist gekocht, egal wo es vermerkt wurde.
     */
    private suspend fun Recipe.inPlaceOf(id: Long): Recipe {
        val planned = repository.getRecipe(id)
        return copy(
            id = id,
            inCollection = true,
            lastCookedAt = listOfNotNull(lastCookedAt, planned?.lastCookedAt).maxOrNull(),
            cookCount = maxOf(cookCount, planned?.cookCount ?: 0),
        )
    }

    private fun Recipe.lostItsPhoto(): Boolean = ownPhoto()?.let { photos.sizeOf(it) == 0L } ?: false

    /** Gleichen die Vorlieben der Datei den jetzigen, gibt es nichts zu fragen. */
    private suspend fun differsFromCurrent(offered: ArchivedPreferences): Boolean {
        val current = profileRepository.profile.first()
        val sameProfile = offered.profile.copy(onboardingCompleted = current.onboardingCompleted) == current
        val sameTheme = offered.theme == null || offered.theme == appearanceRepository.theme.first()
        val sameMotion =
            offered.reduceMotion == null || offered.reduceMotion == appearanceRepository.reduceMotion.first()
        return !(sameProfile && sameTheme && sameMotion)
    }

    /**
     * Woran ein Rezept wiedererkannt wird: an seiner Adresse - oder, wenn es selbst erfasst ist, an Titel und
     * Zutaten, ohne Gross und Klein.
     */
    private fun keyOf(recipe: Recipe): String {
        recipe.sourceUrl?.let { return UrlKey.of(it) }
        val ingredients = recipe.ingredients.map { it.name.trim().lowercase() }.sorted()
        return (listOf(TitleKey.of(recipe.title)) + ingredients).joinToString("\u0000", prefix = "\u0000")
    }
}

/**
 * Uebernimmt die Vorlieben aus einer Exportdatei - erst, wenn die Person es ausdruecklich will.
 *
 * Sie ersetzen die jetzigen ganz: Ein halb uebernommenes Profil (ihre Unvertraeglichkeiten,
 * meine Abneigungen) waere weder das eine noch das andere. Ob die Einrichtung schon gelaufen
 * ist, bleibt eine Sache dieses Telefons. Danach folgt der bestehende Wochenplan den neuen
 * Angaben, so wie nach einer Aenderung auf der Vorlieben-Seite: Mengen und Preise passen
 * sich an, die Gerichte bleiben.
 */
class ApplyPreferencesUseCase @Inject constructor(
    private val profileRepository: UserProfileRepository,
    private val appearanceRepository: AppearanceRepository,
    private val adjustPlan: AdjustPlanUseCase,
) {
    suspend operator fun invoke(preferences: ArchivedPreferences) {
        profileRepository.update { current ->
            preferences.profile.copy(onboardingCompleted = current.onboardingCompleted)
        }
        preferences.theme?.let { appearanceRepository.setTheme(it) }
        preferences.reduceMotion?.let { appearanceRepository.setReduceMotion(it) }
        adjustPlan()
    }
}
