package ch.rezeptli.app.domain.plan

/**
 * Liest die Portionsangabe einer Rezeptseite.
 *
 * Die Quellen schreiben alles Moegliche: "4", "4 Portionen", "Fuer 4 Personen", "6-8 Portionen".
 * Bei einem Bereich zaehlt die untere Zahl - lieber etwas zu viel einkaufen als zu wenig
 * ist hier nicht die Absicht, sondern eine verlaessliche, ganze Zahl.
 *
 * Nicht jede Zahl meint Esser: "1 Blech", "12 Stueck" oder "4 Glaeser" sagen, was
 * herauskommt, nicht fuer wie viele es reicht. Solche Angaben gelten als unbekannt - sonst
 * rechnete die App ein Blechkuchen-Rezept fuer vier Personen auf das Vierfache hoch. Steht
 * beides da ("1 Auflaufform für 4 Personen"), zaehlen die Esser, egal an welcher Stelle.
 */
object ServingsParser {
    private val NUMBER = Regex("""\d{1,3}""")

    /** Eine Zahl, bei der dabeisteht, dass sie Esser zaehlt - auch "6-8 Portionen" und "2 grosse Portionen". */
    private val PEOPLE = Regex(
        """(\d{1,3})(?:\s*(?:-|–|bis)\s*\d{1,3})?\s*(?:[\p{L}]+[\s-]+)?""" +
            """(?:personen?|pers\b|portion(?:en)?|servings?|persons?|people|esser|leute)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Woran man erkennt, dass eine Zahl meint, was herauskommt. Behaelter zaehlen auch am Ende
     * eines Wortes: Die Kaesewaehe steht als "Wähenblech" da, der Gratin als "Auflaufform".
     */
    private val NOT_PEOPLE = Regex(
        """(bleche?|form(en)?|laibe?)\b|""" +
            """\b(st(ue|ü)cke?|stk|kuchen|torten?|brote?|br(oe|ö)tchen|glas|gl(ae|ä)ser|""" +
            """flaschen?|liter|muffins?|kekse?|guetzli|pl(ae|ä)tzchen|cookies?|waffeln?|rollen?|scheiben)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * "1 Apfelkuchen", "1 Topf", "1 kg": Wer fuer genau einen Menschen kocht, schreibt "1 Person"
     * oder "1 Portion". Alles andere hinter einer Eins ist ein Ding.
     */
    private val ONE_THING = Regex("""^\D*1\s+\p{L}""")

    fun parse(text: String?): Int? {
        val value = text?.trim().orEmpty()
        val people = PEOPLE.find(value)
        val number = when {
            people != null -> people.groupValues[1]
            NOT_PEOPLE.containsMatchIn(value) || ONE_THING.containsMatchIn(value) -> null
            else -> NUMBER.find(value)?.value
        }
        return number?.toIntOrNull()?.takeIf { it in 1..MAX_SERVINGS }
    }

    /** Mehr als das ist eher eine Stueckzahl ("24 Kekse") als eine Portionsangabe. */
    const val MAX_SERVINGS = 24
}
