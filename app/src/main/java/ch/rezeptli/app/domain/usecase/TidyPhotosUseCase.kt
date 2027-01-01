package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.archive.PhotoFiles
import ch.rezeptli.app.domain.archive.StoredPhoto
import ch.rezeptli.app.domain.repository.RecipeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Findet die Fotos, die zu keinem Rezept mehr gehoeren.
 *
 * Ein geloeschtes Foto kommt nicht zurueck, ein liegen gebliebenes kostet nur etwas Platz. Im Zweifel bleibt
 * deshalb alles, wie es ist.
 */
object OrphanedPhotos {
    /** So lange bleibt auch ein Foto ohne Rezept liegen - es kann noch in einem offenen Formular stehen. */
    const val KEEP_MS = 24L * 60 * 60 * 1_000

    /** [inUse] nennt das Foto jedes gespeicherten Rezepts - `null` fuer eines ohne. */
    fun among(photos: List<StoredPhoto>, inUse: List<String?>, now: Long): List<StoredPhoto> {
        // Fotos, aber kein einziges Rezept: So sieht es aus, wenn die Datenbank beschaedigt war und Android
        // eine leere angelegt hat. Dann sind die Fotos vielleicht das Letzte, was von der Sammlung bleibt.
        if (inUse.isEmpty()) return emptyList()

        // Verglichen wird nur der Dateiname. Er ist einmalig; der Weg dorthin kann dagegen nach einem Umzug auf
        // ein anderes Telefon oder Benutzerkonto anders lauten als in der Datenbank.
        val names = inUse.mapNotNullTo(mutableSetOf()) { it?.let(::nameOf) }
        return photos.filter { nameOf(it.uri) !in names && it.storedAt in 1..now - KEEP_MS }
    }

    private fun nameOf(uri: String): String = uri.substringAfterLast('/')
}

/**
 * Raeumt Fotos weg, die zu keinem Rezept mehr gehoeren - hoechstens einmal am Tag.
 *
 * Normalerweise gibt es keine: Jede Stelle, die ein Foto ablegt, raeumt es auch wieder weg. Beendet Android
 * die App aber mittendrin, kommt es nicht dazu. Und aeltere Versionen haben welche liegen lassen.
 *
 * Liefert, wie viele es waren. Laesst sich die Sammlung nicht lesen, wirft der Aufruf den Fehler weiter und
 * loescht nichts - ohne zu wissen, was gebraucht wird, ist jedes Foto eines zu viel.
 */
class TidyPhotosUseCase @Inject constructor(
    private val repository: RecipeRepository,
    private val photos: PhotoFiles,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend operator fun invoke(now: Long = System.currentTimeMillis()): Int = withContext(io) {
        // Liegt das letzte Mal in der Zukunft, stand die Uhr falsch - auch dann ist es wieder Zeit.
        if (now - photos.tidiedAt in 0 until OrphanedPhotos.KEEP_MS) return@withContext 0

        val orphaned = OrphanedPhotos.among(photos = photos.all(), inUse = repository.photoUris(), now = now)
        orphaned.forEach { photos.delete(it.uri) }
        photos.tidiedAt = now
        orphaned.size
    }
}
