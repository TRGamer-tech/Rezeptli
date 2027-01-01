package ch.rezeptli.app.data.pairing

import ch.rezeptli.app.domain.multiplayer.SharedVote
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Was im Funkloch gewischt wurde, liegt als Text auf dem Geraet - und kommt unveraendert zurueck. */
class UnsentVotesTest {
    @Test
    fun `Ja, Nein und Zurueckgenommen kommen in ihrer Reihenfolge zurueck`() {
        val stimmen = listOf(
            SharedVote(recipeId = 17L, liked = true),
            SharedVote(recipeId = 4L, liked = false),
            SharedVote(recipeId = 17L, liked = null),
        )

        assertEquals("17+;4-;17?", UnsentVotes.encode(stimmen))
        assertEquals(stimmen, UnsentVotes.decode(UnsentVotes.encode(stimmen)))
    }

    @Test
    fun `nichts bleibt nichts, und Unlesbares faellt weg`() {
        assertEquals("", UnsentVotes.encode(emptyList()))
        assertEquals(emptyList<SharedVote>(), UnsentVotes.decode(""))
        assertEquals(emptyList<SharedVote>(), UnsentVotes.decode(null))
        assertEquals(listOf(SharedVote(3L, true)), UnsentVotes.decode("x;+;12;5!;3+;"))
    }
}
