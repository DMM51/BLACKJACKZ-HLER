package ch.suarez.bjzaehler.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Bild als ARGB-Pixel (aufrecht, so wie es auf dem Bildschirm erscheint). */
class ArgbImage(val w: Int, val h: Int, val px: IntArray)

enum class CardSide { UP, DOWN }

/**
 * Was auf der entzerrten Karte gelesen wurde.
 * @param rank  null = Vorderseite, aber Rang unklar
 * @param conf  0..1, wie eindeutig das Ergebnis ist
 * @param plaus Plausibilität der Ausrichtung (für die Wahl Hoch-/Querformat)
 * @param notCard sicher keine Karte (Jeton, Tischaufdruck, Serviette …): wird verworfen
 */
data class CardRead(
    val side: CardSide,
    val rank: Rank?,
    val conf: Float,
    val pips: Int = 0,
    val picture: Boolean = false,
    val plaus: Float = 0f,
    val notCard: Boolean = false,
)

/**
 * Eine ganze Karte im Bild: Umriss (4 Ecken, volle Auflösung) und Inhalt.
 * @param partial teilweise von einer anderen Karte verdeckt (aus überlappenden Karten erschlossen)
 */
data class FoundCard(
    val quad: Quad,
    val longSide: Float,
    val read: CardRead,
    val partial: Boolean = false,
    /** Gelesen unter der Annahme, dass die Karte unten liegt (verdeckte Stellen ausgelassen). */
    val below: CardRead? = null,
    /** Gruppe überlappender Karten (-1 = einzeln). */
    val group: Int = -1,
)

/**
 * Findet GANZE Karten im Kamerabild und liest sie – ohne KI-Modell, nur mit Bildverarbeitung:
 *
 * 1. Helle, ungesättigte Flächen (Kartenpapier) vom Tisch trennen
 * 2. Jede Fläche mit 4 Ecken ist eine Karte (überlappende/zusammenhängende werden aufgeteilt)
 * 3. Neigung des Handys ausgleichen und die Karte gerade "aufziehen" (Entzerrung)
 * 4. Auf der ganzen Karte zählen: Symbole in der Mitte (2–10), ein grosses Symbol (Ass),
 *    Bild (Bube/Dame/König) oder Rückseite (verdeckt, wird nicht gezählt)
 */
