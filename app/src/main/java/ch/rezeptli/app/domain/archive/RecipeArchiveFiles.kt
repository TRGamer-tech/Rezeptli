package ch.rezeptli.app.domain.archive

import ch.rezeptli.app.domain.model.Recipe
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/** Was beim Schreiben einer Exportdatei herauskam. */
data class ArchiveSummary(
    val recipes: Int,
    val photos: Int,
    /** So viele eigene Fotos fehlen in der Datei - weil sie sich nicht lesen oder nicht verkleinern liessen. */
    val leftOut: Int = 0,
)

/**
 * Wie gross die Fotos in einer neuen Exportdatei hoechstens sind: eines allein und alle zusammen.
 *
 * Mehr nimmt das Einlesen nicht an, auch nicht in aelteren Versionen der App. Die eigene Sicherung muss
 * sich daran halten - sonst ist sie keine: Ein einziges Foto mit 30 Megabyte genuegte, und die ganze
 * Datei liess sich nie mehr einlesen.
 */
data class PhotoLimits(
    val single: Long = 25L * 1024 * 1024 - 1,
    val total: Long = 2L * 1024 * 1024 * 1024,
    /** Haben nicht alle Fotos zusammen Platz, geht jedes verkleinert mit, das groesser ist als das. */
    val compact: Long = 1_500_000L,
)

/** Was aus einer Exportdatei gelesen wurde - die Fotos der Rezepte sind dann schon abgelegt. */
data class ReadArchive(
    val recipes: List<Recipe>,
    /** Die Vorlieben aus der Datei - `null`, wenn sie ohne geschrieben wurde. */
    val preferences: ArchivedPreferences? = null,
)

/** Schreibt die Sammlung als eine Datei: ein ZIP mit den Fotos und `rezepte.json`. */
class RecipeArchiveWriter internal constructor(private val limits: PhotoLimits) {
    @Inject
    constructor() : this(PhotoLimits())

