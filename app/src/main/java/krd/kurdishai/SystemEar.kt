package krd.kurdishai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * The phone's own speech recognizer, used inside the app's screen (no pop-up window).
 * Used when the on-phone Kurdish model is not downloaded, or for Arabic and English.
 * Main thread only; callbacks arrive on the main thread.
 */
class SystemEar(private val ctx: Context) {
    private var rec: SpeechRecognizer? = null
    private var cb: KurdishEar.Callback? = null
    var listening = false
        private set

    fun listen(lang: String, callback: KurdishEar.Callback): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return false
        cancel()
        val r = rec ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { rec = it }
        cb = callback
        listening = true
        val hearing = "گوێ دەگرم… (بۆ تەواوکردن دووبارە دابگرە)"
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { cb?.onState(hearing, 0f) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) { cb?.onState(hearing, ((rms + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { cb?.onState("تێدەگەم…", 0f) }
            override fun onPartialResults(b: Bundle?) {
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) cb?.onPartial(t)
            }
            override fun onResults(b: Bundle?) {
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                val heard = if (t.isNullOrBlank()) null else KurdishText.cleanHeard(t)
                // Kurdish was asked, but a whole sentence came back in Latin letters: the phone heard
                // Kurdish as English. Offer the Kurdish model instead of acting on nonsense.
                if (heard != null && misheard(lang, heard)) done { it.onError(NO_LANG) }
                else done { it.onHeard(heard) }
            }
            override fun onError(error: Int) {
                done {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> it.onHeard(null)
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> it.onError(NO_LANG)
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> it.onError("بۆ گوێگرتن ڕێگەی مایکرۆفۆن پێویستە.")
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
                        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> it.onError("ناسینەوەی دەنگی مۆبایل ئینتەرنێتی دەوێت. بۆ گوێگرتن بەبێ ئینتەرنێت، مۆدێلی کوردی دابەزێنە.")
                        SpeechRecognizer.ERROR_CLIENT -> it.onHeard(null)
                        else -> it.onError("دەنگ وەرنەگیرا ($error). دووبارە هەوڵبدەرەوە.")
                    }
                }
            }
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        }
        try {
            r.startListening(i)
        } catch (e: Exception) {
            listening = false; cb = null
            return false
        }
        return true
    }

    /** The answer is handed over only after [listening] is false, so the next turn can start from it. */
    private fun done(f: (KurdishEar.Callback) -> Unit) {
        val c = cb ?: return
        cb = null
        listening = false
        f(c)
    }

    /** Stop now and recognize what was said so far. */
    fun finish() {
        if (listening) try { rec?.stopListening() } catch (e: Exception) {}
    }

    /** Stop and throw away (no callback). */
    fun cancel() {
        cb = null
        if (listening) try { rec?.cancel() } catch (e: Exception) {}
        listening = false
    }

    fun destroy() {
        cancel()
        try { rec?.destroy() } catch (e: Exception) {}
        rec = null
    }

    companion object {
        /** A Kurdish request came back as a Latin-letter sentence (four words or more). */
        fun misheard(lang: String, t: String): Boolean =
            lang.startsWith("ckb") && t.none { it in '\u0600'..'\u06FF' } &&
                t.count { it.isLetter() } >= 8 && t.trim().split(Regex("\\s+")).size >= 4

        const val NO_LANG = "ناسینەوەی دەنگی ئەم مۆبایلە کوردی ناناسێتەوە."
    }
}
