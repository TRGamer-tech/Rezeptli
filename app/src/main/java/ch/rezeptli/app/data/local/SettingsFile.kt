package ch.rezeptli.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlin.properties.ReadOnlyProperty

/**
 * Eine Einstellungsdatei, die einen Schaden uebersteht: Laesst sie sich nicht mehr lesen - etwa, weil
 * dem Telefon beim Schreiben der Strom ausging -, faengt sie von vorn an.
 *
 * Ohne diese Vorgabe scheitert an einer beschaedigten Datei jede Aenderung, und zwar fuer immer. Beim
 * Profil erschien dann bei jedem Start die Einrichtung, und ihr letzter Schritt beendete die App. Die
 * Einstellungen neu zu waehlen ist laestig; die App nicht mehr oeffnen zu koennen kostet die Rezepte.
 */
internal fun settingsFile(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> =
    preferencesDataStore(name = name, corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })
