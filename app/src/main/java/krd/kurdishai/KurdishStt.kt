package krd.kurdishai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Whisper's input: 30 seconds of 16 kHz audio as an 80 × 3000 log-mel picture. */
object WhisperMel {
    const val SR = 16000
    const val N_FFT = 400
    const val HOP = 160
    const val N_MELS = 80
    const val FRAMES = 3000
    const val N_SAMPLES = 480000
    private const val BINS = N_FFT / 2 + 1

    /** Periodic Hann window (numpy hanning(401)[:-1]). */
    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2.0 * PI * it / N_FFT) }
    private val cosT = DoubleArray(N_FFT) { cos(2.0 * PI * it / N_FFT) }
    private val sinT = DoubleArray(N_FFT) { kotlin.math.sin(2.0 * PI * it / N_FFT) }

    /** Slaney-style mel filter bank, the same as librosa.filters.mel(sr=16000, n_fft=400, n_mels=80). */
    val filters: Array<DoubleArray> by lazy {
        fun hzToMel(f: Double) = if (f < 1000.0) f / (200.0 / 3.0) else 15.0 + ln(f / 1000.0) / (ln(6.4) / 27.0)
        fun melToHz(m: Double) = if (m < 15.0) m * 200.0 / 3.0 else 1000.0 * exp((m - 15.0) * ln(6.4) / 27.0)
        val top = hzToMel(SR / 2.0)
        val hz = DoubleArray(N_MELS + 2) { melToHz(top * it / (N_MELS + 1)) }
        Array(N_MELS) { i ->
            val enorm = 2.0 / (hz[i + 2] - hz[i])
            DoubleArray(BINS) { k ->
                val f = k * SR.toDouble() / N_FFT
                val lower = (f - hz[i]) / (hz[i + 1] - hz[i])
                val upper = (hz[i + 2] - f) / (hz[i + 2] - hz[i + 1])
                max(0.0, min(lower, upper)) * enorm
            }
        }
    }

    /** Row-major [80 × 3000], ready for the encoder's input_features. */
    fun compute(pcm: FloatArray): FloatArray {
        val len = min(pcm.size, N_SAMPLES)
        fun sample(j0: Int): Double {
            // reflect padding at both ends of the 30-second buffer, zeros after the audio
            var j = j0
            if (j < 0) j = -j
            if (j >= N_SAMPLES) j = 2 * N_SAMPLES - 2 - j
            return if (j < len) pcm[j].toDouble() else 0.0
        }
        val mel = Array(N_MELS) { DoubleArray(FRAMES) }
        val frame = DoubleArray(N_FFT)
        val power = DoubleArray(BINS)
        val fb = filters
        for (t in 0 until FRAMES) {
            val start = t * HOP - N_FFT / 2
            if (start >= len && start + N_FFT <= N_SAMPLES) continue // silent frame: stays 0
            var any = false
            for (n in 0 until N_FFT) {
                val v = sample(start + n) * window[n]
                frame[n] = v
                if (v != 0.0) any = true
            }
            if (!any) continue
            for (k in 0 until BINS) {
                var re = 0.0; var im = 0.0; var idx = 0
                for (n in 0 until N_FFT) {
                    val v = frame[n]
                    re += v * cosT[idx]; im -= v * sinT[idx]
                    idx += k; if (idx >= N_FFT) idx -= N_FFT
                }
                power[k] = re * re + im * im
            }
            for (m in 0 until N_MELS) {
                val w = fb[m]; var acc = 0.0
                for (k in 0 until BINS) acc += w[k] * power[k]
                mel[m][t] = acc
            }
        }
        var top = Double.NEGATIVE_INFINITY
        for (m in 0 until N_MELS) for (t in 0 until FRAMES) {
            val v = log10(max(mel[m][t], 1e-10)); mel[m][t] = v; if (v > top) top = v
        }
        val floor = top - 8.0
        val out = FloatArray(N_MELS * FRAMES)
        for (m in 0 until N_MELS) for (t in 0 until FRAMES) out[m * FRAMES + t] = ((max(mel[m][t], floor) + 4.0) / 4.0).toFloat()
        return out
    }
}

