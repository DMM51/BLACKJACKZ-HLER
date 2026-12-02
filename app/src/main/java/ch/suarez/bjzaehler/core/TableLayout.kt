package ch.suarez.bjzaehler.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Blackjack-Tisch wie im Casino: Dealer in der Mitte der geraden Kante, die Spielerplätze auf
 * einem flachen Bogen davor (halbe Ellipse, breiter als tief), gleichmässig verteilt.
 * Alles in Tisch-Koordinaten (siehe [TableView]), dadurch bleibt die Form auch bei schrägem
 * Blick richtig.
 *
 * @param dealerFar true = Dealer auf der Kamera abgewandten Seite (Handy steht bei den Spielern),
 *                  false = Handy steht beim Dealer.
 * Platz 1 ist immer links vom Dealer aus gesehen ("First Base").
 */
class TableLayout(
    var seats: Int = 3,
    var dealerFar: Boolean = true,
    /** Dealer-Punkt in Tisch-Koordinaten. */
    var center: Pt = Pt(0f, 1f),
    /** Halbe Breite des Bogens bis zu den Spielerkarten (Tisch-Einheiten). */
    var radius: Float = 0.6f,
    /** Anteil der Bogengrösse, der zur Dealer-Zone gehört. */
    var dealerFrac: Float = 0.42f,
    /** Tiefe des Bogens im Verhältnis zur halben Breite (1 = Halbkreis, kleiner = flacher). */
    depth: Float = DEFAULT_DEPTH,
) {
    var depth: Float = depth.coerceIn(MIN_DEPTH, 1f)
        set(v) {
            field = v.coerceIn(MIN_DEPTH, 1f)
            arcTable = null
        }

    /** Kumulierte Bogenlänge der Einheits-Ellipse (für gleichmässig verteilte Plätze). */
    private var arcTable: FloatArray? = null

    private fun arcs(): FloatArray {
        arcTable?.let { return it }
        val n = ARC_STEPS
        val a = FloatArray(n + 1)
        var px = 1f
        var py = 0f
        for (i in 1..n) {
            val u = PI * i / n
            val x = cos(u).toFloat()
            val y = (depth * sin(u)).toFloat()
            a[i] = a[i - 1] + sqrt((x - px) * (x - px) + (y - py) * (y - py))
            px = x
            py = y
        }
        for (i in 0..n) a[i] /= a[n]
        arcTable = a
        return a
    }

    /** Winkel-Anteil (0..1 über den Halbbogen) -> Bogenlängen-Anteil. */
    private fun angleToArc(f: Float): Float {
        val a = arcs()
        val x = f.coerceIn(0f, 1f) * ARC_STEPS
        val i = x.toInt().coerceAtMost(ARC_STEPS - 1)
        return a[i] + (a[i + 1] - a[i]) * (x - i)
    }

    /** Bogenlängen-Anteil -> Winkel-Anteil. */
    private fun arcToAngle(s: Float): Float {
        val a = arcs()
        val v = s.coerceIn(0f, 1f)
        var lo = 0
        var hi = ARC_STEPS
        while (hi - lo > 1) {
            val m = (lo + hi) / 2
            if (a[m] <= v) lo = m else hi = m
        }
        val span = a[hi] - a[lo]
        val frac = if (span <= 0f) 0f else (v - a[lo]) / span
        return (lo + frac) / ARC_STEPS
    }

    private fun dealerDepth() = max(depth, 0.7f)

    /** -1 = Dealer, sonst 0-basierter Platz. */
    fun zoneOf(p: Pt): Int {
        val a = dealerFrac * radius
        val b = a * dealerDepth()
        val dx = (p.x - center.x) / a
        val dy = (p.y - center.y) / b
        if (dx * dx + dy * dy < 1f) return DEALER
        return seatAt(p)
    }

    /** Platz nach Lage auf dem Bogen (auch ausserhalb: nächster Platz). */
    fun seatAt(p: Pt): Int {
        if (seats <= 1) return 0
        return (seatParam(p) * seats).toInt().coerceIn(0, seats - 1)
    }

    /** 0..1 entlang des Bogens (nach Bogenlänge), 0 = Platz 1 (links vom Dealer). */
    fun seatParam(p: Pt): Float {
        val phi = atan2(((p.y - center.y) / depth).toDouble(), (p.x - center.x).toDouble()) // -PI..PI
        val t = if (dealerFar) {
            // Spieler auf der Kameraseite (y kleiner). Dealer schaut zur Kamera: seine Linke = Bild rechts (x+)
            -phi / PI
        } else {
            // Spieler hinter dem Dealer (y grösser). Dealer schaut weg: seine Linke = Bild links (x-)
            (PI - phi) / PI
        }
        // Punkte knapp hinter der Dealer-Kante dem Rand-Platz zuordnen
        val tt = when {
            t in 0.0..1.0 -> t
            t > 1.0 && t < 1.5 -> 1.0
            t > 1.5 -> 0.0
            t < 0.0 && t > -0.5 -> 0.0
            else -> 1.0
        }
        return angleToArc(tt.toFloat()).coerceIn(0f, 0.9999f)
    }

    /** Punkt auf dem Bogen: [t] = Anteil der Bogenlänge (0 = Platz-1-Ende), [r] = halbe Breite. */
    fun pointAt(t: Float, r: Float): Pt {
        val u = arcToAngle(t) * PI
        val phi = if (dealerFar) -u else PI - u
        return Pt(center.x + r * cos(phi).toFloat(), center.y + r * depth * sin(phi).toFloat())
    }

    /** Rand der Dealer-Zone, [t] = 0..1 über den Halbbogen auf der Spielerseite. */
    fun dealerPointAt(t: Float): Pt {
        val a = dealerFrac * radius
        val u = t * PI
        val phi = if (dealerFar) -u else PI - u
        return Pt(center.x + a * cos(phi).toFloat(), center.y + a * dealerDepth() * sin(phi).toFloat())
    }

    /** Mitte des Platzes (für Beschriftung und Vorschlag). */
    fun seatCenter(i: Int, r: Float = radius): Pt = pointAt((i + 0.5f) / seats, r)

    fun serialize(): String = "$seats;$dealerFar;${center.x};${center.y};$radius;$dealerFrac;$depth"

    companion object {
        const val DEALER = -1
        const val MAX_SEATS = 7

        /** Typischer Casino-Tisch: Bogen etwa halb so tief wie breit. */
        const val DEFAULT_DEPTH = 0.55f
        const val MIN_DEPTH = 0.25f
        private const val ARC_STEPS = 180

        fun parse(s: String?): TableLayout? {
            val f = s?.split(';') ?: return null
            if (f.size < 6) return null
            return try {
                TableLayout(
                    f[0].toInt().coerceIn(1, MAX_SEATS),
                    f[1].toBooleanStrict(),
                    Pt(f[2].toFloat(), f[3].toFloat()),
                    f[4].toFloat(),
                    f[5].toFloat(),
                    f.getOrNull(6)?.toFloatOrNull() ?: DEFAULT_DEPTH,
                )
            } catch (e: Exception) {
                null
            }
        }

        /**
         * Vorgabe passend zum Kamerabild: Dealer am oberen (bzw. unteren) Bildrand, flacher Bogen
         * so breit wie möglich.
         */
        /**
         * Tisch an die Karten anpassen, die gerade liegen: Die Karten am weitesten auf der
         * Dealer-Seite (in der Mitte) sind der Dealer, die übrigen liegen auf dem Bogen.
         * Null, wenn dafür noch zu wenig Karten da sind.
         */
        fun fitToCards(cards: List<Pt>, cardLen: Float, seats: Int, dealerFar: Boolean): TableLayout? {
            if (cards.size < 3 || cardLen <= 0f) return null
            fun far(p: Pt) = if (dealerFar) p.y else -p.y
            val maxFar = cards.maxOf { far(it) }
            val row = cards.filter { far(it) > maxFar - 0.7f * cardLen }
            val midX = cards.map { it.x }.sorted()[cards.size / 2]
            // Dealer = Karten der vordersten Reihe nahe der Mitte
            val dealer = row.filter { kotlin.math.abs(it.x - midX) < 2.5f * cardLen }.ifEmpty { return null }
            val players = cards.filter { it !in dealer }
            if (players.size < 2) return null
            val c = Pt(dealer.map { it.x }.average().toFloat(), dealer.map { it.y }.average().toFloat())
            val maxDx = players.maxOf { kotlin.math.abs(it.x - c.x) }
            val maxDy = players.maxOf { kotlin.math.abs(it.y - c.y) }
            val r = max(maxDx + 0.5f * cardLen, 2f * cardLen)
            val depth = ((maxDy + 0.3f * cardLen) / r).coerceIn(MIN_DEPTH, 1f)
            // Dealer-Zone so, dass sie die Dealer-Karten umfasst, aber keine Spielerkarte
            val dealerSpan = dealer.maxOf { kotlin.math.abs(it.x - c.x) } + 0.8f * cardLen
            val frac = (dealerSpan / r).coerceIn(0.2f, 0.5f)
            return TableLayout(seats, dealerFar, c, r, frac, depth)
        }

        fun defaultFor(view: TableView, w: Int, h: Int, seats: Int, dealerFar: Boolean): TableLayout {
            // Nur der Bildteil unter dem Horizont zeigt den Tisch (im Hochformat oft nicht das ganze Bild)
            val top = max(0f, view.horizonY() + 0.06f * h)
            val span = h - top
            val cy = if (dealerFar) top + 0.2f * span else top + 0.92f * span
            val ey = if (dealerFar) top + 0.9f * span else top + 0.3f * span
            val c = view.toTable(w / 2f, cy) ?: Pt(0f, 1f)
            val edge = view.toTable(w / 2f, ey)
            val side = view.toTable(w * 0.05f, cy)
            var r = side?.let { kotlin.math.abs(it.x - c.x) } ?: 0.6f
            if (edge != null) r = minOf(r, kotlin.math.abs(edge.y - c.y) / DEFAULT_DEPTH)
            return TableLayout(seats, dealerFar, c, r.coerceAtLeast(0.05f), depth = DEFAULT_DEPTH)
        }
    }
}
