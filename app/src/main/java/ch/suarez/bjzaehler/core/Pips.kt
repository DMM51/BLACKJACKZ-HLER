package ch.suarez.bjzaehler.core

import kotlin.math.max
import kotlin.math.min

/**
 * Ein vom KI-Modell erkannter Karten-Index (Rang + Farbe in einer Kartenecke).
 * Eine Karte hat meist zwei davon; sie werden der ganzen Karte zugeordnet (siehe [Fusion]).
 */
data class Pip(val rank: Rank, val code: String, val box: Box, val score: Float)

object CardCode {
    /** "10H" -> TEN, "KS" -> KING, "AC" -> ACE. Letztes Zeichen ist die Farbe. */
    fun rankOf(code: String): Rank? {
        val c = code.trim().uppercase()
        if (c.length < 2) return null
        return when (c.dropLast(1)) {
            "2" -> Rank.TWO
            "3" -> Rank.THREE
            "4" -> Rank.FOUR
            "5" -> Rank.FIVE
            "6" -> Rank.SIX
            "7" -> Rank.SEVEN
            "8" -> Rank.EIGHT
            "9" -> Rank.NINE
            "10", "T" -> Rank.TEN
            "J" -> Rank.JACK
            "Q" -> Rank.QUEEN
            "K" -> Rank.KING
            "A" -> Rank.ACE
            else -> null
        }
    }
}

object Nms {
    private fun iou(a: Box, b: Box): Float {
        val ix = max(0f, min(a.right, b.right) - max(a.left, b.left))
        val iy = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val inter = ix * iy
        val ua = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter
        return if (ua <= 0f) 0f else inter / ua
    }

    /** Entfernt doppelte Treffer derselben Klasse (auch aus überlappenden Ausschnitten). */
    fun classAware(pips: List<Pip>, iouThr: Float = 0.5f): List<Pip> {
        val sorted = pips.sortedByDescending { it.score }
        val keep = ArrayList<Pip>()
        for (p in sorted) {
            if (keep.none { it.code == p.code && iou(it.box, p.box) > iouThr }) keep += p
        }
        return keep
    }
}

/** Bildausschnitt in aufrechten Bildkoordinaten. */
data class Tile(val x: Int, val y: Int, val w: Int, val h: Int)

object Tiler {
    /**
     * Erkennungsbereich: ein Band über die ganze Breite rund um die Dealer-Linie
     * (oben Dealer-Karten, unten Spieler-Karten). So braucht es nur EINEN KI-Durchgang.
     */
    fun band(imgW: Int, imgH: Int, zoneY: Float): Tile {
        val top = (zoneY - 0.25f * imgH).toInt().coerceIn(0, imgH - 1)
        val bottom = (zoneY + 0.35f * imgH).toInt().coerceIn(top + 1, imgH)
        return Tile(0, top, imgW, bottom - top)
    }

    /**
     * Eingabegrösse fürs Modell: Breite [targetW], Seitenverhältnis bleibt,
     * beides auf Vielfache von 32 gerundet (YOLO). Höhe höchstens [maxH].
     * @return Breite, Höhe, Massstab
     */
    fun inputSize(t: Tile, targetW: Int, maxH: Int): Triple<Int, Int, Float> {
        val s = min(targetW.toFloat() / t.w, maxH.toFloat() / t.h)
        val w = ((t.w * s + 31).toInt() / 32) * 32
        val h = ((t.h * s + 31).toInt() / 32) * 32
        return Triple(max(32, w), max(32, h), s)
    }

    /**
     * Rechnet einen aufrechten Ausschnitt in den Ausschnitt des ungedrehten
     * Kamerabilds (Sensor-Ausrichtung) um. [bw]/[bh] = Grösse des ungedrehten Bilds.
     * @return x, y, w, h im ungedrehten Bild
     */
    fun sourceRect(t: Tile, rot: Int, bw: Int, bh: Int): IntArray = when (((rot % 360) + 360) % 360) {
        90 -> intArrayOf(t.y, bh - t.x - t.w, t.h, t.w)
        180 -> intArrayOf(bw - t.x - t.w, bh - t.y - t.h, t.w, t.h)
        270 -> intArrayOf(bw - t.y - t.h, t.x, t.h, t.w)
        else -> intArrayOf(t.x, t.y, t.w, t.h)
    }
}
