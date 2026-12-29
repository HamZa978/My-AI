package krd.kurdishai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

open class ClaudeException(val code: Int, message: String) : Exception(message)

/**
 * Minimal client for the Messages API (no third-party libraries). Call it off the main thread.
 * Busy servers and dropped connections are retried a few times; the stop button cuts it at once.
 */
object Claude {
    private const val API = "https://api.anthropic.com/v1/messages"
    @Volatile private var current: HttpURLConnection? = null
    @Volatile private var aborted = false

    /** The Messages API address (changed only by tests). */
    @Volatile var endpoint = API

    /** Waits between retries; the agent replaces it with a wait that the stop button can cut. */
    @Volatile var pause: (Long) -> Unit = { Thread.sleep(it) }

    /** HTTP codes worth trying again: rate limit and busy or broken servers. */
    private val RETRY = setOf(408, 409, 429, 500, 502, 503, 504, 529)

    /** Cuts the request in progress (the stop button). */
    fun abort() {
        aborted = true
        val c = current ?: return
        Thread { try { c.disconnect() } catch (e: Exception) { } }.start()
    }

    /**
     * One request. [effort] (low…xhigh) sets how hard the model thinks; empty leaves the model's default.
     * [webSearch] adds the live internet search that runs on the server.
     */
    fun call(
        key: String, model: String, system: String, messages: JSONArray, tools: JSONArray,
        effort: String = "", webSearch: Boolean = false, maxTokens: Int = 16000
    ): JSONObject {
        aborted = false
        val all = JSONArray()
        if (webSearch) all.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 5))
        for (i in 0 until tools.length()) all.put(tools.get(i))
        // the tool list and the instructions are the same on every call: cache them so long tasks cost less
        if (all.length() > 0) all.getJSONObject(all.length() - 1).put("cache_control", JSONObject().put("type", "ephemeral"))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", JSONArray().put(JSONObject().put("type", "text").put("text", system)
                .put("cache_control", JSONObject().put("type", "ephemeral"))))
            .put("messages", messages)
        if (all.length() > 0) body.put("tools", all)
        if (effort.isNotBlank()) body.put("output_config", JSONObject().put("effort", effort))
        val bytes = body.toString().toByteArray(Charsets.UTF_8)

        var attempt = 0
        while (true) {
            try {
                return send(key, bytes)
            } catch (e: ClaudeException) {
                if (aborted || e.code !in RETRY || attempt >= 3) throw e
                pause(e.retryAfter ?: backoff(attempt))
            } catch (e: IOException) {
                if (aborted || attempt >= 2) throw e
                pause(backoff(attempt))
            }
            attempt++
        }
    }

    private fun backoff(attempt: Int): Long = longArrayOf(1500, 4000, 9000, 15000)[attempt.coerceIn(0, 3)]

    private val ClaudeException.retryAfter: Long?
        get() = (this as? RetryAfter)?.ms

    private class RetryAfter(code: Int, msg: String, val ms: Long?) : ClaudeException(code, msg)

    private fun send(key: String, bytes: ByteArray): JSONObject {
        val c = URL(endpoint).openConnection() as HttpURLConnection
        current = c
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 240_000
            c.doOutput = true
            c.setRequestProperty("x-api-key", key)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.setRequestProperty("content-type", "application/json")
            c.outputStream.use { it.write(bytes) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)
            val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (code !in 200..299) {
                val msg = try {
                    JSONObject(text).getJSONObject("error").optString("message", text)
                } catch (e: Exception) {
                    text
                }
                val wait = c.getHeaderField("retry-after")?.trim()?.toDoubleOrNull()?.let { (it * 1000).toLong().coerceIn(500, 20_000) }
                throw RetryAfter(code, msg, wait)
            }
            return JSONObject(text)
        } finally {
            current = null
            c.disconnect()
        }
    }
}
