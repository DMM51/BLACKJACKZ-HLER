package ch.suarez.bjzaehler.core

/** Wohin die nächste Karte geht: Dealer oder Hand [hand] an Platz [seat] (0 = erster Platz, links vom Dealer). */
data class Target(val seat: Int, val hand: Int = 0) {
    val isDealer: Boolean get() = seat == DEALER

    companion object {
        const val DEALER = -1
        val Dealer = Target(DEALER, 0)
    }
}

/** Ergebnis einer Hand, wenn der Dealer fertig ist. */
enum class Outcome(val de: String, val en: String) {
    BLACKJACK("Blackjack", "Blackjack"),
    WIN("Gewonnen", "Win"),
    PUSH("Unentschieden", "Push"),
    LOSE("Verloren", "Lose"),
    ;

    fun word(english: Boolean): String = if (english) en else de
}

/**
 * Eine Hand am Platz; [split] = durch Teilen entstanden (zählt dann nicht als Blackjack).
 * [ids] gehören zu den Karten (gleiche Reihenfolge): der Eintrag im Zählstand, damit eine Karte
 * später gezielt geändert oder gelöscht werden kann (0 = unbekannt, alter Spielstand).
 */
class PlayHand(
    val cards: MutableList<Rank> = ArrayList(),
    val split: Boolean = false,
    val ids: MutableList<Long> = ArrayList(),
) {
    init {
        while (ids.size < cards.size) ids += 0L
    }

    fun copy() = PlayHand(ArrayList(cards), split, ArrayList(ids))
}

/** Was an einer Hand angezeigt wird: Wert, Tipp (nur der richtige Zug) und am Ende das Ergebnis. */
data class HandTip(
    val target: Target,
    val cards: List<Rank>,
    val value: HandValue,
    val advice: Advice?,
    val insurance: Boolean?,
    val outcome: Outcome?,
)

/**
 * Spielmodus ohne Kamera: Blackjack-Tisch mit Plätzen, Karten werden von Hand eingegeben.
 * Jede Karte zählt sofort (Hi-Lo). Tipps pro Hand nach Basic Strategy + True-Count-Abweichungen
 * (Regeln wie im Kameramodus: Mehrdeck, Dealer steht auf Soft 17, Verdoppeln nach Split erlaubt).
 *
 * Reihenfolge beim Austeilen wie im Casino: jeder Platz eine Karte, Dealer eine Karte,
 * jeder Platz die zweite Karte. Danach bleibt die Auswahl auf der Hand, bis sie 21 hat,
 * überkauft ist oder mit "Weiter" der nächste Platz drankommt.
 *
 * Nach einem Split liegt die rechte Hand (Index 0) vorne: zuerst bekommt die rechte Hand ihre
 * zweite Karte, dann die linke, dann entscheidet der Spieler rechts und danach links.
 */
class PlayGame(seats: Int = 3, decks: Int = 6) {

    val counter = CardCounter(decks)

    /**
     * Schneidkarte: Anteil des Shoes, der ausgeteilt wird, bevor neu gemischt wird
     * (z. B. 0,75 = ¾ des Shoes; im Casino typisch ½ bis ¾).
     */
    var cutFraction: Double = DEFAULT_CUT
        set(value) {
            field = value.coerceIn(0.3, 0.95)
        }

    /** Karten bis zur Schneidkarte (gezählt ab neu gemischt). */
    val cutCards: Int get() = kotlin.math.round(counter.decks * 52 * cutFraction).toInt()

    val cardsToCut: Int get() = (cutCards - counter.cardsSeen).coerceAtLeast(0)

    /** Die Schneidkarte ist gekommen: diese Runde zu Ende spielen, dann neu mischen. */
    val cutReached: Boolean get() = counter.cardsSeen >= cutCards

    private val active = BooleanArray(MAX_SEATS) { true }
    private val table: Array<MutableList<PlayHand>> = Array(MAX_SEATS) { mutableListOf(PlayHand()) }
    val dealer = ArrayList<Rank>()
    private val dealerIds = ArrayList<Long>()

