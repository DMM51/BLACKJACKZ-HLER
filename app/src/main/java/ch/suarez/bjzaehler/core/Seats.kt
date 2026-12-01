package ch.suarez.bjzaehler.core

import kotlin.math.PI
import kotlin.math.atan2

/**
 * Teilt die Spielerzone wie einen Blackjack-Tisch in Plätze auf:
 * ein Halbkreis um den Dealer-Punkt (Mitte der Dealer-Linie), Platz 1 = ganz links.
 */
object SeatMapper {

    const val MAX_SEATS = 7

    /** 0-basierter Platz einer Position (Bildkoordinaten). */
    fun seatOf(cx: Float, cy: Float, imgW: Int, zoneY: Float, seats: Int): Int {
        if (seats <= 1) return 0
        val dy = (cy - zoneY).toDouble().coerceAtLeast(0.0)
        val dx = (cx - imgW / 2f).toDouble()
        val ang = atan2(dy, dx) // 0 = rechts, PI = links
        val fromLeft = (PI - ang) / PI
        return (fromLeft * seats).toInt().coerceIn(0, seats - 1)
    }

    /** Winkel der Trennlinien in Grad (0 = rechts, im Uhrzeigersinn, wie Android-Canvas). */
    fun dividerAngles(seats: Int): List<Float> = (1 until seats).map { 180f - 180f * it / seats }

    /** Winkel der Platzmitte in Grad (für die Beschriftung). */
    fun centerAngle(seat: Int, seats: Int): Float = 180f - 180f * (seat + 0.5f) / seats
}
