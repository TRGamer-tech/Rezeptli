package ch.rezeptli.app.presentation.common

import android.database.SQLException
import java.io.IOException

/**
 * Macht das Telefon nicht mit? Meistens heisst das: Es ist kein Platz mehr frei, und weder die
 * Datenbank noch eine Datei laesst sich schreiben.
 *
 * Dagegen hilft eine Meldung, denn die Person kann etwas tun. Alles andere ist ein Fehler der App -
 * der soll auffallen und nicht in einer Meldung verschwinden. Auch ein Abbruch gehoert nicht dazu.
 */
fun Throwable.isDeviceFailure(): Boolean = this is IOException || this is SQLException