    var seats: Int = seats.coerceIn(1, MAX_SEATS)
        set(value) {
            val n = value.coerceIn(1, MAX_SEATS)
            if (n == field) return
            // Plätze, die wegfallen, leeren (die Karten bleiben gezählt)
            for (s in n until MAX_SEATS) table[s] = mutableListOf(PlayHand())
            field = n
            history.clear()
            if (!target.isDealer && target.seat >= n) target = firstTarget()
        }

    var target: Target = Target(0)
        private set

    private sealed class Step(val before: Target) {
        class Card(val at: Target, val entryId: Long, before: Target) : Step(before)
        class Split(val seat: Int, val hand: Int, before: Target) : Step(before)
        class Clear(val dealer: List<Rank>, val dealerIds: List<Long>, val table: List<List<PlayHand>>, before: Target) : Step(before)
        class Edit(val at: Target, val index: Int, val old: Rank, val id: Long, before: Target) : Step(before)
        class Remove(val at: Target, val index: Int, val rank: Rank, val entry: CountEntry?, before: Target) : Step(before)
    }

    private val history = ArrayList<Step>()

    // ------------------------------------------------------------------ Abfragen

    fun isActive(seat: Int): Boolean = seat in 0 until seats && active[seat]

    fun hands(seat: Int): List<PlayHand> = table[seat]

    fun hasCards(seat: Int): Boolean = table[seat].any { it.cards.isNotEmpty() }

    val upcard: Rank? get() = dealer.firstOrNull()

    val dealerValue: HandValue get() = Strategy.value(dealer)

    /** Dealer ist fertig (steht auf 17, auch Soft 17, oder hat sich überkauft). */
    val dealerDone: Boolean get() = dealer.size >= 2 && dealerValue.total >= 17

    /** Zug des Dealers, sobald er seine zweite Karte hat. */
    val dealerMove: Move?
        get() {
            if (dealer.size < 2) return null
            val v = dealerValue
            return when {
                v.total > 21 -> Move.BUST
                dealer.size == 2 && v.total == 21 -> Move.BLACKJACK
                v.total >= 17 -> Move.STAND
                else -> Move.HIT
            }
        }

    /** Versicherung: nur wenn der Dealer ein Ass zeigt und die Spieler ihre zwei Karten haben. null = kein Thema. */
    val insurance: Boolean?
        get() {
            if (upcard != Rank.ACE || dealer.size != 1) return null
            val anyTwo = order().any { s -> table[s].size == 1 && table[s][0].cards.size == 2 }
            return if (anyTwo) Strategy.takeInsurance(counter.trueCount) else null
        }

    /** Kein Karte auf dem Tisch (vor dem Austeilen). */
    val isTableEmpty: Boolean get() = dealer.isEmpty() && (0 until MAX_SEATS).none { hasCards(it) }

    /** Hat schon ein Spieler gehandelt (gezogen, verdoppelt oder geteilt)? */
    val anyActed: Boolean get() = (0 until seats).any { s -> table[s].size > 1 || table[s].any { it.cards.size > 2 } }

    /** Alle Hände überkauft (dann muss der Dealer nicht mehr ziehen). */
    val allBusted: Boolean
        get() {
            val hs = order().flatMap { table[it] }.filter { it.cards.isNotEmpty() }
            return hs.isNotEmpty() && hs.all { Strategy.value(it.cards).total > 21 }
        }

    /** Erste Hand, die nach dem Austeilen spielt. */
    fun firstToAct(): Target = nextToAct(null)

    val canSplit: Boolean
        get() {
            if (target.isDealer || dealer.size > 1) return false
            val hs = table[target.seat]
            val h = hs.getOrNull(target.hand) ?: return false
            return hs.size < MAX_HANDS && h.cards.size == 2 && h.cards[0].points == h.cards[1].points
        }

