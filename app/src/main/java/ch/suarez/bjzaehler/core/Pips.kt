package ch.suarez.bjzaehler.core

import kotlin.math.abs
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

/**
 * Passt die Eingabegrösse fürs KI-Modell automatisch an die Kartengrösse an.
 * Das Modell erkennt am besten, wenn ein Karten-Index etwa 30–60 Pixel hoch ist.
 * Werden keine Karten gefunden, werden der Reihe nach andere Grössen probiert.
 */
class ScaleController(private val steps: IntArray = intArrayOf(640, 960, 1280, 480)) {
    var width = steps[0]
        private set
    private var misses = 0

    /** @param pipHeights Höhen der erkannten Indizes in Pixeln der Modell-Eingabe */
    fun update(pipHeights: List<Float>) {
        if (pipHeights.isEmpty()) {
            misses++
            if (misses >= 2) {
                misses = 0
                val i = steps.indexOf(width).coerceAtLeast(0)
                width = steps[(i + 1) % steps.size]
            }
            return
        }
        misses = 0
        val med = pipHeights.sorted()[pipHeights.size / 2]
        if (med < 28f) {
            width = min(MAX_W, width + 160)
        } else if (med > 70f) {
            width = max(MIN_W, width - 160)
        }
    }

    companion object {
        const val MIN_W = 480
        const val MAX_W = 1280
    }
}
