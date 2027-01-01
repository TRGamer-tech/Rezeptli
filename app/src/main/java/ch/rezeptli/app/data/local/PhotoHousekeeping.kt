package ch.rezeptli.app.data.local

import ch.rezeptli.app.di.ApplicationScope
import ch.rezeptli.app.domain.usecase.TidyPhotosUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Provider

/** Stoesst nach dem Start der App das Aufraeumen der Fotos an. */
class PhotoHousekeeping @Inject constructor(
    // Erst bei Bedarf gebaut: Die Datenbank soll nicht schon beim Start der App geoeffnet werden.
    private val tidyPhotos: Provider<TidyPhotosUseCase>,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Einmal beim Start der App aufrufen. */
    fun schedule() {
        scope.launch {
            // Der Start gehoert dem Bildschirm. Ausserdem haelt ein wiederhergestelltes Formular in dieser Zeit
            // sein Foto fest, siehe PhotoStorage.keep.
            delay(START_DELAY_MS)
            try {
                tidyPhotos.get()()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Dann bleibt alles liegen. Morgen ist auch noch ein Tag.
            }
        }
    }

    private companion object {
        const val START_DELAY_MS = 20_000L
    }
}