    /**
     * Schreibt [recipes] und, wenn gewuenscht, die [preferences] nach [out] und schliesst [out].
     *
     * Eigene Fotos wandern als Dateien ins Archiv. Fotos, die im Netz liegen (bei Rezepten aus
     * dem Web), bleiben eine Adresse - sie mitzunehmen hiesse, fremde Bilder zu kopieren.
     * Laesst sich ein Foto nicht lesen, geht das Rezept ohne Foto mit, statt den Export zu kippen.
     *
     * Aeltere Versionen der App haben Fotos in voller Groesse abgelegt. Was die [limits] sprengt, geht
     * verkleinert mit.
     */
    fun write(
        out: OutputStream,
        recipes: List<Recipe>,
        exportedAt: Long,
        photos: PhotoFiles,
        preferences: ArchivedPreferences? = null,
    ): ArchiveSummary {
        val own = recipes.mapNotNull { it.ownPhoto() }
        val isCrowded = own.sumOf(photos::sizeOf) > limits.total
        var photoCount = 0
        var photoBytes = 0L
        ZipOutputStream(out.buffered()).use { zip ->
            // Ein Foto ist schon gepackt. Es noch einmal zu packen macht es nicht kleiner, dauert aber zwanzigmal
            // so lange, wie es einfach hineinzulegen.
            //
            // Das gilt dann fuer die ganze Datei, auch fuer den Text: Wechselt die Stufe mittendrin, verschlucken
            // Android 11 und 12 den Anfang des naechsten Eintrags - ohne Fehler, und die Sicherung liesse sich
            // nicht mehr einlesen.
            if (own.isNotEmpty()) zip.setLevel(Deflater.NO_COMPRESSION)
            val archived = recipes.mapIndexed { index, recipe ->
                val photo = recipe.ownPhoto() ?: return@mapIndexed ArchivedRecipe(recipe, recipe.webPhoto())
                val left = minOf(limits.single, limits.total - photoBytes)
                val input = (if (isCrowded) photos.open(photo, minOf(limits.compact, left)) else null)
                    ?: photos.open(photo, left)
                val name = input?.use {
                    val entry = "${RecipeArchive.PHOTO_FOLDER}${index + 1}.jpg"
                    zip.putNextEntry(ZipEntry(entry))
                    photoBytes += it.copyTo(zip)
                    zip.closeEntry()
                    photoCount += 1
                    entry
                }
                ArchivedRecipe(recipe, name)
            }
            // Der Text kommt zuletzt: Erst jetzt steht fest, welche Fotos wirklich dabei sind.
            zip.putNextEntry(ZipEntry(RecipeArchive.JSON_ENTRY))
            zip.write(RecipeArchive.encode(archived, exportedAt, preferences).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return ArchiveSummary(recipes = recipes.size, photos = photoCount, leftOut = own.size - photoCount)
    }

    private fun Recipe.webPhoto(): String? = photoUri?.takeIf(RecipeArchive::isWebAddress)
}

/** Das Foto eines Rezepts, sofern es auf dem Telefon liegt - im Unterschied zu einer Adresse im Netz. */
internal fun Recipe.ownPhoto(): String? = photoUri?.takeIf { it.isNotBlank() && !RecipeArchive.isWebAddress(it) }

/**
 * Liest eine Exportdatei.
 *
 * Die Datei kann von irgendwoher kommen. Deshalb gilt: Namen aus dem Archiv werden nie als
 * Pfad benutzt (Fotos bekommen beim Ablegen einen neuen Namen), alles hat eine Obergrenze,
 * und als Foto zaehlt nur, was wie ein Bild anfaengt.
 */
class RecipeArchiveReader internal constructor(private val maxPhotoBytes: Long) {
    @Inject
    constructor() : this(MAX_PHOTO_BYTES)

    /**
     * Liefert, was in [input] steht - die Fotos der Rezepte sind dann schon ueber [photos] abgelegt.
     *
     * Wirft [ArchiveException], wenn die Datei keine Exportdatei ist. Was bis dahin an Fotos
     * abgelegt wurde, ist dann wieder weggeraeumt.
     */
    fun read(input: InputStream, photos: PhotoFiles): ReadArchive {
        val buffered = BufferedInputStream(input)
        buffered.mark(ZIP_MAGIC.size)
        val start = ByteArray(ZIP_MAGIC.size)
        val count = buffered.readFully(start)
        buffered.reset()

        // Auch die blosse Textdatei wird angenommen: Wer das Archiv ausgepackt hat, soll die
        // Rezepte trotzdem einlesen koennen - dann eben ohne die eigenen Fotos.
        if (count < ZIP_MAGIC.size || !start.contentEquals(ZIP_MAGIC)) {
            val content = RecipeArchive.decode(buffered.readText(MAX_JSON_BYTES))
            return ReadArchive(content.recipes.map { it.withPhoto(emptyMap()) }, content.preferences)
        }

        val saved = mutableMapOf<String, String>()
        var isComplete = false
        try {
            var text: String? = null
            var photoBytes = 0L
            var otherBytes = 0L
            ZipInputStream(buffered).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val counting = CountingInputStream(zip)
                    when {
                        entry.isDirectory -> Unit

                        name == RecipeArchive.JSON_ENTRY -> text = counting.readText(MAX_JSON_BYTES)

                        name.startsWith(RecipeArchive.PHOTO_FOLDER) && name !in saved -> {
                            if (saved.size >= MAX_PHOTOS) throw ArchiveException(ArchiveError.TOO_LARGE)
                            savePhoto(counting, photos)?.let { saved[name] = it }
                            // Ein "Foto" jenseits jeder Kameragroesse ist keines - hier wird abgebrochen
                            // statt weitergelesen: Ein Archiv kann beim Auspacken beliebig gross werden.
                            if (counting.count >= maxPhotoBytes) throw ArchiveException(ArchiveError.TOO_LARGE)
                            photoBytes += counting.count
                            if (photoBytes > MAX_PHOTO_BYTES_TOTAL) throw ArchiveException(ArchiveError.TOO_LARGE)
                        }

                        // Alles andere gehoert nicht dazu und wird ueberlesen - aber nicht unbegrenzt.
                        else -> {
                            otherBytes += counting.skipAll(MAX_OTHER_BYTES - otherBytes)
                            if (otherBytes >= MAX_OTHER_BYTES) throw ArchiveException(ArchiveError.TOO_LARGE)
                        }
                    }
                    zip.closeEntry()
                }
            }

            val content = RecipeArchive.decode(text ?: throw ArchiveException(ArchiveError.NOT_AN_ARCHIVE))
            val recipes = content.recipes.map { it.withPhoto(saved) }
            // Fotos, auf die kein Rezept zeigt, haben auf dem Telefon nichts verloren.
            val used = recipes.mapNotNullTo(mutableSetOf()) { it.photoUri }
            saved.values.filterNot { it in used }.forEach(photos::delete)
            isComplete = true
            return ReadArchive(recipes, content.preferences)
        } catch (_: StorageFullException) {
            throw ArchiveException(ArchiveError.NO_SPACE)
        } catch (_: IOException) {
            // Abgeschnitten oder beschaedigt: Ein halbes Archiv ist keines.
            throw ArchiveException(ArchiveError.UNREADABLE)
        } catch (_: IllegalArgumentException) {
            // So meldet Java einen Eintrag, dessen Name kein gueltiger Text ist.
            throw ArchiveException(ArchiveError.UNREADABLE)
        } finally {
            // Was auch immer schiefging: Fotos ohne Rezept bleiben nicht liegen.
            if (!isComplete) saved.values.forEach(photos::delete)
        }
    }

