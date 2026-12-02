package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    private fun quadAt(cx: Float, cy: Float, w: Float = 60f, h: Float = 84f) =
        Quad(listOf(Pt(cx - w / 2, cy - h / 2), Pt(cx + w / 2, cy - h / 2), Pt(cx + w / 2, cy + h / 2), Pt(cx - w / 2, cy + h / 2)))

    private fun obs(cx: Float, cy: Float, r: Rank?, conf: Float = 0.9f, down: Boolean = false) =
        CardObs(quadAt(cx, cy), Pt(cx / 1000f, cy / 1000f), 84f, if (down) CardSide.DOWN else CardSide.UP, if (r == null) emptyList() else listOf(r to conf))

    private class Sim {
        val tr = TableTracker()
        var t = 0L
        val counted = ArrayList<Rank>()
        var cleared = false
        fun step(o: List<CardObs>) {
            t += 150
            for (e in tr.update(o, t)) {
                if (e is TableEvent.Counted) counted += e.rank
                if (e is TableEvent.RoundCleared) cleared = true
            }
        }
    }

    @Test
    fun eachCardCountedOnce() {
        val s = Sim()
        repeat(10) { s.step(listOf(obs(100f, 100f, Rank.FIVE), obs(300f, 100f, Rank.KING))) }
        assertEquals(2, s.counted.size)
        // Hand verdeckt die Fünf kurz
        repeat(7) { s.step(listOf(obs(300f, 100f, Rank.KING))) }
        repeat(5) { s.step(listOf(obs(100f, 100f, Rank.FIVE), obs(300f, 100f, Rank.KING))) }
        assertEquals(2, s.counted.size)
        // Fünf etwas verschoben
        repeat(8) { s.step(listOf(obs(190f, 120f, Rank.FIVE), obs(300f, 100f, Rank.KING))) }
        assertEquals(2, s.counted.size)
        // zweite Fünf an anderer Stelle
        repeat(8) { s.step(listOf(obs(190f, 120f, Rank.FIVE), obs(300f, 100f, Rank.KING), obs(600f, 400f, Rank.FIVE))) }
        assertEquals(3, s.counted.size)
    }

    @Test
    fun faceDownCountedOnlyWhenTurned() {
        val s = Sim()
        repeat(6) { s.step(listOf(obs(800f, 100f, null, down = true))) }
        assertEquals(0, s.counted.size)
        repeat(6) { s.step(listOf(obs(800f, 100f, Rank.ACE))) }
        assertEquals(listOf(Rank.ACE), s.counted)
    }

    @Test
    fun singleFrameDoesNotCount() {
        val s = Sim()
        s.step(listOf(obs(100f, 100f, Rank.TWO)))
        assertEquals(0, s.counted.size)
    }

    @Test
    fun emptyTableStartsNewRound() {
        val s = Sim()
        repeat(6) { s.step(listOf(obs(100f, 100f, Rank.FIVE))) }
        repeat(25) { s.step(emptyList()) }
        assertTrue(s.cleared)
        repeat(6) { s.step(listOf(obs(100f, 100f, Rank.FIVE))) }
        assertEquals(2, s.counted.size)
    }

    @Test
    fun majorityAndCorrection() {
        val tr = TableTracker()
        var t = 0L
        val ev = ArrayList<TableEvent>()
        fun step(r: Rank, c: Float) {
            t += 150
            ev += tr.update(listOf(obs(100f, 100f, r, c)), t)
        }
        repeat(4) { step(Rank.NINE, 0.6f) }
        step(Rank.EIGHT, 0.4f)
        assertEquals(Rank.NINE, ev.filterIsInstance<TableEvent.Counted>().single().rank)
        repeat(12) { step(Rank.EIGHT, 0.9f) }
        assertEquals(Rank.EIGHT, ev.filterIsInstance<TableEvent.Corrected>().last().newRank)
    }

    @Test
    fun seatsInSemicircle() {
        val far = TableLayout(seats = 3, dealerFar = true, center = Pt(0f, 2f), radius = 1f)
        assertEquals(TableLayout.DEALER, far.zoneOf(Pt(0f, 2.1f)))
        assertEquals(0, far.zoneOf(Pt(0.9f, 1.9f)))
        assertEquals(1, far.zoneOf(Pt(0f, 1f)))
        assertEquals(2, far.zoneOf(Pt(-0.9f, 1.9f)))
        val near = TableLayout(seats = 3, dealerFar = false, center = Pt(0f, 1f), radius = 1f)
        assertEquals(0, near.zoneOf(Pt(-0.9f, 1.1f)))
        assertEquals(2, near.zoneOf(Pt(0.9f, 1.1f)))
    }

    @Test
    fun tableViewRoundTrip() {
        val v = TableView.of(1920, 1080, 40f)
        for ((x, y) in listOf(100f to 900f, 960f to 540f, 1800f to 300f)) {
            val t = v.toTable(x, y)!!
            val back = v.toImage(t.x, t.y)!!
            assertEquals(x, back.x, 0.05f)
            assertEquals(y, back.y, 0.05f)
        }
    }
}

class LayoutTest {
    @Test
    fun seatsEvenlySpacedOnFlatArc() {
        val lay = TableLayout(seats = 7, dealerFar = true, center = Pt(0f, 2f), radius = 1f, depth = 0.55f)
        val pts = (0 until 7).map { lay.seatCenter(it) }
        val gaps = pts.zipWithNext { a, b -> a.dist(b) }
        val avg = gaps.average().toFloat()
        gaps.forEach { assertEquals(avg, it, avg * 0.03f) }
        // flach: Bogenmitte nur gut halb so tief wie breit
        assertEquals(0.55f, 2f - lay.pointAt(0.5f, 1f).y, 0.01f)
        // jede Platzmitte wird ihrem Platz zugeordnet
        pts.forEachIndexed { i, p -> assertEquals(i, lay.zoneOf(p)) }
    }

    @Test
    fun fitsTableToCards() {
        // Dealer oben in der Mitte, drei Spieler auf einem flachen Bogen davor
        val len = 0.1f
        val dealer = listOf(Pt(-0.05f, 2f), Pt(0.05f, 2f))
        val p1 = listOf(Pt(0.55f, 1.8f), Pt(0.62f, 1.82f))
        val p2 = listOf(Pt(-0.05f, 1.6f), Pt(0.05f, 1.6f))
        val p3 = listOf(Pt(-0.6f, 1.8f), Pt(-0.53f, 1.79f))
        val lay = TableLayout.fitToCards(dealer + p1 + p2 + p3, len, 3, true)!!
        dealer.forEach { assertEquals(TableLayout.DEALER, lay.zoneOf(it)) }
        p1.forEach { assertEquals(0, lay.zoneOf(it)) }
        p2.forEach { assertEquals(1, lay.zoneOf(it)) }
        p3.forEach { assertEquals(2, lay.zoneOf(it)) }
        assertTrue(lay.depth < 0.8f)
    }
}
