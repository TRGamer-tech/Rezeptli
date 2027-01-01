package ch.rezeptli.app.data.pairing

import ch.rezeptli.app.domain.multiplayer.SharedVote

/**
 * Schreibt Entscheidungen, die noch nicht beim Dienst sind, als eine Zeile Text: `17+;4-;17?`.
 *
 * Plus heisst Ja, Minus heisst Nein, das Fragezeichen nimmt eine Entscheidung zurueck. Was sich
 * nicht lesen laesst, faellt weg - dann liegt diese Karte eben noch einmal oben.
 */
internal object UnsentVotes {
    private const val YES = '+'
    private const val NO = '-'
    private const val UNDONE = '?'
    private const val SEPARATOR = ";"

    fun encode(votes: List<SharedVote>): String = votes.joinToString(SEPARATOR) { vote ->
        val mark = when (vote.liked) {
            true -> YES
            false -> NO
            null -> UNDONE
        }
        "${vote.recipeId}$mark"
    }

    fun decode(text: String?): List<SharedVote> = text.orEmpty().split(SEPARATOR).mapNotNull { entry ->
        val recipeId = entry.dropLast(1).toLongOrNull() ?: return@mapNotNull null
        when (entry.last()) {
            YES -> SharedVote(recipeId, liked = true)
            NO -> SharedVote(recipeId, liked = false)
            UNDONE -> SharedVote(recipeId, liked = null)
            else -> null
        }
    }
}
