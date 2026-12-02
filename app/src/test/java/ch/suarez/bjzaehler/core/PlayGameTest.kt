package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayGameTest {

    private fun tipAt(g: PlayGame, seat: Int, hand: Int = 0) = g.tips().first { it.target == Target(seat, hand) }

    @Test
    fun dealOrderLikeCasino() {
        val g = PlayGame(seats = 3)
        // erste Runde: Platz 1, 2, 3, dann Dealer, dann zweite Karten
        val seq = ArrayList<Target>()
        for (r in listOf(Rank.TEN, Rank.FIVE, Rank.NINE, Rank.SIX, Rank.SIX, Rank.FIVE, Rank.TWO)) {
            seq += g.target
            g.add(r)
        }
        assertEquals(listOf(Target(0), Target(1), Target(2), Target.Dealer, Target(0), Target(1), Target(2)), seq)
        // nach dem Austeilen: erster Platz ist dran
        assertEquals(Target(0), g.target)
        assertEquals(listOf(Rank.SIX), g.dealer)
        // Zählstand: 10(-1) 5(+1) 9(0) 6(+1) 6(+1) 5(+1) 2(+1) = +4
        assertEquals(4, g.counter.runningCount)
    }

    @Test
    fun tipsForEveryPlayer() {
        val g = PlayGame(seats = 3, decks = 6)
        // P1: 10+6 = 16, P2: 5+5 = 10, P3: 9+2 = 11, Dealer zeigt 10
        listOf(Rank.TEN, Rank.FIVE, Rank.NINE, Rank.TEN, Rank.SIX, Rank.FIVE, Rank.TWO).forEach { g.add(it) }
        val tips = g.tips()
        assertEquals(3, tips.size)
        // RC = -1+1+0-1+1+1+1 = +2 → TC ≈ 2/5.87 ≈ +0.34 → 16 vs 10 stehen (Abweichung ab > 0)
        assertEquals(Move.STAND, tipAt(g, 0).advice!!.move)
        assertTrue(tipAt(g, 0).advice!!.deviation)
        assertEquals(Move.HIT, tipAt(g, 1).advice!!.move) // 10 vs 10 unter +4: ziehen
        assertEquals(Move.DOUBLE, tipAt(g, 2).advice!!.move) // 11 vs 10
    }

    @Test
    fun handStaysUntilBustOrNext() {
        val g = PlayGame(seats = 2)
        listOf(Rank.TEN, Rank.SEVEN, Rank.SIX, Rank.TWO, Rank.NINE).forEach { g.add(it) }
        // P1: 10+2 = 12, P2: 7+9 = 16, Dealer 6
        assertEquals(Target(0), g.target)
        g.add(Rank.THREE) // P1 15 → bleibt dran
        assertEquals(Target(0), g.target)
        g.add(Rank.KING) // P1 25 → überkauft → P2
        assertEquals(Move.BUST, tipAt(g, 0).advice!!.move)
        assertEquals(Target(1), g.target)
        g.next() // P2 steht → Dealer
        assertEquals(Target.Dealer, g.target)
        g.add(Rank.TEN) // Dealer 16 → zieht
        assertEquals(Move.HIT, g.dealerMove)
        g.add(Rank.TWO) // Dealer 18 → steht
        assertEquals(Move.STAND, g.dealerMove)
        assertEquals(Outcome.LOSE, tipAt(g, 0).outcome)
        assertEquals(Outcome.LOSE, tipAt(g, 1).outcome) // 16 gegen 18
    }

    @Test
    fun splitAndUndo() {
        val g = PlayGame(seats = 1)
        listOf(Rank.EIGHT, Rank.SIX, Rank.EIGHT).forEach { g.add(it) }
        assertEquals(Move.SPLIT, tipAt(g, 0).advice!!.move)
        assertTrue(g.canSplit)
        assertTrue(g.split())
        assertEquals(2, g.hands(0).size)
        assertEquals(Target(0, 0), g.target)
        g.add(Rank.THREE) // Hand 1: 8+3 = 11 → verdoppeln (nach Split erlaubt)
        assertEquals(Move.DOUBLE, tipAt(g, 0, 0).advice!!.move)
        g.next()
        assertEquals(Target(0, 1), g.target)
        g.add(Rank.ACE) // Hand 2: 8+A = 19, kein Blackjack
        assertEquals(Move.STAND, tipAt(g, 0, 1).advice!!.move)
        val rc = g.counter.runningCount
        assertTrue(g.undo()) // Ass weg
        assertEquals(rc + 1, g.counter.runningCount)
        assertTrue(g.undo()) // 3 weg
        assertTrue(g.undo()) // Split zurück
        assertEquals(1, g.hands(0).size)
        assertEquals(listOf(Rank.EIGHT, Rank.EIGHT), g.hands(0)[0].cards)
        assertFalse(g.hands(0)[0].split)
    }

    @Test
    fun splitTwentyOneIsNotBlackjack() {
        val g = PlayGame(seats = 1)
        listOf(Rank.ACE, Rank.NINE, Rank.ACE).forEach { g.add(it) }
        g.split()
        g.add(Rank.KING)
        assertEquals(Move.STAND, tipAt(g, 0, 0).advice!!.move)
    }

    @Test
    fun insuranceByTrueCount() {
        val g = PlayGame(seats = 2, decks = 1)
        // viele kleine Karten vorher → hoher True Count
        repeat(10) { g.counter.addRank(Rank.FIVE, false) }
        listOf(Rank.TEN, Rank.NINE, Rank.ACE, Rank.SEVEN, Rank.EIGHT).forEach { g.add(it) }
        assertEquals(true, g.insurance)
        assertEquals(true, tipAt(g, 0).insurance)
        g.newShoe()
        listOf(Rank.TEN, Rank.NINE, Rank.ACE, Rank.SEVEN, Rank.EIGHT).forEach { g.add(it) }
        assertEquals(false, g.insurance)
    }

    @Test
    fun blackjackAndOutcome() {
        val g = PlayGame(seats = 2)
        listOf(Rank.ACE, Rank.TEN, Rank.NINE, Rank.KING, Rank.EIGHT).forEach { g.add(it) }
        assertEquals(Move.BLACKJACK, tipAt(g, 0).advice!!.move)
        // P1 hat Blackjack → P2 ist dran
        assertEquals(Target(1), g.target)
        g.next()
        g.add(Rank.SEVEN) // Dealer 9+7 = 16
        g.add(Rank.SIX) // 22 überkauft
        assertEquals(Move.BUST, g.dealerMove)
        assertEquals(Outcome.BLACKJACK, tipAt(g, 0).outcome)
        assertEquals(Outcome.WIN, tipAt(g, 1).outcome)
    }

    @Test
    fun freeSeatsAndNewRound() {
        val g = PlayGame(seats = 3)
        assertTrue(g.toggleSeat(1)) // Platz 2 frei
        listOf(Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX).forEach { g.add(it) }
        assertTrue(g.hands(1)[0].cards.isEmpty())
        assertEquals(listOf(Rank.TWO, Rank.FIVE), g.hands(0)[0].cards)
        assertEquals(listOf(Rank.THREE, Rank.SIX), g.hands(2)[0].cards)
        assertFalse(g.toggleSeat(0)) // Platz mit Karten bleibt
        val rc = g.counter.runningCount
        g.newRound()
        assertTrue(g.dealer.isEmpty())
        assertEquals(rc, g.counter.runningCount)
        assertTrue(g.undo()) // Runde zurückholen
        assertEquals(listOf(Rank.FOUR), g.dealer)
    }

    @Test
    fun saveAndRestore() {
        val g = PlayGame(seats = 2)
        listOf(Rank.EIGHT, Rank.TEN, Rank.SIX, Rank.EIGHT, Rank.QUEEN).forEach { g.add(it) }
        g.split()
        val data = g.serialize()
        val h = PlayGame()
        h.restore(data)
        assertEquals(2, h.seats)
        assertEquals(2, h.hands(0).size)
        assertTrue(h.hands(0)[1].split)
        assertEquals(listOf(Rank.SIX), h.dealer)
        assertEquals(listOf(Rank.TEN, Rank.QUEEN), h.hands(1)[0].cards)
        assertEquals(g.target, h.target)
    }
}