class CardFinder(
    /** Arbeitsgrösse (lange Bildseite) für die Flächensuche in Pixeln. */
    var segWidth: Int = 960,
) {
    private var nextGroup = 0

    /** Kleinere Flächen (Wurzel der Fläche, Pixel) sind keine lesbaren Karten und werden verworfen. */
    var minCardPx = MIN_CARD_PX

    // Weissabgleich der letzten Flächensuche (für die Papier-Prüfung)
    private var segGr = 1f
    private var segGg = 1f
    private var segGb = 1f
    private var segThrV = 128f

    /** Geschätzte Kartenfläche (entzerrt, volle Auflösung) aus den letzten Bildern. */
    var expectedArea = 0f
        private set

    // Arbeitsspeicher (wird wiederverwendet)
    private var small = IntArray(0)
    private var mask = ByteArray(0)
    private var tmp = ByteArray(0)
    private var labels = IntArray(0)
    private var queue = IntArray(0)
    private var stamp = IntArray(0)
    private var stampGen = 0
    private var edgeStamp = IntArray(0)
    private var edgeGen = 0

    private val warpW = 120
    private val warpH = 168
    private val warp = IntArray(warpW * warpH)
    private val ink = ByteArray(warpW * warpH)
    private val clabel = IntArray(warpW * warpH)
    private val cqueue = IntArray(warpW * warpH)
    private val vis = ByteArray(warpW * warpH)
    private var useVis = false
    private val integI = IntArray((warpW + 1) * (warpH + 1))
    private val integV = IntArray((warpW + 1) * (warpH + 1))

    /** Zum Testen: Meldungen der Zerlegung überlappender Karten. */
    var debugLog: ((String) -> Unit)? = null

    /** Zum Testen: bekommt jede entzerrte Karte (ARGB, 120x168) mit Ergebnis. */
    var debugSink: ((IntArray, Quad, CardRead) -> Unit)? = null

    /** Letzter Schwellwert usw. (zum Testen). */
    var lastInfo = ""
        private set

    /** Neigung, die zuletzt am besten zu den Karten gepasst hat (Feinabgleich). */
    var calibratedPitch = Float.NaN
        private set

    /** Seitliche Neigung aus dem Feinabgleich. */
    var calibratedRoll = Float.NaN
        private set

    /**
     * @param view Blick der Kamera auf den Tisch (Neigung aus dem Lagesensor).
     */
    fun find(img: ArgbImage, view: TableView): List<FoundCard> {
        val ds = max(1, (max(img.w, img.h).toFloat() / segWidth).roundToInt()) // Hoch- und Querformat
        val sw = img.w / ds
        val sh = img.h / ds
        val n = sw * sh
        if (small.size < n) {
            small = IntArray(n)
            mask = ByteArray(n)
            tmp = ByteArray(n)
            labels = IntArray(n)
            queue = IntArray(n)
            stamp = IntArray(n)
            edgeStamp = IntArray(n)
        }
        downscale(img, ds, sw, sh)
        segment(sw, sh)
        val unresolved = ArrayList<Blob2>()
        val comps = components(sw, sh, unresolved)

        // Vierecke in voller Auflösung
        val quads = ArrayList<Quad>()
        for ((c, extra) in comps) {
            val q = c.scaled(ds.toFloat(), (ds - 1) / 2f, (ds - 1) / 2f).expanded(ds * (1.5f + extra))
            if (q.left < 2 || q.top < 2 || q.right > img.w - 3 || q.bottom > img.h - 3) continue
            quads += q
        }

        // Neigung fein abgleichen (Sensor + Brennweite sind nie ganz genau)
        val v = if (quads.size >= 2) TableView.calibrate(view, quads) else view
        calibratedPitch = v.pitchDeg
        calibratedRoll = v.rollDeg

        class Cand(val q: Quad, val area: Float, val ratio: Float)
        val cands = ArrayList<Cand>()
        for (q in quads) {
            val (a, b) = TableView.sides(v, q) ?: continue
            // auf dem Tisch muss es ein Rechteck sein (im Bild ist es bei schrägem Blick verzerrt)
            if ((TableView.angleError(v, q) ?: 90f) > 25f) continue
            cands += Cand(q, a * b, min(a, b) / max(a, b))
        }
        // Typische Kartenfläche (auf dem Tisch überall gleich): Median der Einzelkarten
        val singles = cands.filter { abs(ln(it.ratio / CARD_RATIO)) < 0.2f }.map { it.area }.sorted()
        if (singles.isNotEmpty()) {
            val med = singles[singles.size / 2]
            expectedArea = if (expectedArea == 0f || singles.size >= 3) med else expectedArea * 0.8f + med * 0.2f
        }
        val exp = expectedArea

        val out = ArrayList<FoundCard>()
        for (c in cands) {
            val parts = if (abs(ln(c.ratio / CARD_RATIO)) > 0.3f) split(c.q, v) else listOf(c.q)
            for (q in parts) {
                val (a, b) = TableView.sides(v, q) ?: continue
                val ratio = min(a, b) / max(a, b)
                if (ratio < 0.45f) continue
                if (exp > 0f) {
                    val rel = a * b / exp
                    if (rel < 0.4f) continue // Bruchstück
                    if (rel > 1.6f && parts.size == 1) continue // mehrere Karten als eine Fläche: nicht raten
                }
                if (kotlin.math.sqrt(q.area) < minCardPx) continue // zu klein: Jeton-Muster, Buchstabe …
                val (rq, read0) = readCard(img, q, v) ?: continue
                out += FoundCard(rq, longSideOf(q), readable(q, read0))
            }
        }

        // Überlappende Karten: mit bekannter Kartengrösse an den sichtbaren Ecken zerlegen
        if (exp > 0f) {
            for (b in unresolved) {
                val lines = contourLines(b, sw, sh, ds)
                debugLog?.invoke("blob ${b.pix.size}px lines=${lines?.size}")
                if (lines == null) continue
                val group = decompose(lines, b, ds, sw, sh, v, exp, img.w, img.h)
                val gid = nextGroup++
                for ((i, q) in group.withIndex()) {
                    if (kotlin.math.sqrt(q.area) < minCardPx) continue
                    val others = group.filterIndexed { j, _ -> j != i }
                    val (rq, top, below) = readCardOverlap(img, q, v, others) ?: continue
                    out += FoundCard(rq, longSideOf(q), readable(q, top), partial = true, below = readable(q, below), group = gid)
                }
            }
        }
        return out
    }

    private fun longSideOf(q: Quad) = max(max(q.side(0), q.side(1)), max(q.side(2), q.side(3)))

    /** Sehr kleine Karten sind nicht sicher lesbar (Handy näher stellen oder zoomen). */
    private fun readable(q: Quad, r: CardRead): CardRead {
        val size = kotlin.math.sqrt(q.area)
        return if (size < MIN_READABLE_PX * 1.2f && r.side == CardSide.UP) r.copy(conf = r.conf * 0.3f) else r
    }

    // ------------------------------------------------------------------
    // Überlappende Karten zerlegen
    // ------------------------------------------------------------------

    /** Gerade durch eine sichtbare Kante: Punkt, Richtung (Länge 1), Endpunkte. */
    private class EdgeLine(val p: Pt, val d: Pt, val a: Pt, val b: Pt) {
        val length: Float get() = a.dist(b)
    }

    /**
     * Umriss der Fläche: Randpunkte der Reihe nach (Moore-Verfolgung), vereinfacht zu Kanten;
     * durch die Randpunkte jeder längeren Kante wird eine Gerade gelegt (volle Auflösung).
     */
    private fun contourLines(b: Blob2, sw: Int, sh: Int, ds: Int): List<EdgeLine>? {
        val lab = b.label
        var start = Int.MAX_VALUE
        for (i in b.pix) if (i < start) start = i
        if (start == Int.MAX_VALUE) return null
        val dx = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
        val dy = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        fun fg(x: Int, y: Int) = x in 0 until sw && y in 0 until sh && labels[y * sw + x] == lab
        fun dirOf(ddx: Int, ddy: Int): Int {
            for (k in 0 until 8) if (dx[k] == ddx && dy[k] == ddy) return k
            return 4
        }
        var px = start % sw
        var py = start / sw
        var bdir = 4 // links vom ersten Pixel ist Hintergrund
        val cx = ArrayList<Int>()
        val cy = ArrayList<Int>()
        cx += px
        cy += py
        val firstB = bdir
        val maxSteps = b.pix.size * 4 + 16
        var steps = 0
        while (steps++ < maxSteps) {
            var found = false
            for (i in 1..8) {
                val d = (bdir + i) % 8
                val qx = px + dx[d]
                val qy = py + dy[d]
                if (fg(qx, qy)) {
                    val pd = (bdir + i - 1) % 8
                    val bx = px + dx[pd]
                    val by = py + dy[pd]
                    px = qx
                    py = qy
                    bdir = dirOf(bx - px, by - py)
                    found = true
                    break
                }
            }
            if (!found) break
            if (px == start % sw && py == start / sw && bdir == firstB) break
            cx += px
            cy += py
        }
        val n = cx.size
        if (n < 12) return null
        val pts = (0 until n).map { Pt((cx[it] + 0.5f) * ds - 0.5f, (cy[it] + 0.5f) * ds - 0.5f) }
        val idx = dpIndices(pts, 1.6f * ds)
        val lines = ArrayList<EdgeLine>()
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        for (k in idx.indices) {
            val i0 = idx[k]
            val i1 = idx[(k + 1) % idx.size]
            val m = (i1 - i0 + n) % n
            if (pts[i0].dist(pts[i1]) < 5f * ds || m < 6) continue
            var c = 0
            val from = (m * 0.15f).toInt()
            val to = m - from
            for (j in from..to) {
                val q = pts[(i0 + j) % n]
                xs[c] = q.x
                ys[c] = q.y
                c++
            }
            val (lp, ld) = Geo.fitLine(xs, ys, c) ?: continue
            fun proj(q: Pt): Pt {
                val t = (q.x - lp.x) * ld.x + (q.y - lp.y) * ld.y
                return Pt(lp.x + ld.x * t, lp.y + ld.y * t)
            }
            lines += EdgeLine(lp, ld, proj(pts[i0]), proj(pts[i1]))
        }
        return lines
    }

    /** Douglas-Peucker auf einem geschlossenen Linienzug; Ergebnis = Indizes der Eckpunkte. */
    private fun dpIndices(p: List<Pt>, eps: Float): List<Int> {
        var far = 0
        var fd = -1f
        for (i in p.indices) {
            val d = p[i].dist(p[0])
            if (d > fd) {
                fd = d
                far = i
            }
        }
        val keep = BooleanArray(p.size)
        fun dp(i0: Int, i1: Int) { // i0 < i1 im "abgewickelten" Index (i1 darf p.size sein = 0)
            if (i1 - i0 < 2) return
            var idx = -1
            var md = -1f
            val a = p[i0 % p.size]
            val b = p[i1 % p.size]
            for (i in i0 + 1 until i1) {
                val d = Geo.distToLine(p[i % p.size], a, b)
                if (d > md) {
                    md = d
                    idx = i
                }
            }
            if (md > eps) {
                keep[idx % p.size] = true
                dp(i0, idx)
                dp(idx, i1)
            }
        }
        keep[0] = true
        keep[far] = true
        dp(0, far)
        dp(far, p.size)
        return p.indices.filter { keep[it] }
    }

    /**
     * Zerlegt eine Fläche aus mehreren (überlappenden) Karten: An jeder sichtbaren Kartenecke
     * (rechter Winkel auf dem Tisch) wird eine Karte bekannter Grösse angesetzt; ihre Seiten werden
     * auf sichtbare Kanten gelegt. Behalten werden Karten, die ganz in der Fläche liegen und sie
     * zusammen erklären.
     */
    private fun decompose(lines: List<EdgeLine>, b: Blob2, ds: Int, sw: Int, sh: Int, v: TableView, area: Float, imgW: Int, imgH: Int): List<Quad> {
        if (lines.size < 5) return emptyList()
        val cw = kotlin.math.sqrt(area * CARD_RATIO)
        val cl = kotlin.math.sqrt(area / CARD_RATIO)
        val lab = b.label

        // Ecken = Schnittpunkte aufeinanderfolgender Kanten (runde Kartenecken fallen so weg)
        val vertsImg = ArrayList<Pt>()
        for (k in lines.indices) {
            val l1 = lines[k]
            val l2 = lines[(k + 1) % lines.size]
            val x = Geo.intersect(l1.p, l1.d, l2.p, l2.d) ?: continue
            // nur plausible Schnittpunkte (nahe den Kantenenden)
            if (x.dist(l1.b) > 0.4f * max(l1.length, 8f) + 6f * ds && x.dist(l2.a) > 0.4f * max(l2.length, 8f) + 6f * ds) continue
            vertsImg += x
        }
        if (vertsImg.size < 5) return emptyList()
        val t = vertsImg.map { v.toTable(it) ?: return emptyList() }
        val n = t.size
        val orient = Geo.polyArea(t)
        debugLog?.invoke("  table poly n=$n cw=$cw edges=${t.indices.map { (t[it].dist(t[(it + 1) % n]) / cw * 100).toInt() }} angles=${t.indices.map { Geo.angleAt(t, it).toInt() }}")

        fun coveredImg(im: Pt): Boolean {
            val x = (im.x / ds).toInt()
            val y = (im.y / ds).toInt()
            return x in 0 until sw && y in 0 until sh && labels[y * sw + x] == lab
        }
        fun coverage(q: Quad): Float {
            var cov = 0
            var tot = 0
            for (gy in 0 until 11) for (gx in 0 until 8) {
                val fx = 0.06f + 0.88f * gx / 7f
                val fy = 0.06f + 0.88f * gy / 10f
                val top = Pt(q.p[0].x + (q.p[1].x - q.p[0].x) * fx, q.p[0].y + (q.p[1].y - q.p[0].y) * fx)
                val bot = Pt(q.p[3].x + (q.p[2].x - q.p[3].x) * fx, q.p[3].y + (q.p[2].y - q.p[3].y) * fx)
                tot++
                if (coveredImg(Pt(top.x + (bot.x - top.x) * fy, top.y + (bot.y - top.y) * fy))) cov++
            }
            return cov.toFloat() / tot
        }
        /** Seiten des Vierecks auf sichtbare Kanten legen, wo es eine passende gibt (+ Anzahl gelegter Seiten). */
        fun snap(q: Quad): Pair<Quad, Int> {
            var snapped = 0
            val tol = 0.1f * longSideOf(q)
            val sides = (0 until 4).map { k ->
                val a = q.p[k]
                val c = q.p[(k + 1) % 4]
                val len = a.dist(c)
                val d = Pt((c.x - a.x) / len, (c.y - a.y) / len)
                val best = lines.filter { l ->
                    abs(l.d.x * d.y - l.d.y * d.x) < 0.12f && // ~7°
                        Geo.distToLine(a, l.p, l.p + l.d) < tol && Geo.distToLine(c, l.p, l.p + l.d) < tol
                }.maxByOrNull { it.length }
                if (best != null) {
                    snapped++
                    best.p to best.d
                } else {
                    a to d
                }
            }
            val corners = (0 until 4).map { k ->
                val s1 = sides[(k + 3) % 4]
                val s2 = sides[k]
                Geo.intersect(s1.first, s1.second, s2.first, s2.second) ?: return q to 0
            }
            for (k in 0 until 4) if (corners[k].dist(q.p[k]) > 0.2f * longSideOf(q)) return q to 0
            return Quad(corners) to snapped
        }

        class Hyp(val quad: Quad, val center: Pt, val cov: Float, val snapped: Int)
        val hyps = ArrayList<Hyp>()
        for (i in 0 until n) {
            val p = t[i]
            val prev = t[(i + n - 1) % n]
            val next = t[(i + 1) % n]
            val u = prev - p
            val w = next - p
            val lu = kotlin.math.hypot(u.x, u.y)
            val lw = kotlin.math.hypot(w.x, w.y)
            if (lu < 0.15f * cw || lw < 0.15f * cw) continue
            val turn = Geo.cross(prev, p, next)
            if (turn * orient <= 0f) continue // nach innen geknickt: Schnittpunkt zweier Karten, keine Ecke
            val cos = (u.x * w.x + u.y * w.y) / (lu * lw)
            val ang = Math.toDegrees(kotlin.math.acos(cos.coerceIn(-1f, 1f).toDouble()))
            if (ang < 65.0 || ang > 115.0) continue
            val uh = Pt(u.x / lu, u.y / lu)
            var wp = Pt(w.x - (w.x * uh.x + w.y * uh.y) * uh.x, w.y - (w.x * uh.x + w.y * uh.y) * uh.y)
            val lwp = kotlin.math.hypot(wp.x, wp.y)
            if (lwp < 1e-6f) continue
            wp = Pt(wp.x / lwp, wp.y / lwp)
            for ((a, bb) in listOf(cw to cl, cl to cw)) {
                if (lu > a * 1.15f || lw > bb * 1.15f) continue
                val ct = listOf(p, p + uh * a, p + uh * a + wp * bb, p + wp * bb)
                val img = ct.mapNotNull { v.toImage(it.x, it.y) }
                if (img.size < 4) continue
                val (q, snapped) = snap(Quad(img))
                // Eine echte Karte zeigt (teilweise) mindestens drei ihrer Seiten im Umriss
                if (snapped < 3) continue
                val f = coverage(q)
                if (f < 0.88f) continue
                val tc = v.toTable(q.center) ?: continue
                hyps += Hyp(q, tc, f, snapped)
            }
        }
        debugLog?.invoke("  hyps=${hyps.size} cov=${hyps.map { (it.cov * 100).toInt() }}")
        if (hyps.isEmpty()) return emptyList()
        // gleiche Karte von verschiedenen Ecken aus: nur einmal (die mit den meisten gelegten Seiten)
        hyps.sortWith(compareByDescending<Hyp> { it.snapped }.thenByDescending { it.cov })
        val distinct = ArrayList<Hyp>()
        for (h in hyps) if (distinct.none { it.center.dist(h.center) < 0.22f * cw }) distinct += h
        val cand = distinct.filter { q -> q.quad.left >= 1 && q.quad.top >= 1 && q.quad.right < imgW - 1 && q.quad.bottom < imgH - 1 }
        if (cand.size < 2) return emptyList()
        // Auswahl: schrittweise die Karte nehmen, die am meisten noch Unerklärtes erklärt
        val seg = cand.map { it.quad.scaled(1f / ds, -0.5f + 0.5f / ds, -0.5f + 0.5f / ds) }
        val pixPts = b.pix.map { Pt((it % sw).toFloat(), (it / sw).toFloat()) }
        val inside = Array(seg.size) { k -> BooleanArray(pixPts.size) { seg[k].contains(pixPts[it]) } }
        val explainedBy = BooleanArray(pixPts.size)
        val picked = ArrayList<Int>()
        while (true) {
            var bk = -1
            var bg = 0
            var bs = 0f
            for (k in seg.indices) {
                if (k in picked) continue
                var g = 0
                for (i in pixPts.indices) if (inside[k][i] && !explainedBy[i]) g++
                val score = g * (1f + 0.1f * cand[k].snapped)
                if (score > bs) {
                    bs = score
                    bg = g
                    bk = k
                }
            }
            if (bk < 0 || bg < 0.15f * seg[bk].area) break
            picked += bk
            for (i in pixPts.indices) if (inside[bk][i]) explainedBy[i] = true
        }
        val explained = explainedBy.count { it }
        debugLog?.invoke("  distinct=${distinct.size} picked=${picked.size} explained=${explained * 100 / pixPts.size}%")
        if (picked.size < 2 || explained < 0.85f * pixPts.size) return emptyList()
        return picked.map { cand[it].quad }
    }


    // ------------------------------------------------------------------
    // 1. Verkleinern und Kartenpapier finden
    // ------------------------------------------------------------------

    private fun downscale(img: ArgbImage, ds: Int, sw: Int, sh: Int) {
        val src = img.px
        val area = ds * ds
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                var r = 0
                var g = 0
                var b = 0
                val y0 = y * ds
                val x0 = x * ds
                for (yy in y0 until y0 + ds) {
                    val row = yy * img.w
                    for (xx in x0 until x0 + ds) {
                        val p = src[row + xx]
                        r += (p shr 16) and 0xFF
                        g += (p shr 8) and 0xFF
                        b += p and 0xFF
                    }
                }
                small[y * sw + x] = ((r / area) shl 16) or ((g / area) shl 8) or (b / area)
            }
        }
    }

    private fun segment(sw: Int, sh: Int) {
        val n = sw * sh
        // Weissabgleich: hellste, wenig farbige Pixel = Kartenpapier
        val hist = IntArray(256)
        for (i in 0 until n) {
            val p = small[i]
            hist[max(max((p shr 16) and 0xFF, (p shr 8) and 0xFF), p and 0xFF)]++
        }
        var acc = 0
        var v97 = 255
        for (v in 255 downTo 0) {
            acc += hist[v]
            if (acc >= n * 0.03) {
                v97 = v
                break
            }
        }
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var cnt = 0
        for (i in 0 until n) {
            val p = small[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mx = max(max(r, g), b)
            val mn = min(min(r, g), b)
            if (mx >= v97 && mx > 0 && (mx - mn) * 100 < 40 * mx) {
                sr += r; sg += g; sb += b; cnt++
            }
        }
        var gr = 1f
        var gg = 1f
        var gb = 1f
        var vw = v97.toFloat()
        if (cnt >= 20) {
            val wr = sr.toFloat() / cnt
            val wg = sg.toFloat() / cnt
            val wb = sb.toFloat() / cnt
            vw = max(max(wr, wg), wb)
            gr = vw / max(wr, 1f)
            gg = vw / max(wg, 1f)
            gb = vw / max(wb, 1f)
        }
        val thrV = max(60f, 0.5f * vw)
        segGr = gr
        segGg = gg
        segGb = gb
        segThrV = thrV
        lastInfo = "vw=${vw.toInt()} thr=${thrV.toInt()}"
        for (i in 0 until n) {
            val p = small[i]
            val r = ((p shr 16) and 0xFF) * gr
            val g = ((p shr 8) and 0xFF) * gg
            val b = (p and 0xFF) * gb
            val mx = max(max(r, g), b)
            val mn = min(min(r, g), b)
            mask[i] = if (mx >= thrV && (mx - mn) <= 0.28f * mx) 1 else 0
        }
        // Lücken im Rand schliessen, Löcher (Symbole, Muster) füllen, dann leicht schrumpfen,
        // damit sich berührende Karten trennen
        dilate(sw, sh)
        erode(sw, sh)
        fillHoles(sw, sh)
        erode(sw, sh)
    }

    private fun dilate(sw: Int, sh: Int) = morph(sw, sh, 1)
    private fun erode(sw: Int, sh: Int) = morph(sw, sh, 0)

    /** 3x3-Morphologie, getrennt in horizontal und vertikal. op=1: Dilatation, op=0: Erosion. */
    private fun morph(sw: Int, sh: Int, op: Int) {
        val keep: Byte = op.toByte()
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                val i = row + x
                var v = mask[i]
                if (v != keep) {
                    if ((x > 0 && mask[i - 1] == keep) || (x < sw - 1 && mask[i + 1] == keep)) v = keep
                }
                tmp[i] = v
            }
        }
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                val i = row + x
                var v = tmp[i]
                if (v != keep) {
                    if ((y > 0 && tmp[i - sw] == keep) || (y < sh - 1 && tmp[i + sw] == keep)) v = keep
                }
                mask[i] = v
            }
        }
    }

    private fun fillHoles(sw: Int, sh: Int) {
        val n = sw * sh
        // tmp: 1 = von aussen erreichbarer Hintergrund
        java.util.Arrays.fill(tmp, 0, n, 0)
        var qh = 0
        var qt = 0
        fun push(i: Int) {
            if (mask[i].toInt() == 0 && tmp[i].toInt() == 0) {
                tmp[i] = 1
                queue[qt++] = i
            }
        }
        for (x in 0 until sw) {
            push(x)
            push((sh - 1) * sw + x)
        }
        for (y in 0 until sh) {
            push(y * sw)
            push(y * sw + sw - 1)
        }
        while (qh < qt) {
            val i = queue[qh++]
            val x = i % sw
            if (x > 0) push(i - 1)
            if (x < sw - 1) push(i + 1)
            if (i >= sw) push(i - sw)
            if (i < n - sw) push(i + sw)
        }
        for (i in 0 until n) if (tmp[i].toInt() == 0) mask[i] = 1
    }

    // ------------------------------------------------------------------
    // 2. Flächen -> Vierecke
    // ------------------------------------------------------------------

    /** Flächen suchen; jede viereckige Fläche ist eine Karte. Ergebnis: Viereck + zusätzliche Randbreite. */
    /** Fläche, die keine einzelne Karte ist (z. B. überlappende Karten). */
    private class Blob2(val label: Int, val pix: IntArray)

    private fun components(sw: Int, sh: Int, unresolved: MutableList<Blob2>): List<Pair<Quad, Float>> {
        val n = sw * sh
        java.util.Arrays.fill(labels, 0, n, 0)
        val minArea = max(150, (n * 0.0004f).toInt())
        val maxArea = (n * 0.25f).toInt()
        val out = ArrayList<Pair<Quad, Float>>()
        var next = 1
        for (start in 0 until n) {
            if (mask[start].toInt() == 0 || labels[start] != 0) continue
            val lab = next++
            var qh = 0
            var qt = 0
            labels[start] = lab
            queue[qt++] = start
            var minX = sw
            var maxX = 0
            var minY = sh
            var maxY = 0
            while (qh < qt) {
                val i = queue[qh++]
                val x = i % sw
                val y = i / sw
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0 && mask[i - 1].toInt() != 0 && labels[i - 1] == 0) { labels[i - 1] = lab; queue[qt++] = i - 1 }
                if (x < sw - 1 && mask[i + 1].toInt() != 0 && labels[i + 1] == 0) { labels[i + 1] = lab; queue[qt++] = i + 1 }
                if (y > 0 && mask[i - sw].toInt() != 0 && labels[i - sw] == 0) { labels[i - sw] = lab; queue[qt++] = i - sw }
                if (y < sh - 1 && mask[i + sw].toInt() != 0 && labels[i + sw] == 0) { labels[i + sw] = lab; queue[qt++] = i + sw }
            }
            val area = qt
            if (area < minArea || area > maxArea) continue
            if (minX <= 0 || minY <= 0 || maxX >= sw - 1 || maxY >= sh - 1) continue // angeschnitten
            val pix = queue.copyOf(qt)
            val q = quadOfPixels(pix, qt, sw)
            if (q != null) {
                out += q to 0f
            } else if (area >= 2 * minArea) {
                // Karten berühren sich: Fläche schrittweise schrumpfen, bis sie in Vierecke zerfällt
                val before = out.size
                splitByErosion(pix, qt, sw, minArea / 2, out)
                // Überlappende Karten zerfallen so nicht: später mit bekannter Kartengrösse zerlegen
                if (out.size == before) unresolved += Blob2(lab, pix)
            }
        }
        return out
    }

    /** Viereck aus einer Pixelmenge (Indizes im verkleinerten Bild), oder null. */
    private fun quadOfPixels(pix: IntArray, np: Int, sw: Int): Quad? {
        val g = ++edgeGen
        for (k in 0 until np) edgeStamp[pix[k]] = g
        val bx = IntArray(np)
        val by = IntArray(np)
        var nb = 0
        for (k in 0 until np) {
            val i = pix[k]
            val edge = edgeStamp[i - 1] != g || edgeStamp[i + 1] != g || edgeStamp[i - sw] != g || edgeStamp[i + sw] != g
            if (edge) {
                bx[nb] = i % sw
                by[nb] = i / sw
                nb++
            }
        }
        return quadFromBoundary(bx, by, nb, np)
    }

    /**
     * Zusammenhängende Karten trennen: Fläche schrittweise schrumpfen (bis [MAX_EROSION] Pixel),
     * bis die Teile Vierecke sind. Der Rand wird danach wieder zugegeben.
     */
    private fun splitByErosion(pix0: IntArray, n0: Int, sw: Int, minPart: Int, out: MutableList<Pair<Quad, Float>>) {
        class Work(val pix: IntArray, val n: Int, val k: Int)
        val work = ArrayDeque<Work>()
        work.addLast(Work(pix0, n0, 0))
        while (work.isNotEmpty()) {
            val w = work.removeFirst()
            if (w.k >= MAX_EROSION) continue
            val g = ++stampGen
            for (k in 0 until w.n) stamp[w.pix[k]] = g
            val kept = IntArray(w.n)
            var nk = 0
            for (k in 0 until w.n) {
                val i = w.pix[k]
                if (stamp[i - 1] == g && stamp[i + 1] == g && stamp[i - sw] == g && stamp[i + sw] == g) kept[nk++] = i
            }
            val inSet = ++stampGen
            for (k in 0 until nk) stamp[kept[k]] = inSet
            val done = ++stampGen
            for (k in 0 until nk) {
                val s0 = kept[k]
                if (stamp[s0] != inSet) continue
                var qh = 0
                var qt = 0
                stamp[s0] = done
                queue[qt++] = s0
                while (qh < qt) {
                    val i = queue[qh++]
                    if (stamp[i - 1] == inSet) { stamp[i - 1] = done; queue[qt++] = i - 1 }
                    if (stamp[i + 1] == inSet) { stamp[i + 1] = done; queue[qt++] = i + 1 }
                    if (stamp[i - sw] == inSet) { stamp[i - sw] = done; queue[qt++] = i - sw }
                    if (stamp[i + sw] == inSet) { stamp[i + sw] = done; queue[qt++] = i + sw }
                }
                if (qt < minPart) continue
                val part = queue.copyOf(qt)
                val q = quadOfPixels(part, qt, sw)
                if (q != null) out += q to (w.k + 1).toFloat() else work.addLast(Work(part, qt, w.k + 1))
            }
        }
    }

    private fun quadFromBoundary(bx: IntArray, by: IntArray, nb: Int, area: Int): Quad? {
        val hull = Geo.convexHull(bx, by, nb)
        if (hull.size < 4) return null
        val hullArea = abs(Geo.polyArea(hull))
        if (hullArea < 1f) return null
        val simple = Geo.simplifyClosed(hull, 28)
        val corners = Geo.maxAreaQuad(simple) ?: return null
        val qa = abs(Geo.polyArea(corners))
        if (qa < 0.86f * hullArea) return null // nicht viereckig (Hand, Arm, überlappende Karten)
        if (area < 0.82f * qa) return null // nicht ausgefüllt
        // Bei sehr schrägem Blick sind Kartenecken im Bild spitz/stumpf; geprüft wird später auf dem Tisch
        for (i in 0 until 4) {
            val ang = Geo.angleAt(corners, i)
            if (ang < 22f || ang > 158f) return null
        }
        return Quad(refine(corners, bx, by, nb))
    }

    /** Ecken genauer: Gerade durch die Randpunkte jeder Seite legen und schneiden (runde Kartenecken). */
    private fun refine(c: List<Pt>, bx: IntArray, by: IntArray, nb: Int): List<Pt> {
        val lines = ArrayList<Pair<Pt, Pt>>(4)
        val xs = FloatArray(nb)
        val ys = FloatArray(nb)
        for (s in 0 until 4) {
            val a = c[s]
            val b = c[(s + 1) % 4]
            val len = a.dist(b)
            if (len < 4f) return c
            var m = 0
            for (k in 0 until nb) {
                val q = Pt(bx[k].toFloat(), by[k].toFloat())
                val t = ((q.x - a.x) * (b.x - a.x) + (q.y - a.y) * (b.y - a.y)) / (len * len)
                if (t < 0.12f || t > 0.88f) continue
                if (Geo.distToLine(q, a, b) > max(2f, len * 0.04f)) continue
                xs[m] = q.x
                ys[m] = q.y
                m++
            }
            val line = Geo.fitLine(xs, ys, m) ?: return c
            lines += line
        }
        val out = ArrayList<Pt>(4)
        for (i in 0 until 4) {
            val l1 = lines[(i + 3) % 4]
            val l2 = lines[i]
            val p = Geo.intersect(l1.first, l1.second, l2.first, l2.second) ?: return c
            val minSide = min(c[i].dist(c[(i + 1) % 4]), c[i].dist(c[(i + 3) % 4]))
            if (p.dist(c[i]) > 0.2f * minSide) return c
            out += p
        }
        return out
    }

    /**
     * Teilt ein Viereck, das aus mehreren Karten in einer Reihe besteht (Seitenverhältnis passt
     * nicht zu einer Karte), entlang der langen Seite in gleich grosse Karten.
     */
    private fun split(q: Quad, v: TableView): List<Quad> {
        val (a, b) = TableView.sides(v, q) ?: return listOf(q)
        val r = if (a >= b) q else q.rotated(1) // Seite 0 = lange Seite
        val long = max(a, b)
        val short = min(a, b)
        var bestK = 1
        var bestErr = 0.2f
        for (k in 2..4) {
            val part = long / k
            val err = abs(ln((min(part, short) / max(part, short)) / CARD_RATIO))
            if (err < bestErr) {
                bestErr = err
                bestK = k
            }
        }
        if (bestK == 1) return listOf(q)
        val p = r.p
        fun on(u: Pt, v: Pt, t: Float) = Pt(u.x + (v.x - u.x) * t, u.y + (v.y - u.y) * t)
        return (0 until bestK).map { i ->
            val t0 = i.toFloat() / bestK
            val t1 = (i + 1).toFloat() / bestK
            Quad(listOf(on(p[0], p[1], t0), on(p[0], p[1], t1), on(p[3], p[2], t1), on(p[3], p[2], t0)))
        }
    }

    // ------------------------------------------------------------------
    // 3. Entzerren und lesen
    // ------------------------------------------------------------------

    /** Liefert den (für Hochformat ausgerichteten) Umriss und das Gelesene, oder null. */
    private fun readCard(img: ArgbImage, q0: Quad, v: TableView): Pair<Quad, CardRead>? {
        // Umlaufrichtung wie das Zielrechteck (im Bild im Uhrzeigersinn)
        val q = if (Geo.polyArea(q0.p) < 0f) Quad(listOf(q0.p[0], q0.p[3], q0.p[2], q0.p[1])) else q0
        val (a, b) = TableView.sides(v, q) ?: return null
        val ratio = min(a, b) / max(a, b)
        val portrait = if (a <= b) q else q.rotated(1) // Seite 0 = kurze Seite
        val other = if (a <= b) q.rotated(1) else q
        val tries = if (ratio > 0.84f) listOf(portrait, other) else listOf(portrait)
        var best: Pair<Quad, CardRead>? = null
        var bestScore = -1e9f
        for ((ti, cand) in tries.withIndex()) {
            if (!warpQuad(img, cand)) continue
            val read = classify()
            debugSink?.invoke(warp.copyOf(), cand, read)
            if (read.notCard) continue
            val (ca, cb) = TableView.sides(v, cand) ?: continue
            val geo = abs(ln((ca / cb) / CARD_RATIO))
            val score = read.plaus - 1.5f * geo - ti * 0.05f
            if (score > bestScore) {
                bestScore = score
                best = cand to read
            }
        }
        return best
    }

    /**
     * Liest eine Karte aus einer Gruppe überlappender Karten zweimal: ganz (falls sie oben liegt)
     * und ohne die Stellen der anderen Karten (falls sie darunter liegt). Welche Annahme stimmt,
     * entscheidet die Verfolgung: die zuletzt hingelegte Karte liegt oben.
     */
    private fun readCardOverlap(img: ArgbImage, q0: Quad, v: TableView, others: List<Quad>): Triple<Quad, CardRead, CardRead>? {
        val (rq, full) = readCard(img, q0, v) ?: return null
        if (!warpQuad(img, rq)) return Triple(rq, full, CardRead(CardSide.UP, null, 0f))
        buildVis(rq, others)
        useVis = true
        val part = try {
            classify()
        } finally {
            useVis = false
        }
        debugSink?.invoke(warp.copyOf(), rq, part)
        return Triple(rq, full, part)
    }

    /** Sichtbarkeit in der entzerrten Karte: 0 unter den anderen Karten. */
    private fun buildVis(q: Quad, others: List<Quad>) {
        java.util.Arrays.fill(vis, 1.toByte())
        val dst = listOf(Pt(0f, 0f), Pt(warpW.toFloat(), 0f), Pt(warpW.toFloat(), warpH.toFloat()), Pt(0f, warpH.toFloat()))
        val toWarp = Homography.fromPoints(q.p, dst) ?: return
        for (o in others) {
            val poly = o.expanded(o.side(0) * 0.03f).p.map { toWarp.map(it) }
            val minX = poly.minOf { it.x }.toInt().coerceIn(0, warpW - 1)
            val maxX = poly.maxOf { it.x }.toInt().coerceIn(0, warpW - 1)
            val minY = poly.minOf { it.y }.toInt().coerceIn(0, warpH - 1)
            val maxY = poly.maxOf { it.y }.toInt().coerceIn(0, warpH - 1)
            for (y in minY..maxY) for (x in minX..maxX) {
                if (Geo.insideConvex(poly, Pt(x + 0.5f, y + 0.5f))) vis[y * warpW + x] = 0
            }
        }
    }

    private fun warpQuad(img: ArgbImage, q: Quad): Boolean {
        val dst = listOf(Pt(0f, 0f), Pt(warpW.toFloat(), 0f), Pt(warpW.toFloat(), warpH.toFloat()), Pt(0f, warpH.toFloat()))
        val h = Homography.fromPoints(dst, q.p) ?: return false
        val m = h.m
        val src = img.px
        val w = img.w
        val hh = img.h
        for (v in 0 until warpH) {
            val vy = v + 0.5
            for (u in 0 until warpW) {
                val ux = u + 0.5
                val den = m[6] * ux + m[7] * vy + m[8]
                val x = ((m[0] * ux + m[1] * vy + m[2]) / den).toFloat() - 0.5f
                val y = ((m[3] * ux + m[4] * vy + m[5]) / den).toFloat() - 0.5f
                val x0 = x.toInt().coerceIn(0, w - 2)
                val y0 = y.toInt().coerceIn(0, hh - 2)
                val fx = (x - x0).coerceIn(0f, 1f)
                val fy = (y - y0).coerceIn(0f, 1f)
                val i = y0 * w + x0
                val p00 = src[i]
                val p10 = src[i + 1]
                val p01 = src[i + w]
                val p11 = src[i + w + 1]
                fun ch(s: Int): Int {
                    val c00 = (p00 shr s) and 0xFF
                    val c10 = (p10 shr s) and 0xFF
                    val c01 = (p01 shr s) and 0xFF
                    val c11 = (p11 shr s) and 0xFF
                    val top = c00 + (c10 - c00) * fx
                    val bot = c01 + (c11 - c01) * fx
                    return (top + (bot - top) * fy).toInt()
                }
                warp[v * warpW + u] = (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        return true
    }

    /** Liest die entzerrte Karte in [warp]. */
    /**
     * Liest die entzerrte Karte in [warp]. Ist [useVis] gesetzt, zählen nur sichtbare Pixel
     * ([vis] = 1); der Rest ist von einer anderen Karte verdeckt.
     */
    private fun classify(): CardRead {
        val w = warpW
        val h = warpH
        val masked = useVis
        // Papierweiss aus dem Kartenrand (bei Vorder- und Rückseite weiss), dann Weissabgleich
        val hist = IntArray(256)
        var total = 0
        for (y in 0 until h) {
            val ry = y.toFloat() / h
            val inRowBand = (ry in 0.02f..0.07f) || (ry in 0.93f..0.98f)
            for (x in 0 until w) {
                val rx = x.toFloat() / w
                val ring = (inRowBand && rx in 0.03f..0.97f) || ((rx in 0.025f..0.07f || rx in 0.93f..0.975f) && ry in 0.02f..0.98f)
                if (!ring || (masked && vis[y * w + x].toInt() == 0)) continue
                val p = warp[y * w + x]
                hist[max(max((p shr 16) and 0xFF, (p shr 8) and 0xFF), p and 0xFF)]++
                total++
            }
        }
        if (total < 50) return CardRead(CardSide.UP, null, 0f)
        var acc = 0
        var v85 = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= total * 0.75f) {
                v85 = v
                break
            }
        }
        if (v85 < 50) return CardRead(CardSide.UP, null, 0f)
        var sr = 0f
        var sg = 0f
        var sb = 0f
        var cnt = 0
        for (i in warp.indices) {
            if (masked && vis[i].toInt() == 0) continue
            val p = warp[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (max(max(r, g), b) >= v85 * 0.92f) {
                sr += r; sg += g; sb += b; cnt++
            }
        }
        val vw = if (cnt > 0) max(max(sr, sg), sb) / cnt else v85.toFloat()
        val gr = if (cnt > 0) vw / max(1f, sr / cnt) else 1f
        val gg = if (cnt > 0) vw / max(1f, sg / cnt) else 1f
        val gb = if (cnt > 0) vw / max(1f, sb / cnt) else 1f
        // Tinte: dunkel oder farbig. Bildkarten haben zusätzlich Gelb und Blau (Zahlenkarten nur Rot/Schwarz).
        var colorful = 0
        var centerPx = 0
        for (i in warp.indices) {
            if (masked && vis[i].toInt() == 0) {
                ink[i] = 0
                continue
            }
            val p = warp[i]
            val r = ((p shr 16) and 0xFF) * gr
            val g = ((p shr 8) and 0xFF) * gg
            val b = (p and 0xFF) * gb
            val mx = max(max(r, g), b)
            val mn = min(min(r, g), b)
            val sat = mx > 1f && (mx - mn) > 0.30f * mx
            ink[i] = if (mx < 0.62f * vw || sat) 1 else 0
            val x = i % w
            val y = i / w
            if (x > w / 5 && x < w * 4 / 5 && y > h / 8 && y < h * 7 / 8) {
                centerPx++
                if (sat && (mx - mn) > 0.4f * mx) {
                    // Gelb: Rot und Grün hoch, Blau tief; Blau: Blau deutlich am höchsten
                    val yellow = b < 0.6f * min(r, g) && g > 0.6f * r
                    val blue = b >= mx - 1f && b > 1.25f * r
                    if (yellow || blue) colorful++
                }
            }
        }
        val colorShare = if (centerPx == 0) 0f else colorful.toFloat() / centerPx
        buildIntegrals()

        /** Tintenanteil in einem Bereich (nur sichtbare Pixel); -1 = kaum sichtbar. */
        fun ratio(x0: Float, x1: Float, y0: Float, y1: Float): Float {
            val xa = (x0 * w).toInt()
            val xb = (x1 * w).toInt()
            val ya = (y0 * h).toInt()
            val yb = (y1 * h).toInt()
            val area = rectSum(integV, xa, ya, xb, yb)
            if (area < max(4, (xb - xa) * (yb - ya) / 3)) return -1f
            return rectSum(integI, xa, ya, xb, yb).toFloat() / area
        }

        // Falscher Umriss (Tisch mit drin)? Der Rand einer Karte ist immer weiss.
        val rings = listOf(
            ratio(0.03f, 0.97f, 0.025f, 0.065f), ratio(0.03f, 0.97f, 0.935f, 0.975f),
            ratio(0.025f, 0.065f, 0.1f, 0.9f), ratio(0.935f, 0.975f, 0.1f, 0.9f),
        ).filter { it >= 0f }
        // (sauberer weisser Rand: sonst ist es keine Karte, z. B. Jeton oder Aufdruck auf dem Tuch)
        if (rings.isNotEmpty() && rings.average() > 0.25f) return CardRead(CardSide.UP, null, 0f, plaus = -1f, notCard = true)

        // Rückseite: Muster füllt die Karte bis auf einen schmalen weissen Rand
        val inner = ratio(0.12f, 0.88f, 0.10f, 0.90f)
        val sideL = ratio(0.11f, 0.18f, 0.30f, 0.70f)
        val sideR = ratio(0.82f, 0.89f, 0.30f, 0.70f)
        val sides = listOf(sideL, sideR).filter { it >= 0f }
        if (inner > 0.42f && sides.isNotEmpty() && sides.min() > 0.3f) {
            return CardRead(CardSide.DOWN, null, min(1f, inner), plaus = 0.5f)
        }

        // Zwei Karten in einem Umriss? Dann läuft ein Streifen Tisch quer durch die Karte
        // (die Ränder einer echten Karte sind auf halber Höhe bzw. Breite immer weiss).
        if (!masked && crossBand(w, h)) return CardRead(CardSide.UP, null, 0f, plaus = -1f)

        // Vorderseite einer Karte: Seitenränder (ausser bei den Eck-Indizes) sind Papier, und in
        // mindestens einer Ecke steht ein Index. Sonst ist es keine Karte.
        val margins = listOf(
            ratio(0.03f, 0.15f, 0.32f, 0.68f), ratio(0.85f, 0.97f, 0.32f, 0.68f),
            ratio(0.25f, 0.75f, 0.025f, 0.09f), ratio(0.25f, 0.75f, 0.91f, 0.975f),
        ).filter { it >= 0f }
        if (margins.isNotEmpty() && margins.average() > 0.3f) return CardRead(CardSide.UP, null, 0f, plaus = -1f, notCard = true)
        if (!masked) {
            // auch blasse/unscharfe Index-Striche zählen (etwas dunkler oder farbiger als Papier)
            fun faint(x0: Float, x1: Float, y0: Float, y1: Float): Float {
                var c = 0
                var t = 0
                for (y in (y0 * h).toInt() until (y1 * h).toInt()) for (x in (x0 * w).toInt() until (x1 * w).toInt()) {
                    val p = warp[y * w + x]
                    val r = ((p shr 16) and 0xFF) * gr
                    val g = ((p shr 8) and 0xFF) * gg
                    val b = (p and 0xFF) * gb
                    val mx = max(max(r, g), b)
                    val mn = min(min(r, g), b)
                    if (mx < 0.8f * vw || (mx > 1f && (mx - mn) > 0.2f * mx)) c++
                    t++
                }
                return if (t == 0) 0f else c.toFloat() / t
            }
            val idx = max(
                max(faint(0.03f, 0.2f, 0.03f, 0.28f), faint(0.8f, 0.97f, 0.72f, 0.97f)),
                max(faint(0.8f, 0.97f, 0.03f, 0.28f), faint(0.03f, 0.2f, 0.72f, 0.97f)),
            )
            if (idx < 0.04f) return CardRead(CardSide.UP, null, 0f, plaus = -1f, notCard = true)
        }

        // Symbole in der Kartenmitte (ohne Eck-Indizes)
        val rx0 = (0.15f * w).toInt()
        val rx1 = (0.85f * w).toInt()
        val ry0 = (0.04f * h).toInt()
        val ry1 = (0.96f * h).toInt()
        val rw = rx1 - rx0
        val rh = ry1 - ry0
        val regionVisible = rectSum(integV, rx0, ry0, rx1, ry1)
        if (regionVisible < rw * rh * 0.25f) return CardRead(CardSide.UP, null, 0f)
        // Nur Flächen, deren Mitte im Symbolbereich liegt (Eck-Indizes liegen weiter aussen)
        val comps = labelInk(rx0, rx1, ry0, ry1).filter {
            it.cx in 0.205f * w..0.795f * w && it.cy in 0.08f * h..0.92f * h
        }
        val regionInk = comps.sumOf { it.area }.toFloat() / regionVisible
        val big = comps.firstOrNull { it.w >= 0.6f * rw && it.h >= 0.5f * rh }
        val sideMargins = sides.maxOrNull() ?: 0f

        // Bildkarte: grosses Bild mit Rahmen oder viel Farbe in der Mitte
        val cardArea = w * h
        val minA = (cardArea * 0.0025f).toInt()
        val sig = comps.filter { it.area >= minA }.sortedByDescending { it.area }
        // Bildkarten sind immer bunt (Gelb/Blau); dichte schwarze Schrift allein ist kein Bild
        val isPicture = colorShare > 0.04f || (big != null && regionInk > 0.2f && colorShare > 0.01f) ||
            (regionInk > 0.4f && colorShare > 0.015f)
        if (isPicture) {
            val frameAspect = if (big != null) big.h.toFloat() / big.w * (CARD_RATIO * h / w) else 1.7f
            var plaus = 1f - sideMargins * 2f
            if (big != null && frameAspect !in 1.15f..2.6f) plaus -= 0.6f
            val conf = if (colorShare > 0.06f || (big != null && colorShare > 0.02f)) 0.9f else 0.6f
            return CardRead(CardSide.UP, Rank.PICTURE, conf, picture = true, plaus = plaus)
        }

        if (sig.isEmpty()) return CardRead(CardSide.UP, null, 0f, plaus = -0.5f)

        // Seitenverhältnis der Symbole (bei falscher Ausrichtung stark verzerrt)
        fun aspectPlaus(list: List<Blob>): Float {
            if (list.isEmpty()) return 0f
            var good = 0
            for (b in list) {
                val asp = (b.h.toFloat() / h) / (b.w.toFloat() / w) * (1f / CARD_RATIO) // in mm-Verhältnis
                if (asp in 0.7f..1.75f) good++
            }
            return good.toFloat() / list.size
        }

        // Ass: ein grosses Symbol in der Mitte (evtl. verziert = mehrere Teile, aber alle mittig)
        val first = sig[0]
        val second = sig.getOrNull(1)
        val centerVisible = rectSum(integV, (0.3f * w).toInt(), (0.3f * h).toInt(), (0.7f * w).toInt(), (0.7f * h).toInt()) >=
            0.85f * (0.4f * w) * (0.4f * h)
        val allCentral = sig.all { abs(it.cx - w / 2f) < 0.2f * w && abs(it.cy - h / 2f) < 0.2f * h }
        val topBottomVisible = ratio(0.3f, 0.7f, 0.1f, 0.3f) >= 0f && ratio(0.3f, 0.7f, 0.7f, 0.9f) >= 0f
        // (das Symbol ist etwa so hoch wie breit; ein Wort in der Mitte eines Schilds ist viel breiter)
        val firstAspect = first.h.toFloat() / max(1, first.w)
        val firstFill = first.area.toFloat() / max(1, first.w * first.h)
        val compact = firstAspect in 0.65f..1.7f && first.w <= 0.55f * w && first.h <= 0.45f * h && firstFill >= 0.38f
        if (centerVisible && topBottomVisible && allCentral && sig.size <= 4 && first.area > 2f * minA && compact) {
            val conf = if (second == null || first.area >= 5f * second.area) 0.9f else 0.7f
            return CardRead(CardSide.UP, Rank.ACE, conf, pips = 1, plaus = aspectPlaus(listOf(first)) - sideMargins * 2f)
        }

        // 2 bis 10: Symbol-Anordnungen vergleichen (robust gegen zusammengewachsene oder geteilte
        // Symbole, Eck-Indizes und andere Kartengrössen/Kartendesigns)
        val tm = matchLayouts()
        val plaus = aspectPlaus(sig) - sideMargins * 2f
        // keine Spur einer Symbol-Anordnung: eher Schrift (Schild, Zettel) als eine Karte
        if (tm == null || tm.score < 0.3f) return CardRead(CardSide.UP, null, 0f, pips = sig.size, plaus = -1f, notCard = true)
        if (tm.score < 0.45f) return CardRead(CardSide.UP, null, 0f, pips = sig.size, plaus = plaus - 0.3f)
        // Symbole einer Karte sind etwa 0,4–4 % der Kartenfläche gross
        val medArea = sig.map { it.area }.sorted()[sig.size / 2].toFloat() / (w * h)
        if (medArea < 0.003f || medArea > 0.05f) return CardRead(CardSide.UP, null, 0f, pips = sig.size, plaus = plaus - 0.3f)
        val margin = tm.score - tm.second
        var n = tm.n
        // knapp: Zählung der Flächen als Zünglein an der Waage
        val areas = sig.map { it.area }.sorted()
        val med = areas[areas.size / 2].toFloat()
        val blobCount = sig.count { it.area >= 0.55f * med && it.area <= 1.8f * med }
        if (margin < 0.04f && blobCount == tm.secondN && !masked) n = tm.secondN
        var conf = when {
            margin >= 0.18f -> 0.9f
            margin >= 0.1f -> 0.65f
            margin >= 0.05f -> 0.4f
            else -> 0.25f
        }
        if (masked) conf *= 0.75f
        return CardRead(CardSide.UP, Rank.ofPips(n), conf, pips = n, plaus = plaus)
    }

    /**
     * Anteil Kartenpapier (hell, kaum farbig) in einem Quadrat um [c] im Bild der letzten Suche.
     * Damit werden KI-Ecken geprüft, die in keinem Kartenumriss liegen: Ein Index steht immer auf Papier.
     */
    fun paperAround(img: ArgbImage, c: Pt, half: Float): Float {
        val x0 = (c.x - half).toInt().coerceIn(0, img.w - 1)
        val x1 = (c.x + half).toInt().coerceIn(0, img.w - 1)
        val y0 = (c.y - half).toInt().coerceIn(0, img.h - 1)
        val y1 = (c.y + half).toInt().coerceIn(0, img.h - 1)
        val step = max(1, ((x1 - x0) / 24))
        var paper = 0
        var tot = 0
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                val p = img.px[y * img.w + x]
                val r = ((p shr 16) and 0xFF) * segGr
                val g = ((p shr 8) and 0xFF) * segGg
                val b = (p and 0xFF) * segGb
                val mx = max(max(r, g), b)
                val mn = min(min(r, g), b)
                if (mx >= segThrV && (mx - mn) <= 0.28f * mx) paper++
                tot++
                x += step
            }
            y += step
        }
        return if (tot == 0) 0f else paper.toFloat() / tot
    }

    private class LayoutMatch(val n: Int, val score: Float, val second: Float, val secondN: Int)

    /**
     * Vergleicht die Tinte mit den üblichen Symbol-Anordnungen für 2–10 (auch etwas
     * enger/weiter, grösser/kleiner). Punkte = Anteil vorhandener Symbole × Anteil der Tinte,
     * die zu den Symbolen gehört. Verdeckte Stellen zählen nicht.
     */
    private fun matchLayouts(): LayoutMatch? {
        val w = warpW
        val h = warpH
        // Symbolbereich ohne die vier Eck-Index-Felder
        val zx0 = (0.17f * w).toInt()
        val zx1 = (0.83f * w).toInt()
        val zy0 = (0.05f * h).toInt()
        val zy1 = (0.95f * h).toInt()
        val cxw = (0.2f * w).toInt()
        val cyh = (0.25f * h).toInt()
        fun zoneInk(): Int {
            var s = rectSum(integI, zx0, zy0, zx1, zy1)
            s -= rectSum(integI, zx0, zy0, cxw, cyh) + rectSum(integI, w - cxw, zy0, zx1, cyh) +
                rectSum(integI, zx0, h - cyh, cxw, zy1) + rectSum(integI, w - cxw, h - cyh, zx1, zy1)
            return s
        }
        val inkZone = zoneInk()
        if (inkZone < 20) return null
        val best = FloatArray(11) { -1f }
        val xs = floatArrayOf(0.82f, 0.9f, 1f, 1.1f, 1.2f)
        val ys = floatArrayOf(0.88f, 1f, 1.12f)
        val ks = floatArrayOf(0.75f, 0.95f, 1.15f)
        for (n in 2..10) {
            val lay = LAYOUT[n] ?: continue
            for (flip in 0..1) {
                if (flip == 1 && n != 7) continue // nur die 7 ist oben/unten verschieden
                for (sx in xs) for (sy in ys) for (k in ks) {
                    val hx = (k * 0.075f * w).toInt().coerceAtLeast(2)
                    val hy = (k * 0.054f * h).toInt().coerceAtLeast(2)
                    var pres = 0f
                    var np = 0
                    var inkIn = 0
                    var k2 = 0
                    while (k2 < lay.size) {
                        val px = 0.5f + (lay[k2] - 0.5f) * sx
                        val py0 = if (flip == 1) 1f - lay[k2 + 1] else lay[k2 + 1]
                        val py = 0.5f + (py0 - 0.5f) * sy
                        k2 += 2
                        val x0 = (px * w).toInt() - hx
                        val x1 = (px * w).toInt() + hx
                        val y0 = (py * h).toInt() - hy
                        val y1 = (py * h).toInt() + hy
                        val visA = rectSum(integV, x0, y0, x1, y1)
                        val inA = rectSum(integI, x0, y0, x1, y1)
                        inkIn += inA
                        if (visA < 0.4f * (x1 - x0) * (y1 - y0)) continue // verdeckt: kein Urteil
                        pres += min(1f, (inA.toFloat() / visA) / 0.33f)
                        np++
                    }
                    if (np < 2) continue
                    val presence = pres / np
                    val precision = min(1f, inkIn.toFloat() / inkZone)
                    val score = presence * precision
                    if (score > best[n]) best[n] = score
                }
            }
        }
        var bn = -1
        for (n in 2..10) if (bn < 0 || best[n] > best[bn]) bn = n
        if (bn < 0 || best[bn] < 0f) return null
        var sn = -1
        for (n in 2..10) if (n != bn && (sn < 0 || best[n] > best[sn])) sn = n
        return LayoutMatch(bn, best[bn], max(0f, best[sn]), sn)
    }

    /** Summen-Tabellen für Tinte und Sichtbarkeit (schnelle Rechtecksummen). */
    private fun buildIntegrals() {
        val w = warpW
        val h = warpH
        val stride = w + 1
        for (y in 0..h) {
            integI[y * stride] = 0
            integV[y * stride] = 0
        }
        for (x in 0..w) {
            integI[x] = 0
            integV[x] = 0
        }
        for (y in 1..h) {
            var rowI = 0
            var rowV = 0
            for (x in 1..w) {
                val i = (y - 1) * w + (x - 1)
                rowI += ink[i]
                rowV += if (!useVis || vis[i].toInt() != 0) 1 else 0
                integI[y * stride + x] = integI[(y - 1) * stride + x] + rowI
                integV[y * stride + x] = integV[(y - 1) * stride + x] + rowV
            }
        }
    }

    private fun rectSum(t: IntArray, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        val stride = warpW + 1
        val a = x0.coerceIn(0, warpW)
        val b = x1.coerceIn(0, warpW)
        val c = y0.coerceIn(0, warpH)
        val d = y1.coerceIn(0, warpH)
        if (b <= a || d <= c) return 0
        return t[d * stride + b] - t[c * stride + b] - t[d * stride + a] + t[c * stride + a]
    }

    private fun crossBand(w: Int, h: Int): Boolean {
        fun inkRow(y: Int, x0: Float, x1: Float): Float {
            var s = 0
            val a = (x0 * w).toInt()
            val b = (x1 * w).toInt()
            for (x in a until b) s += ink[y * w + x]
            return s.toFloat() / max(1, b - a)
        }
        fun inkCol(x: Int, y0: Float, y1: Float): Float {
            var s = 0
            val a = (y0 * h).toInt()
            val b = (y1 * h).toInt()
            for (y in a until b) s += ink[y * w + x]
            return s.toFloat() / max(1, b - a)
        }
        var run = 0
        for (y in (0.25f * h).toInt() until (0.75f * h).toInt()) {
            if (inkRow(y, 0.03f, 0.12f) > 0.6f && inkRow(y, 0.88f, 0.97f) > 0.6f) {
                if (++run >= 2) return true
            } else {
                run = 0
            }
        }
        run = 0
        for (x in (0.25f * w).toInt() until (0.75f * w).toInt()) {
            if (inkCol(x, 0.02f, 0.075f) > 0.6f && inkCol(x, 0.925f, 0.98f) > 0.6f) {
                if (++run >= 2) return true
            } else {
                run = 0
            }
        }
        return false
    }

    private class Blob(val area: Int, val w: Int, val h: Int, val cx: Float, val cy: Float)

    /** Zusammenhängende Tintenflächen (8er-Nachbarschaft) im Bereich. */
    private fun labelInk(x0: Int, x1: Int, y0: Int, y1: Int): List<Blob> {
        val w = warpW
        java.util.Arrays.fill(clabel, 0)
        val out = ArrayList<Blob>()
        var lab = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            val s = y * w + x
            if (ink[s].toInt() == 0 || clabel[s] != 0) continue
            lab++
            var qh = 0
            var qt = 0
            clabel[s] = lab
            cqueue[qt++] = s
            var minX = x
            var maxX = x
            var minY = y
            var maxY = y
            var sx = 0L
            var sy = 0L
            while (qh < qt) {
                val i = cqueue[qh++]
                val px = i % w
                val py = i / w
                sx += px; sy += py
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                for (dy in -1..1) {
                    val ny = py + dy
                    if (ny < y0 || ny >= y1) continue
                    for (dx in -1..1) {
                        val nx = px + dx
                        if (nx < x0 || nx >= x1) continue
                        val j = ny * w + nx
                        if (ink[j].toInt() != 0 && clabel[j] == 0) {
                            clabel[j] = lab
                            cqueue[qt++] = j
                        }
                    }
                }
            }
            out += Blob(qt, maxX - minX + 1, maxY - minY + 1, sx.toFloat() / qt, sy.toFloat() / qt)
        }
        return out
    }

    /** Entzerrte Karte des letzten Aufrufs als ARGB (zum Testen). */
    fun lastWarp(): Triple<Int, Int, IntArray> = Triple(warpW, warpH, warp.copyOf())

    companion object {
        private const val MAX_EROSION = 4

        /** Kürzeste Kartenseite im Bild, ab der Symbole sicher gezählt werden können (Pixel). */
        const val MIN_READABLE_PX = 38f

        /** Darunter (Wurzel der Fläche im Bild) wird eine Fläche gar nicht als Karte betrachtet. */
        const val MIN_CARD_PX = 34f

        /** Übliche Symbol-Positionen (x, y relativ zur Karte) für 2 bis 10. */
        private val LAYOUT: Map<Int, FloatArray> = run {
            val l = 18f / 63f
            val c = 0.5f
            val r = 45f / 63f
            fun y(mm: Float) = mm / 88f
            fun pts(vararg v: Float) = v
            mapOf(
                2 to pts(c, y(18f), c, y(70f)),
                3 to pts(c, y(18f), c, y(44f), c, y(70f)),
                4 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f)),
                5 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), c, y(44f)),
                6 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), l, y(44f), r, y(44f)),
                7 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), l, y(44f), r, y(44f), c, y(31f)),
                8 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), l, y(44f), r, y(44f), c, y(31f), c, y(57f)),
                9 to pts(l, y(18f), r, y(18f), l, y(35.3f), r, y(35.3f), l, y(52.7f), r, y(52.7f), l, y(70f), r, y(70f), c, y(44f)),
                10 to pts(l, y(18f), r, y(18f), l, y(35.3f), r, y(35.3f), l, y(52.7f), r, y(52.7f), l, y(70f), r, y(70f), c, y(26.7f), c, y(61.3f)),
            )
        }

        /** Breite / Höhe einer Poker-Karte (63 x 88 mm). */
        const val CARD_RATIO = 63f / 88f
    }
}
