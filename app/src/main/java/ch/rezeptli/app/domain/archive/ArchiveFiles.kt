package ch.rezeptli.app.domain.archive

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Auf dem Telefon ist kein Platz mehr fuer ein Foto. */
class StorageFullException(cause: Throwable? = null) : IOException("Kein Speicher frei", cause)

/** Ein Foto im Ordner der App und seit wann es dort liegt (Millisekunden, 0 wenn das nicht zu erfahren ist). */
data class StoredPhoto(
    val uri: String,
    val storedAt: Long,
)

/** Die Fotos der Rezepte - ohne dass der Rest wissen muss, wo auf dem Telefon sie liegen. */
interface PhotoFiles {
    /** So viele Bytes hat ein Foto, das die App selbst abgelegt hat - 0, wenn es keines ist oder die Datei fehlt. */
    fun sizeOf(photoUri: String): Long

    /**
     * Oeffnet ein Foto, das die App selbst abgelegt hat. Ist es groesser als [maxBytes], kommt es
     * verkleinert. `null`, wenn es keines ist, die Datei fehlt oder es sich nicht klein genug machen laesst.
     */
    fun open(photoUri: String, maxBytes: Long): InputStream?

    /**
     * Legt ein Foto ab und liefert, wo es jetzt liegt - `null`, wenn es groesser als [maxBytes] ist.
     * Wirft [StorageFullException], wenn auf dem Telefon kein Platz mehr ist: Ein Foto stillschweigend
     * wegzulassen hiesse, dass es beim Einlesen verloren geht, ohne dass es jemand erfaehrt.
     */
    fun save(input: InputStream, maxBytes: Long): String?

    /** Raeumt ein Foto weg, das nicht mehr gebraucht wird. */
    fun delete(photoUri: String)

    /** Alle Fotos, die im Ordner der App liegen - auch die, zu denen es kein Rezept gibt. */
    fun all(): List<StoredPhoto>

    /** Wann zuletzt nach Fotos ohne Rezept gesucht wurde (Millisekunden) - 0, wenn noch nie. */
    var tidiedAt: Long
}

/** Dateien, die die Person ueber den Dateidialog ihres Telefons gewaehlt hat. */
interface DocumentAccess {
    fun openForWriting(uri: String): OutputStream?

    fun openForReading(uri: String): InputStream?

    /** Raeumt eine angefangene Datei wieder weg, wenn das Schreiben gescheitert ist. */
    fun discard(uri: String)
}
