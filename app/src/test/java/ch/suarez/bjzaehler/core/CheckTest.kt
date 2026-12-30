package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bildschirm-Kontrolle: scharfes Kontrollbild holt Karten nach und korrigiert. */
class CheckTest {
    private fun quadAt(cx: Float, cy: Float, w: Float = 60f, h: Float = 84f) =
        Quad(listOf(Pt(cx - w / 2, cy - h / 2), Pt(cx + w / 2, cy - h / 2), Pt(cx + w / 2, cy + h / 2), Pt(cx - w / 2, cy + h / 2)))

    private fun obs(cx: Float, cy: Float, r: Rank?, conf: Float = 0.9f) =
        CardObs(quadAt(cx, cy), Pt(cx / 1000f, cy / 1000f), 84f, CardSide.UP, if (r == null) emptyList() else listOf(r to conf))

    private class Sim {
        val tr = TableTracker()
        var t = 0L
        val counted = ArrayList<Rank>()
        val corrected = ArrayList<Rank>()
        fun live(o: List<CardObs>) = handle(tr.update(o, t.also { t += 150 }))
        fun check(o: List<CardObs>) = handle(tr.ingestCheck(o, t))
        fun handle(ev: List<TableEvent>) {
            for (e in ev) {
                if (e is TableEvent.Counted) counted += e.rank
                if (e is TableEvent.Corrected) corrected += e.newRank
            }
        }
    }

    @Test
    fun checkCatchesUnreadableCard() {
        val s = Sim()
        // Livebild sieht die Karte, kann sie aber nicht lesen
        repeat(8) { s.live(listOf(obs(100f, 100f, Rank.KING), obs(400f, 100f, null))) }
        assertEquals(listOf(Rank.KING), s.counted)
        val card = s.tr.all.first { !it.counted }
        // Kontrollbild kann sie lesen -> sofort nachgeholt
        s.check(listOf(obs(100f, 100f, Rank.KING), obs(402f, 101f, Rank.SIX)))
        assertEquals(listOf(Rank.KING, Rank.SIX), s.counted)
        assertTrue(card.counted)
    }

    @Test
    fun cardOnlyInCheckNeedsSecondSighting() {
        val s = Sim()
        repeat(4) { s.live(listOf(obs(100f, 100f, Rank.KING))) }
        s.check(listOf(obs(100f, 100f, Rank.KING), obs(600f, 300f, Rank.FOUR)))
        assertEquals(listOf(Rank.KING), s.counted)
        repeat(10) { s.live(listOf(obs(100f, 100f, Rank.KING))) }
        s.check(listOf(obs(100f, 100f, Rank.KING), obs(601f, 299f, Rank.FOUR)))
        assertEquals(listOf(Rank.KING, Rank.FOUR), s.counted)
        // weitere Kontrollen zählen sie nicht nochmals
        repeat(3) {
            repeat(10) { s.live(listOf(obs(100f, 100f, Rank.KING))) }
            s.check(listOf(obs(100f, 100f, Rank.KING), obs(600f, 300f, Rank.FOUR)))
        }
        assertEquals(2, s.counted.size)
    }

    @Test
    fun checkCorrectsMisread() {
        val s = Sim()
        repeat(6) { s.live(listOf(obs(100f, 100f, Rank.EIGHT, 0.5f))) }
        assertEquals(listOf(Rank.EIGHT), s.counted)
        s.check(listOf(obs(100f, 100f, Rank.NINE, 0.9f)))
        s.check(listOf(obs(100f, 100f, Rank.NINE, 0.9f)))
        assertEquals(Rank.NINE, s.corrected.last())
    }

    @Test
    fun lostCardNotCountedAgainInSameRound() {
        val s = Sim()
        repeat(6) { s.live(listOf(obs(100f, 100f, Rank.FIVE), obs(400f, 100f, Rank.TWO))) }
        assertEquals(2, s.counted.size)
        // Fünf 8 s nicht gesehen (fällt aus der Verfolgung), dann wieder an gleicher Stelle
        repeat(55) { s.live(listOf(obs(400f, 100f, Rank.TWO))) }
        repeat(6) { s.live(listOf(obs(102f, 99f, Rank.FIVE), obs(400f, 100f, Rank.TWO))) }
        assertEquals(2, s.counted.size)
    }

    @Test
    fun orphanCornersPairToOneCard() {
        fun pip(x: Float, y: Float, code: String, r: Rank) = Pip(r, code, Box(x - 8, y - 10, x + 8, y + 10), 0.8f)
        val pips = listOf(
            pip(100f, 100f, "7H", Rank.SEVEN), pip(150f, 170f, "7H", Rank.SEVEN), // eine Karte, zwei Ecken
            pip(400f, 100f, "KS", Rank.KING), // einzelne Ecke
        )
        val (cards, singles) = Fusion.orphanCorners(pips, emptyList(), 84f, null)
        assertEquals(1, cards.size)
        assertEquals(Rank.SEVEN, cards[0].votes.single().first)
        assertEquals(125f, cards[0].quad.center.x, 0.1f)
        assertEquals(1, singles.size)
    }
}

class ManualCardTest {
    private fun quadAt(cx: Float, cy: Float) =
        Quad(listOf(Pt(cx - 30, cy - 42), Pt(cx + 30, cy - 42), Pt(cx + 30, cy + 42), Pt(cx - 30, cy + 42)))

    @Test
    fun manualCardStaysAndIsNotRecounted() {
        val tr = TableTracker()
        var t = 1000L
        val c = tr.addManual(quadAt(300f, 300f), Pt(0.3f, 0.3f), 84f, Rank.SEVEN, t)
        // Kamera sieht nichts: Karte bleibt (gehört weiter zur Hand)
        repeat(40) { t += 150; tr.update(emptyList(), t) }
        assertTrue(tr.all.contains(c))
        // Kamera erkennt die Karte später doch: keine zweite Zählung
        var counted = 0
        repeat(8) {
            t += 150
            counted += tr.update(listOf(CardObs(quadAt(302f, 299f), Pt(0.3f, 0.3f), 84f, CardSide.UP, listOf(Rank.SEVEN to 0.9f))), t)
                .count { it is TableEvent.Counted }
        }
        assertEquals(0, counted)
        // ohne weitere Eingaben verfällt sie irgendwann (neue Runde)
        var cleared = false
        repeat(400) { t += 150; if (tr.update(emptyList(), t).any { it is TableEvent.RoundCleared }) cleared = true }
        assertTrue(cleared)
        assertTrue(tr.all.isEmpty())
    }
}
