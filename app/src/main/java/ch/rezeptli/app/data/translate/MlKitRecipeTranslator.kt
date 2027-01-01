package ch.rezeptli.app.data.translate

import ch.rezeptli.app.di.IoDispatcher
import ch.rezeptli.app.domain.timer.MonotonicClock
import ch.rezeptli.app.domain.translate.RecipeTranslator
import ch.rezeptli.app.domain.translate.SourceLanguage
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Uebersetzt auf dem Geraet, mit den Sprachmodellen von ML Kit.
 *
 * Auf dem Geraet und nicht in der Cloud: Rezepttexte verlassen das Telefon damit
 * nicht, was zur uebrigen Haltung der App passt - und es kostet nichts pro Zeichen.
 * Der Preis ist ein Modell von rund 30 MB je Sprachpaar. Es wird beim ersten Bedarf
 * geholt, nur ueber WLAN, und danach behalten.
 *
 * Schlaegt etwas fehl - kein WLAN, Modell noch nicht da, Abbruch -, gibt es `null`
 * zurueck statt zu werfen: Der Import laeuft dann mit dem Original weiter.
 */
@Singleton
class MlKitRecipeTranslator @Inject constructor(
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val clock: MonotonicClock,
) : RecipeTranslator {
    /**
     * Ein Uebersetzer und der Auftrag, sein Modell zu holen.
     *
     * ML Kit meldet sich erst, wenn das Modell da ist, und ohne WLAN faengt es gar nicht erst an:
     * kein Fehler, nur Warten. Gewartet wird deshalb nur bis [waitUntil] - mit WLAN genuegt das oft.
     * Danach wird bloss noch nachgesehen. Der Auftrag selbst laeuft im Hintergrund weiter, und
     * sobald das Modell da ist, kommt das naechste Rezept auf Deutsch.
     */
    private class Model(val translator: Translator, val download: Task<Void>, val waitUntil: Long)

    private val mutex = Mutex()
    private val models = mutableMapOf<SourceLanguage, Model>()

    override suspend fun toGerman(texts: List<String>, from: SourceLanguage): List<String>? {
        if (texts.isEmpty()) return emptyList()

        return withContext(ioDispatcher) {
            try {
                val werkzeug = bereit(from) ?: return@withContext null
                // Zeile fuer Zeile: ML Kit uebersetzt Saetze, keine Dokumente. Ein
                // zusammengefuegter Block kaeme in anderer Gliederung zurueck, und die
                // Zuordnung zu Zutaten und Schritten waere dahin.
                texts.map { text ->
                    if (text.isBlank()) text else werkzeug.translate(text).await()
                }
            } catch (abbruch: CancellationException) {
                throw abbruch
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Der Uebersetzer, sofern sein Modell da ist - sonst `null`. */
    private suspend fun bereit(from: SourceLanguage): Translator? {
        val model = mutex.withLock {
            val bisher = models[from]
            // Ein gescheiterter Auftrag - etwa bei vollem Speicher - wird neu erteilt.
            if (bisher == null || (bisher.download.isComplete && !bisher.download.isSuccessful)) {
                auftrag(bisher?.translator ?: uebersetzer(from)).also { models[from] = it }
            } else {
                bisher
            }
        }
        val rest = model.waitUntil - clock.millis()
        if (!model.download.isComplete && rest > 0) withTimeoutOrNull(rest) { model.download.abwarten() }
        return model.translator.takeIf { model.download.isSuccessful }
    }

    private fun auftrag(translator: Translator): Model {
        // Ohne WLAN wird nichts geladen - 30 MB ueber Mobilfunk waeren eine Zumutung,
        // und niemand hat danach gefragt.
        val bedingungen = DownloadConditions.Builder().requireWifi().build()
        return Model(translator, translator.downloadModelIfNeeded(bedingungen), clock.millis() + MODEL_WAIT_MS)
    }

    private fun uebersetzer(from: SourceLanguage): Translator = Translation.getClient(
        TranslatorOptions
            .Builder()
            .setSourceLanguage(from.toMlKit())
            .setTargetLanguage(TranslateLanguage.GERMAN)
            .build(),
    )

    /** Wartet auf das Ende eines Auftrags - ob er geklappt hat, sagt er danach selbst. */
    private suspend fun Task<*>.abwarten() = suspendCancellableCoroutine { waiting ->
        addOnCompleteListener { if (waiting.isActive) waiting.resume(Unit) }
    }

    private fun SourceLanguage.toMlKit(): String = when (this) {
        SourceLanguage.FRANZOESISCH -> TranslateLanguage.FRENCH
        SourceLanguage.ITALIENISCH -> TranslateLanguage.ITALIAN
    }

    private companion object {
        /** So lange darf das erste fremdsprachige Rezept auf sein Sprachmodell warten. */
        const val MODEL_WAIT_MS = 15_000L
    }
}
