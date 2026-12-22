package ch.rezeptli.app.domain.profile

/**
 * Woraus die App vorschlaegt - im Wochenplan und beim Wischen.
 *
 * Gewaehlt wird genau eines, nicht mehreres: Die Auswahl soll das Entscheiden abkuerzen und
 * nicht selbst zur Entscheidung werden. Was die Vorlieben ausschliessen, bleibt bei jeder
 * Wahl draussen.
 */
enum class RecipeChoice {
    /** Eigenes und Neues durcheinander. */
    GEMISCHT,

    /** Was schon gekocht wurde - das Haeufigste zuerst. */
    HAEUFIG_GEKOCHT,

    /** Alles aus der eigenen Sammlung. */
    GESPEICHERT,

    /** Nur, was weder gespeichert noch schon gekocht ist. */
    NEU,
    ;

    /** Kommt die Auswahl aus der eigenen Sammlung? Dann braucht es dafuer kein Netz. */
    val isOwn: Boolean get() = this == HAEUFIG_GEKOCHT || this == GESPEICHERT

    companion object {
        fun fromName(value: String?): RecipeChoice? = entries.firstOrNull { it.name == value }
    }
}
