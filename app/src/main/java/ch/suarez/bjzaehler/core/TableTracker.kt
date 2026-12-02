package ch.suarez.bjzaehler.core

import kotlin.math.max

/** Eine physische Karte auf dem Tisch, über viele Kamerabilder verfolgt. */
class TableCard internal constructor(val id: Long, obs: CardObs, now: Long) {
    var quad: Quad = obs.quad
        private set
    var tablePos: Pt? = obs.tablePos
        private set
    var size: Float = obs.size
        private set
    var firstSeen = now
        internal set
    var lastSeen = now
        internal set

    /** Sichtungen (Livebild und Kontrollbild zusammen). */
    var frames = 0
        private set
    var downFrames = 0
        private set

    /** Sichtungen im scharfen Kontrollbild, und wie oft sie dort nicht lesbar war. */
    var checkFrames = 0
        private set
    var checkMisses = 0
        private set

    /** Wert, den die letzten Kontrollbilder übereinstimmend gelesen haben, und wie oft hintereinander. */
    var checkValue: Rank? = null
        private set
    var checkStreak = 0
        private set

    /** Nur aus zwei KI-Ecken erschlossen (Umriss nicht sichtbar, z. B. überlappend). */
    var fromCorners = obs.fromCorners
        private set

    /** Stimmen je Wertklasse (2–9, 10er, Ass) und je genauem Rang (für die Anzeige J/Q/K). */
    internal val valueVotes = FloatArray(Rank.values().size)
    internal val rankVotes = FloatArray(Rank.values().size)
    internal var voteFrames = 0

    /** Gezählter Rang (null = noch nicht gezählt). */
    var countedRank: Rank? = null
        internal set
    var countedAt = 0L
        internal set

    /** Von Hand korrigiert: Kamera ändert diesen Rang nicht mehr. */
    var manual = false
        internal set

    /** Verknüpfung zum Zähler-Eintrag. */
    var entryId: Long? = null

    /** Vom Bildschirm-Scan nachgeholt oder korrigiert (wird blau umrandet). */
    var byScreen = false

    val counted: Boolean get() = countedRank != null
    val faceDown: Boolean get() = countedRank == null && downFrames > 0 && voteFrames == 0

    /**
     * Problem-Karte: liegt sichtbar auf dem Tisch, ist aber nach einiger Zeit (und nach dem
     * scharfen Kontrollbild) immer noch nicht lesbar. Wird rot markiert und angesagt.
     */
    fun isProblem(now: Long, withCheck: Boolean): Boolean {
        if (counted || manual || faceDown) return false
        val age = now - firstSeen
        return if (withCheck) age > 2500 && checkMisses >= 1 else age > 4000
    }

    internal fun observe(o: CardObs, now: Long, weight: Float = 1f, check: Boolean = false) {
        quad = if (frames == 0) o.quad else quad.lerp(o.quad, if (check) 0.7f else 0.5f)
        o.tablePos?.let { p -> tablePos = tablePos?.let { Pt((it.x + p.x) / 2f, (it.y + p.y) / 2f) } ?: p }
        size = if (frames == 0) o.size else size * 0.6f + o.size * 0.4f
        lastSeen = now
        frames++
        if (!o.fromCorners) fromCorners = false
        if (check) {
            checkFrames++
            if (o.side == CardSide.UP && o.votes.isEmpty()) checkMisses++
            // Was liest das Kontrollbild? (stärkste Stimme)
            val top = o.votes.groupBy { it.first.valueClass }.maxByOrNull { (_, l) -> l.sumOf { it.second.toDouble() } }
            if (top != null && top.value.sumOf { it.second.toDouble() } >= 0.6) {
                if (top.key == checkValue) checkStreak++ else {
                    checkValue = top.key
                    checkStreak = 1
                }
            }
        }
        if (o.side == CardSide.DOWN) downFrames++
        if (o.votes.isNotEmpty()) voteFrames++
        for ((r, w) in o.votes) {
            valueVotes[r.valueClass.ordinal] += w * weight
            rankVotes[r.ordinal] += w * weight
        }
    }

    internal fun moveTo(o: TableCard) {
        quad = o.quad
        tablePos = o.tablePos
        size = o.size
        lastSeen = o.lastSeen
    }

