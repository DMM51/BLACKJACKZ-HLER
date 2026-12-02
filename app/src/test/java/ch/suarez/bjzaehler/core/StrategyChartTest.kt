package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Prüft jedes Feld der Basic-Strategy-Tabelle (4–8 Decks, Dealer steht auf Soft 17,
 * Verdoppeln nach Split, keine Aufgabe) bei True Count 0.
 * Spalten: Dealer 2 3 4 5 6 7 8 9 10 A. H = ziehen, S = stehen, D = verdoppeln, P = splitten.
 */
class StrategyChartTest {

    private val ups = listOf(Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX, Rank.SEVEN, Rank.EIGHT, Rank.NINE, Rank.TEN, Rank.ACE)

    private fun code(m: Move) = when (m) {
        Move.HIT -> 'H'
        Move.STAND -> 'S'
        Move.DOUBLE -> 'D'
        Move.SPLIT -> 'P'
        Move.BUST -> 'X'
        Move.BLACKJACK -> 'B'
    }

    private fun check(name: String, cards: List<Rank>, row: String) {
        val got = ups.map { code(Strategy.advise(cards, it, 0.0).move) }.joinToString("")
        assertEquals(name, row, got)
    }

    private val r = mapOf(2 to Rank.TWO, 3 to Rank.THREE, 4 to Rank.FOUR, 5 to Rank.FIVE, 6 to Rank.SIX, 7 to Rank.SEVEN, 8 to Rank.EIGHT, 9 to Rank.NINE, 10 to Rank.TEN, 11 to Rank.ACE)

    @Test
    fun hardTotals() {
        val hard = mapOf(
            5 to (2 to 3), 6 to (2 to 4), 7 to (2 to 5), 8 to (3 to 5), 9 to (2 to 7), 10 to (2 to 8), 11 to (2 to 9),
            12 to (2 to 10), 13 to (3 to 10), 14 to (4 to 10), 15 to (5 to 10), 16 to (6 to 10), 17 to (7 to 10),
        )
        val chart = mapOf(
            5 to "HHHHHHHHHH", 6 to "HHHHHHHHHH", 7 to "HHHHHHHHHH", 8 to "HHHHHHHHHH",
            9 to "HDDDDHHHHH", 10 to "DDDDDDDDHH", 11 to "DDDDDDDDDH",
            12 to "HHSSSHHHHH", 13 to "SSSSSHHHHH", 14 to "SSSSSHHHHH", 15 to "SSSSSHHHHH", 16 to "SSSSSHHHHH",
            17 to "SSSSSSSSSS",
        )
        for ((t, row) in chart) {
            val (a, b) = hard[t]!!
            check("Hart $t", listOf(r[a]!!, r[b]!!), row)
        }
    }

    @Test
    fun softTotals() {
        val chart = mapOf(
            2 to "HHHDDHHHHH", 3 to "HHHDDHHHHH", 4 to "HHDDDHHHHH", 5 to "HHDDDHHHHH",
            6 to "HDDDDHHHHH", 7 to "SDDDDSSHHH", 8 to "SSSSSSSSSS", 9 to "SSSSSSSSSS",
        )
        for ((k, row) in chart) check("A/$k", listOf(Rank.ACE, r[k]!!), row)
    }

    @Test
    fun pairs() {
        val chart = mapOf(
            11 to "PPPPPPPPPP", 10 to "SSSSSSSSSS", 9 to "PPPPPSPPSS", 8 to "PPPPPPPPPP",
            7 to "PPPPPPHHHH", 6 to "PPPPPHHHHH", 5 to "DDDDDDDDHH", 4 to "HHHPPHHHHH",
            3 to "PPPPPPHHHH", 2 to "PPPPPPHHHH",
        )
        for ((k, row) in chart) check("Paar $k", listOf(r[k]!!, r[k]!!), row)
    }

    @Test
    fun countDeviations() {
        // Illustrious 18 (ohne Versicherung, die steht separat)
        fun m(tc: Double, up: Int, a: Int, b: Int) = code(Strategy.advise(listOf(r[a]!!, r[b]!!), r[up]!!, tc).move)
        assertEquals('S', m(0.5, 10, 6, 10)) // 16 vs 10 ab > 0
        assertEquals('S', m(4.0, 10, 5, 10)) // 15 vs 10 ab +4
        assertEquals('P', m(5.0, 5, 10, 10)) // 10/10 vs 5 ab +5
        assertEquals('P', m(4.0, 6, 10, 10)) // 10/10 vs 6 ab +4
        assertEquals('D', m(4.0, 10, 2, 8)) // 10 vs 10 ab +4
        assertEquals('S', m(2.0, 3, 2, 10)) // 12 vs 3 ab +2
        assertEquals('S', m(3.0, 2, 2, 10)) // 12 vs 2 ab +3
        assertEquals('D', m(1.0, 11, 2, 9)) // 11 vs A ab +1
        assertEquals('D', m(1.0, 2, 2, 7)) // 9 vs 2 ab +1
        assertEquals('D', m(4.0, 11, 2, 8)) // 10 vs A ab +4
        assertEquals('D', m(3.0, 7, 2, 7)) // 9 vs 7 ab +3
        assertEquals('S', m(5.0, 9, 6, 10)) // 16 vs 9 ab +5
        assertEquals('H', m(-1.5, 2, 3, 10)) // 13 vs 2 unter −1
        assertEquals('H', m(-0.5, 4, 2, 10)) // 12 vs 4 unter 0
        assertEquals('H', m(-2.5, 5, 2, 10)) // 12 vs 5 unter −2
        assertEquals('H', m(-1.5, 6, 2, 10)) // 12 vs 6 unter −1
        assertEquals('H', m(-2.5, 3, 3, 10)) // 13 vs 3 unter −2
    }
}
