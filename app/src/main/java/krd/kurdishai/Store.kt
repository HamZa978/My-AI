package krd.kurdishai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One line of the conversation. role: "user", "assistant" or "action"; img: path of a photo the user sent. */
data class Msg(val role: String, val text: String, val img: String? = null)

/** Settings and conversation, kept privately on this phone. Safe to use from any thread. */
class Store(ctx: Context) {
    private val app: Context = ctx.applicationContext ?: ctx
    private val p = app.getSharedPreferences("kurdish_ai", Context.MODE_PRIVATE)

    var apiKey: String
        get() = p.getString("key", "") ?: ""
        set(v) { p.edit().putString("key", v.trim()).apply() }

    /** The chosen model; ids of older versions move to the newest one of the same kind. */
    var model: String
        get() = upgrade(p.getString("model", MODEL_SMART) ?: MODEL_SMART)
        set(v) { p.edit().putString("model", v).apply() }

    /** How hard the model thinks: low, medium, high or xhigh. */
    var effort: String
        get() = p.getString("effort", "high") ?: "high"
        set(v) { p.edit().putString("effort", v).apply() }

    /** Live internet search inside answers (news, prices, results). */
    var webSearch: Boolean
        get() = p.getBoolean("web", true)
        set(v) { p.edit().putBoolean("web", v).apply() }

    /** The API said this account cannot use the internet search: stop sending it. */
    var webBlocked: Boolean
        get() = p.getBoolean("web_blocked", false)
        set(v) { p.edit().putBoolean("web_blocked", v).apply() }

    /** The API did not accept the effort setting: stop sending it. */
    var effortBlocked: Boolean
        get() = p.getBoolean("effort_blocked", false)
        set(v) { p.edit().putBoolean("effort_blocked", v).apply() }

    // ---- the floating assistant button over other apps

    var floatOrb: Boolean
        get() = p.getBoolean("orb", true)
        set(v) { p.edit().putBoolean("orb", v).apply() }

    /** Distance of the floating button from the top of the screen in px (-1: not moved yet). */
    var orbY: Int
        get() = p.getInt("orb_y", -1)
        set(v) { p.edit().putInt("orb_y", v).apply() }

    var orbLeft: Boolean
        get() = p.getBoolean("orb_left", false)
        set(v) { p.edit().putBoolean("orb_left", v).apply() }

    // ---- things the user asked the assistant to remember

