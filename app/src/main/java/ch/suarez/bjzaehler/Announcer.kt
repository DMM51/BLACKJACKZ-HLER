package ch.suarez.bjzaehler

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Sprachausgabe (offline über die Android-Sprachausgabe, Deutsch). */
class Announcer(context: Context) : TextToSpeech.OnInitListener {

    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    var enabled = true

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val res = tts.setLanguage(Locale.GERMAN)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.GERMANY)
        }
        tts.setSpeechRate(1.1f)
        ready = true
    }

    fun speak(text: String) {
        if (!ready || !enabled) return
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bj")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
