package ch.rezeptli.rauchtest

import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/**
 * Was ein Mensch mit dem Telefon tut: etwas antippen, etwas lesen, die App beenden.
 *
 * Findet sich etwas nicht, steht im Fehler, was stattdessen zu sehen war. Ein Bildschirmfoto
 * aus der CI waere schoener, aber die Texte genuegen meistens, um die Stelle zu finden.
 */
internal class Telefon {
    private val geraet = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    fun befehl(zeile: String): String = geraet.executeShellCommand(zeile)

    /** Beginnt bei null: keine Daten, keine alten Abstuerze im Protokoll. */
    fun frischeApp() {
        befehl("pm clear $PAKET")
        // Die Frage nach Mitteilungen gehoert Android, nicht der App.
        befehl("pm grant $PAKET android.permission.POST_NOTIFICATIONS")
        befehl("logcat -b crash -c")
    }

    /**
     * Schneidet die Verbindung ab: Jede Anfrage geht an einen Stellvertreter, den es nicht gibt.
     *
     * WLAN und Mobilfunk abzuschalten genuegte nicht - der Emulator blieb am Netz, und der Test
     * baute aus echten Seiten einen echten Plan.
     */
    fun ohneNetz() {
        befehl("settings put global http_proxy 127.0.0.1:9")
    }

    fun mitNetz() {
        befehl("settings put global http_proxy :0")
    }

    fun starte() {
        geraet.wakeUp()
        val antwort = befehl("am start -W -n $PAKET/$START")
        check(geraet.wait(Until.hasObject(By.pkg(PAKET)), START_MS) == true) {
            "Die App ist nicht erschienen. Vorn ist ${geraet.currentPackageName}: ${texteVon(null)}\n" +
                "$antwort\n${abstuerze().take(ABSTURZ_ZEICHEN)}"
        }
    }

    fun beende() {
        befehl("am force-stop $PAKET")
    }

    /** Steht es nicht da, wird hinuntergeblaettert - so wie man es auf einem kleinen Bildschirm tut. */
    fun tippe(text: String, warteMs: Long = WARTE_MS) {
        if (!zeigt(text, warteMs)) nachUnten()
        finde(By.pkg(PAKET).text(text), "\"$text\"", KURZ_MS).click()
        geraet.waitForIdle()
    }

    fun siehe(text: String, warteMs: Long = WARTE_MS) {
        finde(By.pkg(PAKET).textContains(text), "\"$text\"", warteMs)
    }

    /** Ob [text] gerade dasteht - ohne lange zu warten. */
    fun zeigt(text: String, warteMs: Long = KURZ_MS): Boolean =
        geraet.wait(Until.hasObject(By.pkg(PAKET).text(text)), warteMs) == true

    /** Schreibt in das [nummer]-te Eingabefeld, das gerade zu sehen ist; -1 ist das letzte. */
    fun schreibe(text: String, nummer: Int) {
        finde(By.pkg(PAKET).clazz(EditText::class.java), "ein Eingabefeld", WARTE_MS)
        val felder = geraet.findObjects(By.pkg(PAKET).clazz(EditText::class.java))
        val feld = if (nummer < 0) felder.last() else felder[nummer]
        feld.text = text
        geraet.waitForIdle()
    }

    fun nachUnten() {
        geraet.findObject(By.pkg(PAKET).scrollable(true))?.scroll(Direction.DOWN, SCROLL_ANTEIL)
        geraet.waitForIdle()
    }

    fun zurueck() {
        geraet.pressBack()
        geraet.waitForIdle()
    }

    /** Was Android als Absturz der App vermerkt hat - leer, wenn alles gut ging. */
    fun abstuerze(): String = befehl("logcat -b crash -d -v brief")
        .lineSequence()
        .filterNot { it.startsWith("-----") }
        .joinToString("\n")
        .takeIf { PAKET in it }
        .orEmpty()

    private fun finde(wahl: BySelector, was: String, warteMs: Long): UiObject2 =
        geraet.wait(Until.findObject(wahl), warteMs)
            ?: throw AssertionError(
                "$was fehlt. Zu sehen ist: ${sichtbareTexte()}\n${abstuerze().take(ABSTURZ_ZEICHEN)}",
            )

    private fun sichtbareTexte(): List<String> = texteVon(PAKET)
        .ifEmpty { listOf("nichts von der App, vorn ist ${geraet.currentPackageName}: ${texteVon(null)}") }

    private fun texteVon(paket: String?): List<String> = geraet
        .findObjects(if (paket == null) By.depth(0) else By.pkg(paket))
        .flatMap { it.alleTexte() }
        .distinct()

    private fun UiObject2.alleTexte(): List<String> =
        listOfNotNull(text, contentDescription).filter { it.isNotBlank() } + children.flatMap { it.alleTexte() }

    companion object {
        const val PAKET = "ch.rezeptli.app.debug"
        const val START = "ch.rezeptli.app.presentation.MainActivity"
        const val START_MS = 30_000L
        const val WARTE_MS = 15_000L
        const val KURZ_MS = 1_500L
        const val SCROLL_ANTEIL = 0.9f
        const val ABSTURZ_ZEICHEN = 3_000
    }
}
