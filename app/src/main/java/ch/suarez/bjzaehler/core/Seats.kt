package ch.suarez.bjzaehler.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Platz-Position, normalisiert auf das Bild (0..1). */
data class SeatPoint(val x: Float, val y: Float)

/**
 * Spielerplätze wie an einem Blackjack-Tisch. Jeder Platz ist ein Punkt im Bild
 * (vom Nutzer angetippt oder als Halbkreis vorgegeben). Eine Hand gehört zum nächsten Platz.
 */
object SeatMapper {

    const val MAX_SEATS = 7

    /** Vorgabe: Plätze auf einem flachen Halbkreis unter der Dealer-Linie, Platz 1 = links. */
    fun defaultPoints(seats: Int, dealerZone: Float): List<SeatPoint> = (0 until seats).map { i ->
        val a = PI - PI * (i + 0.5) / seats
        SeatPoint((0.5 + 0.42 * cos(a)).toFloat(), (dealerZone + 0.04 + 0.14 * sin(a)).toFloat())
    }

    /** 0-basierter Platz, der einer Position (Bildpixel) am nächsten liegt. */
    fun nearestSeat(cx: Float, cy: Float, imgW: Int, imgH: Int, points: List<SeatPoint>): Int {
        if (points.size <= 1) return 0
        var best = 0
        var bestD = Float.MAX_VALUE
        for ((i, p) in points.withIndex()) {
            val d = hypot(p.x * imgW - cx, p.y * imgH - cy)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    fun serialize(points: List<SeatPoint>): String = points.joinToString(";") { "${it.x},${it.y}" }

    fun parse(s: String?): List<SeatPoint> {
        if (s.isNullOrBlank()) return emptyList()
        return s.split(';').mapNotNull { item ->
            val f = item.split(',')
            val x = f.getOrNull(0)?.toFloatOrNull()
            val y = f.getOrNull(1)?.toFloatOrNull()
            if (x == null || y == null) null else SeatPoint(x, y)
        }
    }
}
