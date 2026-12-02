package ch.suarez.bjzaehler.core

import kotlin.math.max

/** Eine Spielerhand an einem Platz (bei Split mehrere Hände pro Platz). */
data class HandInfo(
    val seat: Int,
    val part: Int,
    val parts: Int,
    val cards: List<TableCard>,
    val value: HandValue,
    val advice: Advice?,
) {
    val ranks: List<Rank> get() = cards.mapNotNull { it.countedRank }
}

/** Was gerade auf dem Tisch liegt und was zu tun ist. */
data class RoundInfo(
    val dealer: List<TableCard>,
    val upcard: Rank?,
    val dealerFaceUp: Int,
    val hands: List<HandInfo>,
    /** null = Versicherung kein Thema, sonst ja/nein. */
    val insurance: Boolean?,
) {
    val dealerPlaying: Boolean get() = dealerFaceUp >= 2

    companion object {
        val EMPTY = RoundInfo(emptyList(), null, 0, emptyList(), null)
    }
}

object RoundBuilder {

    /**
     * @param cards  verfolgte Karten
     * @param liveMs nur Karten, die in dieser Zeit gesehen wurden
     */
    fun build(
        cards: List<TableCard>,
        layout: TableLayout,
        view: TableView,
        tc: Double,
        now: Long,
        liveMs: Long,
    ): RoundInfo {
        val live = cards.filter { (now - it.lastSeen <= liveMs || it.manual) && (it.counted || it.faceDown) && it.tablePos != null }
        if (live.isEmpty()) return RoundInfo.EMPTY

        // Kartenlänge auf dem Tisch (für das Gruppieren in Hände)
        val lens = live.mapNotNull { c -> TableView.sides(view, c.quad)?.let { max(it.first, it.second) } }.sorted()
        val cardLen = if (lens.isEmpty()) 0.1f else lens[lens.size / 2]

        val byZone = live.groupBy { layout.zoneOf(it.tablePos!!) }
        val dealer = (byZone[TableLayout.DEALER] ?: emptyList()).sortedBy { if (it.counted) it.countedAt else Long.MAX_VALUE }
        val up = dealer.firstOrNull { it.counted }?.countedRank
        val faceUp = dealer.count { it.counted }

        val hands = ArrayList<HandInfo>()
        for (seat in 0 until layout.seats) {
            val seatCards = (byZone[seat] ?: continue).filter { it.counted }
            if (seatCards.isEmpty()) continue
            val groups = cluster(seatCards, 1.35f * cardLen)
                .sortedBy { g -> g.map { layout.seatParam(it.tablePos!!) }.average() }
            for ((gi, g) in groups.withIndex()) {
                val ordered = g.sortedBy { it.countedAt }
                val ranks = ordered.mapNotNull { it.countedRank }
                val value = Strategy.value(ranks)
                val adv = if (up != null && faceUp == 1 && ranks.size >= 2) Strategy.advise(ranks, up, tc) else null
                hands += HandInfo(seat, gi, groups.size, ordered, value, adv)
            }
        }
        val insurance = if (up == Rank.ACE && faceUp == 1 && hands.any { it.cards.size == 2 }) {
            Strategy.takeInsurance(tc)
        } else {
            null
        }
        return RoundInfo(dealer, up, faceUp, hands, insurance)
    }

    /** Karten, die nahe beieinander liegen, bilden eine Hand. */
    private fun cluster(cards: List<TableCard>, link: Float): List<List<TableCard>> {
        val n = cards.size
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            return r
        }
        for (i in 0 until n) for (j in i + 1 until n) {
            if (cards[i].tablePos!!.dist(cards[j].tablePos!!) <= link) {
                val a = find(i)
                val b = find(j)
                if (a != b) parent[a] = b
            }
        }
        return (0 until n).groupBy { find(it) }.values.map { idx -> idx.map { cards[it] } }
    }
}
