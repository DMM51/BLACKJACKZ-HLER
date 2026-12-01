package ch.suarez.bjzaehler.core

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
)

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
}
