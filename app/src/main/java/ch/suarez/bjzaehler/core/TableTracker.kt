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
    val firstSeen = now
    var lastSeen = now
        internal set
    var frames = 0
        private set
    var downFrames = 0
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

    val counted: Boolean get() = countedRank != null
    val faceDown: Boolean get() = countedRank == null && downFrames > 0 && voteFrames == 0

    internal fun observe(o: CardObs, now: Long) {
        quad = if (frames == 0) o.quad else quad.lerp(o.quad, 0.5f)
        o.tablePos?.let { p -> tablePos = tablePos?.let { Pt((it.x + p.x) / 2f, (it.y + p.y) / 2f) } ?: p }
        size = if (frames == 0) o.size else size * 0.6f + o.size * 0.4f
        lastSeen = now
        frames++
        if (o.side == CardSide.DOWN) downFrames++
        if (o.votes.isNotEmpty()) voteFrames++
        for ((r, w) in o.votes) {
            valueVotes[r.valueClass.ordinal] += w
            rankVotes[r.ordinal] += w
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
        return l?.let { displayRank(it).label } ?: "?"
    }
}

sealed class TableEvent {
    data class Counted(val card: TableCard, val rank: Rank) : TableEvent()
    data class Corrected(val card: TableCard, val oldRank: Rank, val newRank: Rank) : TableEvent()
    object RoundCleared : TableEvent()
}

/**
 * Verfolgt GANZE Karten auf dem Tisch, damit jede Karte genau EINMAL gezählt wird.
 *
 * - Zuordnung über die Kartenposition (Karten liegen still).
 * - Gezählt wird erst, wenn eine Karte mehrere Bilder lang sicher gelesen wurde
 *   (Mehrheit aller Stimmen aus Ganzkarten-Erkennung und KI-Index-Lesung).
 * - Verdeckte Karten werden verfolgt, aber erst nach dem Aufdecken gezählt.
 * - Kurz verdeckte (Hand darüber) oder leicht verschobene Karten werden nicht doppelt gezählt.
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
) {
    private val cards = ArrayList<TableCard>()
    private var nextId = 1L
    private var lastNonEmpty = 0L
    private var lastUpdate = 0L

    /** Geglätteter Abstand zwischen zwei Bildern (ms). */
    var frameInterval = 0L
        private set

    val all: List<TableCard> get() = cards

    fun clear() {
        cards.clear()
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

    fun update(obs: List<CardObs>, now: Long): List<TableEvent> {
        val events = ArrayList<TableEvent>()
        if (lastUpdate > 0) {
            val dt = now - lastUpdate
            frameInterval = if (frameInterval == 0L) dt else (frameInterval * 3 + dt) / 4
        }
        lastUpdate = now

        if (obs.isEmpty()) {
            if (cards.isNotEmpty() && lastNonEmpty > 0 && now - lastNonEmpty >= max(emptyResetMs, frameInterval * 3)) {
                val had = cards.any { it.counted }
                cards.clear()
                if (had) events += TableEvent.RoundCleared
            } else {
                prune(now)
            }
            return events
        }
        lastNonEmpty = now

        // Gierige Zuordnung: nächste Paare zuerst
        class Cand(val oi: Int, val ci: Int, val d: Float)
        val cands = ArrayList<Cand>()
        for ((oi, o) in obs.withIndex()) {
            val oc = o.quad.center
            for ((ci, c) in cards.withIndex()) {
                val d = oc.dist(c.quad.center)
                if (d <= matchFactor * max(o.size, c.size)) cands += Cand(oi, ci, d)
            }
        }
        cands.sortBy { it.d }
        val usedO = BooleanArray(obs.size)
        val usedC = BooleanArray(cards.size)
        val touched = ArrayList<TableCard>()
        for (c in cands) {
            if (usedO[c.oi] || usedC[c.ci]) continue
            usedO[c.oi] = true
            usedC[c.ci] = true
            cards[c.ci].observe(obs[c.oi], now)
            touched += cards[c.ci]
        }
        for ((oi, o) in obs.withIndex()) {
            if (usedO[oi]) continue
            val t = TableCard(nextId++, o, now)
            t.observe(o, now)
            cards += t
            touched += t
        }

        for (t in touched) {
            if (t.manual) continue
            val (lead, share, sum) = t.leader()
            val counted = t.countedRank
            if (counted == null) {
                if (lead == null) continue
                val ready = t.frames >= minFrames && now - t.firstSeen >= minVisibleMs &&
                    sum >= minVoteSum && share >= majority
                if (!ready) continue
                // Dieselbe Karte nur verschoben (oder kurz verdeckt gewesen)? Dann nicht neu zählen.
                val moved = cards.firstOrNull {
                    it !== t && it.counted && it.countedRank?.valueClass == lead &&
                        now - it.lastSeen > max(300L, frameInterval * 2) &&
                        it.quad.center.dist(t.quad.center) < 2.5f * max(it.size, t.size)
                }
                if (moved != null) {
                    moved.moveTo(t)
                    cards.remove(t)
                    continue
                }
                val r = t.displayRank(lead)
                t.countedRank = r
                t.countedAt = now
                events += TableEvent.Counted(t, r)
            } else if (lead != null && lead != counted.valueClass) {
                // Korrektur, wenn die Stimmen deutlich kippen
                val cur = t.valueVotes[counted.valueClass.ordinal]
                val alt = t.valueVotes[lead.ordinal]
                if (alt >= 3f && alt >= 1.8f * cur) {
                    val r = t.displayRank(lead)
                    t.countedRank = r
                    events += TableEvent.Corrected(t, counted, r)
                }
            } else if (lead != null && counted.valueClass == lead && counted != t.displayRank(lead)) {
                // gleicher Wert, genauerer Name (z. B. "Bild" -> "K"): Zählung bleibt gleich
                val r = t.displayRank(lead)
                t.countedRank = r
                events += TableEvent.Corrected(t, counted, r)
            }
        }

        prune(now)
        return events
    }

    private fun prune(now: Long) {
        cards.removeAll { now - it.lastSeen > if (it.counted) countedTtlMs else max(pendingTtlMs, frameInterval * 3) }
    }
}
