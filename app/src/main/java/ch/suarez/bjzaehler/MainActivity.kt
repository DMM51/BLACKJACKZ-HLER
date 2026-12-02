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
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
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
    private lateinit var runningText: TextView
    private lateinit var trueText: TextView
    private lateinit var decksText: TextView
    private lateinit var betText: TextView
    private lateinit var edgeText: TextView
    private lateinit var btnPause: MaterialButton
    private lateinit var btnSetupDone: MaterialButton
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
    private var tipsOnly = true // nur der richtige Zug, ohne Handwert
    private var tipsEnglish = false // Hit, Stand, Double Down, Split, Insurance
    private var kiOn = true
    private var lensId = ""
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
    private var checkSeq = 0L
    private var lastLiveSeen = 0L // zuletzt Karten im Livebild

    private val prefs by lazy { getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("Ohne Kamera-Berechtigung kann die App nicht zählen")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        runningText = findViewById(R.id.runningText)
        trueText = findViewById(R.id.trueText)
        decksText = findViewById(R.id.decksText)
        betText = findViewById(R.id.betText)
        edgeText = findViewById(R.id.edgeText)
        btnPause = findViewById(R.id.btnPause)
        btnSetupDone = findViewById(R.id.btnSetupDone)
        // Bildschirmbild lesbar machen (für die Bildschirm-Kontrolle)
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        zoomBar = findViewById(R.id.zoomBar)

        loadState()
        announcer = Announcer(this)
        tilt = TiltSensor(this)
        analysisExecutor = Executors.newSingleThreadExecutor()
        analysisExecutor.execute {
            val d = CardDetector.load(applicationContext)
            detector = d
        }

        findViewById<View>(R.id.countPanel).setOnClickListener { readAloud() }
        findViewById<MaterialButton>(R.id.btnSpeak).setOnClickListener { readAloud() }
        findViewById<MaterialButton>(R.id.btnUndo).setOnClickListener { undo() }
        findViewById<MaterialButton>(R.id.btnAdd).setOnClickListener { pickRank("Karte zählen", null) { r -> if (r != null) manualAdd(r) } }
        findViewById<MaterialButton>(R.id.btnShoe).setOnClickListener { confirmNewShoe() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<MaterialButton>(R.id.btnPlay).setOnClickListener {
            saveState()
            startActivity(android.content.Intent(this, PlayActivity::class.java))
        }
        btnPause.setOnClickListener { togglePause() }
        btnSetupDone.setOnClickListener { endSetup() }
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
        // im Spielmodus geänderte Tipp-Einstellungen übernehmen
        tipsOnly = prefs.getBoolean(PlayActivity.KEY_TIPS_ONLY, true)
        tipsEnglish = prefs.getBoolean(PlayActivity.KEY_TIPS_EN, false)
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
                cam.cameraInfo.zoomState.observe(this) { zs -> zoomRatio = zs.zoomRatio }
            } catch (e: Exception) {
                Log.e(TAG, "Kamera konnte nicht starten", e)
                toast("Kamera-Fehler: ${e.message}")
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

        if (f.obs.isNotEmpty()) lastLiveSeen = now
        round = RoundBuilder.build(tracker.all, lay, f.view, counter.trueCount, now, max(LIVE_MS, tracker.frameInterval * 4))
        drawOverlay(f.view, lay)
        updateAdviceSpeech()
        autoFocus(f.obs, now)
        if (changed) onCountChanged()
        announceProblems(now)
        maybeCheck(now)
    }

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()

    // =====================================================================
    // Overlay
    // =====================================================================

    private fun drawOverlay(view: TableView, lay: TableLayout) {
        val now = SystemClock.elapsedRealtime()
        val marks = tracker.all
            .filter { (now - it.lastSeen < LIVE_MS || it.manual) && !(it.manual && it.countedRank == null) }
            .map { c ->
                val st = when {
                    c.counted && c.byScreen -> 4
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
            val small = when (ins) {
                null -> null
                true -> if (tipsEnglish) "INSURANCE ✓" else "VERSICHERUNG ✓"
                false -> if (tipsEnglish) "No insurance" else "Keine Versicherung"
            }
            chips += OverlayView.Chip(Pt(cx, top - 6f), small, "Dealer ${Readout.handValue(v)}", Color.argb(220, 40, 40, 40), false)
        } else if (round.hands.any { it.cards.size >= 2 }) {
            // Ohne Dealerkarte gibt es keine Tipps: zeigen, wo sie fehlt (antippen = von Hand eingeben)
            val p = lay.dealerPointAt(0.5f)
            val mid = Pt((lay.center.x + p.x) / 2f, (lay.center.y + p.y) / 2f)
            view.toImage(mid.x, mid.y)?.let { q ->
                chips += OverlayView.Chip(q, "antippen", "Dealer-Karte?", Color.rgb(214, 72, 72), false)
            }
        }
        // Spieler: Vorschlag pro Hand
        for (h in round.hands) {
            val top = h.cards.minOf { it.quad.top }
            val cx = h.cards.map { it.quad.center.x }.average().toFloat()
            val name = if (seats > 1) "P${h.seat + 1}${if (h.parts > 1) "." + (h.part + 1) else ""}" else ""
            val a = h.advice
            val small = if (tipsOnly) {
                name.ifEmpty { null }
            } else {
                (if (name.isNotEmpty()) "$name · " else "") + Readout.handValue(h.value) + if (a?.deviation == true) " · TC" else ""
            }
            val (txt, col, dark) = if (a == null) {
                Triple("${h.value.total}", Color.argb(200, 40, 40, 40), false)
            } else {
                Triple(a.move.word(tipsEnglish).uppercase(), moveColor(a.move), a.move == Move.DOUBLE || a.move == Move.HIT)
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
                pickRank("Welche Karte ist das?", card.countedRank ?: card.leader().first?.let { card.displayRank(it) }) { r -> correctCard(card, r) }
                return true
            }
            val hi = overlay.hintAt(ev.x, ev.y)
            val h = hi?.let { hints.getOrNull(it) }
            if (h != null) {
                pickRank("Welche Karte liegt hier?", h.rank) { r -> if (r != null) confirmHint(h, r) }
                return true
            }
            // Leere Stelle angetippt: hier liegt eine Karte, die nicht erkannt wurde
            val p = overlay.viewToImage(ev.x, ev.y) ?: return true
            pickRank("Welche Karte liegt hier?", null) { r -> if (r != null) placeManual(Pt(p.first, p.second), r) }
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
                if (ev.actionMasked == MotionEvent.ACTION_UP) saveState()
            }
        }
        return true
    }

    /** Karte von Hand: grosse Knöpfe 2–9, 10/Bild, Ass – ein Tipp genügt. [current] = jetziger Wert (Korrektur). */
    private fun pickRank(title: String, current: Rank?, onPick: (Rank?) -> Unit) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.card_picker, null)
        v.findViewById<TextView>(R.id.pickerTitle).text = if (current != null) "$title  (jetzt ${current.label})" else title
        val grid = v.findViewById<GridLayout>(R.id.pickerGrid)
        val ranks = listOf(
            Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX,
            Rank.SEVEN, Rank.EIGHT, Rank.NINE, Rank.TEN, Rank.ACE,
        )
        val h = (64 * resources.displayMetrics.density).toInt()
        for (r in ranks) {
            val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = if (r == Rank.TEN) "10/B" else r.label
                textSize = if (r == Rank.TEN) 18f else 24f
                contentDescription = if (r == Rank.TEN) "Zehn oder Bild" else r.spoken
                insetTop = 0
                insetBottom = 0
                if (current?.valueClass == r.valueClass) {
                    setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.accent))
                    setTextColor(Color.BLACK)
                }
                setOnClickListener {
                    sheet.dismiss()
                    onPick(r)
                }
            }
            grid.addView(b, GridLayout.LayoutParams().apply {
                width = 0
                height = h
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(5, 5, 5, 5)
            })
        }
        v.findViewById<MaterialButton>(R.id.pickerNone).apply {
            visibility = if (current != null) View.VISIBLE else View.GONE
            setOnClickListener {
                sheet.dismiss()
                onPick(null)
            }
        }
        v.findViewById<MaterialButton>(R.id.pickerCancel).setOnClickListener { sheet.dismiss() }
        sheet.setContentView(v)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    /** Karte von Hand an eine Stelle im Bild legen (zählt sofort und gehört zum Platz dort). */
    private fun placeManual(at: Pt, r: Rank) {
        val now = SystemClock.elapsedRealtime()
        val sizes = tracker.all.filter { !it.manual }.map { it.size }.sorted()
        val size = if (sizes.isNotEmpty()) sizes[sizes.size / 2] else max(imgW, imgH) * 0.06f
        confirmHint(Hint(at, r, size), r)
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
            Readout.advice(h, seats, tipsEnglish)?.let { pendingAdvice += it }
        }
        val ins = round.insurance
        if (ins != null && spokenInsurance == null) {
            spokenInsurance = ins
            pendingAdvice.add(0, Readout.insurance(ins, tipsEnglish))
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
        announcer.speak(Readout.full(counter, round, seats, tipsEnglish), interrupt = true, force = true)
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
        val live = tracker.all.filter { now - it.lastSeen < LIVE_MS && !it.manual }
        // Erkennt das Livebild nichts, liest die App laufend nur noch das Bildschirmbild
        val searching = now - lastLiveSeen > SEARCH_AFTER_MS
        val trouble = live.any { !it.counted && !it.faceDown && now - it.firstSeen > 400 }
        val interval = when {
            searching -> CHECK_SEARCH_MS
            trouble -> CHECK_FAST_MS
            else -> CHECK_SLOW_MS
        }
        if (now - lastCheckAt < interval) return
        lastCheckAt = now
        checkBusy = true
        checkSeq++
        val boxes = live.map { it.quad.box() }
        // Karten, die die Kamera nicht oder schlecht liest: im Kontrollbild mit der Lupe ansehen
        val focus = live.filter { c ->
            !c.faceDown && (!c.counted || c.leader().second < 0.75f)
        }.map { it.quad.box() }
        // abwechselnd: Bildschirmbild (schnell) und scharfes Foto (genauer)
        val cap = if (checkSeq % 2 == 0L) imageCapture else null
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
                        processCheck(bmp, rot, imgW.toFloat() / upW, 0f, 0f, v, boxes, focus)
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
            analysisExecutor.execute { processCheck(bmp, 0, 1f / sc, -dx / sc, -dy / sc, v, boxes, focus) }
        }
    }

    /**
     * Analyse-Thread: Kontrollbild lesen. Bildpunkte im Kontrollbild (x) entsprechen im Livebild
     * x * ax + bx (bzw. y * ax + by).
     */
    private fun processCheck(
        src: Bitmap,
        rot: Int,
        ax0: Float,
        bx: Float,
        by: Float,
        live: TableView,
        liveBoxes: List<ch.suarez.bjzaehler.core.Box>,
        focusBoxes: List<ch.suarez.bjzaehler.core.Box>,
    ) {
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
            val cimg = ArgbImage(w, h, checkPixels)
            checkFinder.minCardPx = CardFinder.MIN_CARD_PX / ax // gleiche Mindestgrösse wie im Livebild
            val found = checkFinder.find(cimg, cv)

            // Kartengrösse im Kontrollbild
            val longs = found.map { it.longSide }.ifEmpty { liveBoxes.map { max(it.w, it.h) / ax } }.sorted()
            val cardLong = if (longs.isEmpty()) w * 0.06f else longs[longs.size / 2]

            var pips: List<Pip>? = null
            val det = detector
            if (kiOn && det != null) {
                val xs = found.flatMap { listOf(it.quad.left, it.quad.right) } + liveBoxes.flatMap { listOf((it.left - bx) / ax, (it.right - bx) / ax) }
                val ys = found.flatMap { listOf(it.quad.top, it.quad.bottom) } + liveBoxes.flatMap { listOf((it.top - by) / ax, (it.bottom - by) / ax) }
                if (xs.isEmpty()) {
                    // nichts gefunden: KI sucht die Tischfläche in Teilen ab (nicht verkleinert am Stück)
                    val top = max(0f, cv.horizonY()).toInt().coerceIn(0, h - 2)
                    val cols = if (w >= 1600) 2 else 1
                    val rows = if (h - top >= 2400) 3 else 2
                    val tw = w / cols
                    val th = (h - top) / rows
                    val ox = (tw * 0.15f).toInt()
                    val oy = (th * 0.15f).toInt()
                    val all = ArrayList<Pip>()
                    for (r in 0 until rows) for (c in 0 until cols) {
                        val x0 = (c * tw - ox).coerceAtLeast(0)
                        val y0 = (top + r * th - oy).coerceAtLeast(0)
                        val x1 = ((c + 1) * tw + ox).coerceAtMost(w)
                        val y1 = (top + (r + 1) * th + oy).coerceAtMost(h)
                        try {
                            all += det.detect(up, 0, Tile(x0, y0, x1 - x0, y1 - y0), min(960, x1 - x0))
                        } catch (e: Throwable) {
                            Log.e(TAG, "KI im Kontrollbild fehlgeschlagen", e)
                        }
                    }
                    pips = ch.suarez.bjzaehler.core.Nms.classAware(all)
                } else {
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
                // Lupe: schlecht gelesene Karten einzeln und gross ansehen
                if (focusBoxes.isNotEmpty()) {
                    val more = ArrayList<Pip>()
                    for (fb in focusBoxes.take(6)) {
                        val l = (fb.left - bx) / ax
                        val r = (fb.right - bx) / ax
                        val t = (fb.top - by) / ax
                        val b = (fb.bottom - by) / ax
                        val pad = max(r - l, b - t) * 0.5f
                        val x0 = (l - pad).toInt().coerceIn(0, w - 1)
                        val y0 = (t - pad).toInt().coerceIn(0, h - 1)
                        val x1 = (r + pad).toInt().coerceIn(x0 + 1, w)
                        val y1 = (b + pad).toInt().coerceIn(y0 + 1, h)
                        try {
                            more += det.detect(up, 0, Tile(x0, y0, x1 - x0, y1 - y0), 640)
                        } catch (e: Throwable) {
                            Log.e(TAG, "KI-Lupe fehlgeschlagen", e)
                        }
                    }
                    if (more.isNotEmpty()) pips = ch.suarez.bjzaehler.core.Nms.classAware((pips ?: emptyList()) + more)
                }
            }
            val obs = Fusion.combine(found, pips, null).map { it.mapped(ax, bx, by, live) }.toMutableList()
            val hintList = ArrayList<Hint>()
            if (pips != null) {
                // Ecken ohne Kartenumriss nur, wenn sie auf Kartenpapier stehen (nicht auf Tuch-Aufdruck)
                val (corner, singles) = Fusion.orphanCorners(pips, found, cardLong, null) { p, r -> checkFinder.paperAround(cimg, p, r) }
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
                    ev.card.byScreen = true
                    entryCards[e.id] = ev.card
                    added++
                    changed = true
                }
                is TableEvent.Corrected -> {
                    val id = ev.card.entryId
                    if (id != null && counter.correct(id, ev.newRank) && ev.oldRank.valueClass != ev.newRank.valueClass) {
                        ev.card.byScreen = true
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

    /** Einstellungen: grosse Knöpfe, jede Änderung gilt sofort. */
    private fun showSettings() {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.settings_sheet, null)
        fun group(id: Int) = v.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(id)

        // Decks
        val deckIds = mapOf(1 to R.id.deck1, 2 to R.id.deck2, 4 to R.id.deck4, 6 to R.id.deck6, 8 to R.id.deck8)
        val decks = group(R.id.decksGroup)
        decks.check(deckIds[deckIds.keys.minByOrNull { abs(it - counter.decks) } ?: 6]!!)
        decks.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            counter.decks = deckIds.entries.first { it.value == id }.key
            refreshCount()
            saveState()
        }
        // Plätze
        val seatIds = listOf(R.id.seat1, R.id.seat2, R.id.seat3, R.id.seat4, R.id.seat5, R.id.seat6, R.id.seat7)
        val seatGroup = group(R.id.seatsGroup)
        seatGroup.check(seatIds[(seats - 1).coerceIn(0, 6)])
        seatGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            seats = seatIds.indexOf(id) + 1
            layout?.seats = seats
            spokenAdvice.clear()
            saveState()
            redraw()
        }
        // Standort des Handys
        val pos = group(R.id.posGroup)
        pos.check(if (dealerFar) R.id.posPlayers else R.id.posDealer)
        pos.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val far = id == R.id.posPlayers
            if (far != dealerFar) {
                dealerFar = far
                val lv = lastView
                layout = if (lv != null) TableLayout.defaultFor(lv, imgW, imgH, seats, dealerFar) else null
                saveState()
                redraw()
            }
        }
        // Plätze einrichten (von Hand)
        v.findViewById<MaterialButton>(R.id.btnSetupSeats).setOnClickListener {
            sheet.dismiss()
            startSetup()
        }
        // Sprachansage
        val speech = group(R.id.speechGroup)
        speech.check(
            when {
                !speakCount && !speakAdvice -> R.id.speechOff
                speakAdvice -> R.id.speechAll
                else -> R.id.speechScore
            },
        )
        speech.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            speakCount = id != R.id.speechOff
            speakAdvice = id == R.id.speechAll
            saveState()
        }
        // Tipps: nur der Zug oder mit Handwert; Deutsch oder Casino-Englisch
        val tipsGroup = group(R.id.tipsGroup)
        tipsGroup.check(if (tipsOnly) R.id.tipsOnly else R.id.tipsFull)
        tipsGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            tipsOnly = id == R.id.tipsOnly
            saveState()
            redraw()
        }
        val langGroup = group(R.id.langGroup)
        langGroup.check(if (tipsEnglish) R.id.langEn else R.id.langDe)
        langGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            tipsEnglish = id == R.id.langEn
            saveState()
            redraw()
        }
        // Objektiv (nur wenn es mehrere gibt)
        val lensGroup = group(R.id.lensGroup)
        if (lensOptions.size > 1) {
            val current = lensOptions.indexOfFirst { it.id == lensId }.takeIf { it >= 0 }
                ?: lensOptions.indexOfFirst { it.label.startsWith("Haupt") }.coerceAtLeast(0)
            lensOptions.forEachIndexed { i, o ->
                val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    id = View.generateViewId()
                    text = o.label.substringBefore(" (")
                    textSize = 14f
                    tag = o.id
                }
                lensGroup.addView(b, LinearLayout.LayoutParams(0, (52 * resources.displayMetrics.density).toInt(), 1f))
                if (i == current) lensGroup.check(b.id)
            }
            lensGroup.addOnButtonCheckedListener { g, id, checked ->
                if (!checked) return@addOnButtonCheckedListener
                val newId = g.findViewById<View>(id)?.tag as? String ?: return@addOnButtonCheckedListener
                if (newId != lensId) {
                    lensId = newId
                    saveState()
                    startCamera()
                }
            }
        } else {
            v.findViewById<View>(R.id.lensTitle).visibility = View.GONE
            lensGroup.visibility = View.GONE
        }
        v.findViewById<MaterialButton>(R.id.btnCloseSettings).setOnClickListener { sheet.dismiss() }
        sheet.setContentView(v)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
    }

    /** Plätze von Hand einrichten: Punkte im Bild ziehen, dann "Fertig". */
    private fun startSetup() {
        val lv = lastView
        if (layout == null && lv != null) layout = TableLayout.defaultFor(lv, imgW, imgH, seats, dealerFar)
        setupMode = true
        btnSetupDone.visibility = View.VISIBLE
        redraw()
    }

    private fun endSetup() {
        setupMode = false
        btnSetupDone.visibility = View.GONE
        saveState()
        redraw()
    }

    private fun redraw() {
        lastView?.let { v -> layout?.let { drawOverlay(v, it) } }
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
            .putBoolean(PlayActivity.KEY_TIPS_ONLY, tipsOnly)
            .putBoolean(PlayActivity.KEY_TIPS_EN, tipsEnglish)
            .apply()
    }

    private fun loadState() {
        counter.restore(prefs.getString(KEY_COUNT, null))
        seats = prefs.getInt(KEY_SEATS, 3).coerceIn(1, TableLayout.MAX_SEATS)
        dealerFar = prefs.getBoolean(KEY_FAR, true)
        speakCount = prefs.getBoolean(KEY_SPEECH, true)
        speakAdvice = prefs.getBoolean(KEY_ADVICE, true)
        tipsOnly = prefs.getBoolean(PlayActivity.KEY_TIPS_ONLY, true)
        tipsEnglish = prefs.getBoolean(PlayActivity.KEY_TIPS_EN, false)
        kiOn = prefs.getBoolean(KEY_KI, true)
        checkOn = prefs.getBoolean(KEY_CHECK, true)
        lensId = prefs.getString(KEY_LENS, "") ?: ""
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
        private const val CHECK_SEARCH_MS = 700L
        private const val CHECK_FAST_MS = 800L
        private const val CHECK_SLOW_MS = 1500L
        private const val SEARCH_AFTER_MS = 1000L
        private const val HINT_MS = 6000L
        private const val MAX_CHECK_W = 3840
        private const val KEY_LENS = "lens"
        private const val KEY_LAYOUT = "layout4"
    }
}