    /** Wertklasse mit den meisten Stimmen, ihr Anteil und die Summe aller Stimmen. */
    fun leader(): Triple<Rank?, Float, Float> {
        var best = -1
        var sum = 0f
        for (i in valueVotes.indices) {
            sum += valueVotes[i]
            if (valueVotes[i] > 0f && (best < 0 || valueVotes[i] > valueVotes[best])) best = i
        }
        if (best < 0) return Triple(null, 0f, 0f)
        return Triple(Rank.values()[best], valueVotes[best] / sum, sum)
    }

    /** Genauester Rang innerhalb der Wertklasse (z. B. K statt "Bild"), für Anzeige und Zählliste. */
    fun displayRank(cls: Rank): Rank {
        var best: Rank = cls
        var bw = -1f
        for (r in Rank.values()) {
            if (r.valueClass != cls) continue
            val w = rankVotes[r.ordinal] + if (r == Rank.PICTURE) -0.01f else 0f // echte Ränge bevorzugen
            if (w > bw) {
                bw = w
                best = r
            }
        }
        return if (bw <= 0f) cls else best
    }

    /** Was gerade angezeigt wird: gezählter Rang oder vorläufiger Favorit. */
    fun label(): String {
        countedRank?.let { return it.label }
        if (faceDown) return "▢"
        val (l, _, _) = leader()
        return l?.let { displayRank(it).label + "?" } ?: "?"
    }
}

sealed class TableEvent {
    data class Counted(val card: TableCard, val rank: Rank, val byCheck: Boolean = false) : TableEvent()
    data class Corrected(val card: TableCard, val oldRank: Rank, val newRank: Rank, val byCheck: Boolean = false) : TableEvent()
    object RoundCleared : TableEvent()
}

/**
 * Verfolgt GANZE Karten auf dem Tisch, damit jede Karte genau EINMAL gezählt wird.
 *
 * - Zuordnung über die Kartenposition (Karten liegen still).
 * - Gezählt wird erst, wenn eine Karte mehrere Bilder lang sicher gelesen wurde
 *   (Mehrheit aller Stimmen aus Ganzkarten-Erkennung und KI-Index-Lesung).
 * - Das scharfe Kontrollbild ([ingestCheck]) zählt doppelt, holt verpasste Karten nach und
 *   korrigiert falsch gelesene.
 * - Verdeckte Karten werden verfolgt, aber erst nach dem Aufdecken gezählt.
 * - Kurz verdeckte, verschobene oder kurz verlorene Karten werden nicht doppelt gezählt
 *   (gleiche Stelle + gleicher Wert in derselben Runde = dieselbe Karte).
 * - Ist der Tisch einige Sekunden leer, beginnt eine neue Runde.
 */
