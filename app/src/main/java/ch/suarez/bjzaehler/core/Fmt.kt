package ch.suarez.bjzaehler.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/** Anzeige- und Sprach-Formate (Deutsch). */
object Fmt {

    private fun round1(v: Double): Double {
        val r = round(v * 10.0) / 10.0
        return if (r == 0.0) 0.0 else r // -0.0 vermeiden
    }

    fun signedInt(v: Int): String = when {
        v > 0 -> "+$v"
        v < 0 -> "−${-v}"
        else -> "0"
    }

    fun signed1(v: Double): String {
        val r = round1(v)
        val s = String.format(Locale.GERMAN, "%.1f", abs(r))
        return when {
            r > 0 -> "+$s"
            r < 0 -> "−$s"
            else -> "0,0"
        }
    }

    fun dec1(v: Double): String = String.format(Locale.GERMAN, "%.1f", v)

    fun spokenInt(v: Int): String = when {
        v > 0 -> "plus $v"
        v < 0 -> "minus ${-v}"
        else -> "null"
    }

    fun spoken1(v: Double): String {
        val r = round1(v)
        if (r == 0.0) return "null"
        val a = abs(r)
        val num = if (a % 1.0 == 0.0) a.toInt().toString() else String.format(Locale.GERMAN, "%.1f", a)
        return if (r > 0) "plus $num" else "minus $num"
    }

    /** "4,5 Decks", "1 Deck", "ein halbes Deck" */
    fun spokenDecks(d: Double): String = when {
        d <= 0.5 -> "ein halbes Deck"
        d == 1.0 -> "1 Deck"
        d % 1.0 == 0.0 -> "${d.toInt()} Decks"
        else -> "${String.format(Locale.GERMAN, "%.1f", d)} Decks"
    }
}
