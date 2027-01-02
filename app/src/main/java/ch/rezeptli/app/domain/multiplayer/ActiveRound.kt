package ch.rezeptli.app.domain.multiplayer

import ch.rezeptli.app.domain.plan.DietaryFilter

/**
 * Eine laufende gemeinsame Runde, wie sie das Geraet sich merkt.
 *
 * Damit laesst sie sich fortsetzen, wenn die App zwischendurch geschlossen wurde oder man
 * versehentlich zurueckgegangen ist. Gemerkt wird der Code: Stapel, Stand und die eigenen
 * bisherigen Entscheidungen liegen beim Dienst und kommen beim Fortsetzen von dort. Nur was im
 * Funkloch gewischt wurde und noch nicht dort ist, liegt so lange hier.
 */
data class ActiveRound(
    val code: String,
    val isHost: Boolean,
    val expiresAt: Long,
    /** Entscheidungen, die den Dienst noch nicht erreicht haben - in ihrer Reihenfolge. */
    val unsentVotes: List<SharedVote> = emptyList(),
    /**
     * Welche Angaben beim Betreten in den Vorlieben standen ([DietaryFilter.fingerprint]). Stehen dort
     * beim Fortsetzen andere, hat jemand etwas nachgetragen. `null`, wenn es nicht bekannt ist.
     */
    val savedWishes: Int? = null,
) {
    fun isExpired(now: Long): Boolean = expiresAt in 1..now
}

/** Merkt sich hoechstens eine laufende Runde. */
interface ActiveRoundRepository {
    suspend fun load(): ActiveRound?

    suspend fun save(round: ActiveRound)

    suspend fun clear()
}
