package ch.suarez.bjzaehler.core

import java.util.Locale

/** Ein Rückkamera-Objektiv mit Brennweite und Sensorbreite (beides in mm). */
data class LensInfo(val id: String, val focalMm: Float, val sensorWidthMm: Float)

object Lenses {
    /** Vergrösserung gegenüber dem Referenz-Objektiv (Hauptkamera = 1×), aus dem Bildwinkel berechnet. */
    fun relativeZoom(l: LensInfo, ref: LensInfo): Float {
        if (l.focalMm <= 0f || ref.focalMm <= 0f || l.sensorWidthMm <= 0f) return 1f
        return (ref.sensorWidthMm / ref.focalMm) / (l.sensorWidthMm / l.focalMm)
    }

    fun label(zoom: Float): String {
        val z = String.format(Locale.GERMAN, if (zoom < 1f) "%.1f" else "%.0f", zoom)
        return when {
            zoom < 0.85f -> "Weitwinkel $z×"
            zoom > 1.3f -> "Tele $z×"
            else -> "Hauptkamera 1×"
        }
    }
}
