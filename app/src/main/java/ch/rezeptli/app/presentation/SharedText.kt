package ch.rezeptli.app.presentation

import android.content.Intent

/**
 * Der Text, den eine andere App gerade geteilt hat - oder `null`.
 *
 * Android legt den Anlass, mit dem die App geoeffnet wurde, beim Wiederherstellen noch einmal
 * vor: nach einer anderen Schriftgroesse, wenn das System die App im Hintergrund beendet hatte,
 * beim Antippen in der Uebersicht. Ohne die Pruefung ([isRestored], FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
 * oeffnete sich der laengst erledigte Import jedes Mal von neuem.
 */
internal fun sharedText(intent: Intent?, isRestored: Boolean): String? {
    if (isRestored || intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    return intent
        .getStringExtra(Intent.EXTRA_TEXT)
        ?.trim()
        ?.take(MAX_SHARED_CHARS)
        ?.takeIf { it.isNotEmpty() }
}

/** Ein langes Rezept hat ein paar tausend Zeichen; mehr ist ein Buch. */
private const val MAX_SHARED_CHARS = 10_000
