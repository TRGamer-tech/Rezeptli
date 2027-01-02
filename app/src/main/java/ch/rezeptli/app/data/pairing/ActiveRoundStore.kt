package ch.rezeptli.app.data.pairing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import ch.rezeptli.app.data.local.settingsFile
import ch.rezeptli.app.domain.multiplayer.ActiveRound
import ch.rezeptli.app.domain.multiplayer.ActiveRoundRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

private val Context.roundDataStore: DataStore<Preferences> by settingsFile("runde")

/**
 * Legt die laufende Runde als kleine Einstellungsdatei ab: Code, Rolle, Ablauf - und was im
 * Funkloch gewischt wurde und den Dienst noch nicht erreicht hat.
 *
 * Aeltere Fassungen der App haben hier auch die eigenen Stimmen abgelegt. Das Feld wird
 * nicht mehr gelesen - die Stimmen liegen beim Dienst - und verschwindet mit dem naechsten
 * [clear].
 */
@Singleton
class ActiveRoundStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActiveRoundRepository {
    override suspend fun load(): ActiveRound? {
        val daten = runCatching { context.roundDataStore.data.first() }.getOrNull() ?: return null
        val code = daten[CODE] ?: return null
        return ActiveRound(
            code = code,
            isHost = daten[HOST] ?: false,
            expiresAt = daten[EXPIRES] ?: 0L,
            unsentVotes = UnsentVotes.decode(daten[UNSENT]),
            savedWishes = daten[WISHES],
        )
    }

    override suspend fun save(round: ActiveRound) {
        context.roundDataStore.edit {
            it[CODE] = round.code
            it[HOST] = round.isHost
            it[EXPIRES] = round.expiresAt
            it[UNSENT] = UnsentVotes.encode(round.unsentVotes)
            round.savedWishes?.let { wishes -> it[WISHES] = wishes } ?: it.remove(WISHES)
        }
    }

    override suspend fun clear() {
        context.roundDataStore.edit { it.clear() }
    }

    private companion object {
        val CODE = stringPreferencesKey("code")
        val HOST = booleanPreferencesKey("gastgeber")
        val EXPIRES = longPreferencesKey("verfaellt_am")
        val UNSENT = stringPreferencesKey("offene_stimmen")
        val WISHES = intPreferencesKey("angaben")
    }
}
