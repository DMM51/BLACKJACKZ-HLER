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
    /** Überlappende Karten: Stimmen, falls die Karte unten liegt, und Gruppen-Nummer (-1 = einzeln). */
    val votesBelow: List<Pair<Rank, Float>>? = null,
    val group: Int = -1,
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

    fun combine(cards: List<FoundCard>, pips: List<Pip>?, view: TableView?): List<CardObs> {
        // Jede KI-Ecke gehört zu der Karte, in deren Ecke sie liegt (bei überlappenden Karten
        // liegt sie in mehreren Umrissen, aber nur in der Ecke einer Karte)
        val assigned = HashMap<Int, MutableList<Pip>>()
        if (pips != null) {
            for (p in pips) {
                val pc = Pt(p.box.cx, p.box.cy)
                var bestI = -1
                var bestD = Float.MAX_VALUE
                for ((i, c) in cards.withIndex()) {
                    if (c.read.side != CardSide.UP) continue
                    if (!c.quad.expanded(c.longSide * 0.04f).contains(pc)) continue
                    val d = c.quad.p.minOf { it.dist(pc) } / c.longSide
                    if (d < bestD) {
                        bestD = d
                        bestI = i
                    }
                }
                if (bestI >= 0 && (cards[bestI].group < 0 || bestD < 0.35f)) assigned.getOrPut(bestI) { ArrayList() } += p
            }
        }
        return cards.mapIndexed { i, c ->
            val votes = ArrayList<Pair<Rank, Float>>(2)
            var below: ArrayList<Pair<Rank, Float>>? = null
            if (c.read.side == CardSide.UP) {
                val r = c.read.rank
                if (r != null && c.read.conf >= MIN_VOTE) votes += r to c.read.conf
                if (c.below != null) {
                    below = ArrayList()
                    val br = c.below.rank
                    if (br != null && c.below.side == CardSide.UP && c.below.conf >= MIN_VOTE) below += br to c.below.conf
                }
                val inside = assigned[i]
                if (!inside.isNullOrEmpty()) {
                    // Stimmen je Rang (zwei Ecken mit gleichem Rang = sicherer)
                    val byRank = inside.groupBy { it.rank }
                    val best = byRank.maxByOrNull { (_, l) -> l.sumOf { it.score.toDouble() } }!!
                    val score = (best.value.maxOf { it.score } + if (best.value.size >= 2) 0.25f else 0f).coerceAtMost(1f)
                    if (score >= MIN_VOTE) {
                        votes += best.key to score * 0.9f
                        below?.add(best.key to score * 0.9f)
                    }
                }
            }
            CardObs(c.quad, view?.toTable(c.quad.center), c.longSide, c.read.side, votes, votesBelow = below, group = c.group)
        }
    }

    /**
     * KI-Ecken, die in KEINER gefundenen Karte liegen = Karten, deren Umriss nicht sichtbar ist
     * (überlappend, angeschnitten, schlecht beleuchtet).
     * - Zwei Ecken mit gleichem Index im Abstand einer Karte = eine Karte (Mitte dazwischen)
     * - Einzelne Ecken = Hinweis zum Prüfen (wird nicht automatisch gezählt)
     */
    fun orphanCorners(
        pips: List<Pip>,
        cards: List<FoundCard>,
        cardLong: Float,
        view: TableView?,
        /** Anteil Kartenpapier um einen Punkt (Mitte, halbe Kantenlänge); null = nicht prüfen. */
        paper: ((Pt, Float) -> Float)? = null,
    ): Pair<List<CardObs>, List<Pip>> {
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
            // zwischen zwei Ecken einer Karte liegt Papier (bei Aufdrucken auf dem Tuch nicht)
            if (paper != null && paper(m, cardLong * 0.2f) < 0.55f) continue
            val hw = cardLong * CardFinder.CARD_RATIO / 2f
            val hh = cardLong / 2f
            val q = Quad(listOf(Pt(m.x - hw, m.y - hh), Pt(m.x + hw, m.y - hh), Pt(m.x + hw, m.y + hh), Pt(m.x - hw, m.y + hh)))
            val score = ((a.score + b.score) / 2f + 0.25f).coerceAtMost(1f) * 0.9f
            pairs += CardObs(q, view?.toTable(m), cardLong, CardSide.UP, listOf(a.rank to score), fromCorners = true)
        }
        val singles = orphans.filterIndexed { i, p ->
            !used[i] && p.score >= 0.55f && (paper == null || paper(Pt(p.box.cx, p.box.cy), max(p.box.w, p.box.h)) >= 0.35f)
        }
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
