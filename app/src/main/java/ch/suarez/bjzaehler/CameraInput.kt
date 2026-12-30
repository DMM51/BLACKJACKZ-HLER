package ch.suarez.bjzaehler

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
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
import ch.suarez.bjzaehler.core.ArgbImage
import ch.suarez.bjzaehler.core.CardFinder
import ch.suarez.bjzaehler.core.CardObs
import ch.suarez.bjzaehler.core.Fusion
import ch.suarez.bjzaehler.core.Pip
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.TableEvent
import ch.suarez.bjzaehler.core.TableTracker
import ch.suarez.bjzaehler.core.TableView
import ch.suarez.bjzaehler.core.Tile
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.max

/**
 * Kamera als zusätzliche Eingabe (zuschaltbar): findet ganze Karten im Bild, liest sie (mit
 * KI-Lesehilfe für die Ecken), verfolgt sie über viele Bilder und meldet jede Karte genau einmal,
 * sobald sie sicher gelesen ist – und später, falls sie sich als anderer Wert herausstellt.
 * Welche Karte an welchen Platz geht, bestimmt wie beim Tippen die Reihenfolge am Tisch.
 */
class CameraInput(
    private val activity: AppCompatActivity,
    private val preview: PreviewView,
    private val overlay: CameraOverlay,
    private val listener: Listener,
) {

    interface Listener {
        /** Neue Karte sicher gelesen ([key] bleibt für diese Karte gleich). */
        fun onCameraCard(key: Long, rank: Rank)

        /** Eine schon gemeldete Karte hat sich als anderer Wert herausgestellt. */
        fun onCameraCorrected(key: Long, rank: Rank)

        fun onCameraProblem(msg: String)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val finder = CardFinder()
    private val tracker = TableTracker()
    private val tilt = TiltSensor(activity)
    private var executor: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    @Volatile private var detector: CardDetector? = null
    @Volatile private var running = false
    @Volatile private var focalPerWidth = 0f
    @Volatile private var zoomRatio = 1f
    @Volatile private var kiWanted = true
    @Volatile private var frameNo = 0L

    private var pixels = IntArray(0)
    private var pitchEma = Float.NaN
    private var rollEma = Float.NaN
    private var imgW = 0
    private var imgH = 0

    private var lastFocusAt = 0L
    private var lastFocusX = -1e6f
    private var lastFocusY = -1e6f

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        tilt.start()
        val ex = Executors.newSingleThreadExecutor()
        executor = ex
        ex.execute { if (detector == null) detector = CardDetector.load(activity.applicationContext) }
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (!running) return@addListener
            try {
                bind(future.get(), ex)
            } catch (e: Exception) {
                Log.e(TAG, "Kamera konnte nicht starten", e)
                listener.onCameraProblem("Kamera-Fehler: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stop() {
        if (!running) return
        running = false
        tilt.stop()
        try {
            provider?.unbindAll()
        } catch (_: Exception) {
        }
        camera = null
        executor?.shutdown()
        executor = null
        tracker.clear()
        pitchEma = Float.NaN
        rollEma = Float.NaN
        overlay.show(emptyList(), 0, 0)
    }

    private fun bind(p: ProcessCameraProvider, ex: ExecutorService) {
        provider = p
        val ratio = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        val pv = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
            .build()
        pv.setSurfaceProvider(preview.surfaceProvider)
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(ratio)
                    .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(ex) { proxy -> analyze(proxy) }
        focalPerWidth = mainLensFocalPerWidth(p)
        p.unbindAll()
        val cam = p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, pv, analysis)
        camera = cam
        cam.cameraInfo.zoomState.observe(activity) { zs -> zoomRatio = zs.zoomRatio }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun mainLensFocalPerWidth(p: ProcessCameraProvider): Float = try {
        val info = p.availableCameraInfos.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_BACK }
        val c2 = info?.let { Camera2CameraInfo.from(it) }
        val f = c2?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sz = c2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (f != null && sz != null) f / max(sz.width, sz.height) else 0f
    } catch (_: Exception) {
        0f
    }

    /** Ergebnis eines Kamerabilds (im Analyse-Thread berechnet). */
    private class Frame(val obs: List<CardObs>, val w: Int, val h: Int)

    /** Analyse-Thread: ganze Karten finden und lesen, KI liest die Ecken mit. */
    private fun analyze(proxy: ImageProxy) {
        if (!running) {
            proxy.close()
            return
        }
        val rot = proxy.imageInfo.rotationDegrees
        val frame: Bitmap = try {
            proxy.toBitmap()
        } catch (e: Exception) {
            null
        } finally {
            proxy.close()
        } ?: return
        try {
            val upright = if (rot % 360 == 0) frame else Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
            val w = upright.width
            val h = upright.height
            if (pixels.size != w * h) pixels = IntArray(w * h)
            upright.getPixels(pixels, 0, w, 0, 0, w, h)
            if (upright !== frame) upright.recycle()

            // Blick auf den Tisch: Neigung aus dem Lagesensor, fein abgeglichen an den Karten
            val focal = if (focalPerWidth > 0f) focalPerWidth * max(w, h) * zoomRatio else TableView.defaultFocal(w, h) * zoomRatio
            val sensorPitch = if (tilt.valid) tilt.pitchDeg.coerceIn(TableView.MIN_PITCH, 90f) else 50f
            val sensorRoll = if (tilt.valid) tilt.rollDeg.coerceIn(-TableView.MAX_ROLL, TableView.MAX_ROLL) else 0f
            val view0 = TableView.of(w, h, if (pitchEma.isNaN()) sensorPitch else pitchEma, focal, if (rollEma.isNaN()) sensorRoll else rollEma)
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

            // KI-Lesehilfe: nur im Bereich der gefundenen Karten (bei neuen Karten öfter)
            var pips: List<Pip>? = null
            val det = detector
            val fn = frameNo
            if (det != null && found.isNotEmpty() && ((kiWanted && fn % 2 == 0L) || fn % 8 == 0L)) {
                val pad = found.maxOf { it.longSide } * 0.15f
                val x0 = (found.minOf { it.quad.left } - pad).toInt().coerceIn(0, w - 1)
                val y0 = (found.minOf { it.quad.top } - pad).toInt().coerceIn(0, h - 1)
                val x1 = (found.maxOf { it.quad.right } + pad).toInt().coerceIn(x0 + 1, w)
                val y1 = (found.maxOf { it.quad.bottom } + pad).toInt().coerceIn(y0 + 1, h)
                val medLong = found.map { it.longSide }.sorted()[found.size / 2]
                val targetW = ((x1 - x0) * (280f / medLong)).toInt().coerceIn(320, 1280)
                pips = try {
                    det.detect(frame, rot, Tile(x0, y0, x1 - x0, y1 - y0), targetW)
                } catch (e: Throwable) {
                    null
                }
            }
            val f = Frame(Fusion.combine(found, pips, view), w, h)
            handler.post { onFrame(f) }
        } catch (e: Throwable) {
            Log.e(TAG, "Analyse fehlgeschlagen", e)
        } finally {
            frame.recycle()
        }
    }

    /** Hauptthread: verfolgen und neu gezählte Karten melden. */
    private fun onFrame(f: Frame) {
        if (!running || activity.isDestroyed) return
        frameNo++
        imgW = f.w
        imgH = f.h
        val now = SystemClock.elapsedRealtime()
        // Karten, die im selben Bild sicher werden, von rechts nach links melden (Platz 1 zuerst)
        val events = tracker.update(f.obs, now)
        val counted = events.filterIsInstance<TableEvent.Counted>().sortedByDescending { it.card.quad.center.x }
        for (ev in counted) listener.onCameraCard(ev.card.id, ev.rank)
        for (ev in events.filterIsInstance<TableEvent.Corrected>()) listener.onCameraCorrected(ev.card.id, ev.newRank)
        kiWanted = tracker.all.any { !it.counted && !it.faceDown && !it.manual }

        overlay.show(
            tracker.all.filter { now - it.lastSeen < 600 }.map { c ->
                CameraOverlay.Mark(c.quad, c.label(), c.counted, c.faceDown)
            },
            f.w,
            f.h,
        )
        autoFocus(f.obs, now)
    }

    /** Scharfstellen ohne Antippen: auf die Karten, die noch gelesen werden. */
    private fun autoFocus(obs: List<CardObs>, now: Long) {
        val cam = camera ?: return
        if (obs.isEmpty()) return
        val pending = tracker.all.filter { !it.counted && !it.faceDown && now - it.lastSeen < 300 }
        val pts = if (pending.isNotEmpty()) pending.map { it.quad.center } else obs.map { it.quad.center }
        val ix = pts.map { it.x }.average().toFloat()
        val iy = pts.map { it.y }.average().toFloat()
        val moved = hypot(ix - lastFocusX, iy - lastFocusY) > imgW * 0.12f
        if (now - lastFocusAt < 1500 || (!moved && now - lastFocusAt < 6000)) return
        val v = overlay.imageToView(ix, iy) ?: return
        lastFocusAt = now
        lastFocusX = ix
        lastFocusY = iy
        val point = preview.meteringPointFactory.createPoint(v.first, v.second)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .disableAutoCancel()
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    companion object {
        private const val TAG = "CameraInput"
    }
}