    fun facts(): List<String> = synchronized(LOCK) {
        try {
            val a = JSONArray(p.getString("facts", "[]") ?: "[]")
            (0 until a.length()).map { a.getString(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveFacts(list: List<String>) = p.edit().putString("facts", JSONArray(list.takeLast(MAX_FACTS)).toString()).apply()

    /** Adds one short fact; a fact that says the same thing replaces the old one. False when empty. */
    fun remember(fact: String): Boolean = synchronized(LOCK) {
        val f = fact.trim().replace(Regex("\\s+"), " ").take(240)
        if (f.isEmpty()) return false
        val key = Actions.norm(f)
        val list = facts().filter { Actions.norm(it) != key }.toMutableList()
        list.add(f)
        saveFacts(list)
        true
    }

    /** Removes the facts that contain [what]; returns how many. */
    fun forget(what: String): Int = synchronized(LOCK) {
        val q = Actions.norm(what)
        if (q.isEmpty()) return 0
        val list = facts()
        val keep = list.filter { !Actions.norm(it).contains(q) }
        saveFacts(keep)
        list.size - keep.size
    }

    fun clearFacts() = synchronized(LOCK) { p.edit().putString("facts", "[]").apply() }

    var voiceLang: String
        get() = p.getString("vlang", "ckb-IQ") ?: "ckb-IQ"
        set(v) { p.edit().putString("vlang", v).apply() }

    var speak: Boolean
        get() = p.getBoolean("speak", true)
        set(v) { p.edit().putBoolean("speak", v).apply() }

    /** Ask before sending, calling, paying or deleting. */
    var confirm: Boolean
        get() = p.getBoolean("confirm", true)
        set(v) { p.edit().putBoolean("confirm", v).apply() }

    var name: String
        get() = p.getString("name", "") ?: ""
        set(v) { p.edit().putString("name", v.trim()).apply() }

    // ---- Kurdish voice on the phone (Vekol models)

    /** Read answers with the downloaded Kurdish voice. */
    var kurdishTts: Boolean
        get() = p.getBoolean("ktts", true)
        set(v) { p.edit().putBoolean("ktts", v).apply() }

    /** Listen with the downloaded Kurdish model instead of the phone's recognizer. */
    var kurdishStt: Boolean
        get() = p.getBoolean("kstt", true)
        set(v) { p.edit().putBoolean("kstt", v).apply() }

    /** "base" (more accurate) or "tiny" (lighter). */
    var sttModel: String
        get() = p.getString("kstt_m", "base") ?: "base"
        set(v) { p.edit().putString("kstt_m", v).apply() }

    var ttsSpeed: Float
        get() = p.getFloat("ktts_s", 1f)
        set(v) { p.edit().putFloat("ktts_s", v).apply() }

    var ttsVoice: Int
        get() = p.getInt("ktts_v", 0)
        set(v) { p.edit().putInt("ktts_v", v).apply() }

    var wifiOnly: Boolean
        get() = p.getBoolean("wifi_only", true)
        set(v) { p.edit().putBoolean("wifi_only", v).apply() }

    fun loadChat(): MutableList<Msg> = synchronized(LOCK) {
        val out = mutableListOf<Msg>()
        try {
            val a = JSONArray(p.getString("chat", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val img = o.optString("i", "")
                out.add(Msg(o.optString("r"), o.optString("x"), img.ifEmpty { null }))
            }
        } catch (e: Exception) {
            // corrupted store: start fresh
        }
        out
    }

    fun saveChat(chat: List<Msg>) = synchronized(LOCK) {
        // photos of messages that fall out of the history are deleted
        chat.dropLast(MAX).forEach { m -> m.img?.let { File(it).delete() } }
        val a = JSONArray()
        chat.takeLast(MAX).forEach { m ->
            val o = JSONObject().put("r", m.role).put("x", m.text)
            if (m.img != null) o.put("i", m.img)
            a.put(o)
        }
        p.edit().putString("chat", a.toString()).apply()
    }

    fun append(m: Msg) = synchronized(LOCK) {
        val c = loadChat()
        c.add(m)
        saveChat(c)
    }

    fun clearChat() = synchronized(LOCK) {
        p.edit().putString("chat", "[]").apply()
        photoDir(app).listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val MODEL_FAST = "claude-haiku-5-5"
        const val MODEL_BALANCED = "claude-sonnet-5-6"
        const val MODEL_SMART = "claude-opus-5-6"
        const val MODEL_TOP = "claude-fable-5-2"
        private const val MAX = 80
        private const val MAX_FACTS = 60
        private val LOCK = Any()

        /** Older ids of the same kind → the newest one. */
        fun upgrade(id: String): String = when (id) {
            "claude-sonnet-5-5", "claude-sonnet-5" -> MODEL_BALANCED
            "claude-opus-5-5", "claude-opus-5" -> MODEL_SMART
            else -> id
        }

        /** Models to try, in order, when the chosen one is not available to this key. */
        fun fallbacks(id: String): List<String> = when (id) {
            MODEL_TOP -> listOf(MODEL_TOP, MODEL_SMART, "claude-opus-5-5", MODEL_BALANCED)
            MODEL_SMART -> listOf(MODEL_SMART, "claude-opus-5-5", MODEL_BALANCED, "claude-sonnet-5-5")
            MODEL_BALANCED -> listOf(MODEL_BALANCED, "claude-sonnet-5-5", MODEL_FAST)
            else -> listOf(id, MODEL_BALANCED)
        }

        fun photoDir(ctx: Context): File = File(ctx.filesDir, "photos").apply { mkdirs() }
    }
}
