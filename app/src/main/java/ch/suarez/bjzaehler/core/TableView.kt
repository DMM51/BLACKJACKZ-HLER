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
 */
class TableView(val pitchDeg: Float, val focal: Float, val cx: Float, val cy: Float) {
    private val st = sin(Math.toRadians(pitchDeg.toDouble())).toFloat()
    private val ct = cos(Math.toRadians(pitchDeg.toDouble())).toFloat()

    fun toTable(x: Float, y: Float): Pt? {
        val a = (x - cx) / focal
        val b = (y - cy) / focal
        val den = b * ct + st
        if (den <= 0.03f) return null // über dem Horizont
        return Pt(a / den, (ct - b * st) / den)
    }

    fun toTable(p: Pt): Pt? = toTable(p.x, p.y)

    fun toImage(X: Float, Y: Float): Pt? {
        val zc = Y * ct + st
        if (zc <= 1e-3f) return null
        return Pt(cx + focal * X / zc, cy + focal * (-Y * st + ct) / zc)
    }

    fun withPitch(p: Float) = TableView(p, focal, cx, cy)

    /** Bildzeile des Horizonts (darüber ist kein Tisch); negativ = Horizont über dem Bild. */
    fun horizonY(): Float = cy - focal * (st / ct.coerceAtLeast(1e-4f))

    companion object {
        /** Typische Brennweite eines Hauptobjektivs (ca. 70° Bildwinkel horizontal). */
        fun defaultFocal(imgW: Int, imgH: Int): Float = max(imgW, imgH) * 0.72f

        fun of(imgW: Int, imgH: Int, pitchDeg: Float, focal: Float = defaultFocal(imgW, imgH)) =
            TableView(pitchDeg.coerceIn(12f, 90f), focal, imgW / 2f, imgH / 2f)

        /**
         * Seitenlängen eines Vierecks auf dem Tisch: (Mittel Seite 0/2, Mittel Seite 1/3), oder null.
         */
        fun sides(v: TableView, q: Quad): Pair<Float, Float>? {
            val t = q.p.map { v.toTable(it) ?: return null }
            fun len(i: Int) = t[i].dist(t[(i + 1) % 4])
            return (len(0) + len(2)) / 2f to (len(1) + len(3)) / 2f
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

        /**
         * Feinabgleich der Neigung anhand der gefundenen Karten: Die Neigung, bei der die Karten
         * auf dem Tisch am besten rechteckig und im richtigen Seitenverhältnis sind.
         * Gibt die bisherige Neigung zurück, wenn zu wenig Karten da sind.
         */
        fun calibratePitch(v: TableView, quads: List<Quad>, range: Float = 14f): Float {
            if (quads.size < 2) return v.pitchDeg
            var best = v.pitchDeg
            var bestE = Float.MAX_VALUE
            var p = max(12f, v.pitchDeg - range)
            while (p <= kotlin.math.min(90f, v.pitchDeg + range)) {
                val vv = v.withPitch(p)
                // Robuste Summe: jede Karte trägt höchstens 4 bei (Ausreisser, z. B. zwei Karten als eine)
                var e = 0f
                var n = 0
                for (q in quads) {
                    val ce = cardError(vv, q) ?: continue
                    e += kotlin.math.min(ce, 4f)
                    n++
                }
                if (n >= 2) {
                    e /= n
                    // leichte Vorliebe für den Sensorwert
                    e += abs(p - v.pitchDeg) * 0.004f
                    if (e < bestE) {
                        bestE = e
                        best = p
                    }
                }
                p += 1f
            }
            return best
        }
    }
}
