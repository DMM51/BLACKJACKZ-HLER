package ch.suarez.bjzaehler

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import ch.suarez.bjzaehler.core.Box
import ch.suarez.bjzaehler.core.CardCode
import ch.suarez.bjzaehler.core.Nms
import ch.suarez.bjzaehler.core.Pip
import ch.suarez.bjzaehler.core.Rank
import ch.suarez.bjzaehler.core.Tile
import ch.suarez.bjzaehler.core.Tiler
import org.json.JSONArray
import org.json.JSONObject
import java.nio.FloatBuffer
import java.util.Arrays
import kotlin.math.max
import kotlin.math.min

/**
 * KI-Kartenerkennung (YOLO-Modell, läuft offline auf dem Handy über ONNX Runtime).
 * Das Modell findet die Karten-Indizes (Rang + Farbe) und benennt sie, z. B. "10H", "KS".
 */
class CardDetector private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val inputName: String,
    private val size: Int,
    private val classes: List<String>,
) {
    private val input = FloatArray(3 * size * size)
    private val pixels = IntArray(size * size)
    private val ranks: List<Rank?> = classes.map { CardCode.rankOf(it) }

    /**
     * Erkennt Karten in einem Kamerabild.
     * @param frame ungedrehtes Kamerabild, @param rot nötige Drehung bis aufrecht,
     * @param tiles Ausschnitte in aufrechten Bildkoordinaten
     */
    fun detect(frame: Bitmap, rot: Int, tiles: List<Tile>, conf: Float = CONF): List<Pip> {
        val all = ArrayList<Pip>()
        val plane = size * size
        for (t in tiles) {
            val s = size.toFloat() / max(t.w, t.h)
            val r = Tiler.sourceRect(t, rot, frame.width, frame.height)
            val m = Matrix().apply {
                postRotate(rot.toFloat())
                postScale(s, s)
            }
            val tb = Bitmap.createBitmap(frame, r[0], r[1], r[2], r[3], m, true)
            val tw = min(tb.width, size)
            val th = min(tb.height, size)
            tb.getPixels(pixels, 0, size, 0, 0, tw, th)
            if (tb !== frame) tb.recycle()

            // Bild oben links ins 640er-Quadrat, Rest grau (wie beim Training)
            Arrays.fill(input, PAD)
            for (y in 0 until th) {
                val row = y * size
                for (x in 0 until tw) {
                    val i = row + x
                    val p = pixels[i]
                    input[i] = ((p shr 16) and 0xFF) / 255f
                    input[plane + i] = ((p shr 8) and 0xFF) / 255f
                    input[2 * plane + i] = (p and 0xFF) / 255f
                }
            }

            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong())).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val out = (res.get(0).value as Array<Array<FloatArray>>)[0]
                    decode(out, conf, t, s, all)
                }
            }
        }
        return Nms.classAware(all)
    }

    /** YOLO-Ausgabe [4 + Klassen][Anker] (oder transponiert) in Treffer umrechnen. */
    private fun decode(o: Array<FloatArray>, conf: Float, t: Tile, s: Float, out: MutableList<Pip>) {
        val nc = classes.size
        val channelsFirst = o.size == 4 + nc
        val n = if (channelsFirst) o[0].size else o.size
        for (i in 0 until n) {
            var best = -1
            var bs = conf
            for (c in 0 until nc) {
                val sc = if (channelsFirst) o[4 + c][i] else o[i][4 + c]
                if (sc > bs) {
                    bs = sc
                    best = c
                }
            }
            if (best < 0) continue
            val rank = ranks[best] ?: continue
            var cx = if (channelsFirst) o[0][i] else o[i][0]
            var cy = if (channelsFirst) o[1][i] else o[i][1]
            var w = if (channelsFirst) o[2][i] else o[i][2]
            var h = if (channelsFirst) o[3][i] else o[i][3]
            if (cx <= 1.5f && cy <= 1.5f && w <= 1.5f && h <= 1.5f) { // normalisierte Ausgabe
                cx *= size
                cy *= size
                w *= size
                h *= size
            }
            val box = Box(
                t.x + (cx - w / 2f) / s,
                t.y + (cy - h / 2f) / s,
                t.x + (cx + w / 2f) / s,
                t.y + (cy + h / 2f) / s,
            )
            out += Pip(rank, classes[best], box, bs)
        }
    }

    companion object {
        private const val TAG = "CardDetector"
        private const val CONF = 0.35f
        private const val PAD = 114f / 255f

        fun load(ctx: Context): CardDetector? = try {
            val model = ctx.assets.open("cards.onnx").use { it.readBytes() }
            val classes = parseClasses(ctx.assets.open("cards_classes.json").use { it.readBytes().toString(Charsets.UTF_8) })
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(4)
            val session = env.createSession(model, opts)
            val inputName = session.inputNames.first()
            val shape = (session.inputInfo[inputName]?.info as? TensorInfo)?.shape
            val size = shape?.getOrNull(2)?.takeIf { it > 0 }?.toInt() ?: 640
            CardDetector(env, session, inputName, size, classes)
        } catch (e: Throwable) {
            Log.e(TAG, "KI-Modell konnte nicht geladen werden", e)
            null
        }

        /** Klassenliste: ["10C", ...] oder {"0": "10C", ...} oder {"names": [...]} */
        fun parseClasses(json: String): List<String> {
            val t = json.trim()
            if (t.startsWith("[")) {
                val a = JSONArray(t)
                return List(a.length()) { a.getString(it) }
            }
            val o = JSONObject(t)
            if (o.has("names")) return parseClasses(o.get("names").toString())
            return o.keys().asSequence()
                .sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
                .map { o.getString(it) }
                .toList()
        }
    }
}
