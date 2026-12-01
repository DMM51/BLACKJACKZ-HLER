package ch.suarez.bjzaehler.core

import kotlin.math.hypot
import kotlin.math.max

/** Rechteck in Bildkoordinaten (Pixel des aufrecht gedrehten Kamerabilds). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
    val h: Float get() = bottom - top

    fun blend(o: Box, a: Float): Box = Box(
        left + (o.left - left) * a,
        top + (o.top - top) * a,
        right + (o.right - right) * a,
        bottom + (o.bottom - bottom) * a,
    )
}

/** Eine erkannte Karten-Ecke in einem einzelnen Kamerabild. */
data class Detection(val rank: Rank, val box: Box)

/** Eine physische Karte auf dem Tisch, über mehrere Kamerabilder verfolgt. */
class Track internal constructor(val id: Long, box: Box, now: Long) {
    var box: Box = box
        private set
    private val votes = IntArray(Rank.values().size)
    var hits = 0
        private set
    var lastSeen = now
        private set
    var countedRank: Rank? = null
        internal set
    var confirmedAt = 0L
        internal set

    /** Verknüpfung zum Zähler-Eintrag (für spätere Korrekturen). */
    var entryId: Long? = null

    val confirmed: Boolean get() = countedRank != null
    val totalVotes: Int get() = votes.sum()

    internal fun observe(det: Detection, now: Long) {
        box = if (hits == 0) det.box else box.blend(det.box, 0.5f)
        votes[det.rank.ordinal]++
        hits++
        lastSeen = now
    }

    /** Rang mit den meisten Stimmen und deren Anzahl. */
    fun majority(): Pair<Rank, Int> {
        var best = 0
        for (i in votes.indices) if (votes[i] > votes[best]) best = i
        return Rank.values()[best] to votes[best]
    }
}

sealed class TrackEvent {
    data class NewCard(val track: Track, val rank: Rank) : TrackEvent()
    data class Corrected(val track: Track, val oldRank: Rank, val newRank: Rank) : TrackEvent()
    object TableCleared : TrackEvent()
}

/**
 * Verfolgt Karten über die Kamerabilder, damit jede Karte nur EINMAL gezählt wird.
 *
 * - Eine Karte zählt erst, wenn sie in [confirmHits] Bildern an derselben Stelle erkannt wurde.
 * - Der Rang wird per Mehrheitsentscheid bestimmt und bei Bedarf korrigiert.
 * - Ist der Tisch [emptyResetMs] lang leer, beginnt eine neue Runde (Positionen werden vergessen).
 */
class CardTracker(
    var confirmHits: Int = 2,
    var matchFactor: Float = 1.3f,
    /** Gleicher Rang darf weiter weg liegen (z. B. andere Ecke derselben Karte). */
    var sameRankFactor: Float = 6f,
    var pendingTtlMs: Long = 900,
    var confirmedTtlMs: Long = 8000,
    var emptyResetMs: Long = 2500,
    var majorityShare: Float = 0.6f,
) {
    private val tracks = ArrayList<Track>()
    private var nextId = 1L
    private var lastNonEmpty = 0L
    private var lastUpdate = 0L

    /** Geglätteter Abstand zwischen zwei ausgewerteten Bildern (ms). Zeiten passen sich daran an. */
    var frameInterval = 0L
        private set

    private fun pendingTtl() = max(pendingTtlMs, frameInterval * 5 / 2)
    private fun confirmedTtl() = max(confirmedTtlMs, frameInterval * 4)
    private fun emptyReset() = max(emptyResetMs, frameInterval * 3)

    val allTracks: List<Track> get() = tracks

    fun clear() {
        tracks.clear()
        lastNonEmpty = 0L
    }

    fun update(dets: List<Detection>, now: Long): List<TrackEvent> {
        val events = ArrayList<TrackEvent>()
        if (lastUpdate > 0) {
            val dt = now - lastUpdate
            frameInterval = if (frameInterval == 0L) dt else (frameInterval * 3 + dt) / 4
        }
        lastUpdate = now

        if (dets.isEmpty()) {
            if (tracks.isNotEmpty() && lastNonEmpty > 0 && now - lastNonEmpty >= emptyReset()) {
                val hadConfirmed = tracks.any { it.confirmed }
                tracks.clear()
                if (hadConfirmed) events += TrackEvent.TableCleared
            } else {
                prune(now)
            }
            return events
        }
        lastNonEmpty = now

        // Gierige Zuordnung: nächstgelegene Paare zuerst
        class Cand(val di: Int, val ti: Int, val dist: Float)
        val cands = ArrayList<Cand>()
        for ((di, det) in dets.withIndex()) {
            for ((ti, tr) in tracks.withIndex()) {
                val dist = hypot(det.box.cx - tr.box.cx, det.box.cy - tr.box.cy)
                val base = max(max(det.box.h, tr.box.h), 8f)
                val tol = (if (tr.majority().first == det.rank) sameRankFactor else matchFactor) * base
                if (dist <= tol) cands += Cand(di, ti, dist)
            }
        }
        cands.sortBy { it.dist }

        val usedD = BooleanArray(dets.size)
        val usedT = BooleanArray(tracks.size)
        val touched = ArrayList<Track>()
        for (c in cands) {
            if (usedD[c.di] || usedT[c.ti]) continue
            usedD[c.di] = true
            usedT[c.ti] = true
            val tr = tracks[c.ti]
            tr.observe(dets[c.di], now)
            touched += tr
        }
        for ((di, det) in dets.withIndex()) {
            if (usedD[di]) continue
            val tr = Track(nextId++, det.box, now)
            tr.observe(det, now)
            tracks += tr
            touched += tr
        }

        for (tr in touched) {
            val (maj, n) = tr.majority()
            val total = tr.totalVotes
            val counted = tr.countedRank
            if (counted == null) {
                if (tr.hits >= confirmHits && n >= majorityShare * total) {
                    tr.countedRank = maj
                    tr.confirmedAt = now
                    events += TrackEvent.NewCard(tr, maj)
                }
            } else if (maj != counted && total >= 2 * confirmHits && n >= majorityShare * total) {
                tr.countedRank = maj
                events += TrackEvent.Corrected(tr, counted, maj)
            }
        }

        prune(now)
        return events
    }

    private fun prune(now: Long) {
        tracks.removeAll { now - it.lastSeen > if (it.confirmed) confirmedTtl() else pendingTtl() }
    }
}
