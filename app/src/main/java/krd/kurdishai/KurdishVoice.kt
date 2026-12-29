package krd.kurdishai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.ConnectivityManager
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The Kurdish voice models (Vekol by Revge, CC BY-NC 4.0). Downloaded once from Hugging Face
 * into the app's private storage, then used without internet.
 */
object VoiceModels {
    class Pack(val id: String, val repo: String, val files: List<String>, val approxMb: Int)

    val TTS = Pack("tts", "RevgeAI/vekol-tts-ckb-edge", listOf("model.onnx.json", "model.onnx"), 77)
    val STT_TINY = Pack("stt-tiny", "RevgeAI/vekol-stt-ckb-tiny", listOf("vocab.json", "encoder_model.onnx", "decoder_model_merged.onnx"), 150)
    val STT_BASE = Pack("stt-base", "RevgeAI/vekol-stt-ckb-base", listOf("vocab.json", "encoder_model.onnx", "decoder_model_merged.onnx"), 291)

    fun stt(store: Store) = if (store.sttModel == "tiny") STT_TINY else STT_BASE

    /** Where the models come from (overridable for tests). */
    @Volatile var base = "https://huggingface.co"

    fun dir(ctx: Context, p: Pack) = File(ctx.filesDir, "voice/" + p.id)
    fun ready(ctx: Context, p: Pack) = File(dir(ctx, p), ".ok").exists()
    fun sizeMb(ctx: Context, p: Pack): Int = ((dir(ctx, p).listFiles()?.sumOf { it.length() } ?: 0L) / 1_000_000L).toInt()

    fun delete(ctx: Context, p: Pack) {
        if (p === TTS) KurdishTts.release() else KurdishEar.release()
        dir(ctx, p).deleteRecursively()
    }

    /** Progress of the running download, for whichever screen is open. */
    interface Listener { fun onProgress(p: Pack, text: String, done: Boolean, error: String?) }

    @Volatile var listener: Listener? = null
    @Volatile var running: Pack? = null
        private set
    private val cancel = AtomicBoolean(false)
    @Volatile private var lastText = ""

    fun status(): String = lastText
    fun cancel() = cancel.set(true)

    /** Starts downloading in the background; false when another download is running. */
    fun start(ctx: Context, p: Pack, wifiOnly: Boolean): Boolean {
        synchronized(this) {
            if (running != null) return false
            running = p
        }
        cancel.set(false)
        val app = ctx.applicationContext ?: ctx
        Thread {
            val err = try { download(app, p, wifiOnly) } catch (e: Exception) { "دابەزاندن نەکرا: " + (e.message ?: "هەڵە") }
            running = null
            lastText = ""
            Agent.ui.post { listener?.onProgress(p, if (err == null) "ئامادەیە ✓" else err, true, err) }
        }.start()
        return true
    }

    private fun report(p: Pack, s: String) {
        lastText = s
        Agent.ui.post { listener?.onProgress(p, s, false, null) }
    }

