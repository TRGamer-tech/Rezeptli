package ch.rezeptli.rauchtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Einmal quer durch die fertige APK.
 *
 * Meistens ohne Netz, aus zwei Gruenden: Das Ergebnis haengt nicht davon ab, ob eine fremde Seite
 * gerade antwortet, und diese Seiten werden nicht bei jedem Push abgerufen. Nebenbei ist geprueft,
 * dass die App ohne Verbindung benutzbar bleibt. Was nur mit Netz geht, prueft
 * [mitNetzEntstehtEinPlan] - bloss bevor eine APK veroeffentlicht wird.
 */
@RunWith(AndroidJUnit4::class)
class RauchTest {
    private val telefon = Telefon()

    @Before
    fun frisch() {
        telefon.frischeApp()
    }

    @After
    fun netzZurueck() {
        telefon.beende()
        telefon.mitNetz()
        telefon.eigenerBildschirm()
    }

    @Test
    fun ohneNetzEinmalQuerDurchDieApp() {
        telefon.ohneNetz()
        telefon.starte()
        einrichten()
        // Ohne Netz gibt es keinen Plan - aber einen Weg an ihm vorbei.
        telefon.tippe("Ohne Plan weiter", PLAN_MS)
        jederTabOeffnetSich()
        rezeptAnlegen()
        kochenMitTimer()

        telefon.beende()
        telefon.starte()
        telefon.tippe("Rezepte")
        telefon.siehe(TITEL)

        assertEquals("Die App ist abgestuerzt.", "", telefon.abstuerze())
    }

    /**
     * Wer die App schon hat, findet nach dem Update alles wieder.
     *
     * Zuerst die zuletzt veroeffentlichte APK, darin ein Rezept und etwas auf der Einkaufsliste. Dann kommt
     * die neue darueber, genau wie auf dem Telefon: mit derselben Unterschrift, und mit einer Datenbank,
     * die sich beim ersten Start umbauen muss.
     */
    @Test
    fun nachDemUpdateIstAllesNochDa() {
        assumeTrue("Die bisherige APK liegt nicht bereit", telefon.liegtBereit(BISHER))
        try {
            assumeTrue("Die bisherige APK passt nicht auf diesen Emulator", telefon.installiereFrisch(BISHER))
            telefon.grosserBildschirm()
            telefon.ohneNetz()
            telefon.starte()
            einrichten()
            telefon.zeigt("Rezepte", Telefon.WARTE_MS)
            telefon.beende()

            telefon.starte()
            telefon.tippe("Rezepte")
            rezeptAnlegen()
            telefon.beende()
            telefon.starte()
            telefon.tippe("Einkauf")
            telefon.schreibe(POSTEN, 0)
            telefon.tippe("Auf die Liste setzen")
            telefon.siehe(POSTEN)
            telefon.beende()
        } finally {
            // Auch wenn es vorher scheitert: Die anderen Tests meinen die neue App.
            telefon.aktualisiere(NEU)
        }

        telefon.starte()
        telefon.tippe("Einkauf")
        telefon.siehe(POSTEN)
        telefon.tippe("Rezepte")
        telefon.siehe(TITEL)
        kochenMitTimer()
        assertEquals("Die App ist abgestuerzt.", "", telefon.abstuerze())
    }

    /** Verzeichnis laden, Rezeptseiten lesen, Plan und Einkauf schreiben, eine Karte zeigen. */
    @Test
    fun mitNetzEntstehtEinPlan() {
        assumeTrue("Nur vor dem Veroeffentlichen", InstrumentationRegistry.getArguments().getString("netz") == "ja")
        telefon.starte()
        einrichten()
        telefon.siehe("Deine Woche", PLAN_MS)
        telefon.tippe("Einkauf")
        telefon.siehe("noch zu besorgen")
        telefon.tippe("Wischen")
        telefon.tippe("Losgehts")
        telefon.siehe("gefunden", PLAN_MS)

        assertEquals("Die App ist abgestuerzt.", "", telefon.abstuerze())
    }

    private fun einrichten() {
        telefon.tippe("Los geht’s", Telefon.START_MS)
        telefon.tippe("Einrichten")
        // Beim letzten Schritt wird aus "Weiter" derselbe Knopf "Plan erstellen", manchmal gerade unter dem
        // Finger. Dann ist hier nichts mehr anzutippen, und es geht genauso weiter.
        repeat(MEHR_SCHRITTE_ALS_NOETIG) {
            if (telefon.tippeEines("Plan erstellen", "Weiter") != "Weiter") return
        }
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
        const val POSTEN = "Rauchtest-Salz"
        const val BISHER = "bisher.apk"
        const val NEU = "neu.apk"
        const val MEHR_SCHRITTE_ALS_NOETIG = 15
        const val PLAN_MS = 120_000L
    }
}