/** Whisper's byte-level vocabulary: token ids back to Kurdish text. */
class WhisperVocab(json: String) {
    private val tokens = HashMap<Int, String>(60000)

    init {
        val o = JSONObject(json)
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            tokens[o.getInt(k)] = k
        }
    }

    fun decode(ids: List<Int>): String {
        val out = ByteArrayOutputStream()
        for (id in ids) {
            if (id >= TEXT_LIMIT) continue
            val tok = tokens[id] ?: continue
            for (ch in tok) BYTES[ch]?.let { out.write(it) }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    companion object {
        const val TEXT_LIMIT = 50257

        /** GPT-2's byte ↔ printable character table, reversed. */
        val BYTES: Map<Char, Int> by lazy {
            val bs = ArrayList<Int>()
            bs.addAll('!'.code..'~'.code); bs.addAll('¡'.code..'¬'.code); bs.addAll('®'.code..'ÿ'.code)
            val cs = ArrayList(bs)
            var n = 0
            for (b in 0 until 256) if (b !in bs) { bs.add(b); cs.add(256 + n); n++ }
            val m = HashMap<Char, Int>(512)
            for (i in bs.indices) m[cs[i].toChar()] = bs[i]
            m
        }
    }
}

/**
 * Sorani speech to text on the phone (Vekol-STT, a Whisper model trained for Central Kurdish).
 * Encoder + merged decoder with a key/value cache, greedy decoding. Not thread-safe: one call at a time.
 */
class WhisperStt(dir: File, threads: Int) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
    private val enc: OrtSession = env.createSession(File(dir, "encoder_model.onnx").path, opts)
    private val dec: OrtSession = env.createSession(File(dir, "decoder_model_merged.onnx").path, opts)
    private val vocab = WhisperVocab(File(dir, "vocab.json").readText())
    private val pastNames = dec.inputNames.filter { it.startsWith("past_key_values") }
    private val heads: Long
    private val headDim: Long

    init {
        val shape = (dec.inputInfo[pastNames.first()]!!.info as TensorInfo).shape
        heads = shape[1]; headDim = shape[3]
    }

    /** [pcm]: 16 kHz mono, -1…1, at most 30 s. */
    fun transcribe(pcm: FloatArray, cancel: AtomicBoolean): String {
        val mel = WhisperMel.compute(pcm)
        if (cancel.get()) return ""
        val inName = if ("input_features" in enc.inputNames) "input_features" else enc.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1, WhisperMel.N_MELS.toLong(), WhisperMel.FRAMES.toLong())).use { feats ->
            enc.run(mapOf(inName to feats)).use { er ->
                val hidden = er.get(0) as OnnxTensor
                return KurdishText.cleanHeard(vocab.decode(decode(hidden, cancel)))
            }
        }
    }

    private fun decode(hidden: OnnxTensor, cancel: AtomicBoolean): List<Int> {
        val out = ArrayList<Int>()
        val owned = ArrayList<AutoCloseable>()
        val cache = HashMap<String, OnnxTensor>()
        for (n in pastNames) {
            val t = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, heads, 0, headDim))
            owned.add(t); cache[n] = t
        }
        var first: OrtSession.Result? = null
        var prev: OrtSession.Result? = null
        try {
            var ids = PROMPT
            var pos = 0L
            for (step in 0..MAX_NEW) {
                if (cancel.get()) break
                val feed = HashMap<String, OnnxTensor>()
                val idsT = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
                val posT = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { pos + it }), longArrayOf(ids.size.toLong()))
                val branch = OnnxTensor.createTensor(env, booleanArrayOf(step > 0))
                feed["input_ids"] = idsT
                if ("encoder_hidden_states" in dec.inputNames) feed["encoder_hidden_states"] = hidden
                if ("cache_position" in dec.inputNames) feed["cache_position"] = posT
                if ("use_cache_branch" in dec.inputNames) feed["use_cache_branch"] = branch
                for (n in pastNames) feed[n] = cache[n]!!
                val r = try { dec.run(feed) } finally { idsT.close(); posT.close(); branch.close() }
                // the first answer holds the encoder's keys and values for every later step
                for ((name, value) in r) {
                    if (!name.startsWith("present")) continue
                    if (step > 0 && !name.contains(".decoder.")) continue
                    cache["past_key_values" + name.removePrefix("present")] = value as OnnxTensor
                }
                if (step == 0) first = r else { prev?.close(); prev = r }
                pos += ids.size
                val next = argmax(r.get("logits").get() as OnnxTensor)
                if (next == EOT) break
                out.add(next)
                if (looping(out)) break
                ids = longArrayOf(next.toLong())
            }
        } finally {
            prev?.close(); first?.close()
            owned.forEach { it.close() }
        }
        return out
    }

    /** Best text token at the last position (special tokens other than the end are never chosen). */
    private fun argmax(logits: OnnxTensor): Int {
        val shape = logits.info.shape
        val v = shape[shape.size - 1].toInt()
        val buf = logits.floatBuffer
        val base = buf.limit() - v
        var best = EOT; var bestV = buf.get(base + EOT)
        for (i in 0 until WhisperVocab.TEXT_LIMIT) {
            val x = buf.get(base + i)
            if (x > bestV) { bestV = x; best = i }
        }
        return best
    }

    /** Stops the model when it starts repeating itself (it does that on silence and noise). */
    private fun looping(o: List<Int>): Boolean {
        val n = o.size
        if (n >= 12 && (n - 12 until n).all { o[it] == o[n - 1] }) return true
        for (p in 2..8) {
            if (n < p * 4) continue
            val tail = o.subList(n - p, n)
            if ((1..3).all { k -> o.subList(n - p * (k + 1), n - p * k) == tail }) return true
        }
        return false
    }

    override fun close() {
        try { enc.close() } catch (e: Exception) {}
        try { dec.close() } catch (e: Exception) {}
        try { opts.close() } catch (e: Exception) {}
    }

    companion object {
        const val EOT = 50257
        /** start of transcript · Persian (the script anchor the model was trained with) · transcribe · no timestamps */
        val PROMPT = longArrayOf(50258, 50300, 50359, 50363)
        const val MAX_NEW = 225
    }
}

