package ch.suarez.bjzaehler

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Dauerhaftes Zuhören über die Spracherkennung des Handys (Deutsch).
 * Nach jedem Satz startet die Erkennung neu, bis [stop] aufgerufen wird.
 *
 * Handys sind hier sehr verschieden. Deshalb probiert die App der Reihe nach mehrere Wege:
 * Standard-Erkennung online, jeder installierte Erkennungsdienst (Google zuerst),
 * Erkennung auf dem Gerät, offline, Handysprache. Der erste Weg, der funktioniert, wird gemerkt.
 *
 * Solange sie läuft, ist der Medienton stumm (sonst piept Android bei jedem Neustart).
 */
class VoiceInput(private val ctx: Context, private val listener: Listener) : RecognitionListener {

    interface Listener {
        /** Erkannter Satz, beste Vermutung zuerst. */
        fun onHeard(alternatives: List<String>)

        /** Zwischenergebnis, während noch gesprochen wird (für sofortiges Zählen). */
        fun onPartial(text: String)

        fun onListening(on: Boolean)

        /** Problem; bei [fatal] ist das Zuhören beendet. */
        fun onProblem(msg: String, fatal: Boolean)
    }

    /** Ein Weg zur Spracherkennung. */
    private data class Way(
        val component: ComponentName?,
        val onDevice: Boolean,
        val lang: String?,
        val preferOffline: Boolean,
    ) {
        val key: String get() = "${component?.flattenToShortString() ?: "-"}|$onDevice|$lang|$preferOffline"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = ctx.getSharedPreferences("bj_zaehler", Context.MODE_PRIVATE)
    private var sr: SpeechRecognizer? = null
    private var muted = false

    private var ways: List<Way> = emptyList()
    private var wayIndex = 0
    private var hardErrors = 0
    private var clientErrors = 0
    private var working = false
    private val seenErrors = LinkedHashSet<Int>()

    var running = false
        private set

    fun start(): Boolean {
        if (running) return true
        ways = buildWays()
        if (ways.isEmpty()) {
            listener.onProblem("Auf diesem Handy ist keine Spracherkennung installiert (z. B. die Google-App).", true)
            return false
        }
        // zuletzt funktionierender Weg zuerst
        val last = prefs.getString(KEY_WAY, null)
        wayIndex = ways.indexOfFirst { it.key == last }.coerceAtLeast(0)
        seenErrors.clear()
        running = true
        mute(true)
        createRecognizer()
        listen()
        return true
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        destroyRecognizer()
        mute(false)
        listener.onListening(false)
    }

    private fun buildWays(): List<Way> {
        val out = ArrayList<Way>()
        val services = try {
            ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
                .sortedBy { if (it.packageName == GOOGLE_APP) 0 else 1 }
        } catch (_: Exception) {
            emptyList()
        }
        val anyDefault = SpeechRecognizer.isRecognitionAvailable(ctx)
        if (anyDefault) out += Way(null, false, "de-DE", false)
        for (c in services) out += Way(c, false, "de-DE", false)
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            out += Way(null, true, "de-DE", true)
        }
        if (anyDefault) {
            out += Way(null, false, "de-CH", false)
            out += Way(null, false, "de-DE", true)
            out += Way(null, false, null, false) // Sprache des Handys
        }
        for (c in services) out += Way(c, false, null, false)
        return out.distinctBy { it.key }
    }

    private fun createRecognizer() {
        destroyRecognizer()
        val w = ways[wayIndex]
        hardErrors = 0
        clientErrors = 0
        working = false
        sr = try {
            when {
                w.onDevice && Build.VERSION.SDK_INT >= 31 -> SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                w.component != null -> SpeechRecognizer.createSpeechRecognizer(ctx, w.component)
                else -> SpeechRecognizer.createSpeechRecognizer(ctx)
            }.also { it.setRecognitionListener(this) }
        } catch (_: Exception) {
            null
        }
        if (sr == null) nextWay(-1)
    }

    private fun destroyRecognizer() {
        try {
            sr?.cancel()
            sr?.destroy()
        } catch (_: Exception) {
        }
        sr = null
    }

    /** Dieser Weg geht nicht: nächsten probieren, sonst aufgeben. */
    private fun nextWay(error: Int) {
        if (error >= 0) seenErrors += error
        if (wayIndex + 1 < ways.size) {
            wayIndex++
            createRecognizer()
            again(300)
        } else {
            stop()
            val codes = seenErrors.joinToString(", ") { "$it ${errorName(it)}" }
            listener.onProblem(
                "Spracherkennung geht auf diesem Handy nicht (Fehler: $codes). " +
                    "Prüfe: Google-App installiert und aktuell, und unter Einstellungen → Apps → Standard-Apps " +
                    "→ Sprachassistent ist Google gewählt.",
                true,
            )
        }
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
        val w = ways.getOrNull(wayIndex) ?: return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (w.lang != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, w.lang)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, w.preferOffline)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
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

    /** Dieser Weg funktioniert: merken. */
    private fun works() {
        hardErrors = 0
        clientErrors = 0
        if (!working) {
            working = true
            prefs.edit().putString(KEY_WAY, ways[wayIndex].key).apply()
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {
        listener.onListening(true)
    }

    override fun onResults(results: Bundle?) {
        works()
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
            // nichts gesagt oder nichts verstanden: die Erkennung funktioniert, weiter zuhören
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> {
                works()
                again(80)
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                try {
                    sr?.cancel()
                } catch (_: Exception) {
                }
                again(400)
            }
            SpeechRecognizer.ERROR_CLIENT -> {
                // kommt beim Neustart oft vor; nur wenn es nie klappt, ist der Weg kaputt
                clientErrors++
                if (!working && clientErrors >= 6) nextWay(error) else again(250)
            }
            SpeechRecognizer.ERROR_AUDIO -> {
                hardErrors++
                if (hardErrors >= 3) {
                    stop()
                    listener.onProblem("Das Mikrofon ist belegt (andere App?).", true)
                } else {
                    again(800)
                }
            }
            else -> {
                // Netzwerk, Server, Sprache nicht verfügbar, Dienst getrennt …
                hardErrors++
                if (working && hardErrors < 4) {
                    again(1000) // lief schon: kurzer Aussetzer
                } else if (hardErrors >= 2 || error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE) {
                    nextWay(error)
                } else {
                    if (error == ERROR_SERVER_DISCONNECTED) createRecognizer()
                    again(800)
                }
            }
        }
    }

    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onPartialResults(partialResults: Bundle?) {
        val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!t.isNullOrBlank()) listener.onPartial(t)
    }
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    companion object {
        private const val KEY_WAY = "voice_way"
        private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

        // erst ab Android 12 als Konstanten vorhanden
        private const val ERROR_SERVER_DISCONNECTED = 11
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13

        fun errorName(e: Int): String = when (e) {
            1 -> "Netz-Zeitüberschreitung"
            2 -> "Netzwerk"
            3 -> "Mikrofon"
            4 -> "Server"
            5 -> "Client"
            6 -> "keine Sprache"
            7 -> "nichts erkannt"
            8 -> "beschäftigt"
            9 -> "keine Erlaubnis"
            10 -> "zu viele Anfragen"
            11 -> "Dienst getrennt"
            12 -> "Sprache nicht unterstützt"
            13 -> "Sprache nicht verfügbar"
            else -> "unbekannt"
        }
    }
}
