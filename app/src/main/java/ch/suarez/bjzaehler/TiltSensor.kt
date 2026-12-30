package ch.suarez.bjzaehler

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.asin
import kotlin.math.sqrt

/**
 * Lagesensor: Wie steil schaut die Kamera auf den Tisch?
 * pitch = Winkel der Kamera unter der Waagrechten (90° = senkrecht von oben).
 */
class TiltSensor(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val g = FloatArray(3)
    private var init = false

    @Volatile
    var pitchDeg = 50f
        private set

    @Volatile
    var rollDeg = 0f
        private set

    @Volatile
    var valid = false
        private set

    fun start() {
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val a = if (init) 0.15f else 1f
        for (i in 0..2) g[i] += (e.values[i] - g[i]) * a
        init = true
        val n = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
        if (n < 1f) return
        // Rückkamera schaut entlang -z: Neigung unter die Waagrechte = asin(z / g)
        pitchDeg = Math.toDegrees(asin((g[2] / n).coerceIn(-1f, 1f).toDouble())).toFloat()
        // Seitliche Neigung im Hochformat: Drehung in der Bildschirmebene (x = kurze Achse).
        // + = Handy gegen den Uhrzeigersinn gedreht = Bild erscheint im Uhrzeigersinn gedreht.
        if (kotlin.math.abs(g[0]) + kotlin.math.abs(g[1]) > 0.5f) {
            rollDeg = Math.toDegrees(kotlin.math.atan2(g[0].toDouble(), g[1].toDouble())).toFloat()
        }
        valid = true
    }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
}
