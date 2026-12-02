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
 */
data class CardRead(
    val side: CardSide,
    val rank: Rank?,
    val conf: Float,
    val pips: Int = 0,
    val picture: Boolean = false,
    val plaus: Float = 0f,
)

/** Eine ganze Karte im Bild: Umriss (4 Ecken, volle Auflösung) und Inhalt. */
data class FoundCard(val quad: Quad, val longSide: Float, val read: CardRead)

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

    /** Zum Testen: bekommt jede entzerrte Karte (ARGB, 120x168) mit Ergebnis. */
    var debugSink: ((IntArray, Quad, CardRead) -> Unit)? = null

    /** Letzter Schwellwert usw. (zum Testen). */
    var lastInfo = ""
        private set

    /** Neigung, die zuletzt am besten zu den Karten gepasst hat (Feinabgleich). */
    var calibratedPitch = Float.NaN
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
        val comps = components(sw, sh)

        // Vierecke in voller Auflösung
        val quads = ArrayList<Quad>()
        for ((c, extra) in comps) {
            val q = c.scaled(ds.toFloat(), (ds - 1) / 2f, (ds - 1) / 2f).expanded(ds * (1.5f + extra))
            if (q.left < 2 || q.top < 2 || q.right > img.w - 3 || q.bottom > img.h - 3) continue
            quads += q
        }

        // Neigung fein abgleichen (Sensor + Brennweite sind nie ganz genau)
        val v = if (quads.size >= 2) view.withPitch(TableView.calibratePitch(view, quads)) else view
        calibratedPitch = v.pitchDeg

        class Cand(val q: Quad, val area: Float, val ratio: Float)
        val cands = ArrayList<Cand>()
        for (q in quads) {
            val (a, b) = TableView.sides(v, q) ?: continue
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
                val (rq, read0) = readCard(img, q, v) ?: continue
                val longSide = max(max(q.side(0), q.side(1)), max(q.side(2), q.side(3)))
                val shortSide = min(min(q.side(0), q.side(1)), min(q.side(2), q.side(3)))
                // Sehr kleine Karten sind nicht sicher lesbar (Handy näher stellen oder zoomen)
                val read = if (shortSide < MIN_READABLE_PX && read0.side == CardSide.UP) read0.copy(conf = read0.conf * 0.3f) else read0
                out += FoundCard(rq, longSide, read)
            }
        }
        return out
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
    private fun components(sw: Int, sh: Int): List<Pair<Quad, Float>> {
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
                splitByErosion(pix, qt, sw, minArea / 2, out)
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
        for (i in 0 until 4) {
            val ang = Geo.angleAt(corners, i)
            if (ang < 40f || ang > 140f) return null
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
    private fun classify(): CardRead {
        val w = warpW
        val h = warpH
        // Papierweiss aus dem Kartenrand (bei Vorder- und Rückseite weiss), dann Weissabgleich
        val hist = IntArray(256)
        var total = 0
        for (y in 0 until h) {
            val ry = y.toFloat() / h
            val inRowBand = (ry in 0.02f..0.07f) || (ry in 0.93f..0.98f)
            for (x in 0 until w) {
                val rx = x.toFloat() / w
                val ring = (inRowBand && rx in 0.03f..0.97f) || ((rx in 0.025f..0.07f || rx in 0.93f..0.975f) && ry in 0.02f..0.98f)
                if (!ring) continue
                val p = warp[y * w + x]
                hist[max(max((p shr 16) and 0xFF, (p shr 8) and 0xFF), p and 0xFF)]++
                total++
            }
        }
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

        fun ratio(x0: Float, x1: Float, y0: Float, y1: Float): Float {
            val xa = (x0 * w).toInt()
            val xb = (x1 * w).toInt()
            val ya = (y0 * h).toInt()
            val yb = (y1 * h).toInt()
            var s = 0
            var c = 0
            for (y in ya until yb) for (x in xa until xb) {
                s += ink[y * w + x]
                c++
            }
            return if (c == 0) 0f else s.toFloat() / c
        }

        // Falscher Umriss (Tisch mit drin)? Der Rand einer Karte ist immer weiss.
        val ring = (ratio(0.03f, 0.97f, 0.025f, 0.065f) + ratio(0.03f, 0.97f, 0.935f, 0.975f) +
            ratio(0.025f, 0.065f, 0.1f, 0.9f) + ratio(0.935f, 0.975f, 0.1f, 0.9f)) / 4f
        if (ring > 0.4f) return CardRead(CardSide.UP, null, 0f, plaus = -1f)

        // Rückseite: Muster füllt die Karte bis auf einen schmalen weissen Rand
        val inner = ratio(0.12f, 0.88f, 0.10f, 0.90f)
        val sideL = ratio(0.11f, 0.18f, 0.30f, 0.70f)
        val sideR = ratio(0.82f, 0.89f, 0.30f, 0.70f)
        if (inner > 0.42f && min(sideL, sideR) > 0.3f) {
            return CardRead(CardSide.DOWN, null, min(1f, inner), plaus = 0.5f)
        }

        // Zwei Karten in einem Umriss? Dann läuft ein Streifen Tisch quer durch die Karte
        // (die Ränder einer echten Karte sind auf halber Höhe bzw. Breite immer weiss).
        if (crossBand(w, h)) return CardRead(CardSide.UP, null, 0f, plaus = -1f)

        // Symbole in der Kartenmitte (ohne Eck-Indizes)
        val rx0 = (0.15f * w).toInt()
        val rx1 = (0.85f * w).toInt()
        val ry0 = (0.04f * h).toInt()
        val ry1 = (0.96f * h).toInt()
        val rw = rx1 - rx0
        val rh = ry1 - ry0
        // Nur Flächen, deren Mitte im Symbolbereich liegt (Eck-Indizes liegen weiter aussen)
        val comps = labelInk(rx0, rx1, ry0, ry1).filter {
            it.cx in 0.205f * w..0.795f * w && it.cy in 0.08f * h..0.92f * h
        }
        val regionInk = comps.sumOf { it.area }.toFloat() / (rw * rh)
        val big = comps.firstOrNull { it.w >= 0.6f * rw && it.h >= 0.5f * rh }
        val sideMargins = max(sideL, sideR)

        // Bildkarte: grosses Bild mit Rahmen oder viel Farbe in der Mitte
        val cardArea = w * h
        val minA = (cardArea * 0.0025f).toInt()
        val sig = comps.filter { it.area >= minA }.sortedByDescending { it.area }
        if (big != null || regionInk > 0.26f || sig.size > 11 || colorShare > 0.03f) {
            val frameAspect = if (big != null) big.h.toFloat() / big.w * (CARD_RATIO * h / w) else 1.7f
            var plaus = 1f - sideMargins * 2f
            if (big != null && frameAspect !in 1.15f..2.6f) plaus -= 0.6f
            val conf = if (regionInk > 0.36f || big != null || colorShare > 0.06f) 0.9f else 0.6f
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
        val allCentral = sig.all { abs(it.cx - w / 2f) < 0.2f * w && abs(it.cy - h / 2f) < 0.2f * h }
        if (allCentral && sig.size <= 4 && first.area > 2f * minA) {
            val conf = if (second == null || first.area >= 5f * second.area) 0.9f else 0.7f
            return CardRead(CardSide.UP, Rank.ACE, conf, pips = 1, plaus = aspectPlaus(listOf(first)) - sideMargins * 2f)
        }

        val areas = sig.map { it.area }.sorted()
        val med = areas[areas.size / 2].toFloat()
        val pips = sig.filter { it.area >= 0.45f * med && it.area <= 2.2f * med }
        val outliers = sig.size - pips.size
        val rank = Rank.ofPips(pips.size)
        val plaus = aspectPlaus(pips) - sideMargins * 2f
        if (rank == null) return CardRead(CardSide.UP, null, 0f, pips = pips.size, plaus = plaus - 0.3f)
        // Gleichmässige Grösse = sicher
        val spread = pips.maxOf { it.area }.toFloat() / max(1, pips.minOf { it.area })
        var conf = when {
            outliers == 0 && spread < 1.8f -> 0.9f
            outliers <= 1 -> 0.6f
            else -> 0.35f
        }
        // Symmetrie: Symbole links und rechts gleich viele (ausser Mittelspalte)
        val left = pips.count { it.cx < w * 0.42f }
        val right = pips.count { it.cx > w * 0.58f }
        if (left != right) conf *= 0.6f
        // Anordnung wie auf üblichen Karten? (z. B. 5: eines in der Mitte; 10: keines in der Mitte)
        val lay = LAYOUT[pips.size]
        if (lay != null) {
            var sum = 0f
            for (b in pips) {
                val bx = b.cx / w
                val by = b.cy / h
                var best = 1f
                for (k in lay.indices step 2) best = min(best, kotlin.math.hypot(bx - lay[k], by - lay[k + 1]))
                sum += best
            }
            if (sum / pips.size > 0.085f) conf *= 0.5f
        }
        return CardRead(CardSide.UP, rank, conf, pips = pips.size, plaus = plaus)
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
                7 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), l, y(44f), r, y(44f), c, y(31f), c, y(57f)),
                8 to pts(l, y(18f), r, y(18f), l, y(70f), r, y(70f), l, y(44f), r, y(44f), c, y(31f), c, y(57f)),
                9 to pts(l, y(18f), r, y(18f), l, y(35.3f), r, y(35.3f), l, y(52.7f), r, y(52.7f), l, y(70f), r, y(70f), c, y(44f)),
                10 to pts(l, y(18f), r, y(18f), l, y(35.3f), r, y(35.3f), l, y(52.7f), r, y(52.7f), l, y(70f), r, y(70f), c, y(26.7f), c, y(61.3f)),
            )
        }

        /** Breite / Höhe einer Poker-Karte (63 x 88 mm). */
        const val CARD_RATIO = 63f / 88f
    }
}