    /** Tipps für alle Hände der spielenden Plätze. */
    fun tips(): List<HandTip> {
        val up = upcard
        val tc = counter.trueCount
        val ins = insurance
        val out = ArrayList<HandTip>()
        for (s in order()) {
            val hs = table[s]
            for ((i, h) in hs.withIndex()) {
                if (h.cards.isEmpty()) continue
                val v = Strategy.value(h.cards)
                val advice = when {
                    v.total > 21 -> Advice(Move.BUST, "${v.total}")
                    up == null || dealer.size != 1 || h.cards.size < 2 -> null
                    isBlackjack(s, h) -> Advice(Move.BLACKJACK, "Blackjack")
                    v.total == 21 -> Advice(Move.STAND, "21")
                    else -> Strategy.advise(h.cards, up, tc)
                }
                val outcome = if (dealerDone && h.cards.size >= 2) outcome(s, h) else null
                val insHere = if (ins != null && hs.size == 1 && h.cards.size == 2) ins else null
                out += HandTip(Target(s, i), h.cards.toList(), v, advice, insHere, outcome)
            }
        }
        return out
    }

    private fun isBlackjack(seat: Int, h: PlayHand): Boolean =
        !h.split && table[seat].size == 1 && h.cards.size == 2 && Strategy.value(h.cards).total == 21

    private fun outcome(seat: Int, h: PlayHand): Outcome {
        val p = Strategy.value(h.cards).total
        val d = dealerValue.total
        val playerBj = isBlackjack(seat, h)
        val dealerBj = dealer.size == 2 && d == 21
        return when {
            p > 21 -> Outcome.LOSE
            playerBj && dealerBj -> Outcome.PUSH
            playerBj -> Outcome.BLACKJACK
            dealerBj -> Outcome.LOSE
            d > 21 -> Outcome.WIN
            p > d -> Outcome.WIN
            p == d -> Outcome.PUSH
            else -> Outcome.LOSE
        }
    }

    // ------------------------------------------------------------------ Bedienung

    /** Karte auf das ausgewählte Ziel legen; sie zählt sofort. */
    /** @return der Eintrag im Zählstand (für spätere Korrekturen, z. B. von der Kamera) */
    fun add(rank: Rank): Long {
        val before = fixTarget()
        val dealing = nextDealTarget() != null
        val hadOne = !before.isDealer && table[before.seat][before.hand].cards.size == 1
        val e = counter.addRank(rank, fromCamera = false)
        put(before, rank, e.id)
        history += Step.Card(before, e.id, before)
        target = afterAdd(before, dealing, hadOne)
        return e.id
    }

    /** Karte mit diesem Zählstand-Eintrag finden und ihren Wert ändern (z. B. Kamera hat besser gelesen). */
    fun replaceById(entryId: Long, rank: Rank): Boolean {
        val di = dealerIds.indexOf(entryId)
        if (di >= 0) return replaceCard(Target.Dealer, di, rank)
        for (s in 0 until MAX_SEATS) {
            for ((hi, h) in table[s].withIndex()) {
                val i = h.ids.indexOf(entryId)
                if (i >= 0) return replaceCard(Target(s, hi), i, rank)
            }
        }
        return false
    }

    private fun put(t: Target, rank: Rank, id: Long) {
        if (t.isDealer) {
            dealer += rank
            dealerIds += id
        } else {
            val h = table[t.seat][t.hand]
            h.cards += rank
            h.ids += id
        }
    }

    // ------------------------------------------------------------------ Korrigieren (nur dieser Platz)

    /** Karten an diesem Ziel (Dealer oder Hand). */
    fun cardsOf(t: Target): List<Rank> = when {
        t.isDealer -> dealer
        t.seat !in 0 until MAX_SEATS -> emptyList()
        else -> table[t.seat].getOrNull(t.hand)?.cards ?: emptyList()
    }

    private fun lists(t: Target): Pair<MutableList<Rank>, MutableList<Long>>? = when {
        t.isDealer -> dealer to dealerIds
        t.seat !in 0 until MAX_SEATS -> null
        else -> table[t.seat].getOrNull(t.hand)?.let { it.cards to it.ids }
    }

