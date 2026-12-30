package ch.suarez.bjzaehler.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Punkt in Bildkoordinaten. */
data class Pt(val x: Float, val y: Float) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun times(s: Float) = Pt(x * s, y * s)
    fun dist(o: Pt): Float = hypot(x - o.x, y - o.y)
}

/** Viereck (Kartenumriss) mit 4 Ecken in fester Umlaufrichtung. */
class Quad(val p: List<Pt>) {
    init {
        require(p.size == 4)
    }

    val center: Pt get() = Pt((p[0].x + p[1].x + p[2].x + p[3].x) / 4f, (p[0].y + p[1].y + p[2].y + p[3].y) / 4f)

    val area: Float get() = abs(Geo.polyArea(p))

    fun side(i: Int): Float = p[i].dist(p[(i + 1) % 4])

    val left: Float get() = p.minOf { it.x }
    val right: Float get() = p.maxOf { it.x }
    val top: Float get() = p.minOf { it.y }
    val bottom: Float get() = p.maxOf { it.y }

    fun box(): Box = Box(left, top, right, bottom)

    fun scaled(s: Float, dx: Float = 0f, dy: Float = 0f) = Quad(p.map { Pt(it.x * s + dx, it.y * s + dy) })

    /** Ecken um [d] Pixel vom Mittelpunkt weg nach aussen schieben. */
    fun expanded(d: Float): Quad {
        val c = center
        return Quad(
            p.map {
                val v = it - c
                val l = hypot(v.x, v.y)
                if (l < 1e-3f) it else it + v * (d * 1.41f / l)
            },
        )
    }

    /** Ecken so umnummerieren, dass Ecke [start] zur Ecke 0 wird (Umlaufrichtung bleibt). */
    fun rotated(start: Int): Quad = Quad(List(4) { p[(it + start) % 4] })

    fun contains(q: Pt): Boolean = Geo.insideConvex(p, q)

    fun lerp(o: Quad, a: Float): Quad = Quad(List(4) { Pt(p[it].x + (o.p[it].x - p[it].x) * a, p[it].y + (o.p[it].y - p[it].y) * a) })
}

/** Projektive Abbildung (3x3, h[8] = 1). */
class Homography(private val h: DoubleArray) {
    fun map(x: Double, y: Double, out: DoubleArray) {
        val w = h[6] * x + h[7] * y + h[8]
        out[0] = (h[0] * x + h[1] * y + h[2]) / w
        out[1] = (h[3] * x + h[4] * y + h[5]) / w
    }

    fun map(q: Pt): Pt {
        val o = DoubleArray(2)
        map(q.x.toDouble(), q.y.toDouble(), o)
        return Pt(o[0].toFloat(), o[1].toFloat())
    }

    val m: DoubleArray get() = h

    companion object {
        /** Berechnet H mit H(src[i]) = dst[i] für 4 Punktpaare. Null, wenn entartet. */
        fun fromPoints(src: List<Pt>, dst: List<Pt>): Homography? {
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val x = src[i].x.toDouble()
                val y = src[i].y.toDouble()
                val u = dst[i].x.toDouble()
                val v = dst[i].y.toDouble()
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            // Gauss-Elimination mit Pivotsuche
            for (c in 0 until 8) {
                var piv = c
                for (r in c + 1 until 8) if (abs(a[r][c]) > abs(a[piv][c])) piv = r
                if (abs(a[piv][c]) < 1e-12) return null
                val t = a[c]; a[c] = a[piv]; a[piv] = t
                for (r in 0 until 8) {
                    if (r == c) continue
                    val f = a[r][c] / a[c][c]
                    if (f == 0.0) continue
                    for (k in c until 9) a[r][k] -= f * a[c][k]
                }
            }
            val h = DoubleArray(9)
            for (i in 0 until 8) h[i] = a[i][8] / a[i][i]
            h[8] = 1.0
            return Homography(h)
        }
    }
}

