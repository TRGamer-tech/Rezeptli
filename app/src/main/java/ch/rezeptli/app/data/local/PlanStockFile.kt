package ch.rezeptli.app.data.local

import android.content.Context
import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.archive.ArchivedRecipe
import ch.rezeptli.app.domain.archive.RecipeArchive
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.plan.PlanStock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Legt den Vorrat des Wochenplans als Datei im Cache-Verzeichnis ab - im Format der Exportdatei.
 *
 * Der Cache ist der richtige Ort: Es sind Kopien fremder Seiten, die sich jederzeit neu holen
 * lassen. Android darf sie loeschen, und in der Sicherung des Telefons haben sie nichts verloren.
 * Darum ist auch kein Fehler hier der Rede wert - ohne Vorrat dauert der naechste Plan laenger.
 */
@Singleton
class PlanStockFile(
    private val directory: () -> File,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Long,
) : PlanStock {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ) : this({ context.cacheDir }, ioDispatcher, System::currentTimeMillis)

    override suspend fun read(): List<Recipe> = withContext(ioDispatcher) {
        runCatching {
            val file = File(directory(), NAME)
            if (!file.exists() || now() - file.lastModified() > MAX_AGE_MS) {
                emptyList()
            } else {
                RecipeArchive.decode(file.readText()).recipes.map { it.recipe.copy(photoUri = it.photo) }
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun write(recipes: List<Recipe>): Unit = withContext(ioDispatcher) {
        runCatching {
            val text = RecipeArchive.encode(recipes.map { ArchivedRecipe(it, it.photoUri) }, exportedAt = now())
            // Erst daneben schreiben, dann umbenennen: Bricht es ab, bleibt der alte Vorrat ganz.
            val fresh = File(directory(), "$NAME.neu")
            fresh.writeText(text)
            if (!fresh.renameTo(File(directory(), NAME))) fresh.delete()
        }
    }

    private companion object {
        const val NAME = "plan-vorrat.json"

        /** Rezepte aendern sich selten, aber nach einer Woche darf man wieder nachsehen. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1_000
    }
}
