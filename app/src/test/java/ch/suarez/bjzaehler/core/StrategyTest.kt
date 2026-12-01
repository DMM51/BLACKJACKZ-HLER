package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyTest {
    private fun move(tc: Double, up: Rank, vararg c: Rank) = Strategy.advise(c.toList(), up, tc).move

    @Test
    fun basicAndDeviations() {
        assertEquals(Move.HIT, move(-1.0, Rank.TEN, Rank.TEN, Rank.SIX))
        assertEquals(Move.STAND, move(1.0, Rank.TEN, Rank.KING, Rank.SIX))
        assertEquals(Move.SPLIT, move(0.0, Rank.TEN, Rank.EIGHT, Rank.EIGHT))
        assertEquals(Move.STAND, move(0.0, Rank.SIX, Rank.TEN, Rank.PICTURE))
        assertEquals(Move.SPLIT, move(4.5, Rank.SIX, Rank.PICTURE, Rank.TEN))
        assertEquals(Move.HIT, move(0.0, Rank.ACE, Rank.SIX, Rank.FIVE))
        assertEquals(Move.DOUBLE, move(1.2, Rank.ACE, Rank.SIX, Rank.FIVE))
        assertEquals(Move.DOUBLE, move(0.0, Rank.FOUR, Rank.ACE, Rank.SEVEN))
        assertEquals(Move.BLACKJACK, move(0.0, Rank.FOUR, Rank.ACE, Rank.KING))
        assertEquals(Move.STAND, move(2.5, Rank.THREE, Rank.TEN, Rank.TWO))
        assertEquals(Move.HIT, move(1.5, Rank.THREE, Rank.TEN, Rank.TWO))
        assertTrue(Strategy.takeInsurance(3.0))
        assertFalse(Strategy.takeInsurance(2.9))
    }

    @Test
    fun counter() {
        val c = CardCounter(6)
        listOf(Rank.TWO, Rank.FIVE, Rank.KING, Rank.SEVEN, Rank.SIX).forEach { c.addRank(it, true) }
        assertEquals(2, c.runningCount)
        assertEquals(5, c.cardsSeen)
        val e = c.last()!!
        assertTrue(c.remove(e.id))
        assertEquals(1, c.runningCount)
    }
}