/**
 * Records one spoken request from the microphone: starts when speech starts, ends after a short pause,
 * after 30 seconds, or when [stop] is set. Returns 16 kHz mono samples, or null when nothing was said.
 */
class MicCapture {
    @SuppressLint("MissingPermission")
    fun record(stop: AtomicBoolean, onLevel: (Float) -> Unit = {}, silenceMs: Int = 1300, waitMs: Int = 8000): FloatArray? {
        val sr = WhisperMel.SR
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return null
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, sr))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
        val frame = ShortArray(sr * 30 / 1000) // 30 ms
        val all = ShortArray(WhisperMel.N_SAMPLES)
        var n = 0
        var noise = 0.0; var noiseN = 0
        var started = -1; var loud = 0; var quietMs = 0; var elapsed = 0
        try {
            rec.startRecording()
            while (!stop.get()) {
                val got = rec.read(frame, 0, frame.size)
                if (got <= 0) break
                var sum = 0.0
                for (i in 0 until got) { val v = frame[i] / 32768.0; sum += v * v }
                val rms = sqrt(sum / got)
                onLevel(min(1f, (rms * 12).toFloat()))
                val copy = min(got, all.size - n)
                System.arraycopy(frame, 0, all, n, copy); n += copy
                elapsed += 30
                if (noiseN < 8) { noise += rms; noiseN++; continue }
                val thr = max(0.012, noise / noiseN * 2.6)
                if (started < 0) {
                    loud = if (rms > thr) loud + 1 else 0
                    if (loud >= 3) started = max(0, n - got * 13) // keep ~0.3 s before the first word
                    else if (elapsed > waitMs) break
                } else {
                    quietMs = if (rms < thr * 0.8) quietMs + 30 else 0
                    if (quietMs >= silenceMs) break
                }
                if (n >= all.size) break
            }
        } finally {
            try { rec.stop() } catch (e: Exception) {}
            rec.release()
        }
        // the user tapped to finish before the voice crossed the threshold (a quiet voice): try anyway
        if (started < 0 && stop.get() && n > sr / 2) started = 0
        if (started < 0) return null
        val end = n
        return FloatArray(end - started) { all[started + it] / 32768f }
    }
}
