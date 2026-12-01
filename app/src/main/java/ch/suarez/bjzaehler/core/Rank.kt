package ch.suarez.bjzaehler.core

/**
 * Kartenrang mit Hi-Lo-Wert und Blackjack-Punkten (Ass = 11).
 * [PICTURE] = Bildkarte (Bube, Dame oder König), wenn nur erkannt wurde, dass es eine Bildkarte ist.
 */
enum class Rank(val label: String, val hiLo: Int, val points: Int, val spoken: String) {
    TWO("2", 1, 2, "Zwei"),
    THREE("3", 1, 3, "Drei"),
    FOUR("4", 1, 4, "Vier"),
    FIVE("5", 1, 5, "Fünf"),
    SIX("6", 1, 6, "Sechs"),
    SEVEN("7", 0, 7, "Sieben"),
    EIGHT("8", 0, 8, "Acht"),
    NINE("9", 0, 9, "Neun"),
    TEN("10", -1, 10, "Zehn"),
    JACK("J", -1, 10, "Bube"),
    QUEEN("Q", -1, 10, "Dame"),
    KING("K", -1, 10, "König"),
    PICTURE("Bild", -1, 10, "Bild"),
    ACE("A", -1, 11, "Ass");

    /** Blackjack-Wertklasse: alle Zehner und Bilder sind gleich (für Zählung und Strategie). */
    val valueClass: Rank
        get() = when (this) {
            JACK, QUEEN, KING, PICTURE -> TEN
            else -> this
        }

    companion object {
        fun ofPips(n: Int): Rank? = when (n) {
            2 -> TWO
            3 -> THREE
            4 -> FOUR
            5 -> FIVE
            6 -> SIX
            7 -> SEVEN
            8 -> EIGHT
            9 -> NINE
            10 -> TEN
            else -> null
        }

        fun fromLabel(s: String): Rank? = values().firstOrNull { it.label == s }
    }
}