    private fun ArchivedRecipe.withPhoto(saved: Map<String, String>): Recipe =
        recipe.copy(photoUri = photo?.let { if (RecipeArchive.isWebAddress(it)) it else saved[it] })

    /** Legt ein Foto ab, wenn es wie ein Bild anfaengt - sonst wird der Eintrag uebergangen. */
    private fun savePhoto(input: InputStream, photos: PhotoFiles): String? {
        val header = ByteArray(HEADER_SIZE)
        val count = input.readFully(header)
        if (!looksLikeImage(header, count)) return null
        return photos.save(SequenceInputStream(ByteArrayInputStream(header, 0, count), input), maxPhotoBytes)
    }

    /** Zaehlt mit, wie viel gelesen wurde - ohne den Strom dahinter zu schliessen. */
    private class CountingInputStream(
        private val source: InputStream,
    ) : InputStream() {
        var count = 0L
            private set

        override fun read(): Int = source.read().also { if (it >= 0) count += 1 }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            source.read(buffer, offset, length).also { if (it > 0) count += it }

        // Der Eintrag ist zu Ende gelesen - das Archiv dahinter bleibt offen.
        override fun close() = Unit
    }

    companion object {
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        private const val HEADER_SIZE = 12

        /** Der Text einer sehr grossen Sammlung ist ein paar Megabyte gross - nicht mehr. */
        private const val MAX_JSON_BYTES = 64L * 1024 * 1024
        private const val MAX_PHOTOS = 20_000

        /**
         * Ein Foto vom Telefon ist ein paar Megabyte gross, in voller Aufloesung auch einmal vierzig.
         *
         * Das ist mehr, als die App selbst hineinschreibt ([PhotoLimits]): Bis Version 1.2 schrieb sie auch
         * Fotos in die Datei, die sie danach ablehnte. Solche Sicherungen sollen nicht verloren sein - und
         * abgelegt wird ein grosses Foto ohnehin verkleinert.
         */
        private const val MAX_PHOTO_BYTES = 64L * 1024 * 1024
        private const val MAX_PHOTO_BYTES_TOTAL = 2L * 1024 * 1024 * 1024
        private const val MAX_OTHER_BYTES = 64L * 1024 * 1024

        /** Liest, bis [target] voll oder der Strom zu Ende ist, und liefert die Anzahl Bytes. */
        private fun InputStream.readFully(target: ByteArray): Int {
            var filled = 0
            while (filled < target.size) {
                val read = read(target, filled, target.size - filled)
                if (read < 0) break
                filled += read
            }
            return filled
        }

        /** Liest den Strom als Text - und bricht ab, wenn er groesser ist, als eine Sammlung sein kann. */
        private fun InputStream.readText(maxBytes: Long): String {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > maxBytes) throw ArchiveException(ArchiveError.TOO_LARGE)
            }
            return out.toString(Charsets.UTF_8.name())
        }

        /** Liest hoechstens [limit] Bytes weg und liefert, wie viele es waren. */
        private fun InputStream.skipAll(limit: Long): Long {
            val buffer = ByteArray(BUFFER_SIZE)
            var total = 0L
            while (total < limit) {
                val read = read(buffer)
                if (read < 0) break
                total += read
            }
            return total
        }

        private const val BUFFER_SIZE = 16 * 1024

        /**
         * Ob die ersten Bytes zu einem Bild gehoeren: JPEG, PNG, GIF, WebP oder HEIF/AVIF.
         * Mehr legt der Fotowaehler des Telefons nicht ab.
         */
        fun looksLikeImage(header: ByteArray, length: Int = header.size): Boolean {
            fun at(index: Int): Int = if (index < length) header[index].toInt() and 0xFF else -1

            fun ascii(from: Int, text: String): Boolean = text.indices.all { at(from + it) == text[it].code }

            return when {
                at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> true
                at(0) == 0x89 && ascii(1, "PNG") -> true
                ascii(0, "GIF8") -> true
                ascii(0, "RIFF") && ascii(8, "WEBP") -> true
                ascii(4, "ftyp") -> true
                else -> false
            }
        }
    }
}
