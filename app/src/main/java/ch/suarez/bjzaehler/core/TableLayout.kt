package ch.suarez.bjzaehler.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Halbrunder Blackjack-Tisch: Dealer in der Mitte der geraden Kante, die Spielerplätze
 * im Halbkreis darum. Alles in Tisch-Koordinaten (siehe [TableView]), dadurch bleibt der
 * Halbkreis auch bei schrägem Blick ein echter Halbkreis.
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
    /** Radius des Halbkreises bis zu den Spielerkarten (Tisch-Einheiten). */
    var radius: Float = 0.6f,
    /** Anteil des Radius, der zur Dealer-Zone gehört. */
    var dealerFrac: Float = 0.42f,
) {
    /** -1 = Dealer, sonst 0-basierter Platz. */
    fun zoneOf(p: Pt): Int {
        val dx = p.x - center.x
        val dy = p.y - center.y
        if (dx * dx + dy * dy < (dealerFrac * radius) * (dealerFrac * radius)) return DEALER
        return seatAt(p)
    }

    /** Platz nach Winkel (auch ausserhalb des Halbkreises: nächster Platz). */
    fun seatAt(p: Pt): Int {
        if (seats <= 1) return 0
        val t = seatParam(p)
        return (t * seats).toInt().coerceIn(0, seats - 1)
    }

    /** 0..1 entlang des Halbkreises, 0 = Platz 1 (links vom Dealer). */
    fun seatParam(p: Pt): Float {
        val phi = atan2((p.y - center.y).toDouble(), (p.x - center.x).toDouble()) // -PI..PI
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
        return tt.toFloat().coerceIn(0f, 0.9999f)
    }

    /** Punkt auf dem Halbkreis (Tisch-Koordinaten) für Parameter t (0..1) und Radius r. */
    fun pointAt(t: Float, r: Float): Pt {
        val phi = if (dealerFar) -t * PI else PI - t * PI
        return Pt(center.x + r * cos(phi).toFloat(), center.y + r * sin(phi).toFloat())
    }

    /** Mitte des Platzes (für Beschriftung und Vorschlag). */
    fun seatCenter(i: Int, r: Float = radius): Pt = pointAt((i + 0.5f) / seats, r)

    fun serialize(): String = "$seats;$dealerFar;${center.x};${center.y};$radius;$dealerFrac"

    companion object {
        const val DEALER = -1
        const val MAX_SEATS = 7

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
                )
            } catch (e: Exception) {
                null
            }
        }

        /**
         * Vorgabe passend zum Kamerabild: Dealer am oberen (bzw. unteren) Bildrand,
         * Halbkreis bis nahe an den gegenüberliegenden Rand.
         */
        fun defaultFor(view: TableView, w: Int, h: Int, seats: Int, dealerFar: Boolean): TableLayout {
            val c = view.toTable(w / 2f, h * if (dealerFar) 0.2f else 0.9f) ?: Pt(0f, 1f)
            val edge = view.toTable(w / 2f, h * if (dealerFar) 0.88f else 0.3f) ?: Pt(c.x, c.y - 0.6f)
            val side = view.toTable(w * 0.06f, h * if (dealerFar) 0.2f else 0.9f)
            var r = c.dist(edge)
            if (side != null) r = minOf(r, c.dist(side))
            return TableLayout(seats, dealerFar, c, r.coerceAtLeast(0.05f))
        }
    }
}