object Geo {
    fun cross(o: Pt, a: Pt, b: Pt): Float = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    fun polyArea(p: List<Pt>): Float {
        var s = 0f
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            s += a.x * b.y - b.x * a.y
        }
        return s / 2f
    }

    /** Konvexe Hülle (Monotone Chain), Ergebnis gegen den Uhrzeigersinn (in y-nach-unten-Koordinaten: im Uhrzeigersinn). */
    fun convexHull(xs: IntArray, ys: IntArray, n: Int): List<Pt> {
        if (n < 3) return List(n) { Pt(xs[it].toFloat(), ys[it].toFloat()) }
        val idx = (0 until n).sortedWith(compareBy({ xs[it] }, { ys[it] }))
        val pts = idx.map { Pt(xs[it].toFloat(), ys[it].toFloat()) }
        val lower = ArrayList<Pt>()
        for (q in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], q) <= 0f) lower.removeAt(lower.size - 1)
            lower += q
        }
        val upper = ArrayList<Pt>()
        for (q in pts.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], q) <= 0f) upper.removeAt(upper.size - 1)
            upper += q
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /**
     * Vereinfacht ein geschlossenes Polygon auf höchstens [maxN] Ecken: Es fällt jeweils die Ecke weg,
     * die das kleinste Dreieck mit ihren Nachbarn bildet (Ecken der Karte bleiben erhalten).
     */
    fun simplifyClosed(p: List<Pt>, maxN: Int): List<Pt> {
        if (p.size <= maxN) return p
        val cur = ArrayList(p)
        while (cur.size > maxN) {
            var bi = 0
            var ba = Float.MAX_VALUE
            for (i in cur.indices) {
                val a = abs(cross(cur[(i - 1 + cur.size) % cur.size], cur[i], cur[(i + 1) % cur.size]))
                if (a < ba) {
                    ba = a
                    bi = i
                }
            }
            cur.removeAt(bi)
        }
        return cur
    }

    fun distToLine(q: Pt, a: Pt, b: Pt): Float {
        val l = a.dist(b)
        if (l < 1e-6f) return q.dist(a)
        return abs(cross(a, b, q)) / l
    }

    fun distToSegment(q: Pt, a: Pt, b: Pt): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l2 = dx * dx + dy * dy
        if (l2 < 1e-9f) return q.dist(a)
        val t = (((q.x - a.x) * dx + (q.y - a.y) * dy) / l2).coerceIn(0f, 1f)
        return hypot(q.x - (a.x + t * dx), q.y - (a.y + t * dy))
    }

    /** Grösstes Viereck aus Ecken des konvexen Polygons (O(n³), n wird vorher begrenzt). */
    fun maxAreaQuad(h: List<Pt>): List<Pt>? {
        val n = h.size
        if (n < 4) return null
        if (n == 4) return h
        var best = -1f
        var bi = 0
        var bj = 1
        var bk = 2
        var bl = 3
        // Für jede Diagonale (i, k): beste Ecke j auf der einen und l auf der anderen Seite
        for (i in 0 until n) {
            for (dk in 2 until n - 1) {
                val k = (i + dk) % n
                var bestJ = -1
                var aJ = -1f
                var j = (i + 1) % n
                while (j != k) {
                    val a = abs(cross(h[i], h[j], h[k]))
                    if (a > aJ) {
                        aJ = a
                        bestJ = j
                    }
                    j = (j + 1) % n
                }
                var bestL = -1
                var aL = -1f
                var l = (k + 1) % n
                while (l != i) {
                    val a = abs(cross(h[i], h[k], h[l]))
                    if (a > aL) {
                        aL = a
                        bestL = l
                    }
                    l = (l + 1) % n
                }
                if (bestJ < 0 || bestL < 0) continue
                val tot = aJ + aL
                if (tot > best) {
                    best = tot
                    bi = i; bj = bestJ; bk = k; bl = bestL
                }
            }
        }
        return listOf(h[bi], h[bj], h[bk], h[bl])
    }

    /** Linie durch Punkte (Hauptachse): Punkt auf der Linie + Richtung. */
    fun fitLine(xs: FloatArray, ys: FloatArray, n: Int): Pair<Pt, Pt>? {
        if (n < 3) return null
        var mx = 0.0
        var my = 0.0
        for (i in 0 until n) {
            mx += xs[i]; my += ys[i]
        }
        mx /= n; my /= n
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx
            val dy = ys[i] - my
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy
        }
        val tr = sxx + syy
        val det = sxx * syy - sxy * sxy
        val l1 = tr / 2 + sqrt(max(0.0, tr * tr / 4 - det))
        var vx = sxy
        var vy = l1 - sxx
        if (abs(vx) + abs(vy) < 1e-9) {
            vx = if (sxx >= syy) 1.0 else 0.0
            vy = if (sxx >= syy) 0.0 else 1.0
        }
        val len = hypot(vx, vy)
        return Pt(mx.toFloat(), my.toFloat()) to Pt((vx / len).toFloat(), (vy / len).toFloat())
    }

    fun intersect(p1: Pt, d1: Pt, p2: Pt, d2: Pt): Pt? {
        val den = d1.x * d2.y - d1.y * d2.x
        if (abs(den) < 1e-6f) return null
        val t = ((p2.x - p1.x) * d2.y - (p2.y - p1.y) * d2.x) / den
        return Pt(p1.x + d1.x * t, p1.y + d1.y * t)
    }

    /** Punkt in konvexem Polygon (beliebige Umlaufrichtung). */
    fun insideConvex(p: List<Pt>, q: Pt): Boolean {
        var pos = false
        var neg = false
        for (i in p.indices) {
            val c = cross(p[i], p[(i + 1) % p.size], q)
            if (c > 0) pos = true
            if (c < 0) neg = true
            if (pos && neg) return false
        }
        return true
    }

    /** Innenwinkel an Ecke i (Grad). */
    fun angleAt(p: List<Pt>, i: Int): Float {
        val a = p[(i + p.size - 1) % p.size]
        val b = p[i]
        val c = p[(i + 1) % p.size]
        val v1x = a.x - b.x
        val v1y = a.y - b.y
        val v2x = c.x - b.x
        val v2y = c.y - b.y
        val cos = (v1x * v2x + v1y * v2y) / (hypot(v1x, v1y) * hypot(v2x, v2y) + 1e-6f)
        return Math.toDegrees(kotlin.math.acos(cos.coerceIn(-1f, 1f).toDouble())).toFloat()
    }

    fun clamp01(v: Float) = min(1f, max(0f, v))
}

/** Rechteck in Bildkoordinaten (Pixel des aufrecht gedrehten Kamerabilds). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
    val w: Float get() = right - left
    val h: Float get() = bottom - top
}
