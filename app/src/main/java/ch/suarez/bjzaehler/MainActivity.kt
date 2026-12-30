package ch.suarez.bjzaehler

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ch.suarez.bjzaehler.core.Fmt
import ch.suarez.bjzaehler.core.PlayGame
import ch.suarez.bjzaehler.core.PlayGuide
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.Readout
import ch.suarez.bjzaehler.core.Target
import ch.suarez.bjzaehler.core.TipWatch
import ch.suarez.bjzaehler.core.VoiceParser
import ch.suarez.bjzaehler.core.VoiceStream
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs

/**
 * Blackjack-Tisch: Karten tippen, sagen (🎤) oder von der Kamera erkennen lassen (📷) – sie gehen
 * der Reihe nach an die Plätze und zählen sofort. Jede Hand bekommt ihren Tipp, die Anleitung oben
 * auf dem Tisch sagt, was jetzt zu tun ist. Falsche Karte: einfach antippen und richtig wählen.
 */
class MainActivity : AppCompatActivity(), VoiceInput.Listener, CameraInput.Listener {

    private val prefs by lazy { getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE) }
    private val game = PlayGame()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var table: PlayTableView
    private lateinit var shoeBar: ShoeBar
    private lateinit var runningText: TextView
    private lateinit var trueText: TextView
    private lateinit var decksText: TextView
    private lateinit var betText: TextView
    private lateinit var edgeText: TextView
    private lateinit var btnSplit: MaterialButton
    private lateinit var btnNext: MaterialButton
    private lateinit var btnVoice: MaterialButton
    private lateinit var btnCamera: MaterialButton
    private lateinit var voiceText: TextView
    private lateinit var cameraBox: FrameLayout
    private lateinit var tableBox: FrameLayout
    private lateinit var bottomPanel: LinearLayout

    private var tipsOnly = true
    private var english = false
    private var unitFr = 0 // Grundeinsatz in Franken, 0 = Einheiten

    private val tipWatch = TipWatch()

    /** Während Sprache/Kamera Karten verarbeiten, sammeln sie die Meldung selbst ein. */
    private var quietNotice = false
    private var lastNotice: String? = null
    private val hideVoiceText = Runnable { showVoiceIdle() }

    // ---- Spracheingabe ----
    private lateinit var voice: VoiceInput
    private val stream = VoiceStream()
    private val voiceDone = ArrayList<String>()
    private val flushRunnable = Runnable { applyVoice(stream.flush()) }
    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startVoice() else toast("Ohne Mikrofon-Erlaubnis geht die Spracheingabe nicht")
        }

    // ---- Kamera ----
    private var camera: CameraInput? = null
    private var cameraWanted = false
    private val camEntries = HashMap<Long, Long>() // Kamera-Karte → Eintrag im Zählstand
    private val camPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("Ohne Kamera-Erlaubnis geht die Kamera nicht")
        }

    /** Ist das Fenster «Karte ändern» offen, gilt eine gesagte Karte dort. */
    private var fixSink: ((Rank) -> Unit)? = null

    private var iconTint: ColorStateList? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        table = findViewById(R.id.playTable)
        shoeBar = findViewById(R.id.shoeBar)
        runningText = findViewById(R.id.runningText)
        trueText = findViewById(R.id.trueText)
        decksText = findViewById(R.id.decksText)
        betText = findViewById(R.id.betText)
        edgeText = findViewById(R.id.edgeText)
        btnSplit = findViewById(R.id.btnSplit)
        btnNext = findViewById(R.id.btnNext)
        btnVoice = findViewById(R.id.btnVoice)
        btnCamera = findViewById(R.id.btnCamera)
        voiceText = findViewById(R.id.voiceText)
        cameraBox = findViewById(R.id.cameraBox)
        tableBox = findViewById(R.id.tableBox)
        bottomPanel = findViewById(R.id.bottomPanel)
        iconTint = btnVoice.backgroundTintList
        voice = VoiceInput(this, this)

        load()
        table.game = game

        // Kartentasten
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
        // "10" mit kleinem Hinweis, dass Bilder auch 10 sind
        findViewById<MaterialButton>(R.id.k10).apply {
            maxLines = 2
            text = SpannableString("10\nB D K").apply {
                setSpan(RelativeSizeSpan(0.42f), 3, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        // Aktionen
        findViewById<MaterialButton>(R.id.btnUndo).setOnClickListener {
            if (game.undo()) changed() else toast("Nichts zum Zurücknehmen")
        }
        btnSplit.setOnClickListener { if (game.split()) changed() }
        btnNext.setOnClickListener {
            game.next()
            changed()
        }
        findViewById<MaterialButton>(R.id.btnRound).setOnClickListener {
            game.newRound()
            changed()
            if (game.cutReached) confirmNewShoe(cut = true) else toast("Neue Runde · Einsatz: ${PlayGuide.betText(game.counter.betUnits, unitFr)}")
        }

        // Leiste oben
        btnVoice.setOnClickListener { toggleVoice() }
        btnCamera.setOnClickListener { toggleCamera() }
        findViewById<MaterialButton>(R.id.btnBet).setOnClickListener { showBetTable() }
        findViewById<View>(R.id.countPanel).setOnClickListener { showBetTable() }
        findViewById<MaterialButton>(R.id.btnShoe).setOnClickListener { confirmNewShoe(cut = false) }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener { showSettings() }

        // Tisch: Karte antippen = ändern; Platz = spielt/frei (mit Karten: nächste Karte dorthin)
        table.onCardTap = { t, i -> showCardFix(t, i) }
        table.onSeatTap = { s ->
            if (game.hasCards(s)) {
                game.select(Target(s))
                showVoice("Nächste Karte → Platz ${s + 1}", 1800)
            } else {
                game.toggleSeat(s)
            }
            changed()
        }
        table.onDealerTap = {
            game.select(Target.Dealer)
            changed()
        }
        table.onSeatLongPress = { s ->
            game.select(Target(s))
            showVoice("Nächste Karte → Platz ${s + 1}", 1800)
            changed()
        }
        changed(save = false)
    }

    override fun onResume() {
        super.onResume()
        if (cameraWanted && hasPermission(Manifest.permission.CAMERA)) startCamera()
    }

    override fun onPause() {
        super.onPause()
        if (voice.running) voice.stop()
        camera?.stop()
        save()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (voice.running) voice.stop()
        camera?.stop()
    }

    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun setActive(b: MaterialButton, on: Boolean) {
        b.backgroundTintList = if (on) ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent)) else iconTint
    }

    // ------------------------------------------------------------------ Spracheingabe

    private fun toggleVoice() {
        if (voice.running) {
            voice.stop()
            return
        }
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) startVoice() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startVoice() {
        if (voice.start() && voice.running) {
            stream.reset()
            voiceDone.clear()
            showVoice("🎤 Sag die Karten: «sieben», «Bube», «Ass» …", 3000)
            changed(save = false)
        }
    }

    override fun onListening(on: Boolean) {
        setActive(btnVoice, voice.running)
        if (!voice.running) {
            handler.removeCallbacks(flushRunnable)
            stream.reset()
            voiceDone.clear()
            voiceText.visibility = View.GONE
            changed(save = false)
        } else if (voiceText.visibility != View.VISIBLE) {
            showVoiceIdle()
        }
    }

    override fun onProblem(msg: String, fatal: Boolean) {
        if (fatal) {
            onListening(false)
            if (isFinishing) return
            MaterialAlertDialogBuilder(this)
                .setTitle("Spracheingabe")
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show()
        } else {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    /** Während gesprochen wird: Karten sofort zählen (die letzte nach kurzer Pause). */
    override fun onPartial(text: String) {
        if (fixSink != null) return
        handler.removeCallbacks(flushRunnable)
        applyVoice(stream.partial(text))
        if (stream.hasPending) handler.postDelayed(flushRunnable, FLUSH_MS)
    }

    /** Satz fertig: Endergebnis gilt, Abweichungen werden korrigiert. */
    override fun onHeard(alternatives: List<String>) {
        handler.removeCallbacks(flushRunnable)
        fixSink?.let { sink ->
            val r = alternatives.asSequence().map { VoiceParser.parse(it) }.firstOrNull { it.isNotEmpty() }?.firstOrNull()
            if (r != null) sink(r) else showVoice("🎤 «${alternatives.first()}» ?", 1800)
            return
        }
        // beste Vermutung: die zum schon Gezählten passt, sonst die erste mit Karten
        val so = stream.countedSoFar.toList()
        val withCards = alternatives.filter { VoiceParser.parse(it).isNotEmpty() }
        val heard = withCards.firstOrNull { VoiceParser.parse(it).take(so.size) == so } ?: withCards.firstOrNull()
        if (heard == null && so.isEmpty()) {
            showVoice("🎤 «${alternatives.first()}» ?", 1800)
            stream.reset()
            voiceDone.clear()
            return
        }
        applyVoice(stream.final(heard ?: ""), heard ?: "")
        voiceDone.clear()
    }

    private fun applyVoice(step: VoiceStream.Step, heard: String? = null) {
        if (!step.isEmpty) {
            quietNotice = true
            try {
                repeat(step.undo) { if (game.undo()) voiceDone.removeLastOrNull() }
                for (r in step.add) {
                    val t = game.target
                    game.add(r)
                    voiceDone += "${cardLabel(r)} → ${place(t)}"
                }
                changed()
            } finally {
                quietNotice = false
            }
        }
        if (voiceDone.isEmpty()) return
        val head = if (!heard.isNullOrEmpty()) "🎤 «${heard.take(40)}»\n" else "🎤 "
        showVoice(head + voiceDone.takeLast(4).joinToString(" · ") + noticeLine(), 3000)
    }

    // ------------------------------------------------------------------ Kamera

    private fun toggleCamera() {
        if (camera?.isRunning == true) {
            cameraWanted = false
            stopCamera()
            save()
            return
        }
        if (hasPermission(Manifest.permission.CAMERA)) startCamera() else camPermission.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        showCameraBox(true)
        val c = camera ?: CameraInput(this, findViewById<PreviewView>(R.id.previewView), findViewById(R.id.cameraOverlay), this)
            .also { camera = it }
        c.start()
        cameraWanted = true
        setActive(btnCamera, true)
        save()
    }

    private fun stopCamera() {
        camera?.stop()
        showCameraBox(false)
        setActive(btnCamera, false)
    }

    /** Kamerabild oben einblenden: Tisch und Tasten rücken zusammen. */
    private fun showCameraBox(on: Boolean) {
        fun weight(v: View, w: Float) {
            (v.layoutParams as LinearLayout.LayoutParams).weight = w
            v.requestLayout()
        }
        cameraBox.visibility = if (on) View.VISIBLE else View.GONE
        weight(cameraBox, if (on) 0.30f else 0f)
        weight(tableBox, if (on) 0.36f else 0.6f)
        weight(bottomPanel, if (on) 0.34f else 0.4f)
    }

    override fun onCameraCard(key: Long, rank: Rank) {
        quietNotice = true
        val t = game.target
        try {
            camEntries[key] = game.add(rank)
            changed()
        } finally {
            quietNotice = false
        }
        showVoice("📷 ${cardLabel(rank)} → ${place(t)}" + noticeLine(), 2500)
    }

    override fun onCameraCorrected(key: Long, rank: Rank) {
        val id = camEntries[key] ?: return
        if (game.replaceById(id, rank)) {
            changed()
            showVoice("📷 genauer gelesen: ${cardLabel(rank)}", 2500)
        }
    }

    override fun onCameraProblem(msg: String) = toast(msg)

    // ------------------------------------------------------------------ Karte ändern

    private fun cardLabel(r: Rank) = if (r == Rank.ACE) "A" else r.points.toString()

    /** Eine Karte antippen → richtigen Wert wählen (fertig) oder löschen. Nichts springt weiter. */
    private fun showCardFix(t: Target, index: Int) {
        val cards = game.cardsOf(t)
        val cur = cards.getOrNull(index) ?: return
        val sheet = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.card_fix, null)
        v.findViewById<TextView>(R.id.fixTitle).text = "${place(t)} · ${index + 1}. Karte: ${cardLabel(cur)}"
        fun pick(r: Rank) {
            game.replaceCard(t, index, r)
            changed()
            sheet.dismiss()
        }
        val keys = mapOf(
            R.id.f2 to Rank.TWO, R.id.f3 to Rank.THREE, R.id.f4 to Rank.FOUR, R.id.f5 to Rank.FIVE,
            R.id.f6 to Rank.SIX, R.id.f7 to Rank.SEVEN, R.id.f8 to Rank.EIGHT, R.id.f9 to Rank.NINE,
            R.id.f10 to Rank.TEN, R.id.fA to Rank.ACE,
        )
        for ((id, r) in keys) {
            v.findViewById<MaterialButton>(id).apply {
                // aktueller Wert hervorgehoben
                if (r == cur.valueClass) {
                    strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.accent))
                    strokeWidth = dp(3)
                }
                setOnClickListener { pick(r) }
            }
        }
        v.findViewById<MaterialButton>(R.id.btnFixDelete).setOnClickListener {
            game.removeCard(t, index)
            changed()
            sheet.dismiss()
        }
        v.findViewById<MaterialButton>(R.id.btnFixCancel).setOnClickListener { sheet.dismiss() }
        fixSink = { pick(it) }
        sheet.setOnDismissListener { fixSink = null }
        sheet.setContentView(v)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    // ------------------------------------------------------------------ Anzeige

    private fun noticeLine(): String = lastNotice?.let { "\n$it" } ?: ""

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
        if (!voiceOn()) {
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

    /** Nach jeder Eingabe: Zählstand, Shoe, Knöpfe und Tisch auffrischen. */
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
        shoeBar.set(c.cardsSeen, c.decks * 52, game.cutCards)

        btnSplit.isEnabled = game.canSplit
        btnNext.isEnabled = !game.target.isDealer

        table.tipsOnly = tipsOnly
        table.english = english
        table.unitFr = unitFr
        table.voice = voiceOn()
        table.contentDescription = describe()
        table.invalidate()
        noticeTipChanges()
        if (save) save()
    }

    /**
     * Tipps werden bei jeder Karte mit dem neuen realen Score neu berechnet. Kippt dadurch ein Tipp
     * bei einer Hand, deren Karten gleich geblieben sind (ein anderer Spieler hat gezogen), blinkt
     * ihr Schild kurz und unten am Tisch steht, was sich geändert hat.
     */
    private fun noticeTipChanges() {
        val ch = tipWatch.update(game)
        val ins = tipWatch.insuranceChange(game)
        if (ch.isEmpty() && ins == null) {
            lastNotice = null
            return
        }
        val parts = ch.map { "${place(it.target)}: ${it.to.word(english).uppercase()}" }.toMutableList()
        if (ins != null) parts += if (ins) "Versicherung: JA" else "Versicherung: NEIN"
        val text = "Score geändert → " + parts.joinToString(" · ")
        table.pulse(ch.map { it.target })
        lastNotice = text
        if (!quietNotice) showVoice(text, 3500)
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

    private fun confirmNewShoe(cut: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Neu mischen?")
            .setMessage(if (cut) "Die Schneidkarte war da. Neu gemischt fängt der Score wieder bei 0 an." else "Score auf 0 (neu gemischt), Tisch leer.")
            .setPositiveButton("Neu mischen") { _, _ ->
                game.newShoe()
                camEntries.clear()
                changed()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun showSettings() {
        val sheet = BottomSheetDialog(this)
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

        val cutIds = mapOf(0.5 to R.id.cut50, 2.0 / 3.0 to R.id.cut67, 0.75 to R.id.cut75, 5.0 / 6.0 to R.id.cut83)
        val cuts = group(R.id.cutGroup)
        cuts.check(cutIds.entries.minByOrNull { abs(it.key - game.cutFraction) }!!.value)
        cuts.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            game.cutFraction = cutIds.entries.first { it.value == id }.key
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
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    /** Einsatz-Tabelle: realer Score → Einsatz, die jetzige Zeile ist markiert. */
    private fun showBetTable() {
        val sheet = BottomSheetDialog(this)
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
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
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
            .putBoolean(KEY_CAMERA, cameraWanted)
            .apply()
    }

    private fun load() {
        tipsOnly = prefs.getBoolean(KEY_TIPS_ONLY, true)
        english = prefs.getBoolean(KEY_TIPS_EN, false)
        unitFr = prefs.getInt(KEY_UNIT, 0)
        cameraWanted = prefs.getBoolean(KEY_CAMERA, false)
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
        private const val KEY_CAMERA = "camera_on"

        /** So lange Pause nach einem Wort, dann zählt auch die letzte gesagte Karte. */
        private const val FLUSH_MS = 450L
    }
}