    private fun download(ctx: Context, p: Pack, wifiOnly: Boolean): String? {
        if (wifiOnly) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && cm.isActiveNetworkMetered) return "تەنها بە Wi-Fi دادەبەزێنرێت. پەیوەست بە Wi-Fi بە، یان ئەم مەرجە لابدە."
        }
        val d = dir(ctx, p)
        d.mkdirs()
        if (d.usableSpace < p.approxMb * 1_300_000L) return "شوێنی بەتاڵ نییە: نزیکەی ${p.approxMb} MB پێویستە."
        File(d, ".ok").delete()
        p.files.forEachIndexed { i, name ->
            val out = File(d, name)
            if (out.exists() && out.length() > 0) return@forEachIndexed
            val err = fetch(p, name, out, i, p.files.size)
            if (err != null) return err
        }
        // the files must be what we expect before they are used
        try {
            if (p === TTS) JSONObject(File(d, "model.onnx.json").readText()).getJSONObject("phoneme_id_map")
            else JSONObject(File(d, "vocab.json").readText()).getInt("!")
        } catch (e: Exception) {
            p.files.forEach { File(d, it).delete() }
            return "فایلەکان تەواو نین. دووبارە هەوڵبدەرەوە."
        }
        if (p.files.any { it.endsWith(".onnx") && File(d, it).length() < 1_000_000L }) {
            p.files.forEach { File(d, it).delete() }
            return "فایلەکان تەواو نین. دووبارە هەوڵبدەرەوە."
        }
        File(d, ".ok").writeText(System.currentTimeMillis().toString())
        return null
    }

    private fun fetch(p: Pack, name: String, out: File, idx: Int, count: Int): String? {
        val part = File(out.path + ".part")
        var attempt = 0
        while (true) {
            if (cancel.get()) return "وەستێنرا."
            val have = if (part.exists()) part.length() else 0L
            val c = URL("$base/${p.repo}/resolve/main/$name?download=true").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 20000; c.readTimeout = 30000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "KurdishAI-Android")
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                if (code == 416) { part.renameTo(out); return null }
                if (code != 200 && code != 206) {
                    if (++attempt < 3) { Thread.sleep(1500L * attempt); continue }
                    return "سێرڤەری مۆدێلەکان وەڵامی نەدایەوە ($code). دواتر هەوڵبدەرەوە."
                }
                val append = code == 206
                val total = (if (append) have else 0L) + max(0L, c.contentLengthLong)
                var done = if (append) have else 0L
                var lastPct = -1
                c.inputStream.use { inp ->
                    FileOutputStream(part, append).use { fo ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (cancel.get()) return "وەستێنرا."
                            val r = inp.read(buf)
                            if (r < 0) break
                            fo.write(buf, 0, r); done += r
                            val pct = if (total > 0) (done * 100 / total).toInt() else -1
                            if (pct != lastPct) {
                                lastPct = pct
                                report(p, "دابەزاندن ${num(idx + 1)}/${num(count)} · " +
                                    (if (pct >= 0) "${num(pct)}٪ · " else "") + "${num((done / 1_000_000L).toInt())} MB")
                            }
                        }
                    }
                }
                if (total > 0 && done < total) {
                    if (++attempt < 5) continue
                    return "پەیوەندی پچڕا. دووبارە «دابەزاندن» دابگرە؛ لەو شوێنەوە بەردەوام دەبێت."
                }
                if (!part.renameTo(out)) return "فایل پاشەکەوت نەکرا."
                return null
            } catch (e: java.io.IOException) {
                if (++attempt < 5 && !cancel.get()) { Thread.sleep(2000L * attempt); continue }
                return "ئینتەرنێت پچڕا. دووبارە «دابەزاندن» دابگرە؛ لەو شوێنەوە بەردەوام دەبێت."
            } finally {
                c.disconnect()
            }
        }
    }

    fun num(n: Int): String = n.toString().map { if (it in '0'..'9') '٠' + (it - '0') else it }.joinToString("")
}

/** Speaks Kurdish text with the Vekol voice (Piper/VITS), sentence by sentence, without internet. */
object KurdishTts {
    private class Model(val session: OrtSession, val ids: Map<String, Int>, val rate: Int, val noise: Float, val noiseW: Float, val hasSid: Boolean)

    @Volatile private var model: Model? = null
    private val lock = Any()
    private val generation = AtomicInteger(0)
    @Volatile private var track: AudioTrack? = null
    @Volatile var speaking = false
        private set

