package krd.kurdishai

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads answers aloud. Kurdish text uses the downloaded Vekol voice when it is there,
 * otherwise the phone's own text-to-speech. Use from the main thread.
 */
object Voice {
    private var tts: TextToSpeech? = null
    private var app: Context? = null
    @Volatile private var ready = false
    @Volatile private var kurdish = false
    @Suppress("DEPRECATION")
    private val KU = Locale("ckb", "IQ")
    @Volatile private var pendingEnd: (() -> Unit)? = null
    private var seq = 0

    fun init(ctx: Context) {
        if (app == null) app = ctx.applicationContext ?: ctx
        app?.let { KurdishTts.warmUp(it) }
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(KU) ?: TextToSpeech.LANG_NOT_SUPPORTED
                kurdish = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { ended(id) }
                    @Deprecated("old API") override fun onError(id: String?) { ended(id) }
                })
                ready = true
            }
        }
    }

    /** True when Kurdish answers will be read with the on-phone Kurdish voice. */
    fun hasKurdishVoice(): Boolean {
        val c = app ?: return false
        return Store(c).kurdishTts && VoiceModels.ready(c, VoiceModels.TTS)
    }

    private fun ended(id: String?) {
        if (id == null || id != "answer$seq") return
        val f = pendingEnd ?: return
        pendingEnd = null
        Agent.ui.post(f)
    }

    /**
     * Returns false only when the text is Kurdish and there is no Kurdish voice at all.
     * [onEnd] runs on the main thread once the text has been read out (not when it is cut off);
     * when nothing is spoken it runs right away.
     */
    fun speak(text: String, onEnd: (() -> Unit)? = null): Boolean {
        val t = text.take(3000)
        pendingEnd = null
        if (t.isBlank()) { onEnd?.let { Agent.ui.post(it) }; return true }
        val arabicScript = t.any { it in '\u0600'..'\u06FF' }
        val c = app
        if (arabicScript && c != null && hasKurdishVoice()) {
            tts?.stop()
            val s = Store(c)
            KurdishTts.speak(c, t, s.ttsSpeed, s.ttsVoice, onEnd)
            return true
        }
        if (!ready) { onEnd?.let { Agent.ui.post(it) }; return true }
        if (arabicScript && !kurdish) return false
        KurdishTts.stop()
        tts?.setLanguage(if (arabicScript) KU else Locale.ENGLISH)
        seq++
        pendingEnd = onEnd
        tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "answer$seq")
        return true
    }

    fun stop() {
        pendingEnd = null
        tts?.stop()
        KurdishTts.stop()
    }
}
