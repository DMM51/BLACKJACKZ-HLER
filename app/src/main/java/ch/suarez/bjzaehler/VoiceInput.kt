package ch.suarez.bjzaehler

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Dauerhaftes Zuhören über die Android-Spracherkennung (Deutsch, wenn möglich offline).
 * Nach jedem Satz startet die Erkennung neu, bis [stop] aufgerufen wird.
 * Solange sie läuft, ist der Medienton stumm (sonst piept Android bei jedem Neustart).
 */
class VoiceInput(private val ctx: Context, private val listener: Listener) : RecognitionListener {

    interface Listener {
        /** Erkannter Satz, beste Vermutung zuerst. */
        fun onHeard(alternatives: List<String>)

        fun onListening(on: Boolean)

        /** Problem; bei [fatal] ist das Zuhören beendet. */
        fun onProblem(msg: String, fatal: Boolean)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var sr: SpeechRecognizer? = null
    private var muted = false
    private var netErrors = 0

    var running = false
        private set

    fun start(): Boolean {
        if (running) return true
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            listener.onProblem("Auf diesem Handy ist keine Spracherkennung installiert (z. B. Google-App).", true)
            return false
        }
        sr = SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(this) }
        running = true
        netErrors = 0
        mute(true)
        listen()
        return true
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try {
            sr?.cancel()
            sr?.destroy()
        } catch (_: Exception) {
        }
        sr = null
        mute(false)
        listener.onListening(false)
    }

    private fun mute(on: Boolean) {
        if (on == muted) return
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
            muted = on
        } catch (_: Exception) {
        }
    }

    private fun listen() {
        if (!running) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
        }
        try {
            sr?.startListening(i)
        } catch (_: Exception) {
            again(600)
        }
    }

    private fun again(delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ listen() }, delay)
    }

    override fun onReadyForSpeech(params: Bundle?) {
        listener.onListening(true)
    }

    override fun onResults(results: Bundle?) {
        netErrors = 0
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        if (list.isNotEmpty()) listener.onHeard(list)
        again(60)
    }

    override fun onError(error: Int) {
        if (!running) return
        when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                stop()
                listener.onProblem("Mikrofon ist nicht erlaubt.", true)
            }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
            ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE,
            -> {
                netErrors++
                if (netErrors >= 3) {
                    stop()
                    listener.onProblem(
                        "Die Spracherkennung braucht Internet oder das deutsche Offline-Sprachpaket " +
                            "(Einstellungen → Google → Spracheingabe → Offline-Spracherkennung).",
                        true,
                    )
                } else {
                    again(1200)
                }
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                try {
                    sr?.cancel()
                } catch (_: Exception) {
                }
                again(400)
            }
            // nichts verstanden, Stille, kurzer Fehler: einfach weiter zuhören
            else -> again(120)
        }
    }

    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    companion object {
        // erst ab Android 12 als Konstanten vorhanden
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
