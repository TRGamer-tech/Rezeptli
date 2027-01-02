package ch.rezeptli.rauchtest

import android.os.SystemClock
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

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

    /** Hat die CI [datei] hingelegt? */
    fun liegtBereit(datei: String): Boolean = datei in befehl("ls $ABLAGE")

    /**
     * Installiert die App neu, ohne irgendetwas von vorher. `false`, wenn [datei] fuer einen anderen
     * Prozessor gebaut ist als den des Emulators.
     */
    fun installiereFrisch(datei: String): Boolean {
        befehl("pm uninstall $PAKET")
        val antwort = befehl("pm install -g $ABLAGE/$datei").trim()
        if ("NO_MATCHING_ABIS" in antwort) return false
        check(antwort.startsWith("Success")) { "$datei: $antwort" }
        return true
    }

    /**
     * Installiert [datei] ueber die App, die schon da ist - wie ein Update auf dem Telefon. Nur die
     * Baunummer darf hier kleiner sein: Die hoeheren vergibt die CI erst beim Veroeffentlichen.
     */
    fun aktualisiere(datei: String) {
        val antwort = befehl("pm install -r -d -g $ABLAGE/$datei").trim()
        check(antwort.startsWith("Success")) { "$datei: $antwort" }
    }

    /**
     * Ein Bildschirm, so gross wie der eines heutigen Telefons: 427 mal 853 dp. Der des Emulators hat die
     * Haelfte, und mehr als verdoppeln laesst Android 8 ihn nicht.
     */
    fun grosserBildschirm() {
        befehl("wm size 640x1280")
        befehl("wm density 240")
    }

    fun eigenerBildschirm() {
        befehl("wm size reset")
        befehl("wm density reset")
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
        finde(text, KURZ_MS).click()
        geraet.waitForIdle()
    }

    /**
     * Tippt an, was von [texte] zuerst zu sehen ist, und sagt, was es war - `null`, wenn nichts davon
     * erscheint. Steht beides da, gilt die Reihenfolge. Waehrend eines Uebergangs kann ein Knopf unter
     * dem Finger verschwinden - dann wird noch einmal hingeschaut.
     */
    fun tippeEines(vararg texte: String): String? {
        val ende = SystemClock.uptimeMillis() + WARTE_MS
        while (SystemClock.uptimeMillis() < ende) {
            val (text, knopf) = texte.firstNotNullOfOrNull { text -> suche(text, 0)?.let { text to it } } ?: continue
            try {
                knopf.click()
                geraet.waitForIdle()
                return text
            } catch (_: StaleObjectException) {
                SystemClock.sleep(SUCH_PAUSE_MS)
            }
        }
        return null
    }

    fun siehe(text: String, warteMs: Long = WARTE_MS) {
        geraet.wait(Until.hasObject(By.pkg(PAKET).textContains(text)), warteMs) == true || fehlt("\"$text\"")
    }

    /** Ob [text] gerade dasteht - ohne lange zu warten. */
    fun zeigt(text: String, warteMs: Long = KURZ_MS): Boolean = suche(text, warteMs) != null

    /** Schreibt in das [nummer]-te Eingabefeld, das gerade zu sehen ist; -1 ist das letzte. */
    fun schreibe(text: String, nummer: Int) {
        val da = geraet.wait(Until.hasObject(By.pkg(PAKET).clazz(EditText::class.java)), WARTE_MS)
        if (da != true) fehlt("Ein Eingabefeld")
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

    private fun finde(text: String, warteMs: Long): UiObject2 = suche(text, warteMs) ?: fehlt("\"$text\"")

    /** Sucht, was zu lesen ist - oder was ein Screenreader vorliest, denn manche Knoepfe sind nur ein Symbol. */
    private fun suche(text: String, warteMs: Long): UiObject2? {
        val ende = SystemClock.uptimeMillis() + warteMs
        // Manche Beschriftung beginnt mit Leerzeichen, als Abstand zum Symbol daneben.
        val muster = Pattern.compile("\\s*" + Pattern.quote(text) + "\\s*")
        do {
            val gefunden =
                geraet.findObject(By.pkg(PAKET).text(muster)) ?: geraet.findObject(By.pkg(PAKET).desc(muster))
            if (gefunden != null) return gefunden
            SystemClock.sleep(SUCH_PAUSE_MS)
        } while (SystemClock.uptimeMillis() < ende)
        return null
    }

    private fun fehlt(was: String): Nothing =
        throw AssertionError("$was fehlt. Zu sehen ist: ${sichtbareTexte()}\n${abstuerze().take(ABSTURZ_ZEICHEN)}")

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

        /** Dorthin legt die CI die APKs fuer die Probe aufs Update. */
        const val ABLAGE = "/data/local/tmp"
        const val START = "ch.rezeptli.app.presentation.MainActivity"
        const val START_MS = 30_000L
        const val WARTE_MS = 15_000L
        const val KURZ_MS = 1_500L
        const val SUCH_PAUSE_MS = 150L
        const val SCROLL_ANTEIL = 0.9f
        const val ABSTURZ_ZEICHEN = 3_000
    }
}
