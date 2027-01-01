package ch.rezeptli.app.domain.timer

/** Die Mitteilung zum Kochtimer - gerade so viel davon, wie ein Bildschirm wissen muss. */
fun interface TimerNotice {
    /**
     * Zeigt sie noch einmal.
     *
     * Gefragt wird nach Mitteilungen erst, wenn der erste Timer schon laeuft. Was er bis zur
     * Antwort zeigen wollte, verschluckt Android.
     */
    fun showAgain()
}