    /** Zählstand-Eintrag zu einer Karte; bei alten Spielständen der jüngste mit gleichem Wert. */
    private fun entryId(t: Target, index: Int): Long? {
        val (cards, ids) = lists(t) ?: return null
        val id = ids.getOrNull(index) ?: return null
        if (id > 0 && counter.entry(id) != null) return id
        val used = (dealerIds + table.flatMap { hs -> hs.flatMap { it.ids } }).filter { it > 0 }.toSet()
        return counter.lastId(cards[index].label, used)?.also { ids[index] = it }
    }

    /** Wert einer Karte ändern. Die Auswahl (wer dran ist) bleibt, wie sie ist. */
    fun replaceCard(t: Target, index: Int, rank: Rank): Boolean {
        val (cards, _) = lists(t) ?: return false
        if (index !in cards.indices || cards[index] == rank) return false
        val id = entryId(t, index)
        val old = cards[index]
        cards[index] = rank
        if (id != null) counter.correct(id, rank) else counter.addRank(rank, false)
        history += Step.Edit(t, index, old, id ?: 0L, target)
        return true
    }

    /** Karte löschen (war falsch eingegeben). */
    fun removeCard(t: Target, index: Int): Boolean {
        val (cards, ids) = lists(t) ?: return false
        if (index !in cards.indices) return false
        val id = entryId(t, index)
        val entry = id?.let { counter.entry(it) }
        val rank = cards.removeAt(index)
        ids.removeAt(index)
        if (id != null) counter.remove(id)
        history += Step.Remove(t, index, rank, entry, target)
        return true
    }

    /** Karte bei diesem Ziel dazulegen, ohne dass die Auswahl weiterspringt. */
    fun addCardTo(t: Target, rank: Rank): Boolean {
        if (lists(t) == null) return false
        if (!t.isDealer) active[t.seat] = true
        val e = counter.addRank(rank, fromCamera = false)
        put(t, rank, e.id)
        history += Step.Card(t, e.id, target)
        return true
    }

    /**
     * Paar teilen: die zweite (rechte) Karte wird eine eigene Hand und kommt zuerst dran.
     * Die Auswahl springt auf die rechte Hand.
     */
    fun split(): Boolean {
        if (!canSplit) return false
        val t = target
        val hs = table[t.seat]
        val second = hs[t.hand].cards.removeAt(1)
        val secondId = hs[t.hand].ids.removeAt(1)
        hs[t.hand] = PlayHand(hs[t.hand].cards, split = true, ids = hs[t.hand].ids)
        hs.add(t.hand, PlayHand(mutableListOf(second), split = true, ids = mutableListOf(secondId)))
        history += Step.Split(t.seat, t.hand, t)
        target = Target(t.seat, t.hand)
        return true
    }

    /** "Weiter": nächster Platz (beim Austeilen) bzw. nächste Hand, die noch spielt, zuletzt der Dealer. */
    fun next() {
        val t = fixTarget()
        if (t.isDealer) return
        target = if (nextDealTarget() != null) {
            order().firstOrNull { it > t.seat }?.let { Target(it) } ?: Target.Dealer
        } else {
            nextToAct(t)
        }
    }

    fun select(t: Target) {
        if (t.isDealer) {
            target = Target.Dealer
            return
        }
        if (t.seat !in 0 until seats) return
        active[t.seat] = true
        target = Target(t.seat, t.hand.coerceIn(0, table[t.seat].lastIndex))
    }

    /** Platz frei/besetzt umschalten (nur ohne Karten). @return false, wenn der Platz Karten hat. */
    fun toggleSeat(seat: Int): Boolean {
        if (seat !in 0 until seats || hasCards(seat)) return false
        active[seat] = !active[seat]
        if (!active[seat] && target.seat == seat) target = firstTarget()
        // beim Austeilen geht die nächste Karte an den richtigen Platz
        nextDealTarget()?.let { target = it }
        return true
    }

