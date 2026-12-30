package ch.suarez.bjzaehler.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Blick der Kamera auf den Tisch (Lochkamera ohne seitliche Neigung).
 * Damit lassen sich Bildpunkte in Tisch-Koordinaten umrechnen: Karten haben dort überall
 * dieselbe Grösse und echte rechte Winkel, egal wie schräg das Handy auf den Tisch schaut.
 *
 * Tisch-Koordinaten: X nach rechts, Y von der Kamera weg, Einheit = Höhe der Kamera über dem Tisch.
 *
 * @param pitchDeg Neigung der Kamera unter die Waagrechte (90 = senkrecht von oben)
 * @param focal    Brennweite in Bildpixeln
 * @param rollDeg  seitliche Neigung des Handys (Drehung um die Blickrichtung), + = Bild im Uhrzeigersinn gedreht
 */
class TableView(val pitchDeg: Float, val focal: Float, val cx: Float, val cy: Float, val rollDeg: Float = 0f) {
    private val st = sin(Math.toRadians(pitchDeg.toDouble())).toFloat()
    private val ct = cos(Math.toRadians(pitchDeg.toDouble())).toFloat()
    private val sr = sin(Math.toRadians(rollDeg.toDouble())).toFloat()
    private val cr = cos(Math.toRadians(rollDeg.toDouble())).toFloat()

    fun toTable(x: Float, y: Float): Pt? {
        // seitliche Neigung zurückdrehen, dann wie bei waagrechtem Handy
        val x0 = (x - cx) / focal
        val y0 = (y - cy) / focal
        val a = x0 * cr + y0 * sr
        val b = -x0 * sr + y0 * cr
        val den = b * ct + st
        if (den <= 0.03f) return null // über dem Horizont
        return Pt(a / den, (ct - b * st) / den)
    }

    fun toTable(p: Pt): Pt? = toTable(p.x, p.y)

    fun toImage(X: Float, Y: Float): Pt? {
        val zc = Y * ct + st
        if (zc <= 1e-3f) return null
        val a = X / zc
        val b = (-Y * st + ct) / zc
        return Pt(cx + focal * (a * cr - b * sr), cy + focal * (a * sr + b * cr))
    }

    fun withPitch(p: Float) = TableView(p, focal, cx, cy, rollDeg)
    fun withAngles(p: Float, r: Float) = TableView(p, focal, cx, cy, r)

    /** Bildzeile des Horizonts in der Bildmitte (darüber ist kein Tisch); negativ = über dem Bild. */
    fun horizonY(): Float = cy - focal * (st / ct.coerceAtLeast(1e-4f)) / cr.coerceAtLeast(0.2f)

