package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import ch.suarez.bjzaehler.core.Box
import ch.suarez.bjzaehler.core.SeatPoint
import kotlin.math.max

/**
 * Zeichnet über das Kamerabild: Dealer-Linie, erkannte Karten (grün = gezählt,
 * gelb = wird noch geprüft) und die Hand-Werte mit Vorschlag.
 * Bildkoordinaten werden wie bei PreviewView (FILL_CENTER) auf die View umgerechnet.
 */
class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    class Mark(val box: Box, val text: String, val confirmed: Boolean)
    class Label(val x: Float, val y: Float, val text: String, val highlight: Boolean)

    private val density = resources.displayMetrics.density

    private val boxConfirmed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.rgb(76, 208, 125)
    }
    private val boxPending = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.rgb(255, 210, 80)
    }
    private val markText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * density
        color = Color.WHITE
        isFakeBoldText = true
    }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        color = Color.WHITE
        isFakeBoldText = true
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 0, 0) }
    private val labelBgHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 150, 110, 20) }
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.argb(200, 230, 180, 80)
        pathEffect = DashPathEffect(floatArrayOf(14f * density, 8f * density), 0f)
    }
    private val zoneText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
        color = Color.argb(230, 230, 180, 80)
        isFakeBoldText = true
    }

    private var imgW = 0
    private var imgH = 0
    private var dealerZone = 0.4f
    private var marks: List<Mark> = emptyList()
    private var labels: List<Label> = emptyList()
    private var raw: List<Mark> = emptyList()
    private var seatPoints: List<SeatPoint> = emptyList()
    private var mySeat = 0
    private val seatText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
        color = Color.BLACK
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val seatDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 230, 180, 80) }
    private val seatDotMine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(76, 208, 125) }

    private val rawBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(170, 200, 200, 200)
    }
    private val rawText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * density
        color = Color.argb(220, 220, 220, 220)
    }

    fun show(
        imgW: Int,
        imgH: Int,
        dealerZone: Float,
        marks: List<Mark>,
        labels: List<Label>,
        raw: List<Mark> = emptyList(),
        seatPoints: List<SeatPoint> = emptyList(),
        mySeat: Int = 0,
    ) {
        this.seatPoints = seatPoints
        this.mySeat = mySeat
        this.imgW = imgW
        this.imgH = imgH
        this.dealerZone = dealerZone
        this.marks = marks
        this.labels = labels
        this.raw = raw
        invalidate()
    }

    private fun mapping(): Triple<Float, Float, Float>? {
        if (imgW == 0 || imgH == 0 || width == 0 || height == 0) return null
        val scale = max(width.toFloat() / imgW, height.toFloat() / imgH)
        return Triple(scale, (width - imgW * scale) / 2f, (height - imgH * scale) / 2f)
    }

    /** Bildgrösse (Breite, Höhe) des letzten Kamerabilds. */
    fun imageSize(): Pair<Int, Int>? = if (imgW == 0 || imgH == 0) null else imgW to imgH

    /** Rechnet Bildpixel in View-Koordinaten um. */
    fun imageToView(x: Float, y: Float): Pair<Float, Float>? {
        val (scale, dx, dy) = mapping() ?: return null
        return (x * scale + dx) to (y * scale + dy)
    }

    /** Rechnet einen Tipp auf die View in Bildpixel um. */
    fun viewToImage(x: Float, y: Float): Pair<Float, Float>? {
        val (scale, dx, dy) = mapping() ?: return null
        return ((x - dx) / scale) to ((y - dy) / scale)
    }

    private var bandTop = -1f
    private var bandBottom = -1f
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(110, 255, 255, 255)
    }

    /** Erkennungsbereich (oben/unten, Anteil der Bildhöhe) als dünne Linien anzeigen. */
    fun setBand(top: Float, bottom: Float) {
        bandTop = top
        bandBottom = bottom
        invalidate()
    }

    fun clear() {
        marks = emptyList()
        labels = emptyList()
        raw = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (scale, dx, dy) = mapping() ?: return
        fun mx(x: Float) = x * scale + dx
        fun my(y: Float) = y * scale + dy

        // Erkennungsbereich
        if (bandTop >= 0f) {
            canvas.drawLine(0f, my(bandTop * imgH), width.toFloat(), my(bandTop * imgH), bandPaint)
            canvas.drawLine(0f, my(bandBottom * imgH), width.toFloat(), my(bandBottom * imgH), bandPaint)
        }

        // Dealer-Zone
        val zy = my(dealerZone * imgH)
        canvas.drawLine(0f, zy, width.toFloat(), zy, zonePaint)
        canvas.drawText("DEALER", 10f * density, zy - 6f * density, zoneText)

        // Spielerplätze als kleine nummerierte Punkte (Platz 1 = links)
        val dotR = 11f * density
        for ((i, p) in seatPoints.withIndex()) {
            val px = mx(p.x * imgW)
            val py = my(p.y * imgH)
            canvas.drawCircle(px, py, dotR, if (mySeat == i + 1) seatDotMine else seatDot)
            canvas.drawText("${i + 1}", px, py + seatText.textSize * 0.36f, seatText)
        }

        val r = RectF()

        // Gelesener Text (Debug, grau)
        for (m in raw) {
            r.set(mx(m.box.left), my(m.box.top), mx(m.box.right), my(m.box.bottom))
            canvas.drawRect(r, rawBox)
            if (m.text.isNotEmpty()) canvas.drawText(m.text, r.left, r.bottom + rawText.textSize, rawText)
        }

        // Erkannte Karten
        for (m in marks) {
            r.set(mx(m.box.left), my(m.box.top), mx(m.box.right), my(m.box.bottom))
            r.inset(-4f * density, -4f * density)
            canvas.drawRect(r, if (m.confirmed) boxConfirmed else boxPending)
            canvas.drawText(m.text, r.right + 3f * density, r.top + markText.textSize, markText)
        }

        // Hand-Labels
        val pad = 5f * density
        for (l in labels) {
            val tw = labelText.measureText(l.text)
            val x = mx(l.x).coerceIn(0f, max(0f, width - tw - 2 * pad))
            val y = (my(l.y) - 4f * density).coerceAtLeast(labelText.textSize + 2 * pad)
            r.set(x, y - labelText.textSize - pad, x + tw + 2 * pad, y + pad)
            canvas.drawRoundRect(r, 6f * density, 6f * density, if (l.highlight) labelBgHi else labelBg)
            canvas.drawText(l.text, x + pad, y - 2f * density, labelText)
        }
    }
}
