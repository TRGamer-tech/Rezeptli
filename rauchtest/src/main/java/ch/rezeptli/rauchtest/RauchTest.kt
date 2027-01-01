package ch.rezeptli.rauchtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Einmal quer durch die fertige APK, ohne Netz.
 *
 * Ohne Netz aus zwei Gruenden: Das Ergebnis haengt nicht davon ab, ob eine fremde Seite gerade
 * antwortet, und diese Seiten werden nicht bei jedem Push abgerufen. Nebenbei ist geprueft,
 * dass die App ohne Verbindung benutzbar bleibt.
 */
@RunWith(AndroidJUnit4::class)
class RauchTest {
    private val telefon = Telefon()

    @Before
    fun ohneNetz() {
        telefon.befehl("svc wifi disable")
        telefon.befehl("svc data disable")
        telefon.frischeApp()
        telefon.starte()
    }

    @After
    fun netzZurueck() {
        telefon.beende()
        telefon.befehl("svc wifi enable")
        telefon.befehl("svc data enable")
    }

    @Test
    fun einmalQuerDurchDieApp() {
        einrichten()
        jederTabOeffnetSich()
        rezeptAnlegen()
        kochenMitTimer()

        telefon.beende()
        telefon.starte()
        telefon.tippe("Rezepte")
        telefon.siehe(TITEL)

        assertEquals("Die App ist abgestuerzt.", "", telefon.abstuerze())
    }

    private fun einrichten() {
        telefon.tippe("Los geht’s", Telefon.START_MS)
        telefon.tippe("Einrichten")
        repeat(MEHR_SCHRITTE_ALS_NOETIG) {
            if (telefon.zeigt("Plan erstellen", Telefon.KURZ_MS / 3)) return@repeat
            telefon.tippe("Weiter")
        }
        telefon.tippe("Plan erstellen")
        // Ohne Netz gibt es keinen Plan - aber einen Weg an ihm vorbei.
        telefon.tippe("Ohne Plan weiter", PLAN_MS)
    }

    private fun jederTabOeffnetSich() {
        telefon.tippe("Wischen")
        telefon.siehe("Was wird gekocht?")
        telefon.tippe("Einkauf")
        telefon.siehe("Die Liste ist leer")
        telefon.tippe("Vorlieben")
        telefon.siehe("Wo kochst du?")
        telefon.tippe("Plan")
        telefon.tippe("Rezepte")
        telefon.siehe("Noch keine Rezepte")
    }

    private fun rezeptAnlegen() {
        telefon.tippe("Erstes Rezept anlegen")
        telefon.siehe("Neues Rezept")
        telefon.schreibe(TITEL, 0)
        repeat(3) { telefon.nachUnten() }
        telefon.schreibe("Gemüse rüsten. Die Suppe 10 Minuten köcheln lassen.", -1)
        telefon.tippe("Speichern")
        telefon.siehe(TITEL)
    }

    private fun kochenMitTimer() {
        if (!telefon.zeigt("Kochmodus starten")) telefon.tippe(TITEL)
        telefon.tippe("Kochmodus starten")
        repeat(2) { if (!telefon.zeigt("Timer starten")) telefon.tippe("Weiter") }
        telefon.tippe("Timer starten")
        telefon.tippe("Timer stoppen")
    }

    private companion object {
        const val TITEL = "Rauchtest-Suppe"
        const val MEHR_SCHRITTE_ALS_NOETIG = 15
        const val PLAN_MS = 120_000L
    }
}
