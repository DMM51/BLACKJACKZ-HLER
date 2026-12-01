package ch.suarez.bjzaehler

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import ch.suarez.bjzaehler.core.Advice
import ch.suarez.bjzaehler.core.Box
import ch.suarez.bjzaehler.core.CardCounter
import ch.suarez.bjzaehler.core.CardOnTable
import ch.suarez.bjzaehler.core.CardTracker
import ch.suarez.bjzaehler.core.Detection
import ch.suarez.bjzaehler.core.DetectionFilter
import ch.suarez.bjzaehler.core.Fmt
import ch.suarez.bjzaehler.core.HandGrouper
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.RankParser
import ch.suarez.bjzaehler.core.SeatMapper
import ch.suarez.bjzaehler.core.SeatPoint
import ch.suarez.bjzaehler.core.Strategy
import ch.suarez.bjzaehler.core.TrackEvent
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    // ---- Views ----
    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var statusText: TextView
    private lateinit var runningText: TextView
    private lateinit var trueText: TextView
    private lateinit var infoText: TextView
    private lateinit var adviceText: TextView
    private lateinit var recentText: TextView
    private lateinit var btnPause: MaterialButton
    private lateinit var btnTorch: MaterialButton
    private lateinit var zoomBar: SeekBar

    // ---- Logik ----
    private val counter = CardCounter(6)
    private val tracker = CardTracker()
    private lateinit var announcer: Announcer
    private lateinit var recognizer: TextRecognizer
    private lateinit var analysisExecutor: ExecutorService
    private var camera: Camera? = null

    // ---- Einstellungen ----
    private var speechOn = true
    private var speakAdvice = true
    private var germanFaces = false
    private var showDebug = true // gelesenen Text grau anzeigen (zum Testen)
    private var seats = 1 // Anzahl Spielerplätze am Tisch
    private var mySeat = 0 // 0 = alle ansagen, sonst eigener Platz (1-basiert)
    private var seatPoints: List<SeatPoint> = emptyList() // Position jedes Platzes (normalisiert)
    private var calibrating = -1 // >= 0: als Nächstes wird dieser Platz angetippt
    private var hiRes = true // Analyse in 4K (genauer, langsamer)
    private var dealerZone = 0.40f // oberer Bildanteil = Dealer

    @Volatile
    private var paused = false
    private var torchOn = false

    // ---- Ansage ----
    private val handler = Handler(Looper.getMainLooper())
    private var lastSpoken = ""
    private var spokenAdvice: List<String> = emptyList()
    private val announceRunnable = Runnable { announce(force = false) }

    private val prefs by lazy { getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                statusText.text = "Kamera-Berechtigung fehlt – bitte in den Android-Einstellungen erlauben."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        statusText = findViewById(R.id.statusText)
        runningText = findViewById(R.id.runningText)
        trueText = findViewById(R.id.trueText)
        infoText = findViewById(R.id.infoText)
        adviceText = findViewById(R.id.adviceText)
        recentText = findViewById(R.id.recentText)
        btnPause = findViewById(R.id.btnPause)
        btnTorch = findViewById(R.id.btnTorch)
        zoomBar = findViewById(R.id.zoomBar)

        loadState()

        announcer = Announcer(this)
        announcer.enabled = speechOn
        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        analysisExecutor = Executors.newSingleThreadExecutor()

        // Manuelle Eingabe (falls die Kamera eine Karte verpasst)
        findViewById<MaterialButton>(R.id.btnPlus).setOnClickListener { manual("(+)", 1) }
        findViewById<MaterialButton>(R.id.btnZero).setOnClickListener { manual("(0)", 0) }
        findViewById<MaterialButton>(R.id.btnMinus).setOnClickListener { manual("(−)", -1) }
        findViewById<MaterialButton>(R.id.btnUndo).setOnClickListener {
            if (counter.undo() != null) onCountChanged()
        }

        findViewById<MaterialButton>(R.id.btnShoe).setOnClickListener { confirmNewShoe() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener { showSettings() }
        btnPause.setOnClickListener { togglePause() }
        btnTorch.setOnClickListener {
            torchOn = !torchOn
            camera?.cameraControl?.enableTorch(torchOn)
            btnTorch.text = if (torchOn) "Licht aus" else "Licht"
        }
        // Tippen auf den Zählstand = sofort ansagen
        findViewById<LinearLayout>(R.id.countPanel).setOnClickListener { announce(force = true) }

        zoomBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                camera?.cameraControl?.setLinearZoom(progress / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Plätze antippen (nur im Einstell-Modus)
        overlay.setOnTouchListener { _, ev ->
            if (calibrating < 0) return@setOnTouchListener false
            if (ev.action == MotionEvent.ACTION_UP) {
                val pt = overlay.viewToImage(ev.x, ev.y)
                if (pt != null) onSeatTapped(pt.first, pt.second)
            }
            true
        }

        refreshCount()
        renderAdvice(null)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        saveState()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        analysisExecutor.shutdown()
        recognizer.close()
        announcer.shutdown()
    }

    // =====================================================================
    // Kamera + Texterkennung
    // =====================================================================

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val ratio = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY

            val preview = Preview.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                .build()
            preview.setSurfaceProvider(previewView.surfaceProvider)

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratio)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                // 4K: kleine Kartenecken (z. B. auf einem Bildschirm) werden lesbar
                                if (hiRes) Size(3840, 2160) else Size(1920, 1080),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy -> analyze(proxy) }

            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                btnTorch.isEnabled = camera?.cameraInfo?.hasFlashUnit() == true
                statusText.text = "Kamera aktiv"
            } catch (e: Exception) {
                Log.e(TAG, "Kamera konnte nicht starten", e)
                statusText.text = "Kamera-Fehler: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || paused) {
            proxy.close()
            return
        }
        val rot = proxy.imageInfo.rotationDegrees
        val w = if (rot % 180 == 0) proxy.width else proxy.height
        val h = if (rot % 180 == 0) proxy.height else proxy.width
        val input = InputImage.fromMediaImage(media, rot)
        recognizer.process(input)
            .addOnSuccessListener { text -> onText(text, w, h) }
            .addOnFailureListener { e -> Log.w(TAG, "Texterkennung fehlgeschlagen", e) }
            .addOnCompleteListener { proxy.close() }
    }

    /** Zähler, warum mögliche Karten verworfen wurden (für die Test-Anzeige). */
    private class Rejects {
        var angle = 0
        var size = 0
        var line = 0
    }

    /** Liest aus dem OCR-Ergebnis alle Karten-Indizes (Rang in der Kartenecke). */
    private fun extractDetections(
        text: Text,
        imgH: Int,
        raw: MutableList<OverlayView.Mark>?,
        rej: Rejects,
    ): List<Detection> {
        val out = ArrayList<Detection>()
        val maxH = imgH * 0.2f
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val els = line.elements
                if (els.isEmpty()) continue
                if (raw != null) {
                    for (el in els) {
                        val bb = el.boundingBox ?: continue
                        // nur kurze Texte beschriften (mögliche Kartenecken), sonst nur Rahmen
                        raw += OverlayView.Mark(
                            Box(bb.left.toFloat(), bb.top.toFloat(), bb.right.toFloat(), bb.bottom.toFloat()),
                            if (el.text.length <= 2) el.text else "",
                            false,
                        )
                    }
                }
                // Zeilen mit normalem Text (z. B. "PAYS 3 TO 2") komplett ignorieren
                val words = els.map { it.text }
                val tokens = RankParser.parseLine(words, germanFaces)
                if (tokens == null) {
                    if (words.any { RankParser.parse(it, germanFaces) != null }) rej.line++
                    continue
                }
                for ((i, el) in els.withIndex()) {
                    val tok = tokens[i] ?: continue
                    val bb = el.boundingBox ?: continue
                    if (abs(el.angle) > MAX_ANGLE) { // nur aufrechte Ecke -> jede Karte nur 1x
                        rej.angle++
                        continue
                    }
                    val hgt = bb.height().toFloat()
                    if (hgt < MIN_HEIGHT_PX || hgt > maxH) {
                        rej.size++
                        continue
                    }
                    // Bei "Q♥" nur den Rang-Teil als Box nehmen
                    val right = if (tok.partial) minOf(bb.right.toFloat(), bb.left + hgt * 0.9f) else bb.right.toFloat()
                    out += Detection(tok.rank, Box(bb.left.toFloat(), bb.top.toFloat(), right, bb.bottom.toFloat()))
                }
            }
        }
        return DetectionFilter.suppressStacked(out)
    }

    private fun onText(text: Text, imgW: Int, imgH: Int) {
        if (isDestroyed || paused) return
        val now = SystemClock.elapsedRealtime()
        val raw = if (showDebug) ArrayList<OverlayView.Mark>() else null
        val rej = Rejects()
        val dets = extractDetections(text, imgH, raw, rej)
        val events = tracker.update(dets, now)

        var changed = false
        for (ev in events) {
            when (ev) {
                is TrackEvent.NewCard -> {
                    val entry = counter.addRank(ev.rank, fromCamera = true)
                    ev.track.entryId = entry.id
                    changed = true
                }
                is TrackEvent.Corrected -> {
                    val id = ev.track.entryId
                    if (id != null && counter.correct(id, ev.newRank)) changed = true
                }
                is TrackEvent.TableCleared -> Unit // neue Runde, Zählung läuft weiter
            }
        }

        val round = evaluateRound(imgW, imgH, now)
        renderAdvice(round)
        drawOverlay(imgW, imgH, round, raw.orEmpty())
        if (calibrating < 0) {
            statusText.text = if (showDebug) {
                val textCount = text.textBlocks.sumOf { b -> b.lines.sumOf { it.elements.size } }
                "${imgH}p · Text $textCount · Karten ${dets.size} · verworfen: Winkel ${rej.angle}, Grösse ${rej.size}, Zeile ${rej.line}"
            } else {
                "Karten im Bild: ${dets.size}"
            }
        }

        if (changed) onCountChanged()
    }

    // =====================================================================
    // Runde auswerten: Dealer-Karte + Spieler-Hände (nach Platz) -> Vorschläge
    // =====================================================================

    /** @param seat 0-basierter Platz, @param name z. B. "Platz 2" oder "Platz 2b" */
    private class HandView(val cards: List<CardOnTable>, val advice: Advice?, val seat: Int, val name: String)

    private class RoundView(
        val upcard: Rank?,
        val upcardBox: Box?,
        val dealerCards: Int,
        val hands: List<HandView>,
    )

    private fun evaluateRound(imgW: Int, imgH: Int, now: Long): RoundView {
        val zoneY = dealerZone * imgH
        val live = tracker.allTracks.filter { it.confirmed && now - it.lastSeen < LIVE_MS }
        val dealer = live.filter { it.box.cy < zoneY }.sortedBy { it.confirmedAt }
        val up = dealer.firstOrNull()
        val upRank = up?.countedRank

        val playerCards = live
            .filter { it.box.cy >= zoneY }
            .mapNotNull { t -> t.countedRank?.let { CardOnTable(it, t.box.cx, t.box.cy, t.box.h) } }
        val tc = counter.trueCount

        // Hände bilden und jedem Platz im Halbkreis zuordnen
        val grouped = HandGrouper.group(playerCards).map { hand ->
            val mx = hand.map { it.cx }.average().toFloat()
            val my = hand.map { it.cy }.average().toFloat()
            SeatMapper.nearestSeat(mx, my, imgW, imgH, activeSeatPoints()) to hand
        }.sortedWith(compareBy({ it.first }, { p -> p.second.minOf { it.cx } }))

        val perSeat = grouped.groupingBy { it.first }.eachCount()
        val seenInSeat = HashMap<Int, Int>()
        val hands = grouped.mapIndexed { i, (seat, hand) ->
            val adv = if (upRank != null && hand.size >= 2 && dealer.size < 2) {
                Strategy.advise(hand.map { it.rank }, upRank, tc)
            } else {
                null
            }
            val name = if (seats > 1) {
                val n = (seenInSeat[seat] ?: 0) + 1
                seenInSeat[seat] = n
                val suffix = if ((perSeat[seat] ?: 1) > 1) ('a' + (n - 1)).toString() else ""
                "Platz ${seat + 1}$suffix"
            } else {
                if (grouped.size > 1) "Hand ${i + 1}" else ""
            }
            HandView(hand, adv, seat, name)
        }
        return RoundView(upRank, up?.box, dealer.size, hands)
    }

    private fun renderAdvice(round: RoundView?) {
        val lines = ArrayList<String>()
        val spoken = ArrayList<String>()
        if (round != null && round.hands.isNotEmpty()) {
            when {
                round.upcard == null -> lines += "Vorschlag: warte auf Dealer-Karte (oberer Bildteil)"
                round.dealerCards >= 2 -> lines += "Dealer ist am Zug"
                else -> {
                    if (round.upcard == Rank.ACE) {
                        val ins = Strategy.takeInsurance(counter.trueCount)
                        lines += if (ins) "Versicherung: JA (TC ≥ +3)" else "Versicherung: nein"
                        if (ins) spoken += "Versicherung nehmen"
                    }
                    // Angesagt wird nur "mein Platz" (oder alle, wenn keiner gewählt)
                    val mine = round.hands.filter { mySeat == 0 || seats <= 1 || it.seat == mySeat - 1 }
                    for (hv in round.hands) {
                        val a = hv.advice ?: continue
                        val prefix = if (hv.name.isEmpty()) "➜ " else "${hv.name}: "
                        val dev = a.note?.let { " · $it" } ?: ""
                        lines += "$prefix${a.move.de.uppercase()}  (${a.hand})$dev"
                        if (hv in mine) {
                            spoken += if (mine.size > 1 && hv.name.isNotEmpty()) "${hv.name} ${a.move.de}" else a.move.de
                        }
                    }
                }
            }
        }
        adviceText.text = if (lines.isEmpty()) "Vorschlag erscheint, sobald Dealer- und Spielerkarten im Bild sind" else lines.joinToString("\n")
        spokenAdvice = spoken
    }

    private fun drawOverlay(imgW: Int, imgH: Int, round: RoundView, raw: List<OverlayView.Mark>) {
        val marks = tracker.allTracks.map { t ->
            val label = t.countedRank?.label ?: t.majority().first.label
            OverlayView.Mark(t.box, label, t.confirmed)
        }
        val labels = ArrayList<OverlayView.Label>()
        round.upcardBox?.let { labels += OverlayView.Label(it.left, it.top, "Dealer", false) }
        for (hv in round.hands) {
            val left = hv.cards.minOf { it.cx - it.h }
            val top = hv.cards.minOf { it.cy - it.h }
            val total = Strategy.value(hv.cards.map { it.rank })
            val txt = buildString {
                if (seats > 1) append("P").append(hv.name.removePrefix("Platz ")).append(" · ")
                append(if (total.soft) "Soft ${total.total}" else "${total.total}")
                hv.advice?.let { append(" → ").append(it.move.de) }
            }
            labels += OverlayView.Label(left, top, txt, hv.advice != null)
        }
        overlay.show(imgW, imgH, dealerZone, marks, labels, raw, if (seats > 1) activeSeatPoints() else emptyList(), mySeat)
    }

    /** Angetippte Plätze, sonst Vorgabe-Halbkreis. */
    private fun activeSeatPoints(): List<SeatPoint> =
        if (seatPoints.size == seats) seatPoints else SeatMapper.defaultPoints(seats, dealerZone)

    private fun startSeatCalibration() {
        if (seats <= 1) {
            statusText.text = "Erst unter Optionen mehr als 1 Spielerplatz wählen"
            return
        }
        seatPoints = emptyList()
        calibrating = 0
        statusText.text = "Tippe ins Bild, wo die Karten von Platz 1 liegen (von $seats)"
    }

    private fun onSeatTapped(x: Float, y: Float) {
        val img = overlay.imageSize() ?: return
        seatPoints = seatPoints + SeatPoint(x / img.first, y / img.second)
        calibrating++
        if (calibrating >= seats) {
            calibrating = -1
            saveState()
            statusText.text = "Plätze gespeichert"
        } else {
            statusText.text = "Tippe auf Platz ${calibrating + 1} (von $seats)"
        }
    }

    // =====================================================================
    // Zählstand, Ansage, Bedienung
    // =====================================================================

    private fun manual(label: String, value: Int) {
        counter.add(label, value, fromCamera = false)
        onCountChanged()
    }

    private fun onCountChanged() {
        refreshCount()
        saveState()
        handler.removeCallbacks(announceRunnable)
        handler.postDelayed(announceRunnable, ANNOUNCE_DELAY_MS)
    }

    private fun refreshCount() {
        val rc = counter.runningCount
        val tc = counter.trueCount
        runningText.text = Fmt.signedInt(rc)
        runningText.setTextColor(colorFor(rc.toDouble()))
        trueText.text = Fmt.signed1(tc)
        trueText.setTextColor(colorFor(tc))
        infoText.text = "Karten ${counter.cardsSeen} · Decks übrig ${Fmt.dec1(counter.decksRemaining)}/${counter.decks}" +
            " · Einsatz ${counter.betUnits} E · Vorteil ${Fmt.signed1(counter.edgePercent)} %"
        val recent = counter.recent(14)
        recentText.text = if (recent.isEmpty()) "Noch keine Karten gezählt" else "Letzte: " + recent.joinToString("  ") { it.label }
    }

    private fun colorFor(v: Double): Int = ContextCompat.getColor(
        this,
        when {
            v >= 0.05 -> R.color.positive
            v <= -0.05 -> R.color.negative
            else -> R.color.text
        },
    )

    private fun announce(force: Boolean) {
        val parts = ArrayList<String>()
        parts += "Count ${Fmt.spokenInt(counter.runningCount)}"
        parts += "True Count ${Fmt.spoken1(counter.trueCount)}"
        if (speakAdvice) parts += spokenAdvice
        val sentence = parts.joinToString(". ") + "."
        if (!force && sentence == lastSpoken) return
        lastSpoken = sentence
        announcer.speak(sentence)
    }

    private fun confirmNewShoe() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Neuer Shoe?")
            .setMessage("Zählstand auf 0 setzen (neu gemischt).")
            .setPositiveButton("Ja, neu") { _, _ ->
                counter.resetShoe()
                tracker.clear()
                overlay.clear()
                renderAdvice(null)
                lastSpoken = ""
                refreshCount()
                saveState()
                announcer.speak("Neuer Shoe. Count null.")
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun togglePause() {
        paused = !paused
        btnPause.text = if (paused) "Weiter" else "Pause"
        statusText.text = if (paused) "Kamera-Zählung pausiert" else "Kamera aktiv"
        if (paused) overlay.clear()
    }

    private fun showSettings() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        box.addView(TextView(this).apply { text = "Anzahl Decks im Shoe" })
        val picker = NumberPicker(this).apply {
            minValue = CardCounter.MIN_DECKS
            maxValue = CardCounter.MAX_DECKS
            value = counter.decks
            wrapSelectorWheel = false
        }
        box.addView(picker)
        box.addView(TextView(this).apply { text = "Spielerplätze am Tisch (Halbkreis)" })
        val seatPicker = NumberPicker(this).apply {
            minValue = 1
            maxValue = SeatMapper.MAX_SEATS
            value = seats
            wrapSelectorWheel = false
        }
        box.addView(seatPicker)
        box.addView(TextView(this).apply { text = "Mein Platz (nur dieser wird angesagt)" })
        val myPicker = NumberPicker(this).apply {
            minValue = 0
            maxValue = SeatMapper.MAX_SEATS
            displayedValues = arrayOf("alle") + (1..SeatMapper.MAX_SEATS).map { it.toString() }
            value = mySeat
            wrapSelectorWheel = false
        }
        box.addView(myPicker)
        val cbSpeech = CheckBox(this).apply {
            text = "Sprachansage (Count und True Count)"
            isChecked = speechOn
        }
        val cbAdvice = CheckBox(this).apply {
            text = "Zug-Vorschlag mit ansagen"
            isChecked = speakAdvice
        }
        val cbGerman = CheckBox(this).apply {
            text = "Deutsche Kartenindizes (B = Bube, D = Dame)"
            isChecked = germanFaces
        }
        val cbDebug = CheckBox(this).apply {
            text = "Gelesenen Text anzeigen (grau, zum Testen)"
            isChecked = showDebug
        }
        box.addView(cbSpeech)
        box.addView(cbAdvice)
        box.addView(cbGerman)
        val cbHiRes = CheckBox(this).apply {
            text = "Hohe Auflösung (4K): erkennt kleine Karten, etwas langsamer"
            isChecked = hiRes
        }
        box.addView(cbDebug)
        box.addView(cbHiRes)

        val zoneLabel = TextView(this)
        fun zoneText(p: Int) = "Dealer-Zone (oberer Bildteil): ${p + 20} %"
        val zoneBar = SeekBar(this).apply {
            max = 60
            progress = ((dealerZone * 100).toInt() - 20).coerceIn(0, 60)
        }
        zoneLabel.text = zoneText(zoneBar.progress)
        zoneBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                zoneLabel.text = zoneText(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        box.addView(zoneLabel)
        box.addView(zoneBar)

        MaterialAlertDialogBuilder(this)
            .setTitle("Einstellungen")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK") { _, _ ->
                counter.decks = picker.value
                speechOn = cbSpeech.isChecked
                speakAdvice = cbAdvice.isChecked
                germanFaces = cbGerman.isChecked
                showDebug = cbDebug.isChecked
                if (seatPicker.value != seats) seatPoints = emptyList()
                seats = seatPicker.value
                mySeat = if (myPicker.value > seats) 0 else myPicker.value
                val resChanged = cbHiRes.isChecked != hiRes
                hiRes = cbHiRes.isChecked
                if (resChanged) startCamera()
                dealerZone = (zoneBar.progress + 20) / 100f
                announcer.enabled = speechOn
                saveState()
                refreshCount()
            }
            .setNeutralButton("Plätze antippen") { _, _ ->
                if (seatPicker.value != seats) seatPoints = emptyList()
                seats = seatPicker.value
                mySeat = if (myPicker.value > seats) 0 else myPicker.value
                saveState()
                startSeatCalibration()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // =====================================================================
    // Speichern / Laden
    // =====================================================================

    private fun saveState() {
        prefs.edit()
            .putString(KEY_COUNT, counter.serialize())
            .putBoolean(KEY_SPEECH, speechOn)
            .putBoolean(KEY_ADVICE, speakAdvice)
            .putBoolean(KEY_GERMAN, germanFaces)
            .putBoolean(KEY_DEBUG, showDebug)
            .putInt(KEY_SEATS, seats)
            .putInt(KEY_MY_SEAT, mySeat)
            .putString(KEY_SEAT_POINTS, SeatMapper.serialize(seatPoints))
            .putBoolean(KEY_HIRES, hiRes)
            .putFloat(KEY_ZONE, dealerZone)
            .apply()
    }

    private fun loadState() {
        counter.restore(prefs.getString(KEY_COUNT, null))
        speechOn = prefs.getBoolean(KEY_SPEECH, true)
        speakAdvice = prefs.getBoolean(KEY_ADVICE, true)
        germanFaces = prefs.getBoolean(KEY_GERMAN, false)
        showDebug = prefs.getBoolean(KEY_DEBUG, true)
        seats = prefs.getInt(KEY_SEATS, 1).coerceIn(1, SeatMapper.MAX_SEATS)
        mySeat = prefs.getInt(KEY_MY_SEAT, 0).coerceIn(0, seats)
        seatPoints = SeatMapper.parse(prefs.getString(KEY_SEAT_POINTS, null))
        hiRes = prefs.getBoolean(KEY_HIRES, true)
        dealerZone = prefs.getFloat(KEY_ZONE, 0.40f)
    }

    companion object {
        private const val TAG = "BJZaehler"
        private const val MAX_ANGLE = 70f // Karten im Halbkreis liegen schräg
        private const val MIN_HEIGHT_PX = 6f
        private const val LIVE_MS = 2000L
        private const val ANNOUNCE_DELAY_MS = 1200L
        private const val KEY_COUNT = "count"
        private const val KEY_SPEECH = "speech"
        private const val KEY_ADVICE = "advice"
        private const val KEY_GERMAN = "german"
        private const val KEY_DEBUG = "debug"
        private const val KEY_SEATS = "seats"
        private const val KEY_MY_SEAT = "my_seat"
        private const val KEY_SEAT_POINTS = "seat_points"
        private const val KEY_HIRES = "hires"
        private const val KEY_ZONE = "zone"
    }
}
