package ch.suarez.bjzaehler.core

import kotlin.math.hypot
import kotlin.math.max

enum class Move(val de: String) {
    HIT("Ziehen"),
    STAND("Stehen"),
    DOUBLE("Verdoppeln"),
    SPLIT("Splitten"),
    BUST("Überkauft"),
    BLACKJACK("Blackjack!"),
}

data class HandValue(val total: Int, val soft: Boolean)

/**
 * Vorschlag für eine Hand.
 * @param hand  z. B. "Hart 16 vs 10"
 * @param deviation  true, wenn der True Count die Basic Strategy überstimmt (Illustrious 18)
 * @param note  Zusatzinfo, z. B. "Abweichung: TC ≥ +4"
 */
data class Advice(
    val move: Move,
    val hand: String,
    val deviation: Boolean = false,
    val note: String? = null,
)

/**
 * Basic Strategy für Mehrdeck-Blackjack (4–8 Decks), Dealer steht auf Soft 17,
 * Verdoppeln nach Split erlaubt, keine Surrender-Option.
 * Dazu die "Illustrious 18"-Abweichungen nach Hi-Lo True Count.
 */
object Strategy {

    fun value(cards: List<Rank>): HandValue {
        var sum = 0
        var aces = 0
        for (c in cards) {
            if (c == Rank.ACE) {
                aces++
                sum += 1
            } else {
                sum += c.points
            }
        }
        return if (aces > 0 && sum + 10 <= 21) HandValue(sum + 10, true) else HandValue(sum, false)
    }

    /** Versicherung lohnt sich ab True Count +3. */
    fun takeInsurance(tc: Double): Boolean = tc >= 3.0

    fun upLabel(up: Rank): String = if (up == Rank.ACE) "A" else up.points.toString()

