package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import ch.suarez.bjzaehler.core.HandTip
import ch.suarez.bjzaehler.core.Move
import ch.suarez.bjzaehler.core.Outcome
import ch.suarez.bjzaehler.core.PlayGame
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.Readout
import ch.suarez.bjzaehler.core.Target
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Blackjack-Tisch für den Spielmodus: Dealer oben an der geraden Kante, die Plätze auf dem Bogen
 * (Platz 1 = links vom Dealer = rechts im Bild, wie im Casino). Pro Hand die Karten und der Tipp.
 * Antippen = Platz/Dealer auswählen, lange drücken = Platz frei/besetzt.
 */
class PlayTableView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var game: PlayGame? = null
    var tipsOnly = true
    var english = false
    var onSelect: ((Target) -> Unit)? = null
    var onSeatLongPress: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density

    // Geometrie (wird bei jedem Zeichnen neu berechnet)
    private var cx = 0f
    private var edgeY = 0f
    private var rx = 0f
    private var ry = 0f
    private var cw = 0f
    private var ch = 0f
    private var spotR = 0f
    private val spots = ArrayList<PointF>()
    private val dirs = ArrayList<PointF>()

    // Trefferflächen aus dem letzten Zeichnen
    private class Hit(val target: Target, val rect: RectF)

    private val hits = ArrayList<Hit>()
    private val dealerHit = RectF()

    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }
    private fun stroke(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c
        style = Paint.Style.STROKE
        strokeWidth = w * d
    }

    private val bgPaint = fill(Color.rgb(14, 26, 20))
    private val feltPaint = fill(Color.rgb(16, 96, 58))
    private val railPaint = stroke(Color.rgb(92, 58, 30), 9f)
    private val railEdge = stroke(Color.rgb(150, 105, 60), 1.5f)
    private val linePaint = stroke(Color.argb(110, 240, 210, 140), 1.2f)
    private val printPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 240, 210, 140)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        letterSpacing = 0.12f
    }
    private val spotFill = fill(Color.argb(70, 0, 0, 0))
    private val spotLine = stroke(Color.argb(170, 240, 210, 140), 1.5f)
    private val spotOff = stroke(Color.argb(90, 240, 240, 240), 1.2f).apply {
        pathEffect = DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
    }
    private val spotText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 245, 230, 190)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val cardFill = fill(Color.rgb(250, 250, 248))
    private val cardLine = stroke(Color.rgb(120, 120, 120), 1f)
    private val cardShadow = fill(Color.argb(70, 0, 0, 0))
    private val rankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(25, 25, 25)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(25, 25, 25)
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private val selPaint = stroke(Color.rgb(255, 205, 70), 3f)
    private val selGlow = stroke(Color.argb(90, 255, 205, 70), 9f)
    private val placeholder = stroke(Color.rgb(255, 205, 70), 2f).apply {
        pathEffect = DashPathEffect(floatArrayOf(6f * d, 4f * d), 0f)
    }
    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 205, 70)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val chipPaint = fill(Color.BLACK)
    private val chipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val smallText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val smallBg = fill(Color.argb(170, 0, 0, 0))

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                targetAt(e.x, e.y)?.let { onSelect?.invoke(it) }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val t = targetAt(e.x, e.y) ?: return
                if (!t.isDealer) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onSeatLongPress?.invoke(t.seat)
                }
            }
        },
    )

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        return true
    }

    // ------------------------------------------------------------------ Geometrie

    private fun layoutTable(w: Float, h: Float, seats: Int) {
        val pad = 6f * d
        cx = w / 2f
        rx = w / 2f - pad
        ry = min(h - 2 * pad, rx * 1.3f)
        edgeY = h - pad - ry
        spots.clear()
        dirs.clear()
        val f = 0.84f
        for (i in 0 until seats) {
            // Platz 1 rechts (links vom Dealer), dann im Uhrzeigersinn nach links
            val deg = if (seats == 1) 90.0 else 16.0 + (164.0 - 16.0) * i / (seats - 1)
            val a = Math.toRadians(deg)
            val p = PointF(cx + f * rx * cos(a).toFloat(), edgeY + f * ry * sin(a).toFloat())
            spots += p
            val vx = cx - p.x
            val vy = (edgeY + 0.1f * ry) - p.y
            val n = hypot(vx, vy).coerceAtLeast(1f)
            dirs += PointF(vx / n, vy / n)
        }
        val spacing = if (seats > 1) hypot(spots[1].x - spots[0].x, spots[1].y - spots[0].y) else rx
        cw = (spacing * 0.42f).coerceIn(24f * d, 46f * d).coerceAtMost(ry * 0.17f).coerceAtLeast(20f * d)
        ch = cw * 1.4f
        spotR = cw * 0.42f
    }

    // ------------------------------------------------------------------ Zeichnen

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = game ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        layoutTable(w, h, g.seats)
        hits.clear()
        dealerHit.setEmpty()

        drawFelt(canvas, w)
        val tips = g.tips()

        // Dealer
        drawDealer(canvas, g)

        // Plätze
        for (s in 0 until g.seats) drawSeat(canvas, g, s, tips.filter { it.target.seat == s })
    }

    private fun drawFelt(canvas: Canvas, w: Float) {
        val top = 6f * d
        val path = Path().apply {
            moveTo(cx - rx, top)
            lineTo(cx + rx, top)
            lineTo(cx + rx, edgeY)
            arcTo(RectF(cx - rx, edgeY - ry, cx + rx, edgeY + ry), 0f, 180f)
            close()
        }
        feltPaint.shader = RadialGradient(
            cx, edgeY + ry * 0.35f, max(rx, ry) * 1.1f,
            Color.rgb(22, 118, 72), Color.rgb(10, 70, 42), Shader.TileMode.CLAMP,
        )
        canvas.drawPath(path, feltPaint)
        canvas.drawPath(path, railPaint)
        canvas.drawPath(path, railEdge)

        // Dealer-Kante (Jetonablage angedeutet)
        val trayW = min(rx * 0.9f, 180f * d)
        val tray = RectF(cx - trayW / 2, top, cx + trayW / 2, top + 9f * d)
        val trayPaint = fill(Color.rgb(40, 40, 40)).apply {
            shader = LinearGradient(0f, tray.top, 0f, tray.bottom, Color.rgb(70, 70, 70), Color.rgb(25, 25, 25), Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(tray, 3f * d, 3f * d, trayPaint)
        val chipColors = intArrayOf(Color.rgb(200, 40, 40), Color.rgb(30, 90, 200), Color.rgb(30, 150, 70), Color.rgb(20, 20, 20), Color.rgb(230, 230, 230))
        val nChips = 10
        for (i in 0 until nChips) {
            val x = tray.left + (i + 0.5f) * tray.width() / nChips
            canvas.drawCircle(x, tray.centerY(), 3.2f * d, fill(chipColors[i % chipColors.size]))
        }

        // Aufdruck auf dem Filz
        val arcPath = Path().apply {
            val f = 0.5f
            arcTo(RectF(cx - f * rx, edgeY - f * ry, cx + f * rx, edgeY + f * ry), 155f, -130f)
        }
        printPaint.textSize = (11f * d).coerceAtMost(cw * 0.34f)
        canvas.drawTextOnPath(if (english) "BLACKJACK PAYS 3 TO 2" else "BLACKJACK ZAHLT 3 ZU 2", arcPath, 0f, 0f, printPaint)
        val arc2 = Path().apply {
            val f = 0.62f
            arcTo(RectF(cx - f * rx, edgeY - f * ry, cx + f * rx, edgeY + f * ry), 150f, -120f)
        }
        canvas.drawPath(arc2, linePaint)
        canvas.drawTextOnPath(
            if (english) "INSURANCE PAYS 2 TO 1" else "VERSICHERUNG ZAHLT 2 ZU 1",
            arc2, 0f, printPaint.textSize * 1.25f, printPaint,
        )
    }

    private fun drawCard(canvas: Canvas, r: RectF, rank: Rank) {
        val rad = r.width() * 0.12f
        canvas.drawRoundRect(RectF(r.left + 1.5f * d, r.top + 2f * d, r.right + 1.5f * d, r.bottom + 2f * d), rad, rad, cardShadow)
        canvas.drawRoundRect(r, rad, rad, cardFill)
        canvas.drawRoundRect(r, rad, rad, cardLine)
        val label = when (rank.valueClass) {
            Rank.TEN -> "10"
            Rank.ACE -> "A"
            else -> rank.label
        }
        cornerPaint.textSize = r.width() * 0.26f
        canvas.drawText(label, r.left + r.width() * 0.09f, r.top + cornerPaint.textSize * 1.0f, cornerPaint)
        rankPaint.textSize = r.width() * (if (label.length > 1) 0.46f else 0.56f)
        canvas.drawText(label, r.centerX(), r.centerY() + rankPaint.textSize * 0.36f + r.height() * 0.06f, rankPaint)
    }

    private fun drawPlaceholder(canvas: Canvas, r: RectF) {
        val rad = r.width() * 0.12f
        canvas.drawRoundRect(r, rad, rad, placeholder)
        plusPaint.textSize = r.width() * 0.6f
        canvas.drawText("+", r.centerX(), r.centerY() + plusPaint.textSize * 0.35f, plusPaint)
    }

    private fun drawSelection(canvas: Canvas, r: RectF) {
        val e = RectF(r.left - 4f * d, r.top - 4f * d, r.right + 4f * d, r.bottom + 4f * d)
        canvas.drawRoundRect(e, 8f * d, 8f * d, selGlow)
        canvas.drawRoundRect(e, 8f * d, 8f * d, selPaint)
    }

    /** Farbiges Schild mit einem Wort; liefert die Fläche zurück. */
    private fun drawChip(canvas: Canvas, x: Float, y: Float, text: String, bg: Int, dark: Boolean, size: Float): RectF {
        chipText.textSize = size
        chipText.color = if (dark) Color.rgb(20, 20, 20) else Color.WHITE
        val tw = chipText.measureText(text)
        val hw = tw / 2f + size * 0.55f
        val hh = size * 0.78f
        val left = (x - hw).coerceIn(2f * d, max(2f * d, width - 2f * d - 2 * hw))
        val r = RectF(left, y - hh, left + 2 * hw, y + hh)
        chipPaint.color = bg
        canvas.drawRoundRect(r, hh, hh, chipPaint)
        canvas.drawText(text, r.centerX(), y + size * 0.36f, chipText)
        return r
    }

    private fun drawSmall(canvas: Canvas, x: Float, y: Float, text: String, size: Float) {
        smallText.textSize = size
        val tw = smallText.measureText(text)
        val r = RectF(x - tw / 2 - size * 0.4f, y - size * 0.7f, x + tw / 2 + size * 0.4f, y + size * 0.6f)
        canvas.drawRoundRect(r, size * 0.5f, size * 0.5f, smallBg)
        canvas.drawText(text, x, y + size * 0.32f, smallText)
    }

    private fun drawDealer(canvas: Canvas, g: PlayGame) {
        val dw = cw * 1.08f
        val dh = dw * 1.4f
        val top = 6f * d + 13f * d
        val labelY = top + 9f * d
        printPaint.textSize = 11f * d
        canvas.drawText("DEALER", cx, labelY, printPaint)
        val cardsTop = labelY + 7f * d
        val n = g.dealer.size
        val step = dw * 0.62f
        val slots = if (g.target.isDealer) n + 1 else max(n, 1)
        val totalW = dw + step * (slots - 1)
        val x0 = cx - totalW / 2f
        val area = RectF(x0, cardsTop, x0 + totalW, cardsTop + dh)
        for ((i, r) in g.dealer.withIndex()) {
            drawCard(canvas, RectF(x0 + i * step, cardsTop, x0 + i * step + dw, cardsTop + dh), r)
        }
        if (g.target.isDealer) {
            drawPlaceholder(canvas, RectF(x0 + n * step, cardsTop, x0 + n * step + dw, cardsTop + dh))
            drawSelection(canvas, area)
        } else if (n == 0) {
            val r = RectF(cx - dw / 2, cardsTop, cx + dw / 2, cardsTop + dh)
            canvas.drawRoundRect(r, dw * 0.12f, dw * 0.12f, spotOff)
        }
        dealerHit.set(area.left - cw, 0f, area.right + cw, area.bottom + 6f * d)

        // Wert, Zug des Dealers, Versicherung
        val size = (cw * 0.36f).coerceIn(11f * d, 15f * d)
        var y = area.bottom + size * 1.25f
        if (n > 0) {
            val v = g.dealerValue
            val mv = g.dealerMove
            val word = when (mv) {
                Move.HIT -> if (english) "HITS" else "ZIEHT"
                Move.STAND -> if (english) "STANDS" else "STEHT"
                Move.BUST -> if (english) "BUST" else "ÜBERKAUFT"
                Move.BLACKJACK -> "BLACKJACK"
                else -> null
            }
            val text = if (word != null) "${v.total} · $word" else Readout.handValue(v)
            val col = when (mv) {
                Move.HIT -> Color.rgb(100, 190, 245)
                Move.STAND -> Color.rgb(214, 72, 72)
                Move.BUST -> Color.rgb(110, 110, 110)
                Move.BLACKJACK -> Color.rgb(60, 170, 90)
                else -> Color.argb(210, 30, 30, 30)
            }
            drawChip(canvas, cx, y, text, col, mv == Move.HIT, size)
            y += size * 1.9f
        }
        val ins = g.insurance
        if (ins != null) {
            val text = when {
                ins -> if (english) "INSURANCE ✓" else "VERSICHERUNG ✓"
                else -> if (english) "NO INSURANCE" else "KEINE VERSICHERUNG"
            }
            drawChip(canvas, cx, y, text, if (ins) Color.rgb(30, 160, 160) else Color.argb(210, 60, 60, 60), false, size * 0.9f)
        }
    }

    private fun handRects(anchor: PointF, n: Int, scale: Float, maxStack: Float): List<RectF> {
        val w = cw * scale
        val hgt = ch * scale
        var ox = w * 0.36f
        var oy = hgt * 0.17f
        if (n > 1) {
            val k = min(1f, maxStack / (ox * (n - 1)))
            ox *= k
            oy *= k
        }
        return (0 until n).map { i ->
            val x = anchor.x + i * ox
            val y = anchor.y - i * oy
            RectF(x - w / 2, y - hgt / 2, x + w / 2, y + hgt / 2)
        }
    }

    private fun drawSeat(canvas: Canvas, g: PlayGame, s: Int, tips: List<HandTip>) {
        val spot = spots[s]
        val dir = dirs[s]
        val on = g.isActive(s)
        val hands = g.hands(s)
        val m = hands.size
        val scale = when {
            m >= 3 -> 0.72f
            m == 2 -> 0.85f
            else -> 1f
        }
        val size = (cw * 0.36f).coerceIn(11f * d, 15f * d)

        // Platz-Kreis mit Nummer
        canvas.drawCircle(spot.x, spot.y, spotR, spotFill)
        canvas.drawCircle(spot.x, spot.y, spotR, if (on) spotLine else spotOff)
        spotText.textSize = spotR * 1.05f
        spotText.alpha = if (on) 230 else 110
        canvas.drawText("${s + 1}", spot.x, spot.y + spotText.textSize * 0.36f, spotText)
        val spotRect = RectF(spot.x - spotR, spot.y - spotR, spot.x + spotR, spot.y + spotR)
        if (!on) {
            drawSmall(canvas, spot.x, spot.y + spotR + 9f * d, if (english) "free" else "frei", 10f * d)
            hits += Hit(Target(s, 0), spotRect)
            return
        }

        // Hände
        val perp = PointF(-dir.y, dir.x)
        val base = PointF(
            spot.x + dir.x * (spotR + 4f * d + ch * scale * 0.55f),
            spot.y + dir.y * (spotR + 4f * d + ch * scale * 0.55f),
        )
        val sel = g.target
        for ((hi, hand) in hands.withIndex()) {
            val off = (hi - (m - 1) / 2f) * cw * scale * 1.2f
            val anchor = PointF(base.x + perp.x * off, base.y + perp.y * off)
            val isSel = !sel.isDealer && sel.seat == s && sel.hand == hi
            val n = hand.cards.size + if (isSel) 1 else 0
            val rects = handRects(anchor, max(n, 1), scale, cw * 1.6f)
            for ((i, r) in hand.cards.withIndex()) drawCard(canvas, rects[i], r)
            val area = RectF(rects.first())
            for (r in rects) area.union(r)
            if (isSel) {
                drawPlaceholder(canvas, rects.last())
                drawSelection(canvas, area)
            }
            hits += Hit(Target(s, hi), RectF(area).apply { union(spotRect) })

            val tip = tips.firstOrNull { it.target.hand == hi } ?: continue
            // über den Karten: Versicherung und (wenn gewünscht) Handwert
            var yTop = area.top - 3f * d
            if (!tipsOnly) {
                drawSmall(canvas, area.centerX(), yTop - 7f * d, Readout.handValue(tip.value), 11f * d)
                yTop -= 16f * d
            }
            if (tip.insurance == true) {
                drawChip(canvas, area.centerX(), yTop - size * 0.8f, if (english) "INSURANCE" else "VERSICHERUNG", Color.rgb(30, 160, 160), false, size * 0.82f)
            }
            // Tipp bzw. Ergebnis: bei einer Hand unter dem Platz-Kreis, bei geteilten Händen unter der Hand
            val (cxChip, cyChip) = if (m == 1) {
                (spot.x - dir.x * (spotR + size * 1.05f)) to (spot.y - dir.y * (spotR + size * 1.05f))
            } else {
                area.centerX() to (area.bottom + size * 1.05f)
            }
            val chipSize = if (m == 1) size else size * 0.85f
            val oc = tip.outcome
            val a = tip.advice
            when {
                oc != null -> {
                    val (bg, dark) = outcomeColor(oc)
                    drawChip(canvas, cxChip, cyChip, oc.word(english).uppercase(), bg, dark, chipSize)
                }
                a != null -> {
                    val word = a.move.word(english).uppercase() + if (!tipsOnly && a.deviation) " ·TC" else ""
                    val (bg, dark) = moveColor(a.move)
                    drawChip(canvas, cxChip, cyChip, word, bg, dark, chipSize)
                }
            }
        }
    }

    private fun moveColor(m: Move): Pair<Int, Boolean> = when (m) {
        Move.HIT -> Color.rgb(100, 190, 245) to true
        Move.STAND -> Color.rgb(214, 72, 72) to false
        Move.DOUBLE -> Color.rgb(255, 205, 70) to true
        Move.SPLIT -> Color.rgb(160, 90, 200) to false
        Move.BLACKJACK -> Color.rgb(60, 170, 90) to false
        Move.BUST -> Color.rgb(110, 110, 110) to false
    }

    private fun outcomeColor(o: Outcome): Pair<Int, Boolean> = when (o) {
        Outcome.BLACKJACK -> Color.rgb(230, 180, 80) to true
        Outcome.WIN -> Color.rgb(76, 208, 125) to true
        Outcome.PUSH -> Color.rgb(160, 160, 160) to true
        Outcome.LOSE -> Color.rgb(120, 40, 40) to false
    }

    // ------------------------------------------------------------------ Antippen

    private fun targetAt(x: Float, y: Float): Target? {
        if (game == null) return null
        if (dealerHit.contains(x, y)) return Target.Dealer
        var best: Target? = null
        var bestD = Float.MAX_VALUE
        for (h in hits) {
            val dx = max(0f, max(h.rect.left - x, x - h.rect.right))
            val dy = max(0f, max(h.rect.top - y, y - h.rect.bottom))
            val dd = hypot(dx, dy)
            if (dd < bestD) {
                bestD = dd
                best = h.target
            }
        }
        if (best == null || bestD > cw * 2.5f) {
            // weit weg von allen Plätzen: oben = Dealer
            return if (y < edgeY + ry * 0.3f) Target.Dealer else best
        }
        return best
    }
}