    companion object {
        /** Typische Brennweite eines Hauptobjektivs (ca. 70° Bildwinkel horizontal). */
        fun defaultFocal(imgW: Int, imgH: Int): Float = max(imgW, imgH) * 0.72f

        /** Grenzen, bis zu denen die App rechnet. */
        const val MIN_PITCH = 12f
        const val MAX_ROLL = 35f

        fun of(imgW: Int, imgH: Int, pitchDeg: Float, focal: Float = defaultFocal(imgW, imgH), rollDeg: Float = 0f) =
            TableView(pitchDeg.coerceIn(MIN_PITCH, 90f), focal, imgW / 2f, imgH / 2f, rollDeg.coerceIn(-MAX_ROLL, MAX_ROLL))

        /**
         * Seitenlängen eines Vierecks auf dem Tisch: (Mittel Seite 0/2, Mittel Seite 1/3), oder null.
         */
        fun sides(v: TableView, q: Quad): Pair<Float, Float>? {
            val t = q.p.map { v.toTable(it) ?: return null }
            fun len(i: Int) = t[i].dist(t[(i + 1) % 4])
            return (len(0) + len(2)) / 2f to (len(1) + len(3)) / 2f
        }

        /** Grösste Abweichung eines Eckwinkels von 90° auf dem Tisch (Grad), oder null. */
        fun angleError(v: TableView, q: Quad): Float? {
            val t = q.p.map { v.toTable(it) ?: return null }
            return (0 until 4).maxOf { abs(Geo.angleAt(t, it) - 90f) }
        }

        /** Wie gut ist das Viereck auf dem Tisch eine Karte? (0 = perfekt; Winkel + Seitenverhältnis) */
        fun cardError(v: TableView, q: Quad): Float? {
            val t = q.p.map { v.toTable(it) ?: return null }
            var e = 0f
            for (i in 0 until 4) {
                val d = Geo.angleAt(t, i) - 90f
                e += (d / 20f) * (d / 20f)
            }
            val a = (t[0].dist(t[1]) + t[2].dist(t[3])) / 2f
            val b = (t[1].dist(t[2]) + t[3].dist(t[0])) / 2f
            if (a <= 0f || b <= 0f) return null
            val r = kotlin.math.min(a, b) / max(a, b)
            val l = ln(r / CardFinder.CARD_RATIO) / 0.15f
            return e / 4f + l * l
        }

        private fun meanError(v: TableView, quads: List<Quad>): Float? {
            var e = 0f
            var n = 0
            for (q in quads) {
                val ce = cardError(v, q) ?: continue
                e += kotlin.math.min(ce, 4f) // robust: zwei Karten als eine zählen höchstens 4
                n++
            }
            return if (n >= 2) e / n else null
        }

        /**
         * Feinabgleich von Neigung und seitlicher Neigung anhand der gefundenen Karten: die Lage,
         * bei der die Karten auf dem Tisch am besten rechteckig und im richtigen Seitenverhältnis
         * sind. Gesucht wird im ganzen erlaubten Bereich (bis [MIN_PITCH] flach und ±[MAX_ROLL] seitlich).
         * Gibt die bisherige Lage zurück, wenn zu wenig Karten da sind.
         */
        fun calibrate(v: TableView, quads: List<Quad>, pitchRange: Float = 18f, sensorRoll: Float = v.rollDeg): TableView {
            if (quads.size < 2) return v
            fun cost(p: Float, r: Float): Float {
                val e = meanError(v.withAngles(p, r), quads) ?: return Float.MAX_VALUE
                // leichte Vorliebe für die bisherige Lage (Sensor), damit es nicht springt
                return e + abs(p - v.pitchDeg) * 0.004f + abs(r - sensorRoll) * 0.002f
            }
            var bp = v.pitchDeg
            var br = v.rollDeg
            var be = cost(bp, br)
            // grob: Neigung in 1°-Schritten, seitlich in 2,5°-Schritten über den ganzen Bereich
            var p = max(MIN_PITCH, v.pitchDeg - pitchRange)
            while (p <= kotlin.math.min(90f, v.pitchDeg + pitchRange)) {
                var r = -MAX_ROLL
                while (r <= MAX_ROLL) {
                    val e = cost(p, r)
                    if (e < be) {
                        be = e
                        bp = p
                        br = r
                    }
                    r += 2.5f
                }
                p += 1f
            }
            // fein: ±1,25° in 0,25°-Schritten
            val p0 = bp
            val r0 = br
            var dp = -1.25f
            while (dp <= 1.25f) {
                var dr = -1.25f
                while (dr <= 1.25f) {
                    val pp = (p0 + dp).coerceIn(MIN_PITCH, 90f)
                    val rr = (r0 + dr).coerceIn(-MAX_ROLL, MAX_ROLL)
                    val e = cost(pp, rr)
                    if (e < be) {
                        be = e
                        bp = pp
                        br = rr
                    }
                    dr += 0.25f
                }
                dp += 0.25f
            }
            return v.withAngles(bp, br)
        }

        /** Nur die Neigung (für Aufrufer, die keine seitliche Neigung brauchen). */
        fun calibratePitch(v: TableView, quads: List<Quad>, range: Float = 14f): Float = calibrate(v, quads, range).pitchDeg
    }
}
