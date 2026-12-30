package ch.suarez.bjzaehler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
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

/**
 * Blackjack-Tisch: oben die Anleitung (was jetzt zu tun ist), darunter der Dealer, darunter die
 * Plätze in einem flachen Bogen (Platz 1 = links vom Dealer = rechts im Bild, wie im Casino).
 * Pro Platz: Karten (zum Dealer hin), Kreis mit Nummer, darunter der Tipp.
 * Antippen: Karte = ändern, Platz = spielt/frei (mit Karten: nächste Karte dorthin), Dealer = auswählen;
 * Platz lange drücken = nächste Karte dorthin.
 */
class PlayTableView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var game: PlayGame? = null
    var tipsOnly = true
    var english = false
    var unitFr = 0 // Grundeinsatz in Franken (0 = in Einheiten)
    var voice = false // Spracheingabe aktiv (Anleitung nennt die Sprachbefehle)
    var onCardTap: ((Target, Int) -> Unit)? = null
    var onSeatTap: ((Int) -> Unit)? = null
    var onDealerTap: (() -> Unit)? = null
    var onSeatLongPress: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density

    // Geometrie (wird bei jedem Zeichnen neu berechnet)
    private var cx = 0f
    private var feltL = 0f
    private var feltR = 0f
    private var feltTop = 0f
    private var feltBot = 0f
    private var arcA = 0f
    private var cw = 0f
    private var ch = 0f
    private var spotR = 0f
    private var chipSize = 0f
    private var spacing = 0f
    private var dealerTop = 0f
    private var dealerBottom = 0f
    private var dw = 0f
    private var dh = 0f
    private val spots = ArrayList<PointF>()

    // Trefferflächen aus dem letzten Zeichnen
    private class Hit(val target: Target, val rect: RectF)

    private val hits = ArrayList<Hit>()
    private val dealerHit = RectF()

    // jede gezeichnete Karte (in Zeichenreihenfolge, oben liegende zuletzt)
    private class CardHit(val target: Target, val index: Int, val rect: RectF)

    private val cardHits = ArrayList<CardHit>()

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
                val c = cardAt(e.x, e.y)
                if (c != null) {
                    onCardTap?.invoke(c.target, c.index)
                    return true
                }
                val t = targetAt(e.x, e.y) ?: return true
                if (t.isDealer) onDealerTap?.invoke() else onSeatTap?.invoke(t.seat)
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

    /** Filz: oben gerade Kante (Dealer), Seiten gerade, unten ein flacher Bogen. */
    private fun layoutFelt(w: Float, h: Float) {
        val pad = 6f * d
        cx = w / 2f
        feltL = pad
        feltR = w - pad
        feltTop = pad
        feltBot = h - pad
        arcA = min(0.16f * w, 0.16f * h)
    }

    /**
     * Dealer und Plätze unterhalb von [startY] anordnen. Kartengrösse aus der Breite pro Platz,
     * notfalls kleiner, damit alles passt; übriger Platz wird gleichmässig verteilt.
     */
    private fun layoutSeats(n: Int, startY: Float) {
        val m = max(26f * d, 0.07f * (feltR - feltL))
        spacing = if (n > 1) (feltR - feltL - 2 * m) / (n - 1) else (feltR - feltL) * 0.4f
        val sag = if (n > 2) min(arcA * 0.55f, 18f * d) else 0f
        var c = (spacing * 0.72f).coerceIn(24f * d, 56f * d)
        var content = 0f
        while (true) {
            dw = (c * 1.1f).coerceIn(32f * d, 54f * d)
            dh = dw * 1.4f
            val chh = c * 1.4f
            val r = c * 0.34f
            val size = (c * 0.36f).coerceIn(11f * d, 15f * d)
            val dealerH = dh
            val bandH = chh * STACK + 4f * d + 2 * r + 3f * d + 2.2f * size * 1.56f
            content = (startY - feltTop) + 8f * d + dealerH + 14f * d + bandH + sag + arcA * 0.3f + 8f * d
            if (content <= feltBot - feltTop || c <= 22f * d) break
            c -= 1f * d
        }
        cw = c
        ch = c * 1.4f
        spotR = max(11f * d, c * 0.34f)
        chipSize = (c * 0.36f).coerceIn(11f * d, 15f * d)
        val left = max(0f, (feltBot - feltTop) - content)
        dealerTop = startY + 8f * d + left * 0.2f
        dealerBottom = dealerTop + dh
        val bandTop = dealerBottom + 14f * d + left * 0.45f
        spots.clear()
        val half = (feltR - feltL) / 2f - m
        for (i in 0 until n) {
            val x = if (n == 1) cx else feltR - m - i * (feltR - feltL - 2 * m) / (n - 1)
            val u = if (half > 0) (x - cx) / half else 0f
            val off = sag * (1f - u * u)
            spots += PointF(x, bandTop + ch * STACK + 4f * d + spotR + off)
        }
    }

    // ------------------------------------------------------------------ Zeichnen

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = game ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        layoutFelt(w, h)
        hits.clear()
        cardHits.clear()
        dealerHit.setEmpty()

        drawFelt(canvas)
        // oben die Anleitung (kompakt), dann Dealer und Plätze
        val y = drawGuide(canvas, g, feltTop + 8f * d, max(52f * d, 0.2f * h))
        layoutSeats(g.seats, y - 2f * d)
        drawDealer(canvas, g)
        val tips = g.tips()
        // erst alle Karten, dann alle Schilder (damit keine Nachbarkarte ein Schild verdeckt)
        for (s in 0 until g.seats) drawSeatCards(canvas, g, s)
        for (s in 0 until g.seats) drawSeatTips(canvas, g, s, tips.filter { it.target.seat == s })
    }

    private fun drawFelt(canvas: Canvas) {
        val path = Path().apply {
            moveTo(feltL, feltTop)
            lineTo(feltR, feltTop)
            lineTo(feltR, feltBot - arcA)
            arcTo(RectF(feltL, feltBot - 2 * arcA, feltR, feltBot), 0f, 180f)
            close()
        }
        feltPaint.shader = RadialGradient(
            cx, (feltTop + feltBot) * 0.5f, max(feltR - feltL, feltBot - feltTop) * 0.75f,
            Color.rgb(22, 118, 72), Color.rgb(10, 70, 42), Shader.TileMode.CLAMP,
        )
        canvas.drawPath(path, feltPaint)
        canvas.drawPath(path, railPaint)
        canvas.drawPath(path, railEdge)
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

    /** Anleitung oben: was der Spieler jetzt tun muss. Liefert die Unterkante. */
    private fun drawGuide(canvas: Canvas, g: PlayGame, top: Float, maxH: Float): Float {
        val guide = PlayGuide.of(g, english, unitFr, voice)
        val boxW = min(width - 32f * d, 420f * d)
        val pad = 7f * d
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
            GuideTone.SHUFFLE -> Color.rgb(230, 90, 90)
        }
        guideStep.color = toneColor
        var mainSize = 15f * d
        var hintSize = 11.5f * d
        var withHint = guide.hint != null
        lateinit var mainL: StaticLayout
        var hintL: StaticLayout? = null
        var total = 0f
        while (true) {
            guideStep.textSize = 10.5f * d
            guideMain.textSize = mainSize
            guideHint.textSize = hintSize
            mainL = textLayout(guide.main, guideMain, tw, 2)
            hintL = if (withHint) textLayout(guide.hint!!, guideHint, tw, 1) else null
            total = 2 * pad + guideStep.textSize * 1.3f + 3f * d + mainL.height + (hintL?.let { it.height + 4f * d } ?: 0f)
            if (total <= maxH) break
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
        return box.bottom
    }

    /** Karte; [cornerRight]: Eckzeichen rechts (wenn die nächste Karte links darüber liegt). */
    private fun drawCard(canvas: Canvas, r: RectF, rank: Rank, cornerRight: Boolean = false) {
        val rad = r.width() * 0.12f
        canvas.drawRoundRect(RectF(r.left + 1.5f * d, r.top + 2f * d, r.right + 1.5f * d, r.bottom + 2f * d), rad, rad, cardShadow)
        canvas.drawRoundRect(r, rad, rad, cardFill)
        canvas.drawRoundRect(r, rad, rad, cardLine)
        val label = when (rank.valueClass) {
            Rank.TEN -> "10"
            Rank.ACE -> "A"
            else -> rank.label
        }
        cornerPaint.textSize = r.width() * (if (label.length > 1) 0.22f else 0.26f)
        if (cornerRight) {
            cornerPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(label, r.right - r.width() * 0.07f, r.top + cornerPaint.textSize * 1.05f, cornerPaint)
        } else {
            cornerPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(label, r.left + r.width() * 0.07f, r.top + cornerPaint.textSize * 1.05f, cornerPaint)
        }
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

    /** Kurzformen, wenn ein Schild auch mit kleinster Schrift zu breit ist. */
    private val shortWords = listOf(
        "VERDOPPELN" to "DOPPELN", "SPLITTEN" to "SPLIT", "VERSICHERUNG" to "VERS.", "ÜBERKAUFT" to "ÜBER",
        "UNENTSCHIEDEN" to "PUSH", "DOUBLE DOWN" to "DOUBLE", "INSURANCE" to "INS.",
    )

    /**
     * Farbiges Schild, oben an [yTop], mittig bei [x]. Ist es breiter als [maxW], wird die Schrift
     * kleiner (bis 9 dp), danach die Kurzform genommen. Liefert die Höhe zurück.
     */
    private fun drawChip(canvas: Canvas, x: Float, yTop: Float, text0: String, bg: Int, dark: Boolean, size0: Float, maxW: Float = Float.MAX_VALUE, glow: Float = 0f): Float {
        var text = text0
        var size = size0
        chipText.textSize = size
        var tw = chipText.measureText(text)
        while (tw + size * 1.1f > maxW && size > 9f * d) {
            size -= 0.5f * d
            chipText.textSize = size
            tw = chipText.measureText(text)
        }
        if (tw + size * 1.1f > maxW) {
            for ((long, short) in shortWords) text = text.replace(long, short)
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
            val gl = 3.5f * d
            pulsePaint.alpha = (glow * 255).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(RectF(r.left - gl, r.top - gl, r.right + gl, r.bottom + gl), hh + gl, hh + gl, pulsePaint)
        }
        return 2 * hh
    }

    private fun chipWidth(text: String, size: Float): Float {
        chipText.textSize = size
        return chipText.measureText(text) + size * 1.1f
    }

    /** Dealer: Karten in der Mitte, rechts daneben Wert/Zug und Versicherung. */
    private fun drawDealer(canvas: Canvas, g: PlayGame) {
        val cardsTop = dealerTop
        val n = g.dealer.size
        val step = dw * 0.62f
        val slots = if (g.target.isDealer) n + 1 else max(n, 1)
        val totalW = dw + step * (slots - 1)
        val x0 = cx - totalW / 2f
        val area = RectF(x0, cardsTop, x0 + totalW, cardsTop + dh)
        for ((i, r) in g.dealer.withIndex()) {
            val rc = RectF(x0 + i * step, cardsTop, x0 + i * step + dw, cardsTop + dh)
            drawCard(canvas, rc, r)
            cardHits += CardHit(Target.Dealer, i, rc)
        }
        // "DEALER" links neben den Karten
        printPaint.textSize = 10f * d
        printPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("DEALER", area.left - 10f * d, area.centerY() + 3.5f * d, printPaint)
        printPaint.textAlign = Paint.Align.CENTER
        if (g.target.isDealer) {
            drawPlaceholder(canvas, RectF(x0 + n * step, cardsTop, x0 + n * step + dw, cardsTop + dh))
            drawSelection(canvas, area)
        } else if (n == 0) {
            val r = RectF(cx - dw / 2, cardsTop, cx + dw / 2, cardsTop + dh)
            canvas.drawRoundRect(r, dw * 0.12f, dw * 0.12f, spotOff)
        }

        // Schilder: Wert · Zug, darunter Versicherung
        val chips = ArrayList<Triple<String, Int, Boolean>>()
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
            val col = when (mv) {
                Move.HIT -> Color.rgb(100, 190, 245)
                Move.STAND -> Color.rgb(214, 72, 72)
                Move.BUST -> Color.rgb(110, 110, 110)
                Move.BLACKJACK -> Color.rgb(60, 170, 90)
                else -> Color.argb(220, 25, 25, 25)
            }
            chips += Triple(if (word != null) "${v.total} · $word" else Readout.handValue(v), col, mv == Move.HIT)
        }
        g.insurance?.let { ins ->
            val text = when {
                ins -> if (english) "INSURANCE ✓" else "VERSICHERUNG ✓"
                else -> if (english) "NO INSURANCE" else "KEINE VERSICHERUNG"
            }
            chips += Triple(text, if (ins) Color.rgb(30, 160, 160) else Color.argb(220, 60, 60, 60), false)
        }
        val size = chipSize
        val chipLeft = area.right + 12f * d
        val widest = chips.maxOfOrNull { chipWidth(it.first, size) } ?: 0f
        var right = area.right
        if (chips.isNotEmpty()) {
            val maxW = feltR - 8f * d - chipLeft
            var y = area.centerY() - (chips.size * size * 1.56f + (chips.size - 1) * 4f * d) / 2f
            for ((text, col, dark) in chips) {
                val wch = min(chipWidth(text, size), maxW)
                y += drawChip(canvas, chipLeft + wch / 2f, y, text, col, dark, size, maxW) + 4f * d
            }
            right = chipLeft + min(widest, maxW)
        }
        dealerHit.set(area.left - cw * 1.5f, dealerTop - 4f * d, max(area.right + cw, right), area.bottom + 6f * d)
    }

    private fun handScale(m: Int) = when {
        m >= 3 -> 0.66f
        m == 2 -> 0.8f
        else -> 1f
    }

    /** Platz-Kreis, Karten (zum Dealer hin gestapelt, zur Tischmitte versetzt), Auswahl. */
    private fun drawSeatCards(canvas: Canvas, g: PlayGame, s: Int) {
        val spot = spots[s]
        val on = g.isActive(s)
        val hands = g.hands(s)
        val m = hands.size
        val scale = handScale(m)

        canvas.drawCircle(spot.x, spot.y, spotR, if (on) spotFillOn else spotFill)
        canvas.drawCircle(spot.x, spot.y, spotR, if (on) spotLine else spotOff)
        spotText.textSize = spotR * 1.1f
        spotText.alpha = if (on) 235 else 110
        canvas.drawText("${s + 1}", spot.x, spot.y + spotText.textSize * 0.36f, spotText)
        val spotRect = RectF(spot.x - spotR, spot.y - spotR, spot.x + spotR, spot.y + spotR)
        if (!on) {
            drawChip(canvas, spot.x, spot.y + spotR + 3f * d, if (english) "free" else "frei", Color.argb(170, 0, 0, 0), false, 10f * d)
            hits += Hit(Target(s, 0), RectF(spotRect).apply { inset(-cw * 0.4f, -ch * 0.8f) })
            return
        }

        val sel = g.target
        val stackH = ch * STACK
        for ((hi, hand) in hands.withIndex()) {
            val w = cw * scale
            val hgt = ch * scale
            val ax = spot.x + ((m - 1) / 2f - hi) * cw * scale * 1.15f
            val ay = spot.y - spotR - 4f * d - hgt / 2f
            val isSel = !sel.isDealer && sel.seat == s && sel.hand == hi
            val k = max(1, hand.cards.size + if (isSel) 1 else 0)
            // Stapel wächst nach oben und zur Tischmitte (am Rand nichts abgeschnitten)
            val sgn = if (ax < cx - 1f || g.seats == 1) 1f else -1f
            val oy = if (k > 1) min(hgt * 0.30f, (stackH - hgt) / (k - 1)) else 0f
            val ox = sgn * w * 0.28f * (oy / (hgt * 0.30f))
            val rects = (0 until k).map { j ->
                val x = ax + j * ox
                val y = ay - j * oy
                RectF(x - w / 2, y - hgt / 2, x + w / 2, y + hgt / 2)
            }
            for ((i, r) in hand.cards.withIndex()) {
                drawCard(canvas, rects[i], r, cornerRight = sgn < 0)
                cardHits += CardHit(Target(s, hi), i, rects[i])
            }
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
            hits += Hit(Target(s, hi), RectF(area).apply { union(spotRect) })
        }
    }

    /** Unter dem Platz-Kreis: pro Hand der Tipp (oder das Ergebnis), darunter ggf. die Versicherung. */
    private fun drawSeatTips(canvas: Canvas, g: PlayGame, s: Int, tips: List<HandTip>) {
        if (!g.isActive(s) || tips.isEmpty()) return
        val spot = spots[s]
        val m = g.hands(s).size
        val size = chipSize * if (m > 2) 0.78f else if (m == 2) 0.88f else 1f
        val maxW = spacing * 0.96f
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
        private const val PULSE_MS = 2200L

        /** Platz für den Kartenstapel eines Platzes, in Kartenhöhen (zeigt ~4 Karten gut lesbar). */
        private const val STACK = 1.9f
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

    /** Oberste Karte unter dem Finger (etwas grosszügig). */
    private fun cardAt(x: Float, y: Float): CardHit? {
        val slack = 3f * d
        for (i in cardHits.indices.reversed()) {
            val r = cardHits[i].rect
            if (x >= r.left - slack && x <= r.right + slack && y >= r.top - slack && y <= r.bottom + slack) return cardHits[i]
        }
        return null
    }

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
            return if (y < dealerBottom + 20f * d) Target.Dealer else best
        }
        return best
    }
}
