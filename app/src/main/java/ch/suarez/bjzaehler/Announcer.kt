package ch.suarez.bjzaehler

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Sprachausgabe (offline über die Android-Sprachausgabe, Deutsch). */
class Announcer(context: Context) : TextToSpeech.OnInitListener {

    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    var enabled = true
    private var n = 0

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val res = tts.setLanguage(Locale.GERMAN)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.GERMANY)
        }
        tts.setSpeechRate(1.1f)
        ready = true
    }

    /** @param interrupt true = laufende Ansage abbrechen (z. B. "Vorlesen" gedrückt) */
    fun speak(text: String, interrupt: Boolean = false, force: Boolean = false) {
        if (!ready || (!enabled && !force) || text.isBlank()) return
        tts.speak(text, if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "bj${n++}")
    }

    val speaking: Boolean get() = ready && tts.isSpeaking

    fun stop() {
        if (ready) tts.stop()
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
