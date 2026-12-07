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
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import ch.suarez.bjzaehler.core.GuideTone
import ch.suarez.bjzaehler.core.HandTip
import ch.suarez.bjzaehler.core.Move
import ch.suarez.bjzaehler.core.Outcome
import ch.suarez.bjzaehler.core.PlayGame
import ch.suarez.bjzaehler.core.PlayGuide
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
    var unitFr = 0 // Grundeinsatz in Franken (0 = in Einheiten)
    var voice = false // Spracheingabe aktiv (Anleitung nennt die Sprachbefehle)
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
    private val linePaint = stroke(Color.argb(70, 240, 210, 140), 1.2f)
    private val printPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 240, 210, 140)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        letterSpacing = 0.12f
    }
    private val spotFill = fill(Color.argb(70, 0, 0, 0))
    private val spotFillOn = fill(Color.argb(80, 230, 180, 80))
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

    // Schilder, deren Tipp sich wegen des Zählstands geändert hat: kurz blinken lassen
    private val pulses = HashMap<Target, Long>()
    private val pulsePaint = stroke(Color.rgb(255, 205, 70), 3f)

    fun pulse(targets: Collection<Target>) {
        if (targets.isEmpty()) return
        val until = android.os.SystemClock.uptimeMillis() + PULSE_MS
        for (t in targets) pulses[t] = until
        postInvalidateOnAnimation()
    }

    private fun glowFor(t: Target, now: Long): Float {
        val until = pulses[t] ?: return 0f
        val left = until - now
        if (left <= 0) {
            pulses.remove(t)
            return 0f
        }
        // dreimal aufleuchten, dann ausblenden
        val phase = (PULSE_MS - left).toFloat() / PULSE_MS
        return (0.5f + 0.5f * cos(phase * 6f * Math.PI.toFloat())) * (1f - phase * 0.5f)
    }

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

    private var spacing = 0f
    private var dealerBottom = 0f

    private fun layoutTable(w: Float, h: Float, seats: Int) {
        val pad = 6f * d
        cx = w / 2f
        rx = w / 2f - pad
        // so tief wie Platz da ist (oben Raum für Dealer und Anleitung), höchstens ein tiefer Bogen
        ry = min(h - 2 * pad - 150f * d - GUIDE_H * d, rx * 1.9f).coerceAtLeast(rx * 0.55f)
        edgeY = h - pad - ry
        spots.clear()
        dirs.clear()
        // Plätze gleichmässig nach Bogenlänge verteilen (Platz 1 rechts = links vom Dealer)
        val f = 0.76f
        val n = 360
        val th0 = Math.toRadians(10.0)
        val th1 = Math.toRadians(170.0)
        val px = FloatArray(n + 1)
        val py = FloatArray(n + 1)
        val len = FloatArray(n + 1)
        for (k in 0..n) {
            val a = th0 + (th1 - th0) * k / n
            px[k] = cx + f * rx * cos(a).toFloat()
            py[k] = edgeY + f * ry * sin(a).toFloat()
            if (k > 0) len[k] = len[k - 1] + hypot(px[k] - px[k - 1], py[k] - py[k - 1])
        }
        val total = len[n]
        var k = 0
        for (i in 0 until seats) {
            val target = total * (i + 0.5f) / seats
            while (k < n && len[k] < target) k++
            val p = PointF(px[k], py[k])
            spots += p
            val vx = cx - p.x
            val vy = (edgeY + 0.1f * ry) - p.y
            val nn = hypot(vx, vy).coerceAtLeast(1f)
            dirs += PointF(vx / nn, vy / nn)
        }
        spacing = total / seats
        cw = (spacing * 0.40f).coerceIn(22f * d, 46f * d).coerceAtMost(ry * 0.17f).coerceAtLeast(20f * d)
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

        drawFelt(canvas)
        drawDealer(canvas, g)
        drawGuide(canvas, g)
        val tips = g.tips()
        // erst alle Karten, dann alle Schilder (damit keine Nachbarkarte ein Schild verdeckt)
        val areas = HashMap<Target, RectF>()
        for (s in 0 until g.seats) drawSeatCards(canvas, g, s, areas)
        for (s in 0 until g.seats) drawSeatTips(canvas, g, s, tips.filter { it.target.seat == s })
    }

    private fun drawFelt(canvas: Canvas) {
        val top = 6f * d
        val path = Path().apply {
            moveTo(cx - rx, top)
            lineTo(cx + rx, top)
            lineTo(cx + rx, edgeY)
            arcTo(RectF(cx - rx, edgeY - ry, cx + rx, edgeY + ry), 0f, 180f)
            close()
        }
        feltPaint.shader = RadialGradient(
            cx, edgeY + ry * 0.2f, max(rx, ry) * 1.2f,
            Color.rgb(22, 118, 72), Color.rgb(10, 70, 42), Shader.TileMode.CLAMP,
        )
        canvas.drawPath(path, feltPaint)
        canvas.drawPath(path, railPaint)
        canvas.drawPath(path, railEdge)

        // Jetonablage des Dealers an der geraden Kante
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
        // Linie, auf der die Spieler-Plätze liegen
        val f = 0.76f
        canvas.drawArc(RectF(cx - f * rx, edgeY - f * ry, cx + f * rx, edgeY + f * ry), 8f, 164f, false, linePaint)
    }

    private val guideStep = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isFakeBoldText = true
        letterSpacing = 0.1f
    }
    private val guideMain = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        isFakeBoldText = true
    }
    private val guideHint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(190, 205, 195) }
    private val guideBg = fill(Color.argb(215, 8, 28, 18))
    private val guideLine = stroke(Color.WHITE, 2f)

    private fun textLayout(text: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxLines)
            .setEllipsize(android.text.TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

    /** Anleitung in der Tischmitte: was der Spieler jetzt tun muss. Darunter (wenn Platz) die Hausregeln. */
    private fun drawGuide(canvas: Canvas, g: PlayGame) {
        val guide = PlayGuide.of(g, english, unitFr, voice)
        val top = dealerBottom + 6f * d
        // Unterkante: oberhalb der Karten der Plätze
        var bottom = Float.MAX_VALUE
        for (i in spots.indices) {
            val reach = spotR + 4f * d + ch * 0.55f
            bottom = min(bottom, spots[i].y + dirs[i].y * reach - ch * 0.75f)
        }
        bottom = max(bottom - 4f * d, top + 52f * d)
        val boxW = min(width - 24f * d, 340f * d)
        val pad = 8f * d
        val tw = (boxW - 2 * pad).toInt().coerceAtLeast(10)

        val toneColor = when (guide.tone) {
            GuideTone.BET_LOW -> Color.rgb(170, 175, 170)
            GuideTone.BET_HIGH -> Color.rgb(76, 208, 125)
            GuideTone.DEAL -> Color.rgb(255, 205, 70)
            GuideTone.INSURANCE_YES -> Color.rgb(40, 190, 190)
            GuideTone.INSURANCE_NO -> Color.rgb(170, 175, 170)
            GuideTone.MOVE -> guide.move?.let { moveColor(it).first } ?: Color.rgb(255, 205, 70)
            GuideTone.DEALER -> Color.rgb(100, 190, 245)
            GuideTone.RESULT -> Color.rgb(230, 180, 80)
        }
        guideStep.color = toneColor
        var mainSize = 17f * d
        var hintSize = 12.5f * d
        var withHint = guide.hint != null
        lateinit var mainL: StaticLayout
        var hintL: StaticLayout? = null
        var total = 0f
        while (true) {
            guideStep.textSize = 11f * d
            guideMain.textSize = mainSize
            guideHint.textSize = hintSize
            mainL = textLayout(guide.main, guideMain, tw, 3)
            hintL = if (withHint) textLayout(guide.hint!!, guideHint, tw, 2) else null
            total = 2 * pad + guideStep.textSize * 1.3f + 3f * d + mainL.height + (hintL?.let { it.height + 4f * d } ?: 0f)
            if (total <= bottom - top) break
            if (mainSize > 13f * d) {
                mainSize -= 1f * d
                hintSize = max(10.5f * d, hintSize - 0.5f * d)
            } else if (withHint) {
                withHint = false
            } else {
                break
            }
        }
        val box = RectF(cx - boxW / 2, top, cx + boxW / 2, top + total)
        canvas.drawRoundRect(box, 12f * d, 12f * d, guideBg)
        guideLine.color = toneColor
        canvas.drawRoundRect(box, 12f * d, 12f * d, guideLine)
        var y = box.top + pad + guideStep.textSize
        guideStep.textAlign = Paint.Align.CENTER
        canvas.drawText(guide.step, cx, y, guideStep)
        y += guideStep.textSize * 0.3f + 3f * d
        canvas.save()
        canvas.translate(box.left + pad, y)
        mainL.draw(canvas)
        canvas.restore()
        y += mainL.height + 4f * d
        hintL?.let {
            canvas.save()
            canvas.translate(box.left + pad, y)
            it.draw(canvas)
            canvas.restore()
        }

        // Hausregeln als Aufdruck, wenn darunter noch Platz ist
        val rules = if (english) "BLACKJACK PAYS 3 TO 2 · DEALER STANDS ON 17" else "BLACKJACK ZAHLT 3 ZU 2 · DEALER STEHT AUF 17"
        printPaint.textSize = 10f * d
        if (bottom - box.bottom > 22f * d && printPaint.measureText(rules) < width - 30f * d) {
            canvas.drawText(rules, cx, box.bottom + 16f * d, printPaint)
        }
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

    /**
     * Farbiges Schild mit einem Wort, oben an [yTop]. Wird die Schrift breiter als [maxW],
     * wird sie verkleinert (nicht kleiner als 9 dp). Liefert die Höhe zurück.
     */
    private fun drawChip(canvas: Canvas, x: Float, yTop: Float, text: String, bg: Int, dark: Boolean, size0: Float, maxW: Float = Float.MAX_VALUE, glow: Float = 0f): Float {
        var size = size0
        chipText.textSize = size
        var tw = chipText.measureText(text)
        while (tw + size * 1.1f > maxW && size > 9f * d) {
            size -= 0.5f * d
            chipText.textSize = size
            tw = chipText.measureText(text)
        }
        chipText.color = if (dark) Color.rgb(20, 20, 20) else Color.WHITE
        val hw = tw / 2f + size * 0.55f
        val hh = size * 0.78f
        val left = (x - hw).coerceIn(2f * d, max(2f * d, width - 2f * d - 2 * hw))
        val y = (yTop + hh).coerceAtMost(height - 2f * d - hh)
        val r = RectF(left, y - hh, left + 2 * hw, y + hh)
        chipPaint.color = bg
        canvas.drawRoundRect(r, hh, hh, chipPaint)
        canvas.drawText(text, r.centerX(), y + size * 0.36f, chipText)
        if (glow > 0f) {
            val g = 3.5f * d
            pulsePaint.alpha = (glow * 255).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(RectF(r.left - g, r.top - g, r.right + g, r.bottom + g), hh + g, hh + g, pulsePaint)
        }
        return 2 * hh
    }

    private fun drawDealer(canvas: Canvas, g: PlayGame) {
        val dw = (cw * 1.2f).coerceIn(34f * d, 50f * d)
        val dh = dw * 1.4f
        val labelY = 6f * d + 22f * d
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

        // Wert und Zug des Dealers, Versicherung
        val size = (cw * 0.36f).coerceIn(11f * d, 15f * d)
        var y = area.bottom + 6f * d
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
            y += drawChip(canvas, cx, y, text, col, mv == Move.HIT, size) + 4f * d
        }
        val ins = g.insurance
        if (ins != null) {
            val text = when {
                ins -> if (english) "INSURANCE ✓" else "VERSICHERUNG ✓"
                else -> if (english) "NO INSURANCE" else "KEINE VERSICHERUNG"
            }
            y += drawChip(canvas, cx, y, text, if (ins) Color.rgb(30, 160, 160) else Color.argb(210, 60, 60, 60), false, size * 0.9f) + 4f * d
        }
        dealerBottom = max(y, area.bottom + 6f * d + size * 3.2f)
    }

    private fun handScale(m: Int) = when {
        m >= 3 -> 0.72f
        m == 2 -> 0.85f
        else -> 1f
    }

    private fun handRects(anchor: PointF, n: Int, scale: Float): List<RectF> {
        val w = cw * scale
        val hgt = ch * scale
        var ox = w * 0.30f
        var oy = hgt * 0.20f
        if (n > 1) {
            val k = min(1f, cw * 1.3f / (oy * (n - 1)))
            ox *= k
            oy *= k
        }
        return (0 until n).map { i ->
            val x = anchor.x + i * ox
            val y = anchor.y - i * oy
            RectF(x - w / 2, y - hgt / 2, x + w / 2, y + hgt / 2)
        }
    }

    /** Platz-Kreis, Karten, Auswahl. */
    private fun drawSeatCards(canvas: Canvas, g: PlayGame, s: Int, areas: MutableMap<Target, RectF>) {
        val spot = spots[s]
        val dir = dirs[s]
        val on = g.isActive(s)
        val hands = g.hands(s)
        val m = hands.size
        val scale = handScale(m)

        canvas.drawCircle(spot.x, spot.y, spotR, if (on) spotFillOn else spotFill)
        canvas.drawCircle(spot.x, spot.y, spotR, if (on) spotLine else spotOff)
        spotText.textSize = spotR * 1.05f
        spotText.alpha = if (on) 230 else 110
        canvas.drawText("${s + 1}", spot.x, spot.y + spotText.textSize * 0.36f, spotText)
        val spotRect = RectF(spot.x - spotR, spot.y - spotR, spot.x + spotR, spot.y + spotR)
        if (!on) {
            drawChip(canvas, spot.x, spot.y + spotR + 3f * d, if (english) "free" else "frei", Color.argb(170, 0, 0, 0), false, 10f * d)
            hits += Hit(Target(s, 0), spotRect)
            return
        }

        val perp = PointF(-dir.y, dir.x)
        val reach = spotR + 4f * d + ch * scale * 0.55f
        val base = PointF(spot.x + dir.x * reach, spot.y + dir.y * reach)
        val sel = g.target
        for ((hi, hand) in hands.withIndex()) {
            // Hand 1 (zuerst gespielt) rechts, weitere nach links
            val off = ((m - 1) / 2f - hi) * cw * scale * 1.25f
            val anchor = PointF(base.x + perp.x * off, base.y + perp.y * off)
            val isSel = !sel.isDealer && sel.seat == s && sel.hand == hi
            val n = hand.cards.size + if (isSel) 1 else 0
            val rects = handRects(anchor, max(n, 1), scale)
            for ((i, r) in hand.cards.withIndex()) drawCard(canvas, rects[i], r)
            val area = RectF(rects.first())
            for (r in rects) area.union(r)
            if (isSel) {
                drawPlaceholder(canvas, rects.last())
                drawSelection(canvas, area)
            }
            if (m > 1) {
                smallText.textSize = 10f * d
                canvas.drawText("${hi + 1}", area.centerX(), area.top - 4f * d, smallText)
            }
            areas[Target(s, hi)] = area
            hits += Hit(Target(s, hi), RectF(area).apply { union(spotRect) })
        }
    }

    /** Unter dem Platz-Kreis: pro Hand der Tipp (oder das Ergebnis), darunter ggf. die Versicherung. */
    private fun drawSeatTips(canvas: Canvas, g: PlayGame, s: Int, tips: List<HandTip>) {
        if (!g.isActive(s) || tips.isEmpty()) return
        val spot = spots[s]
        val m = g.hands(s).size
        val size = (cw * 0.36f).coerceIn(11f * d, 15f * d) * if (m > 2) 0.78f else if (m == 2) 0.88f else 1f
        val maxW = spacing * 0.98f
        var y = spot.y + spotR + 3f * d
        val now = android.os.SystemClock.uptimeMillis()
        for (tip in tips) {
            val glow = glowFor(tip.target, now)
            if (glow > 0f) postInvalidateOnAnimation()
            val prefix = if (m > 1) "${tip.target.hand + 1}· " else ""
            val value = if (!tipsOnly) "${Readout.handValue(tip.value)} · " else ""
            val oc = tip.outcome
            val a = tip.advice
            when {
                oc != null -> {
                    val (bg, dark) = outcomeColor(oc)
                    y += drawChip(canvas, spot.x, y, prefix + oc.word(english).uppercase(), bg, dark, size, maxW) + 2f * d
                }
                a != null -> {
                    val word = a.move.word(english).uppercase() + if (!tipsOnly && a.deviation) " ·TC" else ""
                    val (bg, dark) = moveColor(a.move)
                    y += drawChip(canvas, spot.x, y, prefix + value + word, bg, dark, size, maxW, glow) + 2f * d
                }
                !tipsOnly -> {
                    y += drawChip(canvas, spot.x, y, prefix + Readout.handValue(tip.value), Color.argb(200, 30, 30, 30), false, size, maxW) + 2f * d
                }
            }
            if (tip.insurance == true && oc == null) {
                y += drawChip(canvas, spot.x, y, if (english) "INSURANCE" else "VERSICHERUNG", Color.rgb(30, 160, 160), false, size * 0.88f, maxW) + 2f * d
            }
        }
    }

    companion object {
        private const val GUIDE_H = 96f
        private const val PULSE_MS = 2200L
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
