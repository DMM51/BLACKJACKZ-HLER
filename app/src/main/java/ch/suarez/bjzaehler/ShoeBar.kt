package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Shoe als Balken: wie viel schon ausgeteilt ist, wo die Schneidkarte steckt und wie viele
 * Karten es noch bis dahin sind. Ist sie erreicht: rot, "neu mischen".
 */
class ShoeBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var dealt = 0
    private var total = 312
    private var cut = 208

    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(32, 44, 38) }
    private val fillOk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 110, 76) }
    private val fillCut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 50, 50) }
    private val cutLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 205, 70)
        strokeWidth = 3f * d
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * d
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    fun set(dealt: Int, total: Int, cut: Int) {
        this.dealt = dealt
        this.total = total.coerceAtLeast(1)
        this.cut = cut
        contentDescription = label()
        invalidate()
    }

    private fun label(): String {
        val left = cut - dealt
        return when {
            left <= 0 -> "Schneidkarte da – neu mischen"
            else -> "Schneidkarte in $left Karten"
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        canvas.drawRoundRect(RectF(0f, 0f, w, h), r, r, bg)
        val f = (dealt.toFloat() / total).coerceIn(0f, 1f)
        if (f > 0f) canvas.drawRoundRect(RectF(0f, 0f, (w * f).coerceAtLeast(h), h), r, r, if (dealt >= cut) fillCut else fillOk)
        val cx = w * (cut.toFloat() / total).coerceIn(0f, 1f)
        canvas.drawLine(cx, 0f, cx, h, cutLine)
        canvas.drawText(label(), w / 2f, h / 2f + text.textSize * 0.36f, text)
    }
}
