package ai.nolee.notetaker.audio

import android.content.Context
import ai.nolee.notetaker.network.AiClient
import org.json.JSONObject
import java.io.File

data class AudioReference(
    val sessionId: String,
    val segmentIndex: Int,
    val audioPath: String,
    val startMs: Long,
    val endMs: Long,
    val sessionStartMs: Long,
    val sessionEndMs: Long,
    val speaker: String,
    val text: String
)

object AudioArchiveStore {

    fun archive(
        context: Context,
        wav: File,
        sessionId: String,
        segmentIndex: Int,
        segmentOffsetMs: Long,
        utterances: List<AiClient.Utterance>,
        labels: Map<String, String>
    ): File {
        val sessionDir = File(context.filesDir, "audio/$sessionId").apply { mkdirs() }
        val output = File(sessionDir, "segment-${segmentIndex.toString().padStart(3, '0')}.opus")
        if (!output.exists()) OpusArchiveEncoder.encode(wav, output)
        val index = File(sessionDir, "utterances.jsonl")
        val existing = if (index.exists()) index.readLines().mapNotNull {
            runCatching { JSONObject(it).optString("key") }.getOrNull()
        }.toHashSet() else hashSetOf()
        index.appendText(buildString {
            utterances.forEachIndexed { utteranceIndex, utterance ->
                val key = "$segmentIndex-$utteranceIndex"
                if (key !in existing) append(JSONObject()
                    .put("key", key)
                    .put("session_id", sessionId)
                    .put("segment", segmentIndex)
                    .put("audio_path", output.absolutePath)
                    .put("start_ms", utterance.startMs)
                    .put("end_ms", utterance.endMs)
                    .put("session_start_ms", segmentOffsetMs + utterance.startMs)
                    .put("session_end_ms", segmentOffsetMs + utterance.endMs)
                    .put("speaker", labels[utterance.speaker] ?: "Speaker ${utterance.speaker}")
                    .put("text", utterance.text).toString()).append('\n')
            }
        })
        return output
    }

    fun references(context: Context): List<AudioReference> =
        File(context.filesDir, "audio").listFiles { file -> file.isDirectory }.orEmpty().flatMap { dir ->
            File(dir, "utterances.jsonl").takeIf(File::exists)?.readLines().orEmpty().mapNotNull { line ->
                runCatching { JSONObject(line) }.getOrNull()?.let { json ->
                    AudioReference(json.optString("session_id"), json.optInt("segment"),
                        json.optString("audio_path"), json.optLong("start_ms"), json.optLong("end_ms"),
                        json.optLong("session_start_ms"), json.optLong("session_end_ms"),
                        json.optString("speaker"), json.optString("text"))
                }?.takeIf { File(it.audioPath).exists() }
            }
        }

}