    fun undo(): Boolean {
        val s = history.removeLastOrNull() ?: return false
        when (s) {
            is Step.Card -> {
                lists(s.at)?.let { (cards, ids) ->
                    val i = ids.indexOf(s.entryId).takeIf { it >= 0 } ?: cards.lastIndex
                    if (i >= 0) {
                        cards.removeAt(i)
                        ids.removeAt(i)
                    }
                }
                counter.remove(s.entryId)
            }
            is Step.Split -> {
                val hs = table[s.seat]
                val movedHand = hs.removeAt(s.hand)
                val cards = hs[s.hand].cards
                val ids = hs[s.hand].ids
                movedHand.cards.firstOrNull()?.let {
                    cards.add(it)
                    ids.add(movedHand.ids.firstOrNull() ?: 0L)
                }
                // war die Hand vorher schon eine geteilte Hand, bleibt sie es
                hs[s.hand] = PlayHand(cards, split = hs.size > 1, ids = ids)
            }
            is Step.Clear -> {
                dealer.clear()
                dealer.addAll(s.dealer)
                dealerIds.clear()
                dealerIds.addAll(s.dealerIds)
                for (i in 0 until MAX_SEATS) table[i] = s.table[i].map { it.copy() }.toMutableList()
            }
            is Step.Edit -> {
                lists(s.at)?.first?.let { if (s.index in it.indices) it[s.index] = s.old }
                if (s.id > 0) counter.correct(s.id, s.old)
            }
            is Step.Remove -> {
                lists(s.at)?.let { (cards, ids) ->
                    val i = s.index.coerceIn(0, cards.size)
                    cards.add(i, s.rank)
                    ids.add(i, s.entry?.id ?: 0L)
                }
                s.entry?.let { counter.reinsert(it) }
            }
        }
        target = s.before
        fixTarget()
        return true
    }

    /** Neue Runde: Tisch abräumen, der Zählstand bleibt. Rückgängig möglich. */
    fun newRound() {
        if (dealer.isEmpty() && (0 until MAX_SEATS).none { hasCards(it) }) return
        history += Step.Clear(dealer.toList(), dealerIds.toList(), table.map { hs -> hs.map { it.copy() } }, target)
        clearTable()
    }

    /** Neuer Shoe (neu gemischt): Zählstand auf 0 und Tisch leer. */
    fun newShoe() {
        counter.resetShoe()
        clearTable()
        history.clear()
    }

    private fun clearTable() {
        dealer.clear()
        dealerIds.clear()
        for (i in 0 until MAX_SEATS) table[i] = mutableListOf(PlayHand())
        target = firstTarget()
    }

    // ------------------------------------------------------------------ Reihenfolge

    /** Spielende Plätze in Austeil-Reihenfolge. */
    private fun order(): List<Int> = (0 until seats).filter { active[it] }

    private fun firstTarget(): Target = order().firstOrNull()?.let { Target(it) } ?: Target.Dealer

    private fun fixTarget(): Target {
        val t = target
        target = when {
            t.isDealer -> t
            t.seat !in 0 until seats -> firstTarget()
            else -> Target(t.seat, t.hand.coerceIn(0, table[t.seat].lastIndex))
        }
        return target
    }

    /** Nächstes Ziel beim Austeilen (null = Austeilen vorbei). */
    fun nextDealTarget(): Target? {
        if (dealer.size >= 2) return null
        for (s in 0 until seats) if (table[s].size > 1 || table[s][0].cards.size > 2) return null
        val ord = order()
        ord.firstOrNull { table[it][0].cards.isEmpty() }?.let { return Target(it) }
        if (dealer.isEmpty()) return Target.Dealer
        ord.firstOrNull { table[it][0].cards.size == 1 }?.let { return Target(it) }
        return null
    }

    private fun stillPlaying(h: PlayHand): Boolean {
        if (h.cards.isEmpty()) return false
        if (h.cards.size < 2) return true
        return Strategy.value(h.cards).total < 21
    }

    /** Nächste Hand nach [after], die noch spielt; sonst der Dealer. */
    private fun nextToAct(after: Target?): Target {
        val seq = order().flatMap { s -> table[s].indices.map { Target(s, it) } }
        val start = if (after == null) 0 else seq.indexOf(after) + 1
        return seq.drop(start.coerceAtLeast(0)).firstOrNull { stillPlaying(table[it.seat][it.hand]) } ?: Target.Dealer
    }

