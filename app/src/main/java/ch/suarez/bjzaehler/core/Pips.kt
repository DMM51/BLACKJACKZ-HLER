package ch.suarez.bjzaehler.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Ein vom KI-Modell erkannter Karten-Index (Rang + Farbe in einer Kartenecke).
 * Eine Karte hat meist zwei davon (oben links und unten rechts).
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

object PipMerger {
    /**
     * Fasst die zwei Ecken derselben Karte zu EINER Karte zusammen.
     * Gleiche Karte: gleicher Code, Abstand höchstens 8 Index-Höhen und deutlich
     * versetzt (diagonal über die Karte). Zwei gleiche Karten, die sich überlappen,
     * liegen dagegen nah nebeneinander und bleiben zwei Karten.
     */
    fun toCards(pips: List<Pip>): List<Detection> {
        val n = pips.size
        class Pair2(val i: Int, val j: Int, val d: Float)
        val pairs = ArrayList<Pair2>()
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val a = pips[i]
                val b = pips[j]
                if (a.code != b.code) continue
                val h = max(a.box.h, b.box.h)
                val dx = abs(a.box.cx - b.box.cx)
                val dy = abs(a.box.cy - b.box.cy)
                val d = hypot(dx, dy)
                if (d <= 8f * h && (dy >= 2f * h || dx >= 3.5f * h)) pairs += Pair2(i, j, d)
            }
        }
        pairs.sortBy { it.d }
        val used = BooleanArray(n)
        val out = ArrayList<Detection>()
        for (p in pairs) {
            if (used[p.i] || used[p.j]) continue
            used[p.i] = true
            used[p.j] = true
            // Die obere Ecke steht für die Karte
            val top = if (pips[p.i].box.cy <= pips[p.j].box.cy) pips[p.i] else pips[p.j]
            out += Detection(top.rank, top.box)
        }
        for (i in 0 until n) if (!used[i]) out += Detection(pips[i].rank, pips[i].box)
        return out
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
     * Ausschnitte für die Erkennung: das ganze Bild (für grosse, nahe Karten)
     * plus ein Raster um die Dealer-Linie herum (für kleine Karten, z. B. Stream).
     * @param cols 0 = nur Gesamtbild, sonst Anzahl Spalten im Raster
     */
    fun tiles(imgW: Int, imgH: Int, zoneY: Float, cols: Int): List<Tile> {
        val list = arrayListOf(Tile(0, 0, imgW, imgH))
        if (cols <= 0) return list
        val t = min(if (cols == 1) imgW else (imgW / (cols * 0.83f)).toInt(), imgH)
        val bandTop = (zoneY - 0.10f * imgH).toInt().coerceIn(0, max(0, imgH - t))
        val bandBottom = (zoneY + 0.25f * imgH).toInt().coerceIn(min(imgH, bandTop + t), imgH)
        val rows = max(1, ceil((bandBottom - bandTop - t) / (0.8f * t)).toInt() + 1)
        for (r in 0 until rows) {
            val y = if (rows == 1) bandTop else bandTop + (bandBottom - bandTop - t) * r / (rows - 1)
            for (c in 0 until cols) {
                val x = if (cols == 1) 0 else (imgW - t) * c / (cols - 1)
                list += Tile(x, y, t, t)
            }
        }
        return list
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
