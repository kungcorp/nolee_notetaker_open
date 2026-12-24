package ai.nolee.notetaker.network

import java.util.Base64
import ai.nolee.notetaker.recording.WavFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Talk credentials are read only on the device, once per request, never persisted. */
class NoleeTalkClient internal constructor(
    private val askUrl: String = "$BASE/ask?forceFunctionRegion=ap-southeast-1",
    private val statusUrl: String = "$BASE/status?forceFunctionRegion=ap-southeast-1",
    private val keyReader: (() -> String)? = null,
) {
    data class Reply(val answer: String, val transcript: String, val audio: File?, val sources: List<String>)
    data class Account(
        val status: String,
        val message: String,
        val requestsRemaining: Int? = null,
        val requestsLimit: Int? = null,
        val dailyRemaining: Int? = null,
        val dailyLimit: Int? = null,
        val searchesRemaining: Int? = null,
        val searchesLimit: Int? = null,
        val validUntil: String? = null,
    )
    private data class Stream(val text: String, val transcript: String, val pcm: ByteArray, val sources: List<String>)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()

    suspend fun ask(
        file: File,
        spoken: Boolean,
        web: Boolean,
        voice: String,
        history: List<Pair<String, String>>,
        target: File,
        onStatus: (String) -> Unit = {},
    ): Reply {
        val prompt = buildString {
            append("You are Nolee, a concise voice assistant in Nolee Notetaker. ")
            append("Answer in 1-3 spoken sentences. Use your knowledge for general questions. ")
            if (web) append("Search the web when the question needs current or changing facts, and name sources briefly. ")
            append("Do not claim to search private recordings, play audio, or change device settings.")
        }
        val turns = JSONArray()
        history.chunked(2).takeLast(5).forEach { pair ->
            if (pair.size == 2) turns.put(JSONObject().put("question", pair[0].second).put("answer", pair[1].second))
        }
        val body = JSONObject()
            .put("mode", "general").put("app_prompt", prompt)
            .put("audio_enabled", spoken).put("web_enabled", web).put("tools_enabled", web)
            .put("return_transcript", true)
            .put("voice", voice)
            .put("client_request_id", UUID.randomUUID().toString())
            .put("app_version", "nolee-notetaker")
            .put("audio_wav_base64", Base64.getEncoder().encodeToString(file.readBytes()))
            .put("memory", JSONObject().put("recent_turns", turns))
        val stream = streamAsk(body, onStatus)
        if (stream.text.isBlank()) throw IOException("Nolee AI returned no answer. Please try again.")
        val audio = if (spoken && stream.pcm.isNotEmpty()) {
            WavFile(target, 24_000).apply { write(stream.pcm) }.close()
        } else null
        return Reply(stream.text, stream.transcript.trim(), audio, stream.sources)
    }

    suspend fun account(): Account = withContext(Dispatchers.IO) {
        val key = keyReader?.invoke() ?: readKey()
        val request = Request.Builder().url(statusUrl).header("Authorization", "Bearer $key").get().build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(cloudError(response.code))
            val json = JSONObject(raw)
            val status = json.optString("credential_status")
            val usage = json.optJSONObject("usage")
            val dailyLimit = usage?.takeIf { it.has("daily_requests_limit") }?.optInt("daily_requests_limit")
            val dailyUsed = usage?.optInt("daily_requests_used") ?: 0
            val searchLimit = usage?.takeIf { it.has("web_searches_limit") }?.optInt("web_searches_limit")
            val until = json.optString("valid_until").takeIf { it.isNotBlank() && it != "null" }
            when (status) {
                "active" -> Account(
                    status, "Nolee AI is ready.",
                    requestsRemaining = usage?.optInt("requests_remaining"),
                    requestsLimit = usage?.optInt("requests_limit"),
                    dailyRemaining = dailyLimit?.let { (it - dailyUsed).coerceAtLeast(0) },
                    dailyLimit = dailyLimit,
                    searchesRemaining = usage?.takeIf { it.has("web_searches_remaining") }?.optInt("web_searches_remaining"),
                    searchesLimit = searchLimit,
                    validUntil = until,
                )
                "pending" -> Account(status, "Activate Nolee AI in Nolee Launcher → Applications.")
                "expired" -> Account(status, "The included Nolee AI year has expired.")
                else -> Account(status.ifBlank { "error" }, "Nolee AI could not be checked.")
            }
        }
    }

    private suspend fun streamAsk(body: JSONObject, onStatus: (String) -> Unit): Stream = withContext(Dispatchers.IO) {
        val key = keyReader?.invoke() ?: readKey()
        val request = Request.Builder().url(askUrl)
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw IOException(cloudError(it.code))
                            val source = it.body?.source() ?: throw IOException("Nolee AI returned no response.")
                            val text = StringBuilder(); val transcript = StringBuilder(); val pcm = ByteArrayOutputStream()
                            val pendingAudio = StringBuilder(); val sources = mutableListOf<String>()
                            var event = ""; var done = false
                            while (!source.exhausted()) {
                                val line = source.readUtf8Line() ?: break
                                if (line.startsWith("event:")) { event = line.substring(6).trim(); continue }
                                if (!line.startsWith("data:")) continue
                                val chunk = JSONObject(line.substring(5).trim())
                                when (event) {
                                    "status" -> onStatus(statusLabel(chunk.optString("stage")))
                                    "transcript" -> transcript.append(chunk.optString("text"))
                                    "text.delta" -> text.append(chunk.optString("delta"))
                                    "audio.delta" -> {
                                        pendingAudio.append(chunk.optString("data").filterNot(Char::isWhitespace))
                                        var n = pendingAudio.length / 4 * 4
                                        if (n == pendingAudio.length && n >= 4) n -= 4
                                        if (n > 0) { pcm.write(Base64.getDecoder().decode(pendingAudio.substring(0, n))); pendingAudio.delete(0, n) }
                                        check(pcm.size() <= 24_000 * 2 * 180) { "Nolee audio response is too long." }
                                    }
                                    "sources" -> sources += sourceNames(chunk.optJSONArray("sources"))
                                    "error" -> throw IOException(cloudError(0, chunk.optString("code")))
                                    "done" -> done = true
                                }
                                if (done) break
                            }
                            if (!done) throw IOException("Nolee AI connection ended before completion. Please try again.")
                            if (pendingAudio.isNotEmpty()) pcm.write(Base64.getDecoder().decode(pendingAudio.toString()))
                            Stream(text.toString(), transcript.toString(), pcm.toByteArray(), sources.distinct())
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
                }
            })
        }
    }

    private fun sourceNames(array: org.json.JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull array.optString(i).takeIf { it.isNotBlank() }
            item.optString("title").ifBlank { item.optString("name") }.ifBlank { item.optString("url") }.takeIf { it.isNotBlank() }
        }
    }

    private fun statusLabel(stage: String) = when (stage) {
        "transcribing" -> "Transcribing"
        "searching" -> "Searching"
        "selecting_tool", "tool_complete" -> "Answering"
        "synthesizing" -> "Speaking"
        else -> "Asking Nolee AI"
    }

    private fun readKey(): String {
        val setup = "Allow Root access for Notetaker in Nolee Launcher → System → Access, and activate Nolee AI in Applications."
        try {
            val process = ProcessBuilder("su", "-c", "cat /system/nolee/credentials/nolee-key").start()
            try {
                if (!process.waitFor(4, TimeUnit.SECONDS) || process.exitValue() != 0) throw IOException(setup)
                return process.inputStream.bufferedReader().readText().trim()
                    .takeIf { it.matches(Regex("nolee_(?:key|ai)_[A-Za-z0-9_-]{40,}")) } ?: throw IOException(setup)
            } finally { process.destroy() }
        } catch (_: Exception) { throw IOException(setup) }
    }

    private fun cloudError(status: Int, code: String = ""): String = when {
        status == 401 || status == 403 || code in listOf("invalid_credential", "not_eligible", "expired", "pending") ->
            "Check activation and key status in Nolee Launcher → System → Applications → Nolee AI."
        code == "search_quota_reached" -> "Nolee AI search allowance reached. Turn web search off or wait for next month."
        status == 429 || code.contains("quota") -> "Nolee AI allowance reached. Check usage in Settings → Nolee AI."
        else -> "Nolee AI could not complete the request${if (status > 0) " (HTTP $status)" else ""}. Please try again."
    }

    companion object {
        const val BASE = "https://rqcdmkgonibfiolgbexo.supabase.co/functions/v1/nolee-ai"
        val VOICES = listOf("Serena", "Tina", "Jennifer", "Ethan", "Aiden", "Mione", "Harvey", "Andre", "Ryan")
        const val DEFAULT_VOICE = "Serena"
    }
}
