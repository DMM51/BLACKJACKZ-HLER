package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import ch.suarez.bjzaehler.core.Quad
import kotlin.math.max

/**
 * Über dem Kamerabild: Rahmen um erkannte Karten mit ihrem Wert.
 * Grün = gezählt, gelb = wird noch gelesen, grau = verdeckt.
 */
class CameraOverlay(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    class Mark(val quad: Quad, val label: String, val counted: Boolean, val faceDown: Boolean)

    private var marks: List<Mark> = emptyList()
    private var imgW = 0
    private var imgH = 0
    private val d = resources.displayMetrics.density

    private fun stroke(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * d
    }

    private val green = stroke(Color.rgb(76, 208, 125))
    private val yellow = stroke(Color.rgb(255, 205, 70))
    private val grey = stroke(Color.rgb(150, 150, 150))
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 0, 0, 0) }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * d
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    fun show(m: List<Mark>, w: Int, h: Int) {
        marks = m
        imgW = w
        imgH = h
        postInvalidate()
    }

    /** Bild → Ansicht (die Vorschau füllt die Fläche mittig, wie PreviewView FILL_CENTER). */
    private fun mapping(): Triple<Float, Float, Float>? {
        if (imgW == 0 || imgH == 0 || width == 0 || height == 0) return null
        val scale = max(width.toFloat() / imgW, height.toFloat() / imgH)
        return Triple(scale, (width - imgW * scale) / 2f, (height - imgH * scale) / 2f)
    }

    fun imageToView(x: Float, y: Float): Pair<Float, Float>? {
        val (sc, dx, dy) = mapping() ?: return null
        return (x * sc + dx) to (y * sc + dy)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (sc, dx, dy) = mapping() ?: return
        for (m in marks) {
            val path = Path()
            m.quad.p.forEachIndexed { i, p ->
                val x = p.x * sc + dx
                val y = p.y * sc + dy
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, if (m.faceDown) grey else if (m.counted) green else yellow)
            if (!m.faceDown) {
                val c = m.quad.center
                val x = c.x * sc + dx
                val y = c.y * sc + dy
                val tw = labelText.measureText(m.label) / 2f + 5f * d
                canvas.drawRoundRect(x - tw, y - 11f * d, x + tw, y + 9f * d, 6f * d, 6f * d, labelBg)
                canvas.drawText(m.label, x, y + 4f * d, labelText)
            }
        }
    }
}
