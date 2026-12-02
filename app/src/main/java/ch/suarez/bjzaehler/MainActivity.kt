package ch.suarez.bjzaehler

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ch.suarez.bjzaehler.core.ArgbImage
import ch.suarez.bjzaehler.core.CardCounter
import ch.suarez.bjzaehler.core.CardFinder
import ch.suarez.bjzaehler.core.CardObs
import ch.suarez.bjzaehler.core.CardSide
import ch.suarez.bjzaehler.core.Fmt
import ch.suarez.bjzaehler.core.Fusion
import ch.suarez.bjzaehler.core.HandInfo
import ch.suarez.bjzaehler.core.LensInfo
import ch.suarez.bjzaehler.core.Lenses
import ch.suarez.bjzaehler.core.Move
import ch.suarez.bjzaehler.core.Pip
import ch.suarez.bjzaehler.core.Pt
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.Readout
import ch.suarez.bjzaehler.core.RoundBuilder
import ch.suarez.bjzaehler.core.RoundInfo
import ch.suarez.bjzaehler.core.TableCard
import ch.suarez.bjzaehler.core.TableEvent
import ch.suarez.bjzaehler.core.TableLayout
import ch.suarez.bjzaehler.core.TableTracker
import ch.suarez.bjzaehler.core.TableView
import ch.suarez.bjzaehler.core.Tile
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    // ---- Views ----
    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var statusText: TextView
    private lateinit var runningText: TextView
    private lateinit var trueText: TextView
    private lateinit var decksText: TextView
    private lateinit var betText: TextView
    private lateinit var edgeText: TextView
    private lateinit var btnPause: MaterialButton
    private lateinit var btnTorch: MaterialButton
    private lateinit var zoomBar: SeekBar

    // ---- Logik (Hauptthread) ----
    private val counter = CardCounter(6)
    private val tracker = TableTracker()
    private val entryCards = HashMap<Long, TableCard>()
    private var layout: TableLayout? = null
    private var round: RoundInfo = RoundInfo.EMPTY
    private var lastView: TableView? = null
    private var imgW = 0
    private var imgH = 0
    @Volatile private var frameNo = 0L

    // ---- Erkennung (Analyse-Thread) ----
    private val finder = CardFinder()
    private lateinit var analysisExecutor: ExecutorService
    @Volatile private var detector: CardDetector? = null
    @Volatile private var kiWanted = true
    @Volatile private var paused = false
    @Volatile private var focalPerWidth = 0f // Brennweite / Sensorbreite (0 = unbekannt)
    @Volatile private var zoomRatio = 1f
    private var pixels = IntArray(0)
    private var pitchEma = Float.NaN
    private var rollEma = Float.NaN

    // ---- Bildschirm-Kontrolle: scharfes Kontrollbild prüft, was das Livebild verpasst ----
    private var imageCapture: ImageCapture? = null
    private var checkOn = true
    @Volatile private var checkBusy = false
    private var lastCheckAt = 0L
    private var checkInfo = ""
    private var checkInfoAt = 0L
    private val checkFinder = CardFinder(segWidth = 1280)
    private var checkPixels = IntArray(0)
    private var hints: List<Hint> = emptyList()
    private var hintsAt = 0L
    private val spokenProblems = HashSet<String>()

    /** Einzelne KI-Ecke ohne erkannte Karte: Hinweis zum Prüfen (antippen = zählen). */
    private class Hint(val at: Pt, val rank: Rank, val size: Float)

    private class CheckResult(val obs: List<CardObs>, val hints: List<Hint>, val ms: Long)

    private lateinit var tilt: TiltSensor
    private lateinit var announcer: Announcer
    private var camera: Camera? = null
    private var lensOptions: List<LensOption> = emptyList()

    // ---- Einstellungen ----
    private var seats = 3
    private var dealerFar = true
    private var speakCount = true
    private var speakAdvice = true
    private var kiOn = true
    private var lensId = ""
    private var torchOn = false
    private var setupMode = false

    // ---- Ansage ----
    private val handler = Handler(Looper.getMainLooper())
    private var countDirty = false
    private var lastSpokenCount = ""
    private val spokenAdvice = HashMap<String, Move>()
    private var spokenInsurance: Boolean? = null
    private var pendingAdvice = ArrayList<String>()
    private val speechRunnable = Runnable { flushSpeech() }

    // Automatischer Fokus
    private var lastFocusAt = 0L
    private var lastFocusX = -1e6f
    private var lastFocusY = -1e6f

    private var dragTarget = 0 // Tisch einrichten: 1 = Dealer-Punkt, 2 = Breite, 3 = Tiefe
    private var layoutCustom = false // vom Benutzer eingerichtet: nicht automatisch anpassen
    private var autoFitDone = false // pro Runde höchstens einmal automatisch anpassen

    private val prefs by lazy { getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else statusText.text = "Kamera-Berechtigung fehlt"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        statusText = findViewById(R.id.statusText)
        runningText = findViewById(R.id.runningText)
        trueText = findViewById(R.id.trueText)
        decksText = findViewById(R.id.decksText)
        betText = findViewById(R.id.betText)
        edgeText = findViewById(R.id.edgeText)
        btnPause = findViewById(R.id.btnPause)
        btnTorch = findViewById(R.id.btnTorch)
        zoomBar = findViewById(R.id.zoomBar)

        loadState()
        announcer = Announcer(this)
        tilt = TiltSensor(this)
        analysisExecutor = Executors.newSingleThreadExecutor()
        analysisExecutor.execute {
            val d = CardDetector.load(applicationContext)
            detector = d
            if (d == null) runOnUiThread { statusText.text = "KI-Kontrolle nicht verfügbar" }
        }

        findViewById<View>(R.id.countPanel).setOnClickListener { readAloud() }
        findViewById<MaterialButton>(R.id.btnSpeak).setOnClickListener { readAloud() }
        findViewById<MaterialButton>(R.id.btnUndo).setOnClickListener { undo() }
        findViewById<MaterialButton>(R.id.btnAdd).setOnClickListener { pickRank("Karte eingeben", null) { r -> if (r != null) manualAdd(r) } }
        findViewById<MaterialButton>(R.id.btnShoe).setOnClickListener { confirmNewShoe() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener { showSettings() }
        btnPause.setOnClickListener { togglePause() }
        btnTorch.setOnClickListener {
            torchOn = !torchOn
            camera?.cameraControl?.enableTorch(torchOn)
        }
        zoomBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                camera?.cameraControl?.setLinearZoom(progress / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        overlay.setOnTouchListener { _, ev -> onOverlayTouch(ev) }

        refreshCount()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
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

    override fun onResume() {
        super.onResume()
        tilt.start()
    }

    override fun onPause() {
        super.onPause()
        tilt.stop()
        saveState()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        analysisExecutor.shutdown()
        announcer.shutdown()
    }

    // =====================================================================
    // Kamera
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
                            ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy -> analyze(proxy) }

            lensOptions = backLenses(provider)
            val opt = lensOptions.firstOrNull { it.id == lensId }
            val selector = opt?.selector ?: CameraSelector.DEFAULT_BACK_CAMERA
            focalPerWidth = (opt ?: lensOptions.firstOrNull { it.id == "0" } ?: lensOptions.firstOrNull())
                ?.let { it.info.focalMm / it.info.sensorWidthMm } ?: 0f

            // Kontrollbild in voller Auflösung (gleicher 16:9-Ausschnitt wie das Livebild)
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratio)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(3840, 2160), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                        )
                        .build(),
                )
                .build()

            try {
                provider.unbindAll()
                val cam = try {
                    provider.bindToLifecycle(this, selector, preview, analysis, capture).also { imageCapture = capture }
                } catch (e: Exception) {
                    // Gerät kann nicht drei Kamera-Ströme: Kontrolle liest dann das Bildschirmbild
                    Log.w(TAG, "Kontrollbild nicht möglich, nutze Bildschirmbild", e)
                    provider.unbindAll()
                    imageCapture = null
                    provider.bindToLifecycle(this, selector, preview, analysis)
                }
                camera = cam
                zoomBar.progress = 0
                btnTorch.isEnabled = cam.cameraInfo.hasFlashUnit()
                cam.cameraInfo.zoomState.observe(this) { zs -> zoomRatio = zs.zoomRatio }
                statusText.text = "Bereit"
            } catch (e: Exception) {
                Log.e(TAG, "Kamera konnte nicht starten", e)
                statusText.text = "Kamera-Fehler: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private class LensOption(val id: String, val label: String, val selector: CameraSelector, val info: LensInfo)

    @SuppressLint("UnsafeOptInUsageError")
    private fun backLenses(provider: ProcessCameraProvider): List<LensOption> {
        val found = provider.availableCameraInfos
            .filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            .mapNotNull { info ->
                try {
                    val c2 = Camera2CameraInfo.from(info)
                    val f = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    val sz = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    if (f == null || sz == null) null else info to LensInfo(c2.cameraId, f, max(sz.width, sz.height))
                } catch (e: Exception) {
                    null
                }
            }
        if (found.isEmpty()) return emptyList()
        val ref = found.firstOrNull { it.second.id == "0" }?.second ?: found.first().second
        return found
            .map { (info, lens) -> Lenses.relativeZoom(lens, ref) to (info to lens) }
            .sortedBy { it.first }
            .map { (z, p) -> LensOption(p.second.id, Lenses.label(z), p.first.cameraSelector, p.second) }
    }

    /** Ergebnis eines Kamerabilds (im Analyse-Thread berechnet). */
    private class Frame(
        val obs: List<CardObs>,
        val w: Int,
        val h: Int,
        val view: TableView,
        val ms: Long,
        val small: Boolean,
        val ki: Boolean,
    )

    /** Analyse-Thread: ganze Karten finden, lesen, KI-Kontrolle. */
    private fun analyze(proxy: ImageProxy) {
        if (paused) {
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
        try {
            val t0 = SystemClock.elapsedRealtime()
            val upright = if (rot % 360 == 0) frame else Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
            val w = upright.width
            val h = upright.height
            if (pixels.size != w * h) pixels = IntArray(w * h)
            upright.getPixels(pixels, 0, w, 0, 0, w, h)
            if (upright !== frame) upright.recycle()

            // Blick auf den Tisch: Neigung vom Lagesensor (geglättet mit dem Feinabgleich der Karten)
            val focal = if (focalPerWidth > 0f) focalPerWidth * max(w, h) * zoomRatio else TableView.defaultFocal(w, h) * zoomRatio
            // Lage aus dem Sensor, fein abgeglichen an den Karten selbst (bis an die Grenzen:
            // sehr flach und seitlich geneigt)
            val sensorPitch = if (tilt.valid) tilt.pitchDeg.coerceIn(TableView.MIN_PITCH, 90f) else 50f
            val sensorRoll = if (tilt.valid) tilt.rollDeg.coerceIn(-TableView.MAX_ROLL, TableView.MAX_ROLL) else 0f
            val baseP = if (pitchEma.isNaN()) sensorPitch else pitchEma
            val baseR = if (rollEma.isNaN()) sensorRoll else rollEma
            val view0 = TableView.of(w, h, baseP, focal, baseR)
            val found = finder.find(ArgbImage(w, h, pixels), view0)
            val calP = finder.calibratedPitch
            val calR = finder.calibratedRoll
            if (found.size >= 2 && !calP.isNaN()) {
                val tp = calP.coerceIn(sensorPitch - 18f, sensorPitch + 18f)
                pitchEma = if (pitchEma.isNaN()) tp else pitchEma * 0.8f + tp * 0.2f
                rollEma = if (rollEma.isNaN()) calR else rollEma * 0.8f + calR * 0.2f
            } else {
                pitchEma = if (pitchEma.isNaN()) sensorPitch else pitchEma * 0.9f + sensorPitch * 0.1f
                if (rollEma.isNaN()) rollEma = sensorRoll
            }
            val view = TableView.of(w, h, pitchEma, focal, rollEma)

            // KI-Kontrolle: Eck-Indizes nur im Bereich der gefundenen Karten lesen
            var pips: List<Pip>? = null
            val det = detector
            // (bei neuen Karten jedes 2. Bild, sonst jedes 8. – das Modell braucht Rechenzeit)
            val fn = frameNo
            if (kiOn && det != null && found.isNotEmpty() && ((kiWanted && fn % 2 == 0L) || fn % 8 == 0L)) {
                val l = found.minOf { it.quad.left }
                val r = found.maxOf { it.quad.right }
                val tp = found.minOf { it.quad.top }
                val bt = found.maxOf { it.quad.bottom }
                val pad = found.maxOf { it.longSide } * 0.15f
                val x0 = (l - pad).toInt().coerceIn(0, w - 1)
                val y0 = (tp - pad).toInt().coerceIn(0, h - 1)
                val x1 = (r + pad).toInt().coerceIn(x0 + 1, w)
                val y1 = (bt + pad).toInt().coerceIn(y0 + 1, h)
                val medLong = found.map { it.longSide }.sorted()[found.size / 2]
                val targetW = ((x1 - x0) * (280f / medLong)).toInt().coerceIn(320, 1280)
                pips = try {
                    det.detect(frame, rot, Tile(x0, y0, x1 - x0, y1 - y0), targetW)
                } catch (e: Throwable) {
                    Log.e(TAG, "KI-Erkennung fehlgeschlagen", e)
                    null
                }
            }
            val obs = Fusion.combine(found, pips, view)
            val small = found.any { kotlin.math.sqrt(it.quad.area) < CardFinder.MIN_READABLE_PX * 1.2f }
            val ms = SystemClock.elapsedRealtime() - t0
            val f = Frame(obs, w, h, view, ms, small, pips != null)
            handler.post { onFrame(f) }
        } catch (e: Throwable) {
            Log.e(TAG, "Analyse fehlgeschlagen", e)
        } finally {
            frame.recycle()
        }
    }

    /** Hauptthread: verfolgen, zählen, Vorschläge, Anzeige, Ansage. */
    private fun onFrame(f: Frame) {
        if (isDestroyed || paused) return
        frameNo++
        val now = SystemClock.elapsedRealtime()
        imgW = f.w
        imgH = f.h
        lastView = f.view
        if (layout == null) {
            layout = TableLayout.defaultFor(f.view, f.w, f.h, seats, dealerFar)
            saveState()
        }
        val lay = layout!!

        var changed = false
        for (ev in tracker.update(f.obs, now)) {
            when (ev) {
                is TableEvent.Counted -> {
                    val e = counter.addRank(ev.rank, fromCamera = true)
                    ev.card.entryId = e.id
                    entryCards[e.id] = ev.card
                    changed = true
                }
                is TableEvent.Corrected -> {
                    val id = ev.card.entryId
                    if (id != null && counter.correct(id, ev.newRank)) changed = ev.oldRank.hiLo != ev.newRank.hiLo || changed
                }
                is TableEvent.RoundCleared -> onRoundCleared()
            }
        }
        entryCards.values.retainAll { c -> tracker.all.contains(c) }
        kiWanted = tracker.all.any { !it.counted && !it.faceDown && !it.manual }

        round = RoundBuilder.build(tracker.all, lay, f.view, counter.trueCount, now, max(LIVE_MS, tracker.frameInterval * 4))
        // Passt der Tisch nicht zu den Karten (z. B. alles an einem Platz)? Einmal pro Runde an die Karten anpassen.
        if (!layoutCustom && !autoFitDone && layoutLooksWrong(lay, now)) {
            fitLayout(f.view, now)?.let { fit ->
                layout = fit
                autoFitDone = true
                saveState()
                round = RoundBuilder.build(tracker.all, fit, f.view, counter.trueCount, now, max(LIVE_MS, tracker.frameInterval * 4))
            }
        }
        drawOverlay(f.view, layout ?: lay)
        updateAdviceSpeech()
        autoFocus(f.obs, now)
        updateStatus(f)
        if (changed) onCountChanged()
        announceProblems(now)
        maybeCheck(now)
    }

    /** Dealer-Zone leer oder alle Spielerkarten an einem Platz, obwohl mehrere Plätze eingestellt sind. */
    private fun layoutLooksWrong(lay: TableLayout, now: Long): Boolean {
        val live = tracker.all.filter { now - it.lastSeen < LIVE_MS && it.counted && it.tablePos != null }
        if (live.size < 3) return false
        val zones = live.map { lay.zoneOf(it.tablePos!!) }
        val players = zones.filter { it != TableLayout.DEALER }
        val noDealer = zones.none { it == TableLayout.DEALER }
        val oneSeat = seats > 1 && players.size >= 3 && players.distinct().size == 1
        return noDealer || oneSeat
    }

    /** Tisch an die liegenden Karten anpassen (Dealer = vorderste Reihe in der Mitte). */
    private fun fitLayout(v: TableView, now: Long): TableLayout? {
        val live = tracker.all.filter { now - it.lastSeen < LIVE_MS && (it.counted || it.faceDown) && it.tablePos != null }
        val lens = live.mapNotNull { c -> TableView.sides(v, c.quad)?.let { max(it.first, it.second) } }.sorted()
        if (lens.isEmpty()) return null
        return TableLayout.fitToCards(live.map { it.tablePos!! }, lens[lens.size / 2], seats, dealerFar)
    }

    private fun updateStatus(f: Frame) {
        if (setupMode) {
            statusText.text = "Tisch einrichten: Punkte ziehen (Dealer · Breite · Tiefe), fertig in ⚙"
            return
        }
        val p = if (tilt.valid) tilt.pitchDeg else 50f
        statusText.text = when {
            tilt.valid && p < TableView.MIN_PITCH + 3f -> "Handy steiler nach unten richten"
            tilt.valid && abs(tilt.rollDeg) > TableView.MAX_ROLL -> "Handy weniger zur Seite neigen"
            layout?.let { layoutLooksWrong(it, SystemClock.elapsedRealtime()) } == true -> "Plätze passen nicht: ⚙ → Tisch einrichten"
            f.small -> "Karten klein – näher oder zoomen"
            else -> {
                val n = tracker.all.count { it.counted && SystemClock.elapsedRealtime() - it.lastSeen < LIVE_MS }
                val ki = if (kiOn && detector != null) " · KI" else ""
                val chk = if (checkOn && SystemClock.elapsedRealtime() - checkInfoAt < 4000) " · $checkInfo" else ""
                "$n Karten$ki$chk"
            }
        }
    }

    // =====================================================================
    // Overlay
    // =====================================================================

    private fun drawOverlay(view: TableView, lay: TableLayout) {
        val now = SystemClock.elapsedRealtime()
        val marks = tracker.all
            .filter { now - it.lastSeen < LIVE_MS && !(it.manual && it.countedRank == null) }
            .map { c ->
                val st = when {
                    c.counted -> 1
                    c.faceDown -> 2
                    c.isProblem(now, checkActive()) -> 3
                    else -> 0
                }
                OverlayView.CardMark(c.id, c.quad, c.label(), st, c.fromCorners)
            }
        val hintMarks = if (now - hintsAt < HINT_MS) hints.map { OverlayView.HintMark(it.at, it.rank.label + "?", it.size) } else emptyList()
        val chips = ArrayList<OverlayView.Chip>()

        // Dealer: Wert und ggf. Versicherung
        val dealerCards = round.dealer.filter { it.counted }
        if (dealerCards.isNotEmpty()) {
            val top = dealerCards.minOf { it.quad.top }
            val cx = dealerCards.map { it.quad.center.x }.average().toFloat()
            val v = ch.suarez.bjzaehler.core.Strategy.value(dealerCards.mapNotNull { it.countedRank })
            val ins = round.insurance
            val small = if (ins != null) (if (ins) "Versicherung: JA" else "Versicherung: nein") else null
            chips += OverlayView.Chip(Pt(cx, top - 6f), small, "Dealer ${Readout.handValue(v)}", Color.argb(220, 40, 40, 40), false)
        }
        // Spieler: Vorschlag pro Hand
        for (h in round.hands) {
            val top = h.cards.minOf { it.quad.top }
            val cx = h.cards.map { it.quad.center.x }.average().toFloat()
            val name = if (seats > 1) "P${h.seat + 1}${if (h.parts > 1) "." + (h.part + 1) else ""} · " else ""
            val a = h.advice
            val small = name + Readout.handValue(h.value) + if (a?.deviation == true) " · TC" else ""
            val (txt, col, dark) = if (a == null) {
                Triple("${h.value.total}", Color.argb(200, 40, 40, 40), false)
            } else {
                Triple(a.move.de.uppercase(), moveColor(a.move), a.move == Move.DOUBLE || a.move == Move.HIT)
            }
            chips += OverlayView.Chip(Pt(cx, top - 6f), small, txt, col, dark)
        }
        overlay.show(
            OverlayView.Snapshot(imgW, imgH, view, lay, marks, chips, setupMode, round.hands.map { it.seat }.toSet(), hintMarks),
        )
    }

    private fun moveColor(m: Move): Int = when (m) {
        Move.HIT -> Color.rgb(100, 190, 245)
        Move.STAND -> Color.rgb(214, 72, 72)
        Move.DOUBLE -> Color.rgb(255, 205, 70)
        Move.SPLIT -> Color.rgb(160, 90, 200)
        Move.BLACKJACK -> Color.rgb(60, 170, 90)
        Move.BUST -> Color.rgb(110, 110, 110)
    }

    // =====================================================================
    // Bedienung über das Kamerabild: Karte antippen = korrigieren; Tisch einrichten
    // =====================================================================

    private fun onOverlayTouch(ev: MotionEvent): Boolean {
        if (setupMode) return onSetupTouch(ev)
        if (ev.action == MotionEvent.ACTION_UP) {
            val id = overlay.cardAt(ev.x, ev.y)
            val card = id?.let { i -> tracker.all.firstOrNull { it.id == i } }
            if (card != null) {
                pickRank("Karte korrigieren", card.countedRank ?: card.leader().first?.let { card.displayRank(it) }) { r -> correctCard(card, r) }
                return true
            }
            val hi = overlay.hintAt(ev.x, ev.y) ?: return true
            val h = hints.getOrNull(hi) ?: return true
            pickRank("Karte zählen?", h.rank) { r -> if (r != null) confirmHint(h, r) }
        }
        return true
    }

    private fun onSetupTouch(ev: MotionEvent): Boolean {
        val v = lastView ?: return true
        val lay = layout ?: return true
        val p = overlay.viewToImage(ev.x, ev.y) ?: return true
        val t = v.toTable(p.first, p.second) ?: return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // nächster Griff: Dealer-Punkt, Breite oder Tiefe
                var best = 1
                var bd = Float.MAX_VALUE
                OverlayView.setupHandles(lay).forEachIndexed { i, hp ->
                    val q = v.toImage(hp.x, hp.y) ?: return@forEachIndexed
                    val dd = hypot(q.x - p.first, q.y - p.second)
                    if (dd < bd) {
                        bd = dd
                        best = i + 1
                    }
                }
                dragTarget = best
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                when (dragTarget) {
                    1 -> lay.center = t
                    2 -> lay.radius = abs(t.x - lay.center.x).coerceAtLeast(0.05f)
                    else -> lay.depth = abs(t.y - lay.center.y) / lay.radius
                }
                drawOverlay(v, lay)
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    layoutCustom = true
                    saveState()
                }
            }
        }
        return true
    }

    /** Rang-Auswahl (2–10, Bild, Ass, "keine Karte"). */
    private fun pickRank(title: String, current: Rank?, onPick: (Rank?) -> Unit) {
        val grid = GridLayout(this).apply {
            columnCount = 4
            val pad = (8 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, 0)
        }
        var dialog: AlertDialog? = null
        val ranks = listOf(
            Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX, Rank.SEVEN,
            Rank.EIGHT, Rank.NINE, Rank.TEN, Rank.PICTURE, Rank.ACE,
        )
        for (r in ranks) {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = r.label
                textSize = 18f
                setOnClickListener {
                    dialog?.dismiss()
                    onPick(r)
                }
            }
            grid.addView(b, GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(4, 4, 4, 4)
            })
        }
        val head = if (current != null) "$title (jetzt ${current.label})" else title
        val b = MaterialAlertDialogBuilder(this).setTitle(head).setView(grid).setNegativeButton("Abbrechen", null)
        if (current != null) b.setNeutralButton("Keine Karte") { _, _ -> onPick(null) }
        dialog = b.show()
    }

    private fun confirmHint(h: Hint, r: Rank) {
        val now = SystemClock.elapsedRealtime()
        val hw = h.size * CardFinder.CARD_RATIO / 2f
        val hh = h.size / 2f
        val q = ch.suarez.bjzaehler.core.Quad(
            listOf(Pt(h.at.x - hw, h.at.y - hh), Pt(h.at.x + hw, h.at.y - hh), Pt(h.at.x + hw, h.at.y + hh), Pt(h.at.x - hw, h.at.y + hh)),
        )
        val card = tracker.addManual(q, lastView?.toTable(h.at), h.size, r, now)
        val e = counter.addRank(r, fromCamera = false)
        card.entryId = e.id
        entryCards[e.id] = card
        hints = hints.filter { it !== h }
        onCountChanged()
        lastView?.let { v -> layout?.let { drawOverlay(v, it) } }
    }

    private fun correctCard(card: TableCard, r: Rank?) {
        val id = card.entryId
        tracker.setManual(card, r)
        when {
            r == null && id != null -> {
                counter.remove(id)
                entryCards.remove(id)
                card.entryId = null
            }
            r != null && id != null -> counter.correct(id, r)
            r != null -> {
                val e = counter.addRank(r, fromCamera = false)
                card.entryId = e.id
                entryCards[e.id] = card
            }
        }
        onCountChanged()
    }

    private fun manualAdd(r: Rank) {
        counter.addRank(r, fromCamera = false)
        onCountChanged()
    }

    private fun undo() {
        val e = counter.undo() ?: return
        entryCards.remove(e.id)?.let { c ->
            c.entryId = null
            tracker.setManual(c, null)
        }
        onCountChanged()
        announcer.speak("Zurück. " + Readout.count(counter), interrupt = true, force = true)
    }

    // =====================================================================
    // Zählstand und Sprache
    // =====================================================================

    private fun onCountChanged() {
        refreshCount()
        saveState()
        countDirty = true
        scheduleSpeech(COUNT_DELAY_MS)
    }

    private fun refreshCount() {
        val rc = counter.runningCount
        val tc = counter.trueCount
        runningText.text = Fmt.signedInt(rc)
        runningText.setTextColor(colorFor(rc.toDouble()))
        trueText.text = Fmt.signed1(tc)
        trueText.setTextColor(colorFor(tc))
        decksText.text = Fmt.dec1(counter.decksRemainingHalf)
        betText.text = "${counter.betUnits}×"
        edgeText.text = "${Fmt.signed1(counter.edgePercent)} %"
        edgeText.setTextColor(colorFor(counter.edgePercent))
        runningText.contentDescription = "Score ${Fmt.spokenInt(rc)}"
        trueText.contentDescription = "Realer Score ${Fmt.spoken1(tc)}"
    }

    private fun colorFor(v: Double): Int = ContextCompat.getColor(
        this,
        when {
            v >= 0.05 -> R.color.positive
            v <= -0.05 -> R.color.negative
            else -> R.color.text
        },
    )

    /** Neue oder geänderte Vorschläge sammeln (angesagt wird gebündelt). */
    private fun updateAdviceSpeech() {
        if (round.dealerPlaying) return
        for (h in round.hands) {
            val a = h.advice ?: continue
            // pro Hand und Kartenzahl: nach jeder neuen Karte kommt der Vorschlag wieder
            val key = "${h.seat}/${h.part}/${h.cards.size}"
            if (spokenAdvice[key] == a.move) continue
            spokenAdvice[key] = a.move
            Readout.advice(h, seats)?.let { pendingAdvice += it }
        }
        val ins = round.insurance
        if (ins != null && spokenInsurance == null) {
            spokenInsurance = ins
            pendingAdvice.add(0, Readout.insurance(ins))
        }
        if (pendingAdvice.isNotEmpty()) scheduleSpeech(ADVICE_DELAY_MS)
    }

    private fun scheduleSpeech(delay: Long) {
        handler.removeCallbacks(speechRunnable)
        handler.postDelayed(speechRunnable, delay)
    }

    private fun flushSpeech() {
        val parts = ArrayList<String>()
        if (countDirty && speakCount) {
            val s = Readout.count(counter)
            if (s != lastSpokenCount) {
                parts += s
                lastSpokenCount = s
            }
        }
        countDirty = false
        if (speakAdvice) parts += pendingAdvice
        pendingAdvice.clear()
        if (parts.isNotEmpty()) announcer.speak(parts.joinToString(" "))
    }

    private fun onRoundCleared() {
        autoFitDone = false
        spokenProblems.clear()
        hints = emptyList()
        spokenAdvice.clear()
        spokenInsurance = null
        pendingAdvice.clear()
        entryCards.clear()
        if (speakCount) announcer.speak("Neue Runde. " + Readout.bet(counter))
    }

    /** Alles vorlesen, was auf dem Bildschirm steht (zur Kontrolle). */
    private fun readAloud() {
        announcer.speak(Readout.full(counter, round, seats), interrupt = true, force = true)
    }

    private fun confirmNewShoe() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Neuer Shoe?")
            .setMessage("Zählstand auf 0 (neu gemischt).")
            .setPositiveButton("Ja") { _, _ ->
                counter.resetShoe()
                tracker.clear()
                hints = emptyList()
                spokenProblems.clear()
                entryCards.clear()
                overlay.clear()
                round = RoundInfo.EMPTY
                spokenAdvice.clear()
                spokenInsurance = null
                lastSpokenCount = ""
                refreshCount()
                saveState()
                announcer.speak("Neuer Shoe. Score null.", interrupt = true, force = true)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun togglePause() {
        paused = !paused
        btnPause.text = if (paused) "▶" else "⏸"
        btnPause.contentDescription = if (paused) "Weiter" else "Pause"
        statusText.text = if (paused) "Pause" else "Weiter"
        if (paused) overlay.clear()
    }

    // =====================================================================
    // Bildschirm-Kontrolle
    // =====================================================================

    private fun checkActive(): Boolean = checkOn && !paused

    /**
     * Regelmässig (und sofort bei ungelesenen Karten) ein scharfes Kontrollbild nehmen und mit dem
     * vergleichen, was gezählt wurde: verpasste Karten nachholen, falsch gelesene korrigieren,
     * Unklares rot markieren und ansagen.
     */
    private fun maybeCheck(now: Long) {
        if (!checkActive() || setupMode || checkBusy || imgW == 0) return
        val v = lastView ?: return
        val live = tracker.all.filter { now - it.lastSeen < LIVE_MS }
        if (live.isEmpty()) return
        val trouble = live.any { !it.counted && !it.faceDown && !it.manual && now - it.firstSeen > 600 }
        if (now - lastCheckAt < if (trouble) CHECK_FAST_MS else CHECK_SLOW_MS) return
        lastCheckAt = now
        checkBusy = true
        val boxes = live.map { it.quad.box() }
        val cap = imageCapture
        if (cap != null) {
            cap.takePicture(
                analysisExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val rot = image.imageInfo.rotationDegrees
                        val bmp = try {
                            image.toBitmap()
                        } catch (e: Exception) {
                            null
                        } finally {
                            image.close()
                        }
                        if (bmp == null) {
                            checkBusy = false
                            return
                        }
                        val upW = if (rot % 180 == 0) bmp.width else bmp.height
                        processCheck(bmp, rot, imgW.toFloat() / upW, 0f, 0f, v, boxes)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.w(TAG, "Kontrollbild fehlgeschlagen", exception)
                        checkBusy = false
                    }
                },
            )
        } else {
            // Ohne Foto: genau das Bild, das auf dem Bildschirm zu sehen ist
            val bmp = previewView.bitmap
            val m = overlay.mapping()
            if (bmp == null || m == null) {
                checkBusy = false
                return
            }
            val (sc, dx, dy) = m
            analysisExecutor.execute { processCheck(bmp, 0, 1f / sc, -dx / sc, -dy / sc, v, boxes) }
        }
    }

    /**
     * Analyse-Thread: Kontrollbild lesen. Bildpunkte im Kontrollbild (x) entsprechen im Livebild
     * x * ax + bx (bzw. y * ax + by).
     */
    private fun processCheck(src: Bitmap, rot: Int, ax0: Float, bx: Float, by: Float, live: TableView, liveBoxes: List<ch.suarez.bjzaehler.core.Box>) {
        var up: Bitmap = src
        try {
            val t0 = SystemClock.elapsedRealtime()
            if (rot % 360 != 0) {
                up = Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
            }
            var ax = ax0
            if (up.width > MAX_CHECK_W) {
                val s = MAX_CHECK_W.toFloat() / up.width
                val scaled = Bitmap.createScaledBitmap(up, MAX_CHECK_W, (up.height * s).toInt(), true)
                if (up !== src) up.recycle()
                up = scaled
                ax /= s
            }
            val w = up.width
            val h = up.height
            if (checkPixels.size != w * h) checkPixels = IntArray(w * h)
            up.getPixels(checkPixels, 0, w, 0, 0, w, h)
            // Blick auf den Tisch im Kontrollbild (gleiche Neigung, andere Pixelgrösse)
            val cv = TableView(live.pitchDeg, live.focal / ax, (live.cx - bx) / ax, (live.cy - by) / ax, live.rollDeg)
            val found = checkFinder.find(ArgbImage(w, h, checkPixels), cv)

            // Kartengrösse im Kontrollbild
            val longs = found.map { it.longSide }.ifEmpty { liveBoxes.map { max(it.w, it.h) / ax } }.sorted()
            val cardLong = if (longs.isEmpty()) w * 0.06f else longs[longs.size / 2]

            var pips: List<Pip>? = null
            val det = detector
            if (kiOn && det != null) {
                val xs = found.flatMap { listOf(it.quad.left, it.quad.right) } + liveBoxes.flatMap { listOf((it.left - bx) / ax, (it.right - bx) / ax) }
                val ys = found.flatMap { listOf(it.quad.top, it.quad.bottom) } + liveBoxes.flatMap { listOf((it.top - by) / ax, (it.bottom - by) / ax) }
                if (xs.isNotEmpty()) {
                    val pad = cardLong
                    val x0 = (xs.min() - pad).toInt().coerceIn(0, w - 1)
                    val y0 = (ys.min() - pad).toInt().coerceIn(0, h - 1)
                    val x1 = (xs.max() + pad).toInt().coerceIn(x0 + 1, w)
                    val y1 = (ys.max() + pad).toInt().coerceIn(y0 + 1, h)
                    val targetW = ((x1 - x0) * (280f / cardLong)).toInt().coerceIn(320, 1600)
                    pips = try {
                        det.detect(up, 0, Tile(x0, y0, x1 - x0, y1 - y0), targetW)
                    } catch (e: Throwable) {
                        Log.e(TAG, "KI im Kontrollbild fehlgeschlagen", e)
                        null
                    }
                }
            }
            val obs = Fusion.combine(found, pips, null).map { it.mapped(ax, bx, by, live) }.toMutableList()
            val hintList = ArrayList<Hint>()
            if (pips != null) {
                val (corner, singles) = Fusion.orphanCorners(pips, found, cardLong, null)
                obs += corner.map { it.mapped(ax, bx, by, live) }
                for (p in singles) hintList += Hint(Pt(p.box.cx * ax + bx, p.box.cy * ax + by), p.rank, cardLong * ax)
            }
            val r = CheckResult(obs, hintList, SystemClock.elapsedRealtime() - t0)
            handler.post { onCheck(r) }
        } catch (e: Throwable) {
            Log.e(TAG, "Kontrolle fehlgeschlagen", e)
        } finally {
            if (up !== src) up.recycle()
            src.recycle()
            checkBusy = false
        }
    }

    /** Hauptthread: Kontrollbild mit dem Gezählten abgleichen. */
    private fun onCheck(r: CheckResult) {
        if (isDestroyed || paused || setupMode) return
        val now = SystemClock.elapsedRealtime()
        val off = Fusion.alignOffset(r.obs, tracker.all)
        val shift = abs(off.x) + abs(off.y) > 1f
        val obs = if (shift) r.obs.map { it.mapped(1f, off.x, off.y, lastView) } else r.obs
        var added = 0
        var fixed = 0
        var changed = false
        for (ev in tracker.ingestCheck(obs, now)) {
            when (ev) {
                is TableEvent.Counted -> {
                    val e = counter.addRank(ev.rank, fromCamera = true)
                    ev.card.entryId = e.id
                    entryCards[e.id] = ev.card
                    added++
                    changed = true
                }
                is TableEvent.Corrected -> {
                    val id = ev.card.entryId
                    if (id != null && counter.correct(id, ev.newRank) && ev.oldRank.valueClass != ev.newRank.valueClass) {
                        fixed++
                        changed = changed || ev.oldRank.hiLo != ev.newRank.hiLo
                    }
                }
                else -> Unit
            }
        }
        // Hinweise (einzelne Ecken), die nicht schon zu einer Karte gehören
        hints = r.hints
            .map { if (shift) Hint(Pt(it.at.x + off.x, it.at.y + off.y), it.rank, it.size) else it }
            .filter { h -> tracker.all.none { it.quad.expanded(it.size * 0.1f).contains(h.at) } }
        hintsAt = now
        checkInfo = when {
            added > 0 -> "Kontrolle: $added nachgeholt"
            fixed > 0 -> "Kontrolle: $fixed korrigiert"
            else -> "Kontrolle ✓"
        }
        checkInfoAt = now
        if (changed) onCountChanged()
        announceProblems(now)
        lastView?.let { v -> layout?.let { drawOverlay(v, it) } }
    }

    /** Unklare Karten und Hinweise einmal ansagen, z. B. "Platz 2: Karte prüfen." */
    private fun announceProblems(now: Long) {
        val lay = layout ?: return
        val places = LinkedHashSet<String>()
        for (c in tracker.all) {
            if (now - c.lastSeen > LIVE_MS || !c.isProblem(now, checkActive())) continue
            val key = "c${c.id}"
            if (!spokenProblems.add(key)) continue
            places += placeName(lay, c.tablePos)
        }
        if (now - hintsAt < HINT_MS) {
            for (h in hints) {
                val key = "h${(h.at.x / h.size).toInt()}/${(h.at.y / h.size).toInt()}"
                if (!spokenProblems.add(key)) continue
                places += placeName(lay, lastView?.toTable(h.at))
            }
        }
        if (places.isNotEmpty() && speakAdvice) {
            announcer.speak(places.joinToString(" ") { "$it: Karte prüfen." })
        }
    }

    private fun placeName(lay: TableLayout, p: Pt?): String {
        if (p == null) return "Tisch"
        val z = lay.zoneOf(p)
        return when {
            z == TableLayout.DEALER -> "Dealer"
            seats > 1 -> "Platz ${z + 1}"
            else -> "Hand"
        }
    }

    /**
     * Automatischer Fokus ohne Tippen: Schärfe und Belichtung auf die Karten legen,
     * neue (noch ungelesene) Karten zuerst.
     */
    private fun autoFocus(obs: List<CardObs>, now: Long) {
        val cam = camera ?: return
        if (obs.isEmpty() || setupMode) return
        val pending = tracker.all.filter { !it.counted && !it.faceDown && now - it.lastSeen < 300 }
        val pts = if (pending.isNotEmpty()) pending.map { it.quad.center } else obs.map { it.quad.center }
        val ix = pts.map { it.x }.average().toFloat()
        val iy = pts.map { it.y }.average().toFloat()
        val moved = hypot(ix - lastFocusX, iy - lastFocusY) > imgW * 0.12f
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

    // =====================================================================
    // Einstellungen
    // =====================================================================

    private fun showSettings() {
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun label(t: String) = TextView(this).apply {
            text = t
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        fun picker(min: Int, max: Int, v: Int, labels: Array<String>? = null) = NumberPicker(this).apply {
            minValue = min
            maxValue = max
            if (labels != null) displayedValues = labels
            value = v
            wrapSelectorWheel = false
        }
        fun switch(t: String, on: Boolean) = MaterialSwitch(this).apply {
            text = t
            isChecked = on
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val colA = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val colB = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        colA.addView(label("Decks"))
        val decks = picker(CardCounter.MIN_DECKS, CardCounter.MAX_DECKS, counter.decks)
        colA.addView(decks)
        colB.addView(label("Plätze"))
        val seatPicker = picker(1, TableLayout.MAX_SEATS, seats)
        colB.addView(seatPicker)
        row.addView(colA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(colB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)

        val swFar = switch("Handy steht bei den Spielern (Dealer gegenüber)", dealerFar)
        val swCount = switch("Score ansagen", speakCount)
        val swAdvice = switch("Vorschläge ansagen", speakAdvice)
        val swKi = switch("KI-Kontrolle (liest die Kartenecken mit)", kiOn)
        val swCheck = switch("Bildschirm-Kontrolle (scharfes Kontrollbild)", checkOn)
        box.addView(swFar)
        box.addView(swCount)
        box.addView(swAdvice)
        box.addView(swKi)
        box.addView(swCheck)

        var fitRequested = false
        val fitButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Tisch an liegende Karten anpassen"
            setOnClickListener {
                fitRequested = true
                text = "✓ wird angepasst"
                isEnabled = false
            }
        }
        box.addView(fitButton)

        val lensPicker = if (lensOptions.size > 1) {
            box.addView(label("Objektiv"))
            picker(
                0,
                lensOptions.size - 1,
                lensOptions.indexOfFirst { it.id == lensId }.takeIf { it >= 0 }
                    ?: lensOptions.indexOfFirst { it.label.startsWith("Haupt") }.coerceAtLeast(0),
                lensOptions.map { it.label }.toTypedArray(),
            ).also { box.addView(it) }
        } else {
            null
        }

        fun apply() {
            counter.decks = decks.value
            speakCount = swCount.isChecked
            speakAdvice = swAdvice.isChecked
            kiOn = swKi.isChecked
            checkOn = swCheck.isChecked
            val newSeats = seatPicker.value
            val newFar = swFar.isChecked
            val v = lastView
            if (newFar != dealerFar) {
                dealerFar = newFar
                seats = newSeats
                layoutCustom = false
                layout = if (v != null) TableLayout.defaultFor(v, imgW, imgH, seats, dealerFar) else null
            } else if (newSeats != seats) {
                seats = newSeats
                layout?.seats = seats
            }
            val newLens = lensPicker?.let { lensOptions.getOrNull(it.value)?.id } ?: lensId
            if (newLens != lensId) {
                lensId = newLens
                startCamera()
            }
            if (fitRequested && v != null) {
                val fit = fitLayout(v, SystemClock.elapsedRealtime())
                if (fit != null) {
                    layout = fit
                    layoutCustom = true
                    android.widget.Toast.makeText(this, "Tisch angepasst", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this, "Zu wenig Karten: Dealer und mind. 2 Spielerkarten hinlegen", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            spokenAdvice.clear()
            saveState()
            refreshCount()
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Einstellungen")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK") { _, _ ->
                apply()
                setupMode = false
            }
            .setNeutralButton(if (setupMode) "Tisch fertig" else "Tisch einrichten") { _, _ ->
                apply()
                setupMode = !setupMode
                if (setupMode) {
                    val v = lastView
                    if (layout == null && v != null) layout = TableLayout.defaultFor(v, imgW, imgH, seats, dealerFar)
                    statusText.text = "Tisch einrichten"
                }
                lastView?.let { v -> layout?.let { drawOverlay(v, it) } }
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
            .putInt(KEY_SEATS, seats)
            .putBoolean(KEY_FAR, dealerFar)
            .putBoolean(KEY_SPEECH, speakCount)
            .putBoolean(KEY_ADVICE, speakAdvice)
            .putBoolean(KEY_KI, kiOn)
            .putBoolean(KEY_CHECK, checkOn)
            .putString(KEY_LENS, lensId)
            .putString(KEY_LAYOUT, layout?.serialize())
            .putBoolean(KEY_LAYOUT_CUSTOM, layoutCustom)
            .apply()
    }

    private fun loadState() {
        counter.restore(prefs.getString(KEY_COUNT, null))
        seats = prefs.getInt(KEY_SEATS, 3).coerceIn(1, TableLayout.MAX_SEATS)
        dealerFar = prefs.getBoolean(KEY_FAR, true)
        speakCount = prefs.getBoolean(KEY_SPEECH, true)
        speakAdvice = prefs.getBoolean(KEY_ADVICE, true)
        kiOn = prefs.getBoolean(KEY_KI, true)
        checkOn = prefs.getBoolean(KEY_CHECK, true)
        lensId = prefs.getString(KEY_LENS, "") ?: ""
        layoutCustom = prefs.getBoolean(KEY_LAYOUT_CUSTOM, false)
        layout = TableLayout.parse(prefs.getString(KEY_LAYOUT, null))?.also {
            it.seats = seats
            it.dealerFar = dealerFar
        }
    }

    companion object {
        private const val TAG = "BJZaehler"
        private const val LIVE_MS = 2000L
        private const val FOCUS_MIN_MS = 1500L
        private const val FOCUS_MAX_MS = 8000L
        private const val COUNT_DELAY_MS = 1300L
        private const val ADVICE_DELAY_MS = 900L
        private const val KEY_COUNT = "count"
        private const val KEY_SEATS = "seats3"
        private const val KEY_FAR = "dealer_far"
        private const val KEY_SPEECH = "speech"
        private const val KEY_ADVICE = "advice"
        private const val KEY_KI = "ki"
        private const val KEY_CHECK = "check"
        private const val CHECK_FAST_MS = 1500L
        private const val CHECK_SLOW_MS = 3000L
        private const val HINT_MS = 6000L
        private const val MAX_CHECK_W = 3840
        private const val KEY_LENS = "lens"
        private const val KEY_LAYOUT = "layout4"
        private const val KEY_LAYOUT_CUSTOM = "layout4_custom"
    }
}
