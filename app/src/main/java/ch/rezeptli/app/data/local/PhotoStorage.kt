package ch.rezeptli.app.data.local

import android.content.Context
import android.net.Uri
import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.archive.PhotoFiles
import ch.rezeptli.app.domain.archive.StorageFullException
import ch.rezeptli.app.domain.archive.StoredPhoto
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Legt Rezeptfotos im privaten Speicher der App ab.
 *
 * Das ausgewaehlte Bild wird bewusst kopiert statt nur referenziert: Eine URI aus dem
 * Fotopicker gilt nur fuer die laufende Sitzung, und ein geloeschtes Original wuerde das
 * Rezept sonst ohne Bild zuruecklassen. Die Kopie liegt ausserdem im App-Sandbox-Speicher
 * und verlaesst das Geraet nicht.
 */
@Singleton
class PhotoStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shrinker: PhotoShrinker,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : PhotoFiles {
    private val photoDirectory: File
        get() = File(context.filesDir, PHOTO_DIRECTORY).apply { mkdirs() }

    /**
     * Legt das Bild hinter [source] verkleinert im App-Speicher ab und liefert die URI der Kopie,
     * oder `null`, wenn das Bild nicht gelesen werden konnte.
     */
    suspend fun savePhoto(source: Uri): String? = withContext(ioDispatcher) {
        val stored = runCatching {
            context.contentResolver.openInputStream(source)?.use { store(it, MAX_PICKED_BYTES) }
        }.getOrNull()
        // Ist inzwischen niemand mehr da, der das Foto haben will, bleibt es nicht liegen.
        if (stored != null && !isActive) {
            delete(stored)
            null
        } else {
            stored
        }
    }

    /** Loescht eine zuvor gespeicherte Kopie. Fremde URIs werden ignoriert. */
    suspend fun deletePhoto(photoUri: String?) = withContext(ioDispatcher) {
        if (photoUri.isNullOrBlank()) return@withContext
        delete(photoUri)
    }

    /**
     * Haelt ein Foto, das noch zu keinem Rezept gehoert, fuer einen weiteren Tag fest - so lange laesst der
     * Hausputz der App es liegen. `false`, wenn es die Datei nicht mehr gibt.
     */
    suspend fun keep(photoUri: String): Boolean = withContext(ioDispatcher) {
        ownFile(photoUri)?.also { it.setLastModified(System.currentTimeMillis()) } != null
    }

    /** Die Datei hinter [photoUri] - aber nur, wenn sie wirklich im Fotoordner der App liegt. */
    private fun ownFile(photoUri: String): File? =
        runCatching { Uri.parse(photoUri).path?.let(::File) }
            .getOrNull()
            ?.takeIf { it.parentFile?.name == PHOTO_DIRECTORY && it.exists() }

    /**
     * Legt das Bild aus [input] ab: erst daneben, dann verkleinert an seinen Platz. So steht im Fotoordner
     * nie ein halbes Bild, auch wenn mittendrin der Speicher voll ist. `null`, wenn es zu gross ist.
     */
    private fun store(input: InputStream, maxBytes: Long): String? {
        val raw = writing { File.createTempFile("foto", null, context.cacheDir) }
        val target = File(photoDirectory, "${UUID.randomUUID()}.jpg")
        var isStored = false
        try {
            if (!copy(input, raw, maxBytes)) return null
            writing {
                if (!shrinker.shrink(raw, target)) {
                    // Dieses Telefon kann das Bild nicht lesen, ein neueres vielleicht schon.
                    if (raw.length() > MAX_UNREADABLE_BYTES) return null
                    raw.copyTo(target, overwrite = true)
                }
            }
            isStored = true
            return Uri.fromFile(target).toString()
        } finally {
            raw.delete()
            if (!isStored) target.delete()
        }
    }

    /** `false`, wenn nichts ankommt oder mehr als [maxBytes] - dann wird abgebrochen, bevor der Speicher volllaeuft. */
    private fun copy(input: InputStream, target: File, maxBytes: Long): Boolean {
        var written = 0L
        writing { target.outputStream() }.use { output ->
            val buffer = ByteArray(COPY_BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                if (written > maxBytes) return false
                writing { output.write(buffer, 0, read) }
            }
        }
        return written > 0L
    }

    /** Ein Fehler beim Schreiben heisst hier immer dasselbe - ein Fehler beim Lesen dagegen nicht. */
    private inline fun <T> writing(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw StorageFullException(e)
    }

    // Fuer den Export und Import der Sammlung. Diese hier wechseln nicht selbst auf einen
    // Hintergrund-Thread - wer sie ruft, liest oder schreibt ohnehin gerade eine Datei.

    override fun sizeOf(photoUri: String): Long = ownFile(photoUri)?.length() ?: 0L

    override fun open(photoUri: String, maxBytes: Long): InputStream? = runCatching {
        val photo = ownFile(photoUri) ?: return null
        if (photo.length() <= maxBytes) return photo.inputStream()
        // Von frueher, als Fotos in voller Groesse abgelegt wurden. Die verkleinerte Fassung braucht nur, wer
        // sie gerade liest: Android behaelt eine geloeschte Datei, solange sie noch offen ist.
        val small = File.createTempFile("foto", null, context.cacheDir)
        try {
            if (shrinker.shrink(photo, small) && small.length() <= maxBytes) small.inputStream() else null
        } finally {
            small.delete()
        }
    }.getOrNull()

    override fun save(input: InputStream, maxBytes: Long): String? = store(input, maxBytes)

    override fun all(): List<StoredPhoto> = photoDirectory
        .listFiles()
        .orEmpty()
        .filter { it.isFile }
        .map { StoredPhoto(uri = Uri.fromFile(it).toString(), storedAt = it.lastModified()) }

    /** Steht als Datum an einer leeren Datei - fuer eine einzige Zahl braucht es keine Einstellungsdatei. */
    override var tidiedAt: Long
        get() = tidyMarker.lastModified()
        set(value) {
            runCatching {
                tidyMarker.createNewFile()
                tidyMarker.setLastModified(value)
            }
        }

    private val tidyMarker: File get() = File(context.noBackupFilesDir, "fotos-aufgeraeumt")

    override fun delete(photoUri: String) {
        runCatching { ownFile(photoUri)?.delete() }
    }

    private companion object {
        const val PHOTO_DIRECTORY = "recipe-photos"
        const val COPY_BUFFER = 16 * 1024

        /** Selbst die Rohdatei einer guten Kamera ist kleiner. */
        const val MAX_PICKED_BYTES = 200L * 1024 * 1024
        const val MAX_UNREADABLE_BYTES = 25L * 1024 * 1024
    }
}
