package ch.suarez.bjzaehler.core

import kotlin.math.max

/**
 * Eine Karte in einem einzelnen Kamerabild, mit allen Stimmen für ihren Rang.
 * @param tablePos Kartenmitte in Tisch-Koordinaten (für Plätze und Hände)
 * @param votes    Rang-Stimmen mit Gewicht (Ganzkarten-Erkennung und KI-Index-Lesung)
 */
data class CardObs(
    val quad: Quad,
    val tablePos: Pt?,
    val size: Float,
    val side: CardSide,
    val votes: List<Pair<Rank, Float>>,
    /** Nur aus zwei KI-Ecken erschlossen (kein ganzer Umriss sichtbar). */
    val fromCorners: Boolean = false,
) {
    /** Dieselbe Beobachtung in anderen Bildkoordinaten: x' = x * s + dx (Tisch-Position neu). */
    fun mapped(s: Float, dx: Float, dy: Float, view: TableView?): CardObs {
        val q = quad.scaled(s, dx, dy)
        return copy(quad = q, size = size * s, tablePos = view?.toTable(q.center))
    }
}

/**
 * Führt die zwei Leser zusammen:
 * - Ganzkarten-Erkennung (zählt Symbole, erkennt Bild/Ass/Rückseite)
 * - KI-Modell, das die Eck-Indizes liest (Kontrolle und Korrektur)
 * Eck-Indizes zählen nur, wenn sie IN einer gefundenen Karte liegen – so wird jede Karte genau
 * einmal gezählt, auch wenn das Modell zwei Ecken derselben Karte sieht.
 */
object Fusion {
    /** Unter diesem Gewicht wird eine Stimme ignoriert. */
    const val MIN_VOTE = 0.3f

    fun combine(cards: List<FoundCard>, pips: List<Pip>?, view: TableView?): List<CardObs> = cards.map { c ->
        val votes = ArrayList<Pair<Rank, Float>>(2)
        if (c.read.side == CardSide.UP) {
            val r = c.read.rank
            if (r != null && c.read.conf >= MIN_VOTE) votes += r to c.read.conf
            if (pips != null) {
                val area = c.quad.expanded(c.longSide * 0.04f)
                val inside = pips.filter { area.contains(Pt(it.box.cx, it.box.cy)) }
                if (inside.isNotEmpty()) {
                    // Stimmen je Rang (zwei Ecken mit gleichem Rang = sicherer)
                    val byRank = inside.groupBy { it.rank }
                    val best = byRank.maxByOrNull { (_, l) -> l.sumOf { it.score.toDouble() } }!!
                    val score = (best.value.maxOf { it.score } + if (best.value.size >= 2) 0.25f else 0f).coerceAtMost(1f)
                    if (score >= MIN_VOTE) votes += best.key to score * 0.9f
                }
            }
        }
        CardObs(c.quad, view?.toTable(c.quad.center), c.longSide, c.read.side, votes)
    }

    /**
     * KI-Ecken, die in KEINER gefundenen Karte liegen = Karten, deren Umriss nicht sichtbar ist
     * (überlappend, angeschnitten, schlecht beleuchtet).
     * - Zwei Ecken mit gleichem Index im Abstand einer Karte = eine Karte (Mitte dazwischen)
     * - Einzelne Ecken = Hinweis zum Prüfen (wird nicht automatisch gezählt)
     */
    fun orphanCorners(pips: List<Pip>, cards: List<FoundCard>, cardLong: Float, view: TableView?): Pair<List<CardObs>, List<Pip>> {
        if (pips.isEmpty() || cardLong <= 0f) return emptyList<CardObs>() to emptyList()
        val orphans = pips.filter { p ->
            val c = Pt(p.box.cx, p.box.cy)
            cards.none { it.quad.expanded(it.longSide * 0.05f).contains(c) }
        }.filter { it.score >= 0.45f }
        val used = BooleanArray(orphans.size)
        val pairs = ArrayList<CardObs>()
        // Paare: nächste gleiche Ecke im passenden Abstand
        val cand = ArrayList<Triple<Int, Int, Float>>()
        for (i in orphans.indices) for (j in i + 1 until orphans.size) {
            if (orphans[i].code != orphans[j].code) continue
            val d = Pt(orphans[i].box.cx, orphans[i].box.cy).dist(Pt(orphans[j].box.cx, orphans[j].box.cy))
            if (d in 0.55f * cardLong..1.6f * cardLong) cand += Triple(i, j, d)
        }
        cand.sortBy { it.third }
        for ((i, j, _) in cand) {
            if (used[i] || used[j]) continue
            used[i] = true
            used[j] = true
            val a = orphans[i]
            val b = orphans[j]
            val m = Pt((a.box.cx + b.box.cx) / 2f, (a.box.cy + b.box.cy) / 2f)
            val hw = cardLong * CardFinder.CARD_RATIO / 2f
            val hh = cardLong / 2f
            val q = Quad(listOf(Pt(m.x - hw, m.y - hh), Pt(m.x + hw, m.y - hh), Pt(m.x + hw, m.y + hh), Pt(m.x - hw, m.y + hh)))
            val score = ((a.score + b.score) / 2f + 0.25f).coerceAtMost(1f) * 0.9f
            pairs += CardObs(q, view?.toTable(m), cardLong, CardSide.UP, listOf(a.rank to score), fromCorners = true)
        }
        val singles = orphans.filterIndexed { i, p -> !used[i] && p.score >= 0.55f }
        return pairs to singles
    }

    /**
     * Kleiner Versatz zwischen Kontrollbild und Livebild (andere Auflösung, minimal anderer
     * Ausschnitt): Median der Abstände zu den nächsten verfolgten Karten. (0,0), wenn unklar.
     */
    fun alignOffset(obs: List<CardObs>, cards: List<TableCard>): Pt {
        val dx = ArrayList<Float>()
        val dy = ArrayList<Float>()
        for (o in obs) {
            if (o.fromCorners) continue
            val c = o.quad.center
            val near = cards.minByOrNull { it.quad.center.dist(c) } ?: continue
            if (near.quad.center.dist(c) > 0.6f * max(near.size, o.size)) continue
            dx += near.quad.center.x - c.x
            dy += near.quad.center.y - c.y
        }
        if (dx.size < 2) return Pt(0f, 0f)
        dx.sort()
        dy.sort()
        return Pt(dx[dx.size / 2], dy[dy.size / 2])
    }
}
