package ch.suarez.bjzaehler.core

/**
 * Kartenrang mit Hi-Lo-Wert und Blackjack-Punkten (Ass = 11).
 */
enum class Rank(val label: String, val hiLo: Int, val points: Int) {
    TWO("2", 1, 2),
    THREE("3", 1, 3),
    FOUR("4", 1, 4),
    FIVE("5", 1, 5),
    SIX("6", 1, 6),
    SEVEN("7", 0, 7),
    EIGHT("8", 0, 8),
    NINE("9", 0, 9),
    TEN("10", -1, 10),
    JACK("J", -1, 10),
    QUEEN("Q", -1, 10),
    KING("K", -1, 10),
    ACE("A", -1, 11);
}

/**
 * Wandelt OCR-Text eines Karten-Index (Ecke der Karte) in einen Rang um.
 * Typische OCR-Verwechslungen bei "10" werden toleriert (1O, IO, l0 ...).
 */
object RankParser {

    fun parse(raw: String, germanFaces: Boolean = false): Rank? {
        val t = raw.trim().uppercase().filter { it.isLetterOrDigit() }
        if (t.isEmpty() || t.length > 2) return null

        if (t.length == 2) {
            val oneLike = t[0] == '1' || t[0] == 'I' || t[0] == 'L'
            val zeroLike = t[1] == '0' || t[1] == 'O' || t[1] == 'D'
            return if (oneLike && zeroLike) Rank.TEN else null
        }

        return when (t[0]) {
            '2' -> Rank.TWO
            '3' -> Rank.THREE
            '4' -> Rank.FOUR
            '5' -> Rank.FIVE
            '6' -> Rank.SIX
            '7' -> Rank.SEVEN
            '8' -> Rank.EIGHT
            '9' -> Rank.NINE
            'A' -> Rank.ACE
            'J' -> Rank.JACK
            'Q' -> Rank.QUEEN
            'K' -> Rank.KING
            // Deutsche Indizes: B = Bube, D = Dame (nur wenn eingeschaltet,
            // weil OCR sonst "8" als "B" lesen kann)
            'B' -> if (germanFaces) Rank.JACK else null
            'D' -> if (germanFaces) Rank.QUEEN else null
            else -> null
        }
    }

    /** Zeichen, als die OCR ein Farbsymbol neben dem Rang oft liest (♥ → V/Y/W/U, ♦ → O). */
    private val suitLookalikes = setOf('V', 'Y', 'W', 'U', 'O')

    /** Ergebnis für ein OCR-Wort: [rank] = erkannter Rang, [partial] = nur das erste Zeichen zählt. */
    data class Token(val rank: Rank, val partial: Boolean)

    /**
     * Wertet eine ganze OCR-Zeile aus.
     * @return null, wenn die Zeile normaler Text ist (z. B. "BLACKJACK PAYS 3 TO 2"),
     *         sonst pro Wort ein [Token] oder null (Wort ignorieren, z. B. Symbol oder "19").
     */
    fun parseLine(words: List<String>, germanFaces: Boolean = false): List<Token?>? {
        val out = ArrayList<Token?>(words.size)
        for (raw in words) {
            val t = raw.trim().uppercase().filter { it.isLetterOrDigit() }
            when {
                t.isEmpty() -> out += null // reines Symbol (♥ ♠ …)
                t.length >= 3 -> return null // echtes Wort -> ganze Zeile ist Text
                t.length == 1 -> out += parse(t, germanFaces)?.let { Token(it, false) }
                else -> {
                    val full = parse(t, germanFaces)
                    val first = parse(t.substring(0, 1), germanFaces)
                    when {
                        full != null -> out += Token(full, false) // "10"
                        first != null && t[1] in suitLookalikes -> out += Token(first, true) // "QV" = Q♥
                        t[0].isLetter() && t[1].isLetter() -> return null // Wort wie "TO", "AT", "BJ"
                        else -> out += null // z. B. Handwert "19"
                    }
                }
            }
        }
        return out
    }
}
