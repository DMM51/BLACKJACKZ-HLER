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
