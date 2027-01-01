package ch.rezeptli.app.data.local

import android.content.Context
import ch.rezeptli.app.data.pairing.ActiveRoundStore
import ch.rezeptli.app.data.pairing.PairingRepositoryImpl
import ch.rezeptli.app.domain.multiplayer.ActiveRound
import ch.rezeptli.app.domain.multiplayer.PairingResult
import ch.rezeptli.app.domain.plan.DietaryFilter
import ch.rezeptli.app.domain.settings.ThemeChoice
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/**
 * Was geschieht, wenn eine Einstellungsdatei beschaedigt ist - etwa voller Nullen, weil dem Telefon
 * beim Schreiben der Strom ausging.
 *
 * Gelesen wurde so eine Datei schon immer gnaedig. Geschrieben nicht: Jede Aenderung scheiterte, fuer
 * immer. Beim Profil hiess das, dass die Einrichtung wieder erschien und ihr letzter Schritt die App
 * beendete - bei jedem Start. Heraus kam nur, wer alle Daten der App loeschte, samt den Rezepten.
 */
class DamagedSettingsTest {
    @TempDir
    lateinit var ordner: File

    private val context: Context by lazy {
        mockk {
            every { applicationContext } returns this@mockk
            every { filesDir } returns ordner
        }
    }

    private fun beschaedigt(name: String) = File(ordner, "datastore/$name.preferences_pb").run {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(200))
    }

    // Jeder Speicher haengt fuer die Dauer des Testlaufs an seiner ersten Datei - darum alle in einem Test.
    @Test
    fun `nach einem Schaden faengt die Einstellungsdatei von vorn an, statt jede Aenderung abzulehnen`() = runTest {
        listOf("profil", "darstellung", "plan", "runde", "pairing").forEach(::beschaedigt)

        val profil = UserProfileStore(context)
        profil.update { it.copy(firstName = "Lena", onboardingCompleted = true) }
        assertEquals("Lena", profil.profile.first().firstName)
        assertTrue(profil.profile.first().onboardingCompleted)

        val aussehen = AppearanceStore(context)
        aussehen.setTheme(ThemeChoice.DUNKEL)
        assertEquals(ThemeChoice.DUNKEL, aussehen.theme.first())

        val gedaechtnis = PlanMemoryStore(context)
        gedaechtnis.reject("beispiel.ch/roesti")
        assertEquals(setOf("beispiel.ch/roesti"), gedaechtnis.rejected())

        val runde = ActiveRoundStore(context)
        runde.save(ActiveRound(code = "ABC123", isHost = true, expiresAt = 5L))
        assertEquals("ABC123", runde.load()?.code)

        // Hier geht es nur bis zur Kennung des Geraets: Sie steht in der Datei, das Netz gibt es im Test nicht.
        val ohneNetz = OkHttpClient.Builder().addInterceptor { throw IOException("kein Netz") }.build()
        val dienst = PairingRepositoryImpl(context, ohneNetz, Dispatchers.IO)
        assertTrue(dienst.createRound(DietaryFilter()) is PairingResult.Failure)
    }
}
