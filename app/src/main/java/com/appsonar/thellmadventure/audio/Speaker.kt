package com.appsonar.thellmadventure.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.appsonar.thellmadventure.data.AppSettings
import java.util.Locale
import kotlin.math.abs

/**
 * Speech output via Android text-to-speech – ported from Kap Krakenzahn.
 * Since the characters here are created by the AI at runtime, there are
 * no fixed voices: pitch/rate are derived stably per character from
 * its id ([voiceFor]). Can be switched off via [AppSettings].
 *
 * [onSpeaking] reports start and end of speech on the main thread, so that
 * the music can be ducked in the meantime.
 */
class Speaker(context: Context, private val onSpeaking: ((Boolean) -> Unit)? = null) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private val main = Handler(Looper.getMainLooper())

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.GERMAN
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = emitSpeaking(true)
                    override fun onDone(utteranceId: String?) = emitSpeaking(false)
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = emitSpeaking(false)
                    override fun onStop(utteranceId: String?, interrupted: Boolean) =
                        emitSpeaking(false)
                })
                ready = true
            }
        }
    }

    /** Speaks text; the default is the neutral narrator voice. */
    fun speak(context: Context, text: String, pitch: Float = 1f, rate: Float = 1f) {
        if (text.isBlank() || !ready || !AppSettings.isTtsEnabled(context)) return
        val t = tts ?: return
        t.setPitch(pitch)
        t.setSpeechRate(rate)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tla")
    }

    fun stop() {
        tts?.stop()
        emitSpeaking(false)
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        emitSpeaking(false)
    }

    /** The TTS callbacks arrive on a background thread. */
    private fun emitSpeaking(speaking: Boolean) {
        main.post { onSpeaking?.invoke(speaking) }
    }

    companion object {
        /**
         * Stable voice per character: pitch ~0.75–1.40, rate ~0.85–1.15,
         * derived deterministically from the character id.
         */
        fun voiceFor(npcId: String): Pair<Float, Float> {
            val h = abs(npcId.hashCode())
            val pitch = 0.75f + (h % 14) * 0.05f
            val rate = 0.85f + ((h / 14) % 7) * 0.05f
            return pitch to rate
        }
    }
}