    private fun load(ctx: Context): Model {
        model?.let { return it }
        synchronized(lock) {
            model?.let { return it }
            val d = VoiceModels.dir(ctx, VoiceModels.TTS)
            val cfg = JSONObject(File(d, "model.onnx.json").readText())
            val map = HashMap<String, Int>()
            val pm = cfg.getJSONObject("phoneme_id_map")
            val keys = pm.keys()
            while (keys.hasNext()) { val k = keys.next(); map[k] = pm.getJSONArray(k).getInt(0) }
            val inf = cfg.optJSONObject("inference")
            val rate = cfg.optJSONObject("audio")?.optInt("sample_rate", 22050) ?: 22050
            val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads()) }
            val s = OrtEnvironment.getEnvironment().createSession(File(d, "model.onnx").path, opts)
            val m = Model(s, map, rate, (inf?.optDouble("noise_scale", 0.667) ?: 0.667).toFloat(),
                (inf?.optDouble("noise_w", 0.8) ?: 0.8).toFloat(), "sid" in s.inputNames)
            model = m
            return m
        }
    }

    /** Loads the voice ahead of time so the first answer starts quickly. */
    fun warmUp(ctx: Context) {
        if (!VoiceModels.ready(ctx, VoiceModels.TTS) || model != null) return
        Thread { try { load(ctx) } catch (e: Throwable) {} }.start()
    }

    private fun synth(m: Model, text: String, lengthScale: Float, sid: Int): ShortArray? {
        val ids = KurdishText.piperIds(text, m.ids)
        if (ids.size < 6) return null
        val env = OrtEnvironment.getEnvironment()
        val inputs = HashMap<String, OnnxTensor>()
        inputs["input"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
        inputs["input_lengths"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(ids.size.toLong())), longArrayOf(1))
        inputs["scales"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(m.noise, lengthScale, m.noiseW)), longArrayOf(3))
        if (m.hasSid) inputs["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(sid.toLong())), longArrayOf(1))
        try {
            m.session.run(inputs).use { r ->
                val fb = (r.get(0) as OnnxTensor).floatBuffer
                val audio = FloatArray(fb.remaining()); fb.get(audio)
                var peak = 0.01f
                for (v in audio) peak = max(peak, abs(v))
                val gain = min(0.9f / peak, 4f)
                return ShortArray(audio.size) { (audio[it] * gain * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    /**
     * Reads [text] aloud. A new call or [stop] cuts the previous one.
     * [speed]: 0.85 slow … 1.15 fast. [onEnd] runs on the main thread.
     */
    fun speak(ctx: Context, text: String, speed: Float, voice: Int, onEnd: (() -> Unit)? = null) {
        val g = generation.incrementAndGet()
        stopAudio()
        val app = ctx.applicationContext ?: ctx
        val queue = LinkedBlockingQueue<ShortArray>()
        val END = ShortArray(0)
        speaking = true
        // one thread makes the audio sentence by sentence, another plays it, so there are no gaps
        Thread {
            try {
                val m = load(app)
                for (c in KurdishText.chunks(KurdishText.forSpeech(text))) {
                    if (generation.get() != g) break
                    synth(m, c, 1f / speed.coerceIn(0.6f, 1.6f), voice)?.let { queue.put(it) }
                }
            } catch (e: Throwable) {
                // a broken model file: speak nothing rather than crash
            } finally {
                queue.put(END)
            }
        }.start()
        Thread {
            var t: AudioTrack? = null
            try {
                val rate = load(app).rate
                val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(max(minBuf, rate))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (generation.get() != g) return@Thread
                track = t
                t.play()
                var written = 0L
                val pause = ShortArray(rate / 8)
                while (generation.get() == g) {
                    val pcm = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    if (pcm === END) break
                    t.write(pcm, 0, pcm.size); t.write(pause, 0, pause.size)
                    written += pcm.size + pause.size
                }
                // let the last sentence finish
                while (generation.get() == g && t.playbackHeadPosition < written - rate / 10) Thread.sleep(50)
            } catch (e: Throwable) {
            } finally {
                try { t?.stop() } catch (e: Exception) {}
                t?.release()
                if (track === t) track = null
                if (generation.get() == g) {
                    speaking = false
                    if (onEnd != null) Agent.ui.post(onEnd)
                }
            }
        }.start()
    }

    private fun stopAudio() {
        val t = track ?: return
        try { t.pause(); t.flush() } catch (e: Exception) {}
    }

    fun stop() {
        generation.incrementAndGet()
        stopAudio()
        speaking = false
    }

    fun release() {
        stop()
        synchronized(lock) { model?.session?.close(); model = null }
    }

    fun threads() = min(4, max(1, Runtime.getRuntime().availableProcessors() - 1))
}

/** Listens to Sorani speech and writes it as text, on the phone. */
object KurdishEar {
    @Volatile private var stt: WhisperStt? = null
    @Volatile private var loadedId: String? = null
    private val lock = Any()
    private val stopFlag = AtomicBoolean(false)
    @Volatile var listening = false
        private set

    interface Callback {
        fun onState(text: String, level: Float)
        /** Words recognized so far (only the phone's recognizer gives these). */
        fun onPartial(text: String) {}
        fun onHeard(text: String?)
        fun onError(text: String)
    }

    @Volatile private var dropped = false

    /** Ends the recording now and transcribes what was said so far. */
    fun finish() = stopFlag.set(true)

    /** Ends the recording and throws it away (no callback). */
    fun cancel() { dropped = true; stopFlag.set(true) }

    fun listen(ctx: Context, pack: VoiceModels.Pack, cb: Callback) {
        if (listening) { finish(); return }
        listening = true
        dropped = false
        stopFlag.set(false)
        val app = ctx.applicationContext ?: ctx
        val hearing = "گوێ دەگرم… (بۆ تەواوکردن دووبارە دابگرە)"
        Thread {
            // the answer is handed over only after «listening» is false, so the next turn can start at once
            var result: Runnable? = null
            try {
                val loadT = Thread { try { model(app, pack) } catch (e: Throwable) {} }
                loadT.start() // load the model while the user speaks
                Agent.ui.post { if (!dropped) cb.onState(hearing, 0f) }
                val pcm = MicCapture().record(stopFlag, { lv -> Agent.ui.post { if (!dropped) cb.onState(hearing, lv) } })
                if (dropped) return@Thread
                if (pcm == null || pcm.size < WhisperMel.SR / 4) { result = Runnable { cb.onHeard(null) }; return@Thread }
                Agent.ui.post { if (!dropped) cb.onState(if (stt == null) "ئامادەکردنی مۆدێلی گوێگرتن…" else "تێدەگەم…", 0f) }
                loadT.join()
                val m = model(app, pack)
                Agent.ui.post { if (!dropped) cb.onState("تێدەگەم…", 0f) }
                val text = m.transcribe(pcm, AtomicBoolean(false))
                result = Runnable { cb.onHeard(text.ifBlank { null }) }
            } catch (e: OutOfMemoryError) {
                free()
                result = Runnable { cb.onError("بیرگەی مۆبایل بەس نییە بۆ ئەم مۆدێلە. لە «دەنگی کوردی» مۆدێلی سووک هەڵبژێرە.") }
            } catch (e: Throwable) {
                result = Runnable { cb.onError("گوێگرتنی کوردی کار ناکات: " + (e.message ?: "هەڵە").take(120)) }
            } finally {
                listening = false
                val r = result
                if (r != null && !dropped) Agent.ui.post(r)
            }
        }.start()
    }

    private fun model(ctx: Context, pack: VoiceModels.Pack): WhisperStt {
        synchronized(lock) {
            stt?.let { if (loadedId == pack.id) return it; it.close(); stt = null }
            val m = WhisperStt(VoiceModels.dir(ctx, pack), KurdishTts.threads())
            stt = m; loadedId = pack.id
            return m
        }
    }

    /** Frees the model's memory (it is loaded again on the next use). */
    fun release() {
        if (listening) return
        free()
    }

    private fun free() = synchronized(lock) { stt?.close(); stt = null; loadedId = null }
}
