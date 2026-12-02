package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import ch.suarez.bjzaehler.core.Pt
import ch.suarez.bjzaehler.core.Quad
import ch.suarez.bjzaehler.core.TableLayout
import ch.suarez.bjzaehler.core.TableView
import kotlin.math.max
import kotlin.math.min

/**
 * Zeichnet über das Kamerabild: den halbrunden Tisch mit Plätzen, die erkannten Karten
 * (grün = gezählt, gelb = wird geprüft, grau = verdeckt) und pro Platz den Vorschlag.
 * Bildkoordinaten werden wie bei PreviewView (FILL_CENTER) auf die View umgerechnet.
 */
class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** state: 0 = wird geprüft, 1 = gezählt, 2 = verdeckt, 3 = Problem (unklar), 4 = vom Bildschirm-Scan gezählt. dashed = nur aus KI-Ecken. */
    class CardMark(val id: Long, val quad: Quad, val label: String, val state: Int, val dashed: Boolean = false)

    /** Hinweis aus dem Kontrollbild: hier ist eine Karte, die nicht erkannt wurde (antippen = zählen). */
    class HintMark(val at: Pt, val label: String, val size: Float)

    /** Beschriftung an einer Bildposition: kleine Zeile oben, grosses Wort in Farbe. */
    class Chip(val at: Pt, val small: String?, val big: String, val color: Int, val darkText: Boolean)

    class Snapshot(
        val imgW: Int,
        val imgH: Int,
        val view: TableView?,
        val layout: TableLayout?,
        val cards: List<CardMark>,
        val chips: List<Chip>,
        val setup: Boolean,
        val activeSeats: Set<Int>,
        val hints: List<HintMark> = emptyList(),
    )

    private val d = resources.displayMetrics.density
    private var snap: Snapshot? = null

    private val paintCounted = stroke(Color.rgb(76, 208, 125), 2.5f)
    private val paintPending = stroke(Color.rgb(255, 210, 80), 1.5f)
    private val paintDown = stroke(Color.argb(200, 170, 170, 170), 1.5f)
    private val paintProblem = stroke(Color.rgb(255, 70, 70), 3f)
    private val paintScreen = stroke(Color.rgb(70, 170, 255), 3f)
    private val paintHint = stroke(Color.rgb(255, 70, 70), 2f).apply {
        pathEffect = DashPathEffect(floatArrayOf(8f * d, 6f * d), 0f)
    }
    private val dashEffect = DashPathEffect(floatArrayOf(7f * d, 5f * d), 0f)
    private val arcPaint = stroke(Color.argb(120, 255, 255, 255), 1.2f)
    private val arcActive = stroke(Color.argb(210, 230, 180, 80), 2f)
    private val dealerPaint = stroke(Color.argb(170, 230, 180, 80), 1.5f).apply {
        pathEffect = DashPathEffect(floatArrayOf(10f * d, 6f * d), 0f)
    }
    private val setupFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 230, 180, 80) }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 180, 80) }
    private val seatBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
    private val seatText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * d
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 0, 0) }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * d
        isFakeBoldText = true
    }
    private val chipSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * d
        textAlign = Paint.Align.CENTER
    }
    private val chipBig = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 17f * d
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val chipBg = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun stroke(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = w * d
        color = c
        strokeJoin = Paint.Join.ROUND
    }

    fun show(s: Snapshot) {
        snap = s
        invalidate()
    }

    fun clear() {
        val s = snap ?: return
        snap = Snapshot(s.imgW, s.imgH, s.view, s.layout, emptyList(), emptyList(), s.setup, emptySet(), emptyList())
        invalidate()
    }

    /** (Massstab, Versatz x, Versatz y): View = Bild * Massstab + Versatz. */
    fun mapping(): Triple<Float, Float, Float>? {
        val s = snap ?: return null
        if (s.imgW == 0 || s.imgH == 0 || width == 0 || height == 0) return null
        val scale = max(width.toFloat() / s.imgW, height.toFloat() / s.imgH)
        return Triple(scale, (width - s.imgW * scale) / 2f, (height - s.imgH * scale) / 2f)
    }

    fun imageSize(): Pair<Int, Int>? = snap?.let { if (it.imgW == 0) null else it.imgW to it.imgH }

    fun imageToView(x: Float, y: Float): Pair<Float, Float>? {
        val (sc, dx, dy) = mapping() ?: return null
        return (x * sc + dx) to (y * sc + dy)
    }

    fun viewToImage(x: Float, y: Float): Pair<Float, Float>? {
        val (sc, dx, dy) = mapping() ?: return null
        return ((x - dx) / sc) to ((y - dy) / sc)
    }

    /** Karte unter dem Finger (View-Koordinaten), oder null. */
    fun cardAt(x: Float, y: Float): Long? {
        val s = snap ?: return null
        val p = viewToImage(x, y) ?: return null
        val pt = Pt(p.first, p.second)
        return s.cards.firstOrNull { it.quad.expanded(12f).contains(pt) }?.id
    }

    /** Hinweis unter dem Finger (Index), oder null. */
    fun hintAt(x: Float, y: Float): Int? {
        val s = snap ?: return null
        val p = viewToImage(x, y) ?: return null
        val i = s.hints.indexOfFirst { kotlin.math.hypot(it.at.x - p.first, it.at.y - p.second) < it.size * 0.6f }
        return if (i >= 0) i else null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = snap ?: return
        val (sc, dx, dy) = mapping() ?: return
        fun vx(x: Float) = x * sc + dx
        fun vy(y: Float) = y * sc + dy

        val view = s.view
        val lay = s.layout
        if (view != null && lay != null) drawTable(canvas, s, view, lay, sc, dx, dy)

        // Karten
        val path = Path()
        for (c in s.cards) {
            path.reset()
            c.quad.p.forEachIndexed { i, p -> if (i == 0) path.moveTo(vx(p.x), vy(p.y)) else path.lineTo(vx(p.x), vy(p.y)) }
            path.close()
            val paint = when (c.state) {
                1 -> paintCounted
                2 -> paintDown
                3 -> paintProblem
                4 -> paintScreen
                else -> paintPending
            }
            if (c.dashed) {
                val old = paint.pathEffect
                paint.pathEffect = dashEffect
                canvas.drawPath(path, paint)
                paint.pathEffect = old
            } else {
                canvas.drawPath(path, paint)
            }
            // Rang-Etikett an der obersten Ecke
            val top = c.quad.p.minByOrNull { it.y }!!
            val tw = labelText.measureText(c.label)
            val pad = 3f * d
            val lx = vx(top.x) - tw / 2f
            val ly = vy(top.y) - 4f * d
            canvas.drawRoundRect(RectF(lx - pad, ly - labelText.textSize - pad / 2, lx + tw + pad, ly + pad), 4f * d, 4f * d, labelBg)
            canvas.drawText(c.label, lx, ly - 1f * d, labelText)
        }

        // Hinweise aus dem Kontrollbild (nicht erkannte Karten)
        for (hm in s.hints) {
            val r = hm.size * sc * 0.45f
            val cx = vx(hm.at.x)
            val cy = vy(hm.at.y)
            canvas.drawCircle(cx, cy, r, paintHint)
            val tw = labelText.measureText(hm.label)
            canvas.drawRoundRect(RectF(cx - tw / 2 - 3 * d, cy - labelText.textSize / 2 - 3 * d, cx + tw / 2 + 3 * d, cy + labelText.textSize / 2 + 3 * d), 4 * d, 4 * d, labelBg)
            canvas.drawText(hm.label, cx - tw / 2, cy + labelText.textSize * 0.36f, labelText)
        }

        // Vorschläge / Hand-Werte
        for (ch in s.chips) {
            val cx = vx(ch.at.x).coerceIn(50f * d, width - 50f * d)
            var cy = vy(ch.at.y)
            val bw = chipBig.measureText(ch.big) + 16f * d
            val sw = if (ch.small != null) chipSmall.measureText(ch.small) + 12f * d else 0f
            val w = max(bw, sw)
            val h = chipBig.textSize + 12f * d + if (ch.small != null) chipSmall.textSize + 2f * d else 0f
            cy = cy.coerceIn(h + 2f * d, height - 2f * d)
            val r = RectF(cx - w / 2, cy - h, cx + w / 2, cy)
            chipBg.color = ch.color
            canvas.drawRoundRect(r, 8f * d, 8f * d, chipBg)
            val fg = if (ch.darkText) Color.rgb(20, 20, 20) else Color.WHITE
            chipBig.color = fg
            chipSmall.color = fg
            var ty = r.top + 4f * d
            if (ch.small != null) {
                ty += chipSmall.textSize
                canvas.drawText(ch.small, cx, ty, chipSmall)
                ty += 2f * d
            }
            canvas.drawText(ch.big, cx, ty + chipBig.textSize, chipBig)
        }
    }

    private fun drawTable(canvas: Canvas, s: Snapshot, v: TableView, lay: TableLayout, sc: Float, dx: Float, dy: Float) {
        fun img(p: Pt): Pair<Float, Float>? = v.toImage(p.x, p.y)?.let { (it.x * sc + dx) to (it.y * sc + dy) }
        fun arc(r: Float, t0: Float = 0f, t1: Float = 1f, steps: Int = 48): Path? {
            val path = Path()
            var started = false
            for (i in 0..steps) {
                val t = t0 + (t1 - t0) * i / steps
                val q = img(lay.pointAt(t, r)) ?: continue
                if (!started) {
                    path.moveTo(q.first, q.second)
                    started = true
                } else {
                    path.lineTo(q.first, q.second)
                }
            }
            return if (started) path else null
        }
        // Spielerband zwischen Dealer-Zone und etwas ausserhalb des Bogens
        val inner = lay.radius * 0.62f
        val outer = lay.radius * 1.25f

        if (s.setup) {
            // Plätze abwechselnd hinterlegen
            for (i in 0 until lay.seats step 2) {
                val pts = ArrayList<Pair<Float, Float>>()
                for (k in 0..12) img(lay.pointAt((i + k / 12f) / lay.seats, inner))?.let { pts += it }
                for (k in 12 downTo 0) img(lay.pointAt((i + k / 12f) / lay.seats, outer))?.let { pts += it }
                if (pts.size < 3) continue
                val p = Path()
                p.moveTo(pts[0].first, pts[0].second)
                for (q in pts.drop(1)) p.lineTo(q.first, q.second)
                p.close()
                canvas.drawPath(p, setupFill)
            }
        }

        // Dealer-Zone
        run {
            val path = Path()
            var started = false
            for (i in 0..32) {
                val q = img(lay.dealerPointAt(i / 32f)) ?: continue
                if (!started) {
                    path.moveTo(q.first, q.second)
                    started = true
                } else {
                    path.lineTo(q.first, q.second)
                }
            }
            if (started) canvas.drawPath(path, dealerPaint)
        }
        // Platz-Grenzen
        for (i in 1 until lay.seats) {
            val t = i.toFloat() / lay.seats
            val a = img(lay.pointAt(t, inner)) ?: continue
            val b = img(lay.pointAt(t, outer)) ?: continue
            canvas.drawLine(a.first, a.second, b.first, b.second, arcPaint)
        }
        // Aussenbogen pro Platz (aktive Plätze hervorgehoben)
        for (i in 0 until lay.seats) {
            val p = arc(lay.radius * 1.12f, i.toFloat() / lay.seats + 0.01f, (i + 1f) / lay.seats - 0.01f, 12) ?: continue
            canvas.drawPath(p, if (i in s.activeSeats) arcActive else arcPaint)
        }
        // Platznummern
        val rr = 10f * d
        for (i in 0 until lay.seats) {
            val q = img(lay.seatCenter(i, lay.radius * 1.12f)) ?: continue
            val x = q.first.coerceIn(rr, width - rr)
            val y = q.second.coerceIn(rr, height - rr)
            canvas.drawCircle(x, y, rr, seatBg)
            canvas.drawText("${i + 1}", x, y + seatText.textSize * 0.36f, seatText)
        }
        if (s.setup) {
            // Griffe: Dealer-Punkt, Breite (Bogenende), Tiefe (Bogenmitte)
            val names = listOf("Dealer", "Breite", "Tiefe")
            setupHandles(lay).forEachIndexed { i, h ->
                img(h)?.let {
                    canvas.drawCircle(it.first, it.second, 14f * d, handlePaint)
                    val tw = labelText.measureText(names[i])
                    canvas.drawRoundRect(RectF(it.first - tw / 2 - 4 * d, it.second + 16 * d, it.first + tw / 2 + 4 * d, it.second + 20 * d + labelText.textSize), 4 * d, 4 * d, labelBg)
                    canvas.drawText(names[i], it.first - tw / 2, it.second + 17 * d + labelText.textSize, labelText)
                }
            }
            // Anleitung oben
            val hint = "Gelbe Punkte mit dem Finger ziehen"
            val tw = labelText.measureText(hint)
            canvas.drawRoundRect(RectF(width / 2f - tw / 2 - 10 * d, 10 * d, width / 2f + tw / 2 + 10 * d, 18 * d + labelText.textSize + 6 * d), 8 * d, 8 * d, labelBg)
            canvas.drawText(hint, width / 2f - tw / 2, 14 * d + labelText.textSize + 2 * d, labelText)
        }
    }

    companion object {
        /** Griffe zum Einrichten: 0 = Dealer-Punkt, 1 = Breite, 2 = Tiefe (Tisch-Koordinaten). */
        fun setupHandles(lay: TableLayout): List<Pt> = listOf(lay.center, lay.pointAt(0f, lay.radius), lay.pointAt(0.5f, lay.radius))

        fun lighten(c: Int, f: Float): Int = Color.rgb(
            min(255, (Color.red(c) + (255 - Color.red(c)) * f).toInt()),
            min(255, (Color.green(c) + (255 - Color.green(c)) * f).toInt()),
            min(255, (Color.blue(c) + (255 - Color.blue(c)) * f).toInt()),
        )
    }
}
