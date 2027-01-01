package ch.rezeptli.app.domain.model

/**
 * Normalisiert Zutatennamen fuer Vergleiche.
 *
 * Bewusst als reine Kotlin-Funktion gehalten, damit sie sowohl vom Parser als auch
 * spaeter vom Vorrats-Abgleich und der Einkaufsliste genutzt werden kann.
 *
 * Die Normalisierung glaettet die typischen Schreibvarianten im deutschsprachigen
 * Raum: Gross-/Kleinschreibung, Umlaute ("Rüebli" / "Rueebli") und das in der Schweiz
 * unuebliche "ß" ("Grieß" / "Griess").
 *
 * Jeder Titel des Verzeichnisses, jede Zutat und jede Zubereitung laeuft hier durch - beim
 * Suchen sind das hunderttausend Titel auf einmal. Darum geht es in einem einzigen Durchgang,
 * Zeichen fuer Zeichen, statt mit einem Dutzend Ersetzungen und zwei regulaeren Ausdruecken.
 */
object IngredientNameNormalizer {
    /** Uebrig bleiben Kleinbuchstaben und Ziffern; alles andere trennt Woerter - mit genau einem Leerzeichen. */
    fun normalize(name: String): String {
        // Die Kleinschreibung bleibt der Bibliothek ueberlassen: Sie kennt die Sonderfaelle.
        val text = name.lowercase()
        val result = StringBuilder(text.length + ROOM_FOR_UMLAUTS)
        var gap = false
        var previous = ' '
        for (char in text) {
            val isPlain = char in 'a'..'z' || char in '0'..'9'
            if (!isPlain && (char in ACCENTS || char in INVISIBLE)) {
                // "ä" kommt auch als zwei Zeichen vor: ein a und die Punkte dazu.
                if (char == DOTS_ABOVE && previous in "aou") result.append('e')
                previous = char
                continue
            }
            previous = char
            val spelledOut = if (isPlain) null else spelledOut(char)
            if (!isPlain && spelledOut == null) {
                gap = true
                continue
            }
            if (gap && result.isNotEmpty()) result.append(' ')
            gap = false
            if (spelledOut == null) result.append(char) else result.append(spelledOut)
        }
        return result.toString()
    }

    /**
     * Umlaute, das Eszett und die Akzente aus "Crème fraîche" - ausgeschrieben, wie man sie tippt.
     *
     * Dazu, was fremde Namen mitbringen ("Jalapeño", "Aïoli", "Bœuf"): Ein Buchstabe, der hier fehlt,
     * reisst das Wort in zwei Teile, und dann findet es niemand mehr.
     *
     * Was hier herauskommt, steht als Schluessel in gespeicherten Einkaufslisten. Neue Buchstaben duerfen
     * dazukommen, die vorhandenen muessen bleiben, wie sie sind.
     */
    private fun spelledOut(char: Char): String? = when (char) {
        'ä' -> "ae"
        'ö' -> "oe"
        'ü' -> "ue"
        'ß' -> "ss"
        'é', 'è', 'ê' -> "e"
        'à', 'â' -> "a"
        'î' -> "i"
        'ô' -> "o"
        'û' -> "u"
        'á', 'ã', 'å' -> "a"
        'ë' -> "e"
        'í', 'ì', 'ï', 'ı' -> "i"
        'ó', 'ò', 'õ', 'ø' -> "o"
        'ú', 'ù' -> "u"
        'æ' -> "ae"
        'œ' -> "oe"
        'ç', 'č', 'ć' -> "c"
        'ğ' -> "g"
        'ñ' -> "n"
        'š', 'ş' -> "s"
        'ž' -> "z"
        else -> null
    }

    private const val ROOM_FOR_UMLAUTS = 8

    /** Akzente, die als eigenes Zeichen hinter ihrem Buchstaben stehen. */
    private val ACCENTS = '\u0300'..'\u036F'
    private const val DOTS_ABOVE = '\u0308'

    /** Trennstellen, die man nicht sieht - "Moz-za-rel-la" mit weichen Trennstrichen ist ein Wort. */
    private const val INVISIBLE = "\u00AD\u200B\u200C\u200D\u2060\uFEFF"
}

/**
 * Regionale Synonyme, vor allem Schweizer Begriffe und ihre hochdeutsche Normalform.
 *
 * Die App zeigt immer den vom Nutzer eingegebenen Begriff an. Der kanonische Name
 * dient ausschliesslich dem Zusammenfuehren gleicher Zutaten - heute beim Import,
 * spaeter beim Vorrats-Abgleich und beim Erzeugen der Einkaufsliste.
 */
object SwissIngredientSynonyms {
    private val SYNONYMS: Map<String, String> =
        mapOf(
            "rueebli" to "Karotte",
            "rueebli gelb" to "Karotte",
            "karotten" to "Karotte",
            "moehren" to "Karotte",
            "moehre" to "Karotte",
            "peperoni" to "Paprika",
            "peperoncini" to "Chili",
            "zucchetti" to "Zucchini",
            "randen" to "Rote Bete",
            "rande" to "Rote Bete",
            "kefen" to "Zuckerschoten",
            "nuesslisalat" to "Feldsalat",
            "nuessler" to "Feldsalat",
            "kabis" to "Kohl",
            "weisskabis" to "Weisskohl",
            "rotkabis" to "Rotkohl",
            "blaukabis" to "Rotkohl",
            "haerdoepfel" to "Kartoffel",
            "kartoffeln" to "Kartoffel",
            "peterli" to "Petersilie",
            "knobli" to "Knoblauch",
            "porree" to "Lauch",
            "rahm" to "Sahne",
            "vollrahm" to "Sahne",
            "schlagrahm" to "Sahne",
            "halbrahm" to "Sahne",
            "sauerrahm" to "Saure Sahne",
            "bouillon" to "Brühe",
            "teigwaren" to "Nudeln",
            "maizena" to "Speisestärke",
            "kristallzucker" to "Zucker",
            "sultaninen" to "Rosinen",
            "baumnuesse" to "Walnüsse",
            "poulet" to "Hähnchen",
            "pouletbrust" to "Hähnchenbrust",
            "gehacktes" to "Hackfleisch",
            "hoerndli" to "Hörnli",
            "glace" to "Speiseeis",
            "guetzli" to "Plätzchen",
            "gipfeli" to "Croissant",
            "griess" to "Grieß",
            "eiweiss" to "Eiweiß",
            "zwiebeln" to "Zwiebel",
            "eier" to "Ei",
            "tomaten" to "Tomate",
        )

    /**
     * Liefert die hochdeutsche Normalform eines Begriffs oder `null`, wenn der Begriff
     * bereits normalisiert ist bzw. kein Synonym hinterlegt ist.
     */
    fun canonicalFor(name: String): String? {
        val key = IngredientNameNormalizer.normalize(name)
        if (key.isEmpty()) return null
        val direct = SYNONYMS[key]
        if (direct != null) return direct
        // Auch zusammengesetzte Angaben wie "frische Rüebli" aufloesen, indem das
        // letzte Wort geprueft wird - das ist im Deutschen fast immer das Grundwort.
        val lastWord = key.substringAfterLast(' ', key)
        return if (lastWord != key) SYNONYMS[lastWord] else null
    }
}
