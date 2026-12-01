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
import ch.suarez.bjzaehler.core.SeatMapper
import kotlin.math.cos
import kotlin.math.sin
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

    private val r0 = RectF()
    private var imgW = 0
    private var imgH = 0
    private var dealerZone = 0.4f
    private var marks: List<Mark> = emptyList()
    private var labels: List<Label> = emptyList()
    private var raw: List<Mark> = emptyList()
    private var seats = 1
    private var mySeat = 0
    private val seatLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14f * density
        color = Color.argb(200, 230, 180, 80)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val seatLabelMine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f * density
        color = Color.rgb(76, 208, 125)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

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
        seats: Int = 1,
        mySeat: Int = 0,
    ) {
        this.seats = seats
        this.mySeat = mySeat
        this.imgW = imgW
        this.imgH = imgH
        this.dealerZone = dealerZone
        this.marks = marks
        this.labels = labels
        this.raw = raw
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
        if (imgW == 0 || imgH == 0) return
        val scale = max(width.toFloat() / imgW, height.toFloat() / imgH)
        val dx = (width - imgW * scale) / 2f
        val dy = (height - imgH * scale) / 2f
        fun mx(x: Float) = x * scale + dx
        fun my(y: Float) = y * scale + dy

        // Dealer-Zone
        val zy = my(dealerZone * imgH)
        canvas.drawLine(0f, zy, width.toFloat(), zy, zonePaint)
        canvas.drawText("DEALER ▲", 10f * density, zy - 6f * density, zoneText)
        canvas.drawText("SPIELER ▼", 10f * density, zy + 16f * density, zoneText)

        // Halbkreis mit Plätzen (wie am Blackjack-Tisch)
        if (seats > 1) {
            val cx = imgW / 2f
            val cyImg = dealerZone * imgH
            val near = imgW * 0.12f
            val far = imgW * 1.2f
            val arcR = imgW * 0.12f
            r0.set(mx(cx - arcR), my(cyImg - arcR), mx(cx + arcR), my(cyImg + arcR))
            canvas.drawArc(r0, 0f, 180f, false, zonePaint)
            for (a in SeatMapper.dividerAngles(seats)) {
                val rad = Math.toRadians(a.toDouble())
                val c = cos(rad).toFloat()
                val sn = sin(rad).toFloat()
                canvas.drawLine(mx(cx + c * near), my(cyImg + sn * near), mx(cx + c * far), my(cyImg + sn * far), zonePaint)
            }
            val labelR = imgW * 0.42f
            for (seat in 0 until seats) {
                val rad = Math.toRadians(SeatMapper.centerAngle(seat, seats).toDouble())
                val lx = mx(cx + cos(rad).toFloat() * labelR)
                val ly = my(cyImg + sin(rad).toFloat() * labelR)
                val mine = mySeat == seat + 1
                canvas.drawText(if (mine) "Platz ${seat + 1} (ich)" else "Platz ${seat + 1}", lx, ly, if (mine) seatLabelMine else seatLabel)
            }
        }

        val r = RectF()

        // Gelesener Text (Debug, grau)
        for (m in raw) {
            r.set(mx(m.box.left), my(m.box.top), mx(m.box.right), my(m.box.bottom))
            canvas.drawRect(r, rawBox)
            canvas.drawText(m.text, r.left, r.bottom + rawText.textSize, rawText)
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