    private fun afterAdd(at: Target, dealing: Boolean, hadOne: Boolean): Target {
        if (dealing) return nextDealTarget() ?: nextToAct(null)
        if (at.isDealer) return at
        val hs = table[at.seat]
        if (hs.size > 1) {
            // geteilte Hände: erst bekommt jede ihre zweite Karte (rechts zuerst) …
            val needs = hs.indexOfFirst { it.cards.size == 1 }
            if (needs >= 0) return Target(at.seat, needs)
            // … dann entscheidet der Spieler, wieder rechts beginnend
            if (hadOne) {
                val first = hs.indices.firstOrNull { stillPlaying(hs[it]) }
                return if (first != null) Target(at.seat, first) else nextToAct(Target(at.seat, hs.lastIndex))
            }
        }
        val h = hs[at.hand]
        return if (h.cards.size >= 2 && Strategy.value(h.cards).total >= 21) nextToAct(at) else at
    }

    // ------------------------------------------------------------------ Speichern

    /** Tisch speichern (Zählstand separat über [counter]). */
    fun serialize(): String = buildString {
        append("v1|").append(seats).append('|')
        append((0 until MAX_SEATS).joinToString("") { if (active[it]) "1" else "0" }).append('|')
        append(dealer.indices.joinToString(",") { "${dealer[it].label}@${dealerIds.getOrElse(it) { 0L }}" }).append('|')
        append(
            (0 until MAX_SEATS).joinToString(";") { s ->
                table[s].joinToString("/") { h ->
                    (if (h.split) "s" else "") + h.cards.indices.joinToString(",") { "${h.cards[it].label}@${h.ids.getOrElse(it) { 0L }}" }
                }
            },
        ).append('|')
        append(target.seat).append(',').append(target.hand)
        append('|').append(cutFraction)
    }

    fun restore(data: String?) {
        val f = data?.split('|') ?: return
        if (f.size < 6 || f[0] != "v1") return
        seats = f[1].toIntOrNull() ?: seats
        f[2].forEachIndexed { i, c -> if (i < MAX_SEATS) active[i] = c == '1' }
        // Karten als "10@17" (Wert@Zählstand-ID) oder alt nur "10"
        fun cards(s: String): Pair<MutableList<Rank>, MutableList<Long>> {
            val rs = ArrayList<Rank>()
            val ids = ArrayList<Long>()
            for (tok in s.split(',')) {
                val r = Rank.fromLabel(tok.substringBefore('@')) ?: continue
                rs += r
                ids += tok.substringAfter('@', "0").toLongOrNull() ?: 0L
            }
            return rs to ids
        }
        dealer.clear()
        dealerIds.clear()
        cards(f[3]).let { (r, i) ->
            dealer.addAll(r)
            dealerIds.addAll(i)
        }
        f[4].split(';').forEachIndexed { s, part ->
            if (s >= MAX_SEATS) return@forEachIndexed
            val hs = part.split('/').map { h ->
                val sp = h.startsWith("s")
                val (r, i) = cards(h.removePrefix("s"))
                PlayHand(r, sp, i)
            }.toMutableList()
            table[s] = if (hs.isEmpty()) mutableListOf(PlayHand()) else hs
        }
        f.getOrNull(6)?.toDoubleOrNull()?.let { cutFraction = it }
        val t = f[5].split(',')
        target = Target(t.getOrNull(0)?.toIntOrNull() ?: 0, t.getOrNull(1)?.toIntOrNull() ?: 0)
        fixTarget()
        history.clear()
    }

    companion object {
        const val MAX_SEATS = 7
        const val MAX_HANDS = 4

        /** Grundeinstellung Schneidkarte: ⅔ des Shoes (europäische Casinos meist ½ bis ⅔). */
        const val DEFAULT_CUT = 2.0 / 3.0
    }
}
