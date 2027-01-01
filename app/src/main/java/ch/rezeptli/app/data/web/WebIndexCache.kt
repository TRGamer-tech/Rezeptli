package ch.rezeptli.app.data.web

import android.content.Context
import ch.rezeptli.app.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Legt das Rezeptverzeichnis einer Quelle im Cache-Verzeichnis der App ab.
 *
 * Ein Verzeichnis umfasst je nach Quelle mehrere zehntausend Eintraege. Es einmal pro
 * Woche zu laden statt bei jeder Suche schont Datenvolumen und die Server der Anbieter.
 * Der Ablageort ist bewusst der Cache: Android darf ihn jederzeit leeren, und dann wird
 * er einfach neu geholt.
 */
@Singleton
class WebIndexCache @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : WebIndexStore {
    private val directory: File
        get() = File(context.cacheDir, DIRECTORY).apply { mkdirs() }

    private fun fileFor(sourceId: String) = File(directory, "$sourceId.tsv")

    override suspend fun read(sourceId: String): List<SitemapEntry>? = withContext(ioDispatcher) {
        entriesIn(fileFor(sourceId), maxAgeMs = MAX_AGE_MS)
    }

    override suspend fun readExpired(sourceId: String): List<SitemapEntry>? = withContext(ioDispatcher) {
        val file = fileFor(sourceId)
        entriesIn(file, maxAgeMs = MAX_EXPIRED_AGE_MS)?.also {
            // Sie gilt noch einmal eine Stunde. Sonst ginge jedem Suchwort derselbe vergebliche
            // Abruf voraus, solange das Verzeichnis nicht zu erreichen ist.
            file.setLastModified(System.currentTimeMillis() - MAX_AGE_MS + RETRY_MS)
        }
    }

    /** Die Eintraege der Datei - oder `null`, wenn sie fehlt, zu alt oder leer ist. */
    private fun entriesIn(file: File, maxAgeMs: Long): List<SitemapEntry>? {
        if (!file.exists()) return null
        if (System.currentTimeMillis() - file.lastModified() > maxAgeMs) return null

        return runCatching {
            file.useLines { lines ->
                lines
                    .mapNotNull { line ->
                        val parts = line.split('\t')
                        // Zwei Spalten sind das alte Format ohne Bild - es bleibt lesbar.
                        if (parts.size >= 2) {
                            SitemapEntry(
                                url = parts[0],
                                title = parts[1],
                                imageUrl = parts.getOrNull(2)?.takeIf { it.isNotBlank() },
                            )
                        } else {
                            null
                        }
                    }.toList()
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Schreibt zuerst daneben und tauscht dann aus.
     *
     * Direkt in die Datei geschrieben, war sie einen Moment lang leer und dann halb voll. Wer
     * gerade suchte, fand entsprechend wenig - und wurde die App dabei beendet oder war der
     * Speicher voll, galt der Stumpf eine Woche lang als das ganze Verzeichnis.
     */
    override suspend fun write(sourceId: String, entries: List<SitemapEntry>) = withContext(ioDispatcher) {
        val file = fileFor(sourceId)
        val fresh = File(directory, "$sourceId.neu")
        try {
            fresh.bufferedWriter().use { writer ->
                entries.forEach { writer.appendLine("${it.url}\t${it.title}\t${it.imageUrl.orEmpty()}") }
            }
            Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // Ohne Zwischenspeicher geht es auch - dann wird beim naechsten Mal neu geladen.
            fresh.delete()
        }
        Unit
    }

    suspend fun clear() = withContext(ioDispatcher) {
        runCatching { directory.deleteRecursively() }
        Unit
    }

    private companion object {
        const val DIRECTORY = "web-index"
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1_000

        /** So lange taugt ein abgelaufenes Verzeichnis noch als Notbehelf. */
        const val MAX_EXPIRED_AGE_MS = 30L * 24 * 60 * 60 * 1_000
        const val RETRY_MS = 60L * 60 * 1_000
    }
}