class TableTracker(
    var minFrames: Int = 3,
    var minVisibleMs: Long = 350,
    var minVoteSum: Float = 1.5f,
    var majority: Float = 0.62f,
    var pendingTtlMs: Long = 1500,
    var countedTtlMs: Long = 6000,
    var emptyResetMs: Long = 2500,
    var matchFactor: Float = 0.55f,
    /** Gewicht einer Stimme aus dem scharfen Kontrollbild. */
    var checkWeight: Float = 2f,
    /** So lange wartet eine nur im Kontrollbild gesehene Karte auf die zweite Sichtung. */
    var checkTtlMs: Long = 5000,
    /** Von Hand eingetragene Karten bleiben liegen; ohne Kamera-Karten verfallen sie nach dieser Zeit. */
    var manualTtlMs: Long = 45000,
) {
    private val cards = ArrayList<TableCard>()
    private val graveyard = ArrayList<TableCard>()
    private var nextId = 1L
    private var lastNonEmpty = 0L
    private var lastUpdate = 0L
    private var lastManualAt = 0L

    /** Geglätteter Abstand zwischen zwei Bildern (ms). */
    var frameInterval = 0L
        private set

    val all: List<TableCard> get() = cards

    fun clear() {
        cards.clear()
        graveyard.clear()
        lastNonEmpty = 0L
    }

    fun remove(card: TableCard) {
        cards.remove(card)
    }

    /** Von Hand korrigieren; [rank] = null bedeutet "keine Karte" (wird nicht mehr gezählt). */
    fun setManual(card: TableCard, rank: Rank?) {
        card.manual = true
        card.countedRank = rank
    }

    /** Von Hand gezählte Karte an einer Stelle (z. B. Hinweis bestätigt), damit sie nicht nochmals gezählt wird. */
    fun addManual(quad: Quad, tablePos: Pt?, size: Float, rank: Rank, now: Long): TableCard {
        val c = TableCard(nextId++, CardObs(quad, tablePos, size, CardSide.UP, emptyList()), now)
        c.observe(CardObs(quad, tablePos, size, CardSide.UP, emptyList()), now)
        c.manual = true
        c.countedRank = rank
        c.countedAt = now
        cards += c
        lastManualAt = now
        return c
    }

    /** Ein Bild aus dem Livestrom. */
    fun update(obs: List<CardObs>, now: Long): List<TableEvent> {
        val events = ArrayList<TableEvent>()
        if (lastUpdate > 0) {
            val dt = now - lastUpdate
            frameInterval = if (frameInterval == 0L) dt else (frameInterval * 3 + dt) / 4
        }
        lastUpdate = now

        if (obs.isEmpty()) {
            // Tisch leer -> neue Runde (von Hand eingetragene Karten erst, wenn sie eine Weile ruhen)
            val camEmpty = lastNonEmpty > 0 && now - lastNonEmpty >= max(emptyResetMs, frameInterval * 3) &&
                now - lastManualAt >= emptyResetMs
            val manualStale = cards.all { it.manual } && now - lastManualAt >= manualTtlMs
            if (cards.isNotEmpty() && (camEmpty || manualStale)) {
                val had = cards.any { it.counted }
                cards.clear()
                graveyard.clear()
                if (had) events += TableEvent.RoundCleared
            } else {
                prune(now)
            }
            return events
        }
        lastNonEmpty = now
        val touched = match(obs, now, weight = 1f, check = false)
        evaluate(touched, now, events, check = false)
        prune(now)
        return events
    }

    /**
     * Ein scharfes Kontrollbild (gleicher Bildausschnitt, höhere Auflösung): Stimmen zählen
     * [checkWeight]-fach. Karten, die nur hier sichtbar sind, werden angelegt und gezählt,
     * sobald sie ein zweites Mal gesehen werden.
     */
    fun ingestCheck(obs: List<CardObs>, now: Long): List<TableEvent> {
        val events = ArrayList<TableEvent>()
        if (obs.isEmpty()) return events
        lastNonEmpty = now
        val touched = match(obs, now, weight = checkWeight, check = true)
        evaluate(touched, now, events, check = true)
        return events
    }

    private fun match(obs: List<CardObs>, now: Long, weight: Float, check: Boolean): List<TableCard> {
        class Cand(val oi: Int, val ci: Int, val d: Float)
        val cands = ArrayList<Cand>()
        for ((oi, o) in obs.withIndex()) {
            val oc = o.quad.center
            for ((ci, c) in cards.withIndex()) {
                val d = oc.dist(c.quad.center)
                val f = if (o.fromCorners || c.fromCorners) matchFactor * 1.4f else matchFactor
                if (d <= f * max(o.size, c.size)) cands += Cand(oi, ci, d)
            }
        }
        cands.sortBy { it.d }
        val usedO = BooleanArray(obs.size)
        val usedC = BooleanArray(cards.size)
        val matchOf = IntArray(obs.size) { -1 }
        for (c in cands) {
            if (usedO[c.oi] || usedC[c.ci]) continue
            usedO[c.oi] = true
            usedC[c.ci] = true
            matchOf[c.oi] = c.ci
        }
        // Überlappende Karten: die älteste (schon vorher gesehene) liegt unten, neuere oben
        val chosen = obs.mapIndexed { oi, o -> resolveStack(o, oi, obs, matchOf) }
        val touched = ArrayList<TableCard>()
        for ((oi, ci) in matchOf.withIndex()) {
            if (ci < 0) continue
            cards[ci].observe(chosen[oi], now, weight, check)
            touched += cards[ci]
        }
        for ((oi, o) in obs.withIndex()) {
            if (usedO[oi]) continue
            val t = TableCard(nextId++, chosen[oi], now)
            t.observe(chosen[oi], now, weight, check)
            cards += t
            touched += t
        }
        return touched
    }

    /**
     * Welche Stimmen gelten für eine Karte aus einer Gruppe überlappender Karten?
     * Unten liegt die Karte, die schon am längsten verfolgt wird: Sie bekommt die Lesung ohne
     * die verdeckten Stellen (schwach gewichtet, gezählt wurde sie meist schon vorher).
     * Oben liegt die neuere Karte: Sie ist ganz sichtbar.
     */
    private fun resolveStack(o: CardObs, oi: Int, obs: List<CardObs>, matchOf: IntArray): CardObs {
        if (o.group < 0 || o.votesBelow == null) return o
        val members = obs.indices.filter { obs[it].group == o.group }
        val ages = members.map { m -> if (matchOf[m] >= 0) cards[matchOf[m]].firstSeen else Long.MAX_VALUE }
        val myAge = ages[members.indexOf(oi)]
        val oldest = ages.minOrNull() ?: Long.MAX_VALUE
        val allNew = ages.all { it == Long.MAX_VALUE }
        fun scaled(v: List<Pair<Rank, Float>>, f: Float) = v.map { it.first to it.second * f }
        return when {
            allNew -> {
                // noch keine Vorgeschichte: nur zählen, was beide Annahmen gleich lesen
                val agree = o.votes.filter { (r, _) -> o.votesBelow.any { it.first.valueClass == r.valueClass } }
                o.copy(votes = scaled(agree, 0.6f))
            }
            myAge == oldest && members.count { ages[members.indexOf(it)] == oldest } == 1 -> o.copy(votes = scaled(o.votesBelow, 0.6f))
            else -> o
        }
    }

    private fun evaluate(touched: List<TableCard>, now: Long, events: MutableList<TableEvent>, check: Boolean) {
        for (t in touched) {
            if (t.manual || !cards.contains(t)) continue
            val (lead, share, sum) = t.leader()
            val counted = t.countedRank
            if (counted == null) {
                if (lead == null) continue
                // Livebild: mehrere Bilder; mit Kontrollbild: zwei Sichtungen genügen
                val seen = (t.frames >= minFrames && now - t.firstSeen >= minVisibleMs) ||
                    (t.checkFrames >= 1 && t.frames >= 2)
                val ready = seen && sum >= minVoteSum && share >= majority
                if (!ready) continue
                if (isSameCardAgain(t, lead, now)) continue
                val r = t.displayRank(lead)
                t.countedRank = r
                t.countedAt = now
                events += TableEvent.Counted(t, r, check)
            } else if (check && t.checkStreak >= 2 && t.checkValue != null && t.checkValue != counted.valueClass) {
                // Zwei scharfe Kontrollbilder lesen übereinstimmend etwas anderes -> korrigieren
                val r = t.displayRank(t.checkValue!!)
                t.countedRank = r
                events += TableEvent.Corrected(t, counted, r, true)
            } else if (lead != null && lead != counted.valueClass) {
                // Korrektur, wenn die Stimmen deutlich kippen
                val cur = t.valueVotes[counted.valueClass.ordinal]
                val alt = t.valueVotes[lead.ordinal]
                if (alt >= 3f && alt >= 1.8f * cur) {
                    val r = t.displayRank(lead)
                    t.countedRank = r
                    events += TableEvent.Corrected(t, counted, r, check)
                }
            } else if (lead != null && counted.valueClass == lead && counted != t.displayRank(lead)) {
                // gleicher Wert, genauerer Name (z. B. "Bild" -> "K"): Zählung bleibt gleich
                val r = t.displayRank(lead)
                t.countedRank = r
                events += TableEvent.Corrected(t, counted, r, check)
            }
        }
    }

    /**
     * Ist [t] in Wahrheit eine schon gezählte Karte (verschoben, kurz verdeckt, kurz verloren)?
     * Dann wird die alte Karte weitergeführt und [t] verworfen.
     */
    private fun isSameCardAgain(t: TableCard, lead: Rank, now: Long): Boolean {
        val moved = cards.firstOrNull {
            it !== t && it.counted && it.countedRank?.valueClass == lead &&
                now - it.lastSeen > max(300L, frameInterval * 2) &&
                it.quad.center.dist(t.quad.center) < 2.5f * max(it.size, t.size)
        }
        if (moved != null) {
            moved.moveTo(t)
            cards.remove(t)
            return true
        }
        val ghost = graveyard.firstOrNull {
            it.countedRank?.valueClass == lead && it.quad.center.dist(t.quad.center) < 0.8f * max(it.size, t.size)
        }
        if (ghost != null) {
            graveyard.remove(ghost)
            ghost.moveTo(t)
            cards.remove(t)
            cards += ghost
            return true
        }
        return false
    }

    private fun prune(now: Long) {
        val it = cards.iterator()
        while (it.hasNext()) {
            val c = it.next()
            if (c.manual) continue // bleibt bis zur nächsten Runde
            val ttl = when {
                c.counted -> countedTtlMs
                c.checkFrames > 0 -> max(checkTtlMs, frameInterval * 3)
                else -> max(pendingTtlMs, frameInterval * 3)
            }
            if (now - c.lastSeen > ttl) {
                if (c.counted && !c.manual) graveyard += c
                it.remove()
            }
        }
    }
}