    fun advise(cards: List<Rank>, up: Rank, tc: Double): Advice {
        val d = up.points // 2..10, Ass = 11
        val upL = upLabel(up)
        val v = value(cards)
        val two = cards.size == 2

        if (v.total > 21) return Advice(Move.BUST, "${v.total} vs $upL")
        if (two && v.total == 21) return Advice(Move.BLACKJACK, "Blackjack vs $upL")

        // ---- Paare ----
        if (two && cards[0].points == cards[1].points) {
            val p = cards[0].points
            val pl = if (p == 11) "A" else p.toString()
            val lab = "Paar $pl/$pl vs $upL"
            val split = when (p) {
                11, 8 -> true
                9 -> d in 2..6 || d in 8..9
                7, 3, 2 -> d in 2..7
                6 -> d in 2..6
                4 -> d in 5..6
                else -> false // 5/5 und 10/10 nie (ausser Abweichungen unten)
            }
            if (split) return Advice(Move.SPLIT, lab)
            if (p == 10 && d == 5 && tc >= 5.0) return Advice(Move.SPLIT, lab, true, "Abweichung: TC ≥ +5")
            if (p == 10 && d == 6 && tc >= 4.0) return Advice(Move.SPLIT, lab, true, "Abweichung: TC ≥ +4")
            // sonst als normale Hand weiter
        }

        // ---- Soft-Hände (Ass zählt 11) ----
        if (v.soft) {
            val t = v.total
            val lab = "Soft $t vs $upL"
            val m = when (t) {
                13, 14 -> if (d in 5..6) Move.DOUBLE else Move.HIT
                15, 16 -> if (d in 4..6) Move.DOUBLE else Move.HIT
                17 -> if (d in 3..6) Move.DOUBLE else Move.HIT
                18 -> when {
                    d in 3..6 -> Move.DOUBLE
                    d >= 9 -> Move.HIT
                    else -> Move.STAND // gegen 2, 7, 8
                }
                in 19..21 -> Move.STAND
                else -> Move.HIT // Soft 12 (A/A ohne Split)
            }
            if (m == Move.DOUBLE && !two) {
                return Advice(if (t == 18) Move.STAND else Move.HIT, lab, false, "Verdoppeln nicht mehr möglich")
            }
            return Advice(m, lab)
        }

        // ---- Hart ----
        val t = v.total
        val lab = "Hart $t vs $upL"

        fun finish(m: Move, dev: Boolean = false, note: String? = null): Advice =
            if (m == Move.DOUBLE && !two) {
                Advice(Move.HIT, lab, dev, "Verdoppeln nicht mehr möglich")
            } else {
                Advice(m, lab, dev, note)
            }

        /** Ab True Count [index] gilt [above], darunter [below]. [base] = Basic-Strategy-Zug. */
        fun index(base: Move, above: Move, below: Move, index: Double, shown: String): Advice {
            val m = if (tc >= index) above else below
            val dev = m != base
            val note = if (!dev) null else if (m == above) "Abweichung: TC $shown" else "Abweichung: TC unter ${shown.removePrefix("≥ ")}"
            return finish(m, dev, note)
        }

        return when {
            t <= 8 -> finish(Move.HIT)
            t == 9 -> when (d) {
                in 3..6 -> finish(Move.DOUBLE)
                2 -> index(Move.HIT, Move.DOUBLE, Move.HIT, 1.0, "≥ +1")
                7 -> index(Move.HIT, Move.DOUBLE, Move.HIT, 3.0, "≥ +3")
                else -> finish(Move.HIT)
            }
            t == 10 -> when (d) {
                in 2..9 -> finish(Move.DOUBLE)
                else -> index(Move.HIT, Move.DOUBLE, Move.HIT, 4.0, "≥ +4") // vs 10 und vs A
            }
            t == 11 -> if (d == 11) {
                index(Move.HIT, Move.DOUBLE, Move.HIT, 1.0, "≥ +1")
            } else {
                finish(Move.DOUBLE)
            }
            t == 12 -> when (d) {
                2 -> index(Move.HIT, Move.STAND, Move.HIT, 3.0, "≥ +3")
                3 -> index(Move.HIT, Move.STAND, Move.HIT, 2.0, "≥ +2")
                4 -> index(Move.STAND, Move.STAND, Move.HIT, 0.0, "≥ 0")
                5 -> index(Move.STAND, Move.STAND, Move.HIT, -2.0, "≥ −2")
                6 -> index(Move.STAND, Move.STAND, Move.HIT, -1.0, "≥ −1")
                else -> finish(Move.HIT)
            }
            t == 13 -> when (d) {
                2 -> index(Move.STAND, Move.STAND, Move.HIT, -1.0, "≥ −1")
                3 -> index(Move.STAND, Move.STAND, Move.HIT, -2.0, "≥ −2")
                in 4..6 -> finish(Move.STAND)
                else -> finish(Move.HIT)
            }
            t == 14 -> finish(if (d in 2..6) Move.STAND else Move.HIT)
            t == 15 -> when {
                d in 2..6 -> finish(Move.STAND)
                d == 10 -> index(Move.HIT, Move.STAND, Move.HIT, 4.0, "≥ +4")
                else -> finish(Move.HIT)
            }
            t == 16 -> when {
                d in 2..6 -> finish(Move.STAND)
                d == 10 -> index(Move.HIT, Move.STAND, Move.HIT, 0.01, "> 0")
                d == 9 -> index(Move.HIT, Move.STAND, Move.HIT, 5.0, "≥ +5")
                else -> finish(Move.HIT)
            }
            else -> finish(Move.STAND)
        }
    }
}

/** Karte auf dem Tisch mit Position (für die Gruppierung in Hände). */
data class CardOnTable(val rank: Rank, val cx: Float, val cy: Float, val h: Float)

/**
 * Gruppiert Spielerkarten in Hände: Karten, die nahe beieinander liegen
 * (überlappend, wie im Casino), gehören zur selben Hand. Sortiert von links nach rechts.
 */
object HandGrouper {
    fun group(cards: List<CardOnTable>, linkFactor: Float = 5.5f): List<List<CardOnTable>> {
        val n = cards.size
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            return r
        }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val a = cards[i]
                val b = cards[j]
                if (hypot(a.cx - b.cx, a.cy - b.cy) <= linkFactor * max(a.h, b.h)) {
                    val ri = find(i)
                    val rj = find(j)
                    if (ri != rj) parent[ri] = rj
                }
            }
        }
        return (0 until n)
            .groupBy { find(it) }
            .values
            .map { idx -> idx.map { cards[it] } }
            .sortedBy { hand -> hand.map { it.cx }.average() }
    }
}
