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
        // rechte Hand (Index 0) bekommt zuerst die zweite Karte
        assertEquals(Target(0, 0), g.target)
        g.add(Rank.THREE) // rechts: 8+3 = 11
        assertEquals(Target(0, 1), g.target) // dann links
        g.add(Rank.ACE) // links: 8+A = 19
        assertEquals(Target(0, 0), g.target) // Entscheidung beginnt wieder rechts
        assertEquals(Move.DOUBLE, tipAt(g, 0, 0).advice!!.move) // nach Split verdoppeln erlaubt
        assertEquals(Move.STAND, tipAt(g, 0, 1).advice!!.move)
        g.next()
        assertEquals(Target(0, 1), g.target)
        g.next()
        assertEquals(Target.Dealer, g.target)
        val rc = g.counter.runningCount
        assertTrue(g.undo()) // Weiter zählt nicht als Schritt → Ass weg
        assertEquals(rc + 1, g.counter.runningCount)
        assertTrue(g.undo()) // 3 weg
        assertTrue(g.undo()) // Split zurück
        assertEquals(1, g.hands(0).size)
        assertEquals(listOf(Rank.EIGHT, Rank.EIGHT), g.hands(0)[0].cards)
        assertFalse(g.hands(0)[0].split)
    }

    @Test
    fun splitHandBustMovesLeft() {
        val g = PlayGame(seats = 2)
        listOf(Rank.EIGHT, Rank.TEN, Rank.SIX, Rank.EIGHT, Rank.NINE).forEach { g.add(it) }
        g.split()
        g.add(Rank.FIVE) // rechts 13
        g.add(Rank.TEN) // links 18
        assertEquals(Target(0, 0), g.target)
        g.add(Rank.KING) // rechts 23 → überkauft → links
        assertEquals(Target(0, 1), g.target)
        g.next() // links steht → Platz 2
        assertEquals(Target(1), g.target)
    }

    @Test
    fun splitTwentyOneIsNotBlackjack() {
        val g = PlayGame(seats = 1)
        listOf(Rank.ACE, Rank.NINE, Rank.ACE).forEach { g.add(it) }
        g.split()
        g.add(Rank.KING)
        assertEquals(Move.STAND, tipAt(g, 0, 0).advice!!.move)
        assertEquals(Target(0, 1), g.target)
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

class CorrectionTest {

    private fun deal(): PlayGame {
        val g = PlayGame(seats = 3)
        // P1 10, P2 5, P3 9, Dealer 6, P1 6, P2 5, P3 2
        listOf(Rank.TEN, Rank.FIVE, Rank.NINE, Rank.SIX, Rank.SIX, Rank.FIVE, Rank.TWO).forEach { g.add(it) }
        return g
    }

    @Test
    fun replaceOnlyThatSeat() {
        val g = deal()
        val rc = g.counter.runningCount // −1 +1 0 +1 +1 +1 +1 = +4
        assertEquals(4, rc)
        val t = g.target
        // Platz 2, erste Karte war eine 10 statt 5
        assertTrue(g.replaceCard(Target(1), 0, Rank.TEN))
        assertEquals(listOf(Rank.TEN, Rank.FIVE), g.hands(1)[0].cards)
        assertEquals(2, g.counter.runningCount) // +1 → −1
        assertEquals(7, g.counter.cardsSeen) // keine Karte dazu
        assertEquals(t, g.target) // Auswahl springt nicht
        // andere Plätze unverändert
        assertEquals(listOf(Rank.TEN, Rank.SIX), g.hands(0)[0].cards)
        assertEquals(listOf(Rank.NINE, Rank.TWO), g.hands(2)[0].cards)
        assertTrue(g.undo())
        assertEquals(listOf(Rank.FIVE, Rank.FIVE), g.hands(1)[0].cards)
        assertEquals(4, g.counter.runningCount)
    }

    @Test
    fun removeAndAddWithoutJumping() {
        val g = deal()
        val t = g.target
        assertTrue(g.removeCard(Target(2), 1)) // P3: die 2 war zu viel
        assertEquals(listOf(Rank.NINE), g.hands(2)[0].cards)
        assertEquals(3, g.counter.runningCount)
        assertEquals(6, g.counter.cardsSeen)
        assertTrue(g.addCardTo(Target(2), Rank.ACE)) // richtig war ein Ass
        assertEquals(listOf(Rank.NINE, Rank.ACE), g.hands(2)[0].cards)
        assertEquals(2, g.counter.runningCount)
        assertEquals(t, g.target)
        // Dealer korrigieren
        assertTrue(g.replaceCard(Target.Dealer, 0, Rank.ACE))
        assertEquals(listOf(Rank.ACE), g.dealer)
        assertEquals(0, g.counter.runningCount) // 6 (+1) → Ass (−1)
        // alles zurück
        assertTrue(g.undo())
        assertTrue(g.undo())
        assertTrue(g.undo())
        assertEquals(listOf(Rank.NINE, Rank.TWO), g.hands(2)[0].cards)
        assertEquals(4, g.counter.runningCount)
        assertEquals(7, g.counter.cardsSeen)
    }

    @Test
    fun correctionsSurviveSaving() {
        val g = deal()
        val h = PlayGame()
        h.counter.restore(g.counter.serialize())
        h.restore(g.serialize())
        assertTrue(h.replaceCard(Target(0), 1, Rank.TWO)) // 6 → 2: Zählstand gleich (+1)
        assertEquals(4, h.counter.runningCount)
        assertTrue(h.replaceCard(Target(0), 1, Rank.KING)) // 2 → K: +1 → −1
        assertEquals(2, h.counter.runningCount)
        assertEquals(7, h.counter.cardsSeen)
    }

    @Test
    fun oldSaveWithoutIds() {
        // Spielstand aus älterer Version (ohne IDs)
        val g = PlayGame()
        g.counter.restore("6|10,-1,0;5,1,0;9,0,0;6,1,0;6,1,0;5,1,0;2,1,0")
        g.restore("v1|3|1111111|6|10,6;5,5;9,2;;;;|0,0")
        assertEquals(4, g.counter.runningCount)
        assertTrue(g.replaceCard(Target(2), 1, Rank.TEN)) // 2 → 10
        assertEquals(2, g.counter.runningCount)
        assertEquals(7, g.counter.cardsSeen)
    }
}

class PlayGuideTest {

    @Test
    fun walksThroughTheRound() {
        val g = PlayGame(seats = 2, decks = 6)
        var s = PlayGuide.of(g)
        assertEquals("1 · EINSATZ", s.step)
        assertTrue(s.main.startsWith("Wenig setzen"))
        g.add(Rank.TEN)
        s = PlayGuide.of(g)
        assertEquals("2 · AUSTEILEN", s.step)
        assertTrue(s.main.contains("Platz 2"))
        g.add(Rank.SEVEN)
        assertTrue(PlayGuide.of(g).main.contains("Dealer"))
        g.add(Rank.SIX) // Dealer 6
        g.add(Rank.SIX) // P1 16
        g.add(Rank.FOUR) // P2 11
        s = PlayGuide.of(g)
        assertEquals("4 · PLATZ 1", s.step)
        assertEquals(Move.STAND, s.move)
        assertTrue(s.hint!!.contains("Hart 16 gegen 6"))
        g.next()
        s = PlayGuide.of(g)
        assertEquals("4 · PLATZ 2", s.step)
        assertEquals(Move.DOUBLE, s.move)
        g.add(Rank.NINE) // 20
        g.next()
        s = PlayGuide.of(g)
        assertEquals("5 · DEALER", s.step)
        g.add(Rank.TEN) // Dealer 16
        assertTrue(PlayGuide.of(g).main.startsWith("Dealer zieht"))
        g.add(Rank.TWO) // 18
        s = PlayGuide.of(g)
        assertEquals("6 · ABRECHNEN", s.step)
        assertTrue(s.main.startsWith("1 gewonnen, 1 verloren"))
    }

    @Test
    fun insuranceAndBets() {
        val g = PlayGame(seats = 1, decks = 1)
        repeat(12) { g.counter.addRank(Rank.FIVE, false) }
        var s = PlayGuide.of(g, unitFr = 5)
        assertTrue(s.main.startsWith("Mehr setzen"))
        assertTrue(s.main.contains("Fr."))
        listOf(Rank.TEN, Rank.ACE, Rank.NINE).forEach { g.add(it) }
        s = PlayGuide.of(g)
        assertEquals("3 · VERSICHERUNG", s.step)
        assertEquals(GuideTone.INSURANCE_YES, s.tone)
        assertTrue(s.hint!!.contains("Danach Platz 1"))
        // nach dem Zug ist die Versicherung vorbei
        g.next()
        assertEquals("5 · DEALER", PlayGuide.of(g).step)
        assertEquals("1 Einheit", PlayGuide.betText(1, 0))
        assertEquals("3 × 10 Fr. = 30 Fr.", PlayGuide.betText(3, 10))
    }
}

class VoiceParserTest {

    private fun cards(s: String) = VoiceParser.parse(s)

    @Test
    fun numbersAndWords() {
        assertEquals(listOf(Rank.SEVEN), cards("sieben"))
        assertEquals(listOf(Rank.SEVEN), cards("7"))
        assertEquals(listOf(Rank.SEVEN, Rank.EIGHT, Rank.TEN), cards("Sieben acht zehn"))
        assertEquals(listOf(Rank.SEVEN, Rank.EIGHT), cards("78"))
        assertEquals(listOf(Rank.TEN, Rank.TWO), cards("10 2"))
        assertEquals(listOf(Rank.TEN, Rank.TEN, Rank.TEN, Rank.ACE), cards("Bube, Dame, König, Ass"))
        assertEquals(listOf(Rank.FIVE, Rank.TWO), cards("fünf zwo"))
        assertEquals(listOf(Rank.ACE, Rank.ACE), cards("11"))
        assertEquals(listOf(Rank.ACE), cards("1"))
        // andere Wörter zählen nicht
        assertEquals(emptyList<Rank>(), cards("hallo weiter fertig"))
    }

    @Test
    fun spokenSequenceAllForms() {
        // so diktiert: 2, 3, 10, 4, 10, 10, 10, 9, 9, 7, 8, 7, 10, 9, 9, 9, 10, Ass, Ass, Ass, 10, 9
        val want = listOf(
            Rank.TWO, Rank.THREE, Rank.TEN, Rank.FOUR, Rank.TEN, Rank.TEN, Rank.TEN, Rank.NINE, Rank.NINE,
            Rank.SEVEN, Rank.EIGHT, Rank.SEVEN, Rank.TEN, Rank.NINE, Rank.NINE, Rank.NINE, Rank.TEN,
            Rank.ACE, Rank.ACE, Rank.ACE, Rank.TEN, Rank.NINE,
        )
        assertEquals(want, cards("2, 3, 10, 4, 10, 10, 10, 9. 9, 7, 8, 7, 10, 9, 9. 9. 10. 1. Ass. 1, 10, 9."))
        // schnell gesprochen: "drei zehn" → 13, "neun zehn" → 19
        assertEquals(want, cards("2 13 14 10 10 9 9 7 8 17 9 9 19 1 Ass 1 10 9"))
        assertEquals(want, cards("zwei dreizehn vierzehn zehn zehn neun neun sieben acht siebzehn neun neun neunzehn eins Ass eins zehn neun"))
        // alles in einer Zahl
        assertEquals(want, cards("21314101099781799191 Ass 1109"))
    }

    @Test
    fun voiceGuide() {
        val g = PlayGame(seats = 1)
        g.add(Rank.TEN)
        assertTrue(PlayGuide.of(g, voice = true).main.contains("sagen"))
        listOf(Rank.SIX, Rank.SIX).forEach { g.add(it) }
        assertTrue(PlayGuide.of(g, voice = true).hint!!.contains("➜"))
    }
}

class TipsFollowCountTest {

    private fun move(g: PlayGame, seat: Int) = g.tips().first { it.target == Target(seat) }.advice!!.move

    @Test
    fun otherPlayersCardChangesTip() {
        val g = PlayGame(seats = 2, decks = 6)
        // P1 10, P2 5, Dealer 10, P1 6, P2 5 → Score +1, real ≈ +0,17
        listOf(Rank.TEN, Rank.FIVE, Rank.TEN, Rank.SIX, Rank.FIVE).forEach { g.add(it) }
        assertTrue(g.counter.trueCount > 0)
        assertEquals(Move.STAND, move(g, 0)) // 16 gegen 10: stehen, weil real > 0
        g.next() // P1 steht → P2
        g.add(Rank.KING) // P2 zieht eine Zehn → Score 0
        assertEquals(0, g.counter.runningCount)
        assertEquals(Move.HIT, move(g, 0)) // jetzt ziehen (real nicht mehr > 0)
        // P2 zieht noch eine kleine Karte (gedanklich): Score +1 → wieder stehen
        assertTrue(g.replaceCard(Target(1), 2, Rank.FOUR))
        assertEquals(Move.STAND, move(g, 0))
    }

    @Test
    fun insuranceFollowsCount() {
        val g = PlayGame(seats = 1, decks = 1)
        repeat(9) { g.counter.addRank(Rank.FIVE, false) } // Score +9
        listOf(Rank.NINE, Rank.ACE, Rank.EIGHT).forEach { g.add(it) } // −1 → +8, real hoch
        assertEquals(true, g.insurance)
        // Korrektur: es waren Zehnen statt Fünfen → Score fällt → keine Versicherung mehr
        repeat(9) { g.counter.addRank(Rank.TEN, false) }
        assertEquals(false, g.insurance)
    }
}

class TipWatchTest {

    @Test
    fun reportsOnlyCountCausedChanges() {
        val g = PlayGame(seats = 2, decks = 6)
        val w = TipWatch()
        listOf(Rank.TEN, Rank.FIVE, Rank.TEN, Rank.SIX, Rank.FIVE).forEach {
            g.add(it)
            w.update(g)
        }
        g.next()
        g.add(Rank.KING) // P2 zieht: eigener Tipp ändert sich wegen der Karte (wird nicht gemeldet),
        val ch = w.update(g) // P1 nur wegen des Zählstands (wird gemeldet)
        assertEquals(listOf(TipWatch.Change(Target(0), Move.STAND, Move.HIT)), ch)
        assertTrue(w.update(g).isEmpty()) // nichts Neues
    }
}

class CutCardTest {

    @Test
    fun cutCardEndsTheShoe() {
        val g = PlayGame(seats = 1, decks = 1)
        g.cutFraction = 0.5 // halber Shoe: 26 Karten
        assertEquals(26, g.cutCards)
        repeat(24) { g.counter.addRank(Rank.EIGHT, false) }
        assertEquals(2, g.cardsToCut)
        assertFalse(g.cutReached)
        listOf(Rank.TEN, Rank.NINE, Rank.SEVEN, Rank.EIGHT).forEach { g.add(it) } // 28 Karten
        assertTrue(g.cutReached)
        assertTrue(PlayGuide.of(g).hint!!.contains("Schneidkarte"))
        g.newRound()
        val s = PlayGuide.of(g)
        assertEquals("NEU MISCHEN", s.step)
        g.newShoe()
        assertFalse(g.cutReached)
        assertEquals("1 · EINSATZ", PlayGuide.of(g).step)
    }

    @Test
    fun cutSavedAndReplaceById() {
        val g = PlayGame(seats = 2)
        g.cutFraction = 0.75
        val id = g.add(Rank.FIVE)
        g.add(Rank.SIX)
        assertTrue(g.replaceById(id, Rank.KING))
        assertEquals(listOf(Rank.KING), g.hands(0)[0].cards)
        val h = PlayGame()
        h.restore(g.serialize())
        assertTrue(kotlin.math.abs(h.cutFraction - 0.75) < 1e-9)
    }
}

class VoiceStreamTest {

    @Test
    fun countsWhileSpeaking() {
        val v = VoiceStream()
        assertEquals(VoiceStream.Step.NONE, v.partial("sieben")) // letzte Karte noch offen
        assertEquals(VoiceStream.Step(0, listOf(Rank.SEVEN)), v.partial("sieben acht"))
        assertEquals(VoiceStream.Step(0, listOf(Rank.EIGHT)), v.partial("sieben acht neun"))
        assertEquals(VoiceStream.Step(0, listOf(Rank.NINE)), v.flush()) // kurze Pause
        // Endergebnis bestätigt alles
        assertEquals(VoiceStream.Step.NONE, v.final("sieben acht neun"))
    }

    @Test
    fun teenCorrectedAtTheEnd() {
        val v = VoiceStream()
        v.partial("neun")
        assertEquals(VoiceStream.Step(0, listOf(Rank.NINE)), v.flush())
        // aus "neun" wird "neunzehn" = 9 und 10: die 9 bleibt, die 10 kommt dazu
        assertEquals(VoiceStream.Step.NONE, v.partial("neunzehn"))
        assertEquals(VoiceStream.Step(0, listOf(Rank.TEN)), v.final("neunzehn"))
    }

    @Test
    fun wrongGuessIsUndone() {
        val v = VoiceStream()
        v.partial("eins")
        assertEquals(VoiceStream.Step(0, listOf(Rank.ACE)), v.flush())
        v.partial("zehn") // war doch "zehn"
        assertEquals(VoiceStream.Step(1, listOf(Rank.TEN)), v.final("zehn"))
        // Zwischenergebnis ändert eine frühere Karte
        v.partial("sieben acht neun")
        assertEquals(VoiceStream.Step(1, listOf(Rank.NINE)), v.partial("sieben neun zehn"))
    }
}
