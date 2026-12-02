package ch.suarez.bjzaehler

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ch.suarez.bjzaehler.core.Fmt
import ch.suarez.bjzaehler.core.PlayGame
import ch.suarez.bjzaehler.core.PlayGuide
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.Target
import ch.suarez.bjzaehler.core.VoiceCmd
import ch.suarez.bjzaehler.core.VoiceParser
import ch.suarez.bjzaehler.core.Readout
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs

/**
 * Blackjack-Tisch zum Selbst-Eingeben (ohne Kamera): Platz antippen, Karte drücken – sie zählt sofort.
 * Jede Hand bekommt ihren Tipp, und die Anleitung in der Tischmitte sagt, was jetzt zu tun ist.
 */
class MainActivity : AppCompatActivity(), VoiceInput.Listener {

    private val prefs by lazy { getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE) }
    private val game = PlayGame()

    private lateinit var table: PlayTableView
    private lateinit var runningText: TextView
    private lateinit var trueText: TextView
    private lateinit var decksText: TextView
    private lateinit var betText: TextView
    private lateinit var edgeText: TextView
    private lateinit var btnSplit: MaterialButton
    private lateinit var btnNext: MaterialButton
    private lateinit var btnVoice: MaterialButton
    private lateinit var voiceText: TextView
    private lateinit var voice: VoiceInput
    private var voiceTint: ColorStateList? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hideVoiceText = Runnable { showVoiceIdle() }

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startVoice() else toast("Ohne Mikrofon-Erlaubnis geht die Spracheingabe nicht")
        }

    private var tipsOnly = true
    private var english = false
    private var unitFr = 0 // Grundeinsatz in Franken, 0 = Einheiten

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        table = findViewById(R.id.playTable)
        runningText = findViewById(R.id.runningText)
        trueText = findViewById(R.id.trueText)
        decksText = findViewById(R.id.decksText)
        betText = findViewById(R.id.betText)
        edgeText = findViewById(R.id.edgeText)
        btnSplit = findViewById(R.id.btnSplit)
        btnNext = findViewById(R.id.btnNext)
        btnVoice = findViewById(R.id.btnVoice)
        voiceText = findViewById(R.id.voiceText)
        voice = VoiceInput(this, this)
        voiceTint = btnVoice.backgroundTintList
        btnVoice.setOnClickListener { toggleVoice() }

        load()
        table.game = game

        val keys = mapOf(
            R.id.k2 to Rank.TWO, R.id.k3 to Rank.THREE, R.id.k4 to Rank.FOUR, R.id.k5 to Rank.FIVE,
            R.id.k6 to Rank.SIX, R.id.k7 to Rank.SEVEN, R.id.k8 to Rank.EIGHT, R.id.k9 to Rank.NINE,
            R.id.k10 to Rank.TEN, R.id.kA to Rank.ACE,
        )
        for ((id, rank) in keys) {
            findViewById<MaterialButton>(id).setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                game.add(rank)
                changed()
            }
        }
        btnSplit.setOnClickListener { if (game.split()) changed() }
        btnNext.setOnClickListener {
            game.next()
            changed()
        }
        findViewById<MaterialButton>(R.id.btnBet).setOnClickListener { showBetTable() }
        findViewById<View>(R.id.countPanel).setOnClickListener { showBetTable() }
        findViewById<MaterialButton>(R.id.btnUndo).setOnClickListener {
            if (game.undo()) changed() else toast("Nichts zum Zurücknehmen")
        }
        findViewById<MaterialButton>(R.id.btnRound).setOnClickListener {
            game.newRound()
            changed()
            toast("Neue Runde · Einsatz: ${PlayGuide.betText(game.counter.betUnits, unitFr)}")
        }
        findViewById<MaterialButton>(R.id.btnShoe).setOnClickListener { confirmNewShoe() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener { showSettings() }

        // kurz antippen: leerer Platz = spielt / frei, Platz mit Karten = auswählen
        table.onSelect = { t ->
            if (!t.isDealer && !game.hasCards(t.seat)) game.toggleSeat(t.seat) else game.select(t)
            changed()
        }
        // lange drücken: Platz auswählen, auch wenn er noch leer ist
        table.onSeatLongPress = { s ->
            game.select(Target(s))
            changed()
        }
        changed(save = false)
    }

    override fun onPause() {
        super.onPause()
        if (voice.running) voice.stop()
        save()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (voice.running) voice.stop()
    }

    // ------------------------------------------------------------------ Spracheingabe

    private fun toggleVoice() {
        if (voice.running) {
            voice.stop()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoice()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoice() {
        if (voice.start()) {
            showVoice("🎤 Sag die Karten: «sieben», «Bube», «Ass» …", 3500)
            changed(save = false)
        }
    }

    override fun onListening(on: Boolean) {
        btnVoice.backgroundTintList = if (voice.running) {
            ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent))
        } else {
            voiceTint
        }
        btnVoice.setTextColor(if (voice.running) android.graphics.Color.BLACK else ContextCompat.getColor(this, R.color.text))
        if (!voice.running) {
            voiceText.visibility = View.GONE
            changed(save = false)
        } else if (voiceText.visibility != View.VISIBLE) {
            showVoiceIdle()
        }
    }

    override fun onProblem(msg: String, fatal: Boolean) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (fatal) onListening(false)
    }

    /** Erkannter Satz: die erste Vermutung nehmen, aus der sich Befehle lesen lassen. */
    override fun onHeard(alternatives: List<String>) {
        val cmds = alternatives.asSequence().map { VoiceParser.parse(it) }.firstOrNull { it.isNotEmpty() }
        if (cmds == null) {
            showVoice("🎤 «${alternatives.first()}» ?", 1800)
            return
        }
        val done = ArrayList<String>()
        for (c in cmds) {
            when (c) {
                is VoiceCmd.Card -> {
                    val t = game.target
                    game.add(c.rank)
                    done += "${if (c.rank == Rank.ACE) "A" else c.rank.points.toString()} → ${place(t)}"
                }
                VoiceCmd.Next -> {
                    if (game.target.isDealer) done += "Dealer ist dran" else {
                        game.next()
                        done += "weiter → ${place(game.target)}"
                    }
                }
                VoiceCmd.Done -> {
                    if (game.dealerDone || game.allBusted || (game.target.isDealer && game.dealer.size >= 2)) {
                        game.newRound()
                        done += "Runde fertig"
                    } else if (game.target.isDealer) {
                        done += "Dealer braucht noch Karten"
                    } else {
                        game.next()
                        done += "fertig → ${place(game.target)}"
                    }
                }
                VoiceCmd.Split -> done += if (game.split()) "Split" else "Split geht hier nicht"
                VoiceCmd.Undo -> if (game.undo()) done += "zurück"
                VoiceCmd.Dealer -> {
                    game.select(Target.Dealer)
                    done += "Dealer"
                }
                is VoiceCmd.Seat -> if (c.n <= game.seats) {
                    game.select(Target(c.n - 1))
                    done += "Platz ${c.n}"
                }
            }
        }
        if (done.isNotEmpty()) {
            showVoice("🎤 " + done.joinToString(" · "), 2500)
            changed()
        }
    }

    private fun place(t: Target): String = when {
        t.isDealer -> "Dealer"
        game.hands(t.seat).size > 1 -> "Platz ${t.seat + 1}.${t.hand + 1}"
        else -> "Platz ${t.seat + 1}"
    }

    private fun showVoice(text: String, ms: Long) {
        voiceText.text = text
        voiceText.alpha = 1f
        voiceText.visibility = View.VISIBLE
        handler.removeCallbacks(hideVoiceText)
        handler.postDelayed(hideVoiceText, ms)
    }

    private fun showVoiceIdle() {
        if (!voice.running) {
            voiceText.visibility = View.GONE
            return
        }
        voiceText.text = "🎤 hört zu"
        voiceText.alpha = 0.75f
        voiceText.visibility = View.VISIBLE
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val root = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(cut.left, cut.top, cut.right, cut.bottom)
            insets
        }
    }

    private fun voiceOn(): Boolean = ::voice.isInitialized && voice.running

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Nach jeder Eingabe: Zählstand, Knöpfe und Tisch auffrischen. */
    private fun changed(save: Boolean = true) {
        val c = game.counter
        val rc = c.runningCount
        val tc = c.trueCount
        runningText.text = Fmt.signedInt(rc)
        runningText.setTextColor(colorFor(rc.toDouble()))
        trueText.text = Fmt.signed1(tc)
        trueText.setTextColor(colorFor(tc))
        decksText.text = Fmt.dec1(c.decksRemainingHalf)
        betText.text = if (unitFr > 0) "${c.betUnits * unitFr} Fr." else "${c.betUnits}×"
        edgeText.text = "${Fmt.signed1(c.edgePercent)} %"
        edgeText.setTextColor(colorFor(c.edgePercent))
        runningText.contentDescription = "Score ${Fmt.spokenInt(rc)}"
        trueText.contentDescription = "Realer Score ${Fmt.spoken1(tc)}"

        btnSplit.isEnabled = game.canSplit
        btnNext.isEnabled = !game.target.isDealer

        table.tipsOnly = tipsOnly
        table.english = english
        table.unitFr = unitFr
        table.voice = voiceOn()
        table.contentDescription = describe()
        table.invalidate()
        if (save) save()
    }

    /** Text für den Screenreader: was auf dem Tisch liegt und was zu tun ist. */
    private fun describe(): String = buildString {
        val gd = PlayGuide.of(game, english, unitFr, voiceOn())
        append("Jetzt: ").append(gd.main).append(". ")
        gd.hint?.let { append(it).append(". ") }
        val t = game.target
        append(if (t.isDealer) "Ausgewählt: Dealer. " else "Ausgewählt: Platz ${t.seat + 1}. ")
        if (game.dealer.isNotEmpty()) {
            append("Dealer ").append(game.dealer.joinToString(", ") { it.spoken }).append(". ")
        }
        game.insurance?.let { append(Readout.insurance(it)).append(' ') }
        for (tip in game.tips()) {
            append("Platz ${tip.target.seat + 1}")
            if (game.hands(tip.target.seat).size > 1) append(" Hand ${tip.target.hand + 1}")
            append(": ").append(Readout.handValue(tip.value))
            tip.outcome?.let { append(", ").append(it.word(english)) }
                ?: tip.advice?.let { append(", ").append(it.move.word(english)) }
            append(". ")
        }
    }

    private fun colorFor(v: Double): Int = ContextCompat.getColor(
        this,
        when {
            v >= 0.05 -> R.color.positive
            v <= -0.05 -> R.color.negative
            else -> R.color.text
        },
    )

    private fun confirmNewShoe() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Neuer Shoe?")
            .setMessage("Zählstand auf 0 (neu gemischt), Tisch leer.")
            .setPositiveButton("Ja") { _, _ ->
                game.newShoe()
                changed()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun showSettings() {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.settings_sheet, null)
        fun group(id: Int) = v.findViewById<MaterialButtonToggleGroup>(id)

        val deckIds = mapOf(1 to R.id.deck1, 2 to R.id.deck2, 4 to R.id.deck4, 6 to R.id.deck6, 8 to R.id.deck8)
        val decks = group(R.id.decksGroup)
        decks.check(deckIds[deckIds.keys.minByOrNull { abs(it - game.counter.decks) } ?: 6]!!)
        decks.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            game.counter.decks = deckIds.entries.first { it.value == id }.key
            changed()
        }

        val seatIds = listOf(R.id.seat1, R.id.seat2, R.id.seat3, R.id.seat4, R.id.seat5, R.id.seat6, R.id.seat7)
        val seats = group(R.id.seatsGroup)
        seats.check(seatIds[(game.seats - 1).coerceIn(0, 6)])
        seats.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            game.seats = seatIds.indexOf(id) + 1
            changed()
        }

        val tips = group(R.id.tipsGroup)
        tips.check(if (tipsOnly) R.id.tipsOnly else R.id.tipsFull)
        tips.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            tipsOnly = id == R.id.tipsOnly
            changed()
        }
        val lang = group(R.id.langGroup)
        lang.check(if (english) R.id.langEn else R.id.langDe)
        lang.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            english = id == R.id.langEn
            changed()
        }

        val unitIds = mapOf(0 to R.id.unit0, 1 to R.id.unit1, 5 to R.id.unit5, 10 to R.id.unit10, 20 to R.id.unit20, 50 to R.id.unit50)
        val unit = group(R.id.unitGroup)
        unit.check(unitIds[unitFr] ?: R.id.unit0)
        unit.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            unitFr = unitIds.entries.first { it.value == id }.key
            changed()
        }

        v.findViewById<MaterialButton>(R.id.btnCloseSettings).setOnClickListener { sheet.dismiss() }
        sheet.setContentView(v)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    /** Einsatz-Tabelle: realer Score → Einsatz, die jetzige Zeile ist markiert. */
    private fun showBetTable() {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.bet_sheet, null)
        val rows = v.findViewById<LinearLayout>(R.id.betRows)
        val c = game.counter
        v.findViewById<TextView>(R.id.betNow).text =
            "Realer Score ${Fmt.signed1(c.trueCount)} → ${PlayGuide.betText(c.betUnits, unitFr)}"
        fun row(a: String, b: String, e: String, current: Boolean, header: Boolean = false) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                if (current) setBackgroundResource(R.drawable.bg_row_current)
            }
            for ((i, t) in listOf(a, e, b).withIndex()) {
                line.addView(
                    TextView(this).apply {
                        text = t
                        textSize = if (header) 13f else 17f
                        setTextColor(ContextCompat.getColor(this@MainActivity, if (header) R.color.muted else R.color.text))
                        if (current) setTypeface(typeface, android.graphics.Typeface.BOLD)
                        gravity = when (i) {
                            0 -> android.view.Gravity.START
                            1 -> android.view.Gravity.CENTER_HORIZONTAL
                            else -> android.view.Gravity.END
                        }
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
            }
            rows.addView(line)
        }
        row("Realer Score", "Einsatz", "Vorteil", current = false, header = true)
        val cur = c.betUnits
        val first = PlayGuide.RAISE_FROM
        row("unter +$first", PlayGuide.betText(1, unitFr) + " (Minimum)", "bis ${Fmt.signed1(-0.5 + 0.5 * first)} %", cur <= 1)
        for (tc in first..first + 5) {
            val units = tc - 1
            val last = tc == first + 5
            row(
                if (last) "${Fmt.signedInt(tc)} und mehr" else Fmt.signedInt(tc),
                PlayGuide.betText(units, unitFr) + if (last) " +" else "",
                "${Fmt.signed1(-0.5 + 0.5 * tc)} %",
                if (last) cur >= units else cur == units,
            )
        }
        v.findViewById<MaterialButton>(R.id.btnCloseBet).setOnClickListener { sheet.dismiss() }
        sheet.setContentView(v)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun save() {
        prefs.edit()
            .putString(KEY_GAME, game.serialize())
            .putString(KEY_COUNT, game.counter.serialize())
            .putBoolean(KEY_TIPS_ONLY, tipsOnly)
            .putBoolean(KEY_TIPS_EN, english)
            .putInt(KEY_UNIT, unitFr)
            .apply()
    }

    private fun load() {
        tipsOnly = prefs.getBoolean(KEY_TIPS_ONLY, true)
        english = prefs.getBoolean(KEY_TIPS_EN, false)
        unitFr = prefs.getInt(KEY_UNIT, 0)
        game.counter.restore(prefs.getString(KEY_COUNT, null))
        val saved = prefs.getString(KEY_GAME, null)
        if (saved != null) game.restore(saved) else game.seats = prefs.getInt("seats3", 3)
    }

    companion object {
        private const val KEY_GAME = "play_game"
        private const val KEY_COUNT = "play_count"
        const val KEY_TIPS_ONLY = "tips_only"
        const val KEY_TIPS_EN = "tips_en"
        private const val KEY_UNIT = "unit_fr"
    }
}
