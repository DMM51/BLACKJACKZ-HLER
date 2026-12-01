package ch.suarez.bjzaehler

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.annotation.SuppressLint
import android.hardware.camera2.CameraCharacteristics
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
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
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
import ch.suarez.bjzaehler.core.Fmt
import ch.suarez.bjzaehler.core.HandGrouper
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.SeatMapper
import ch.suarez.bjzaehler.core.SeatPoint
import ch.suarez.bjzaehler.core.Strategy
import ch.suarez.bjzaehler.core.Pip
import ch.suarez.bjzaehler.core.PipMerger
import ch.suarez.bjzaehler.core.Tile
import ch.suarez.bjzaehler.core.Tiler
import ch.suarez.bjzaehler.core.LensInfo
import ch.suarez.bjzaehler.core.Lenses
import ch.suarez.bjzaehler.core.ScaleController
import ch.suarez.bjzaehler.core.TrackEvent
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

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
    @Volatile
    private var detector: CardDetector? = null
    private var modelState = "KI-Modell wird geladen …"
    private lateinit var analysisExecutor: ExecutorService
    private var camera: Camera? = null

    // ---- Einstellungen ----
    private var speechOn = true
    private var speakAdvice = true
    private var showDebug = true // erkannte Kartenecken anzeigen (zum Testen)

    private val scaler = ScaleController() // nur im Analyse-Thread benutzt
    private var lensId = "" // gewähltes Objektiv ("" = Hauptkamera)
    private var lensOptions: List<LensOption> = emptyList()

    // Automatischer Fokus
    private var lastFocusAt = 0L
    private var lastFocusX = -1e6f
    private var lastFocusY = -1e6f
    private var seats = 1 // Anzahl Spielerplätze am Tisch
    private var mySeat = 0 // 0 = alle ansagen, sonst eigener Platz (1-basiert)
    private var seatPoints: List<SeatPoint> = emptyList() // Position jedes Platzes (normalisiert)
    private var calibrating = -1 // >= 0: als Nächstes wird dieser Platz angetippt
    @Volatile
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
        analysisExecutor = Executors.newSingleThreadExecutor()
        // KI-Modell im Hintergrund laden (vor dem ersten Kamerabild)
        analysisExecutor.execute {
            val d = CardDetector.load(applicationContext)
            detector = d
            runOnUiThread {
                modelState = if (d != null) "KI bereit" else "KI-Modell fehlt – bitte App neu installieren"
                statusText.text = modelState
            }
        }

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
                                Size(1920, 1080), // Full HD reicht für die KI und ist schnell

                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy -> analyze(proxy) }

            // Objektiv: gewähltes Rückkamera-Objektiv (z. B. Tele), sonst Hauptkamera
            lensOptions = backLenses(provider)
            val selector = lensOptions.firstOrNull { it.id == lensId }?.selector ?: CameraSelector.DEFAULT_BACK_CAMERA

            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, analysis)
                zoomBar.progress = 0
                btnTorch.isEnabled = camera?.cameraInfo?.hasFlashUnit() == true
                statusText.text = modelState
            } catch (e: Exception) {
                Log.e(TAG, "Kamera konnte nicht starten", e)
                statusText.text = "Kamera-Fehler: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private class LensOption(val id: String, val label: String, val selector: CameraSelector)

    /** Alle Rückkamera-Objektive, die das Handy für Apps freigibt, sortiert von Weitwinkel bis Tele. */
    @SuppressLint("UnsafeOptInUsageError")
    private fun backLenses(provider: ProcessCameraProvider): List<LensOption> {
        val found = provider.availableCameraInfos
            .filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            .mapNotNull { info ->
                try {
                    val c2 = Camera2CameraInfo.from(info)
                    val f = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    val sw = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
                    if (f == null || sw == null) null else Triple(info, LensInfo(c2.cameraId, f, sw), c2.cameraId)
                } catch (e: Exception) {
                    null
                }
            }
        if (found.isEmpty()) return emptyList()
        val ref = found.firstOrNull { it.third == "0" }?.second ?: found.first().second
        return found
            .map { (info, lens, id) -> Lenses.relativeZoom(lens, ref) to LensOption(id, "", info.cameraSelector) }
            .sortedBy { it.first }
            .map { (z, o) -> LensOption(o.id, Lenses.label(z), o.selector) }
    }

    /** Läuft im Hintergrund: KI-Erkennung auf dem aktuellen Kamerabild. */
    private fun analyze(proxy: ImageProxy) {
        val det = detector
        if (paused || det == null) {
            proxy.close()
            return
        }
        val rot = proxy.imageInfo.rotationDegrees
        val frame: Bitmap = try {
            proxy.toBitmap()
        } catch (e: Exception) {
            Log.w(TAG, "Kamerabild nicht lesbar", e)
            null
        } finally {
            proxy.close()
        } ?: return

        val w = if (rot % 180 == 0) frame.width else frame.height
        val h = if (rot % 180 == 0) frame.height else frame.width
        val t0 = SystemClock.elapsedRealtime()
        val band = Tiler.band(w, h, dealerZone * h)
        val inW = scaler.width
        val pips = try {
            det.detect(frame, rot, band, inW)
        } catch (e: Throwable) {
            Log.e(TAG, "KI-Erkennung fehlgeschlagen", e)
            emptyList()
        }
        frame.recycle()
        val ms = SystemClock.elapsedRealtime() - t0
        val cards = PipMerger.toCards(pips)
        // Eingabegrösse für das nächste Bild an die Kartengrösse anpassen
        val s = Tiler.inputSize(band, inW, inW * 2).third
        scaler.update(pips.map { it.box.h * s })
        handler.post { onFrame(cards, pips, w, h, band, ms, inW) }
    }

    /** Hauptthread: Karten verfolgen, zählen, Vorschläge und Anzeige aktualisieren. */
    private fun onFrame(dets: List<Detection>, pips: List<Pip>, imgW: Int, imgH: Int, band: Tile, ms: Long, inW: Int) {
        if (isDestroyed || paused) return
        val now = SystemClock.elapsedRealtime()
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

        val raw = if (showDebug) pips.map { OverlayView.Mark(it.box, it.code, false) } else emptyList()
        val round = evaluateRound(imgW, imgH, now)
        renderAdvice(round)
        drawOverlay(imgW, imgH, round, raw)
        overlay.setBand(band.y.toFloat() / imgH, (band.y + band.h).toFloat() / imgH)
        autoFocusOnCards(dets, band, imgW, now)
        if (calibrating < 0) {
            statusText.text = if (showDebug) {
                "KI · $inW px · $ms ms · Karten ${dets.size}"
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
        val liveMs = maxOf(LIVE_MS, tracker.frameInterval * 3)
        val live = tracker.allTracks.filter { it.confirmed && now - it.lastSeen < liveMs }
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

    /**
     * Automatischer Fokus auf die Karten: Schärfe und Belichtung werden auf die erkannten
     * Karten gelegt (ohne Karten auf die Mitte des Erkennungsbereichs). Neu fokussiert wird nur,
     * wenn sich die Karten deutlich verschoben haben oder spätestens alle 8 Sekunden.
     */
    private fun autoFocusOnCards(dets: List<Detection>, band: Tile, imgW: Int, now: Long) {
        val cam = camera ?: return
        if (calibrating >= 0) return
        val ix = if (dets.isEmpty()) imgW / 2f else dets.map { it.box.cx }.average().toFloat()
        val iy = if (dets.isEmpty()) band.y + band.h / 2f else dets.map { it.box.cy }.average().toFloat()
        val moved = kotlin.math.hypot(ix - lastFocusX, iy - lastFocusY) > imgW * 0.15f
        if (now - lastFocusAt < FOCUS_MIN_MS || (!moved && now - lastFocusAt < FOCUS_MAX_MS)) return
        val v = overlay.imageToView(ix, iy) ?: return
        lastFocusAt = now
        lastFocusX = ix
        lastFocusY = iy
        val point = previewView.meteringPointFactory.createPoint(v.first, v.second)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .disableAutoCancel()
            .build()
        cam.cameraControl.startFocusAndMetering(action)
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
        statusText.text = if (paused) "Kamera-Zählung pausiert" else modelState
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
        val lensPicker: NumberPicker? = if (lensOptions.size > 1) {
            box.addView(TextView(this).apply { text = "Objektiv (Tele = schärfer aus Distanz)" })
            NumberPicker(this).apply {
                minValue = 0
                maxValue = lensOptions.size - 1
                displayedValues = lensOptions.map { it.label }.toTypedArray()
                value = lensOptions.indexOfFirst { it.id == lensId }.takeIf { it >= 0 }
                    ?: lensOptions.indexOfFirst { it.label.startsWith("Haupt") }.coerceAtLeast(0)
                wrapSelectorWheel = false
            }.also { box.addView(it) }
        } else {
            box.addView(TextView(this).apply { text = "Objektiv: nur eines verfügbar (Zoom-Regler nutzen)" })
            null
        }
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
        val cbDebug = CheckBox(this).apply {
            text = "Erkannte Kartenecken anzeigen (grau, zum Testen)"
            isChecked = showDebug
        }
        box.addView(cbSpeech)
        box.addView(cbAdvice)
        box.addView(cbDebug)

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
                showDebug = cbDebug.isChecked
                if (seatPicker.value != seats) seatPoints = emptyList()
                seats = seatPicker.value
                mySeat = if (myPicker.value > seats) 0 else myPicker.value
                dealerZone = (zoneBar.progress + 20) / 100f
                announcer.enabled = speechOn
                val newLens = lensPicker?.let { lensOptions.getOrNull(it.value)?.id } ?: lensId
                if (newLens != lensId) {
                    lensId = newLens
                    startCamera()
                }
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
            .putBoolean(KEY_DEBUG, showDebug)
            .putInt(KEY_SEATS, seats)
            .putInt(KEY_MY_SEAT, mySeat)
            .putString(KEY_SEAT_POINTS, SeatMapper.serialize(seatPoints))
            .putFloat(KEY_ZONE, dealerZone)
            .putString(KEY_LENS, lensId)
            .apply()
    }

    private fun loadState() {
        counter.restore(prefs.getString(KEY_COUNT, null))
        speechOn = prefs.getBoolean(KEY_SPEECH, true)
        speakAdvice = prefs.getBoolean(KEY_ADVICE, true)
        showDebug = prefs.getBoolean(KEY_DEBUG, true)
        seats = prefs.getInt(KEY_SEATS, 1).coerceIn(1, SeatMapper.MAX_SEATS)
        mySeat = prefs.getInt(KEY_MY_SEAT, 0).coerceIn(0, seats)
        seatPoints = SeatMapper.parse(prefs.getString(KEY_SEAT_POINTS, null))
        dealerZone = prefs.getFloat(KEY_ZONE, 0.40f)
        lensId = prefs.getString(KEY_LENS, "") ?: ""
    }

    companion object {
        private const val TAG = "BJZaehler"
        private const val LIVE_MS = 2000L
        private const val FOCUS_MIN_MS = 2000L
        private const val FOCUS_MAX_MS = 8000L
        private const val ANNOUNCE_DELAY_MS = 1200L
        private const val KEY_COUNT = "count"
        private const val KEY_SPEECH = "speech"
        private const val KEY_ADVICE = "advice"
        private const val KEY_DEBUG = "debug"
        private const val KEY_SEATS = "seats"
        private const val KEY_MY_SEAT = "my_seat"
        private const val KEY_SEAT_POINTS = "seat_points"
        private const val KEY_ZONE = "zone"
        private const val KEY_LENS = "lens"
    }
}
