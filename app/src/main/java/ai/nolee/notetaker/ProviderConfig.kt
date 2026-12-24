package ai.nolee.notetaker

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the setup utility writes the temporary import, over ADB run-as stdin. */
object ProviderConfig {
    private const val ALIAS = "notetaker-open-providers"
    private var values = JSONObject()
    private fun value(key: String) = values.optString(key).trim()
    val DOUBAO_API_KEY get() = value("DOUBAO_API_KEY")
    val DOUBAO_ASR_RESOURCE_ID get() = value("DOUBAO_ASR_RESOURCE_ID").ifEmpty { "volc.bigasr.auc_turbo" }
    val DOUBAO_HOTWORD_ID get() = value("DOUBAO_HOTWORD_ID")
    val API_BASE_URL get() = value("LLM_BASE_URL")
    val API_KEY get() = value("LLM_API_KEY")
    val LLM_MODEL get() = value("LLM_MODEL")
    val effort get() = value("LLM_REASONING_EFFORT")
    val summaryPrompt get() = value("SUMMARY_PROMPT").ifEmpty {
        "Write in the main language of the recording. Preserve names and record only explicit tasks."
    }
    val TENCENT_SECRET_ID get() = value("TENCENT_SECRET_ID")
    val TENCENT_SECRET_KEY get() = value("TENCENT_SECRET_KEY")
    val TENCENT_REGION get() = value("TENCENT_REGION").ifEmpty { "ap-shanghai" }
    val TENCENT_VOICEPRINT_GROUP get() = value("TENCENT_VOICEPRINT_GROUP")
    val GITHUB_TOKEN get() = value("GITHUB_TOKEN")
    val GITHUB_OWNER get() = value("GITHUB_OWNER")
    val GITHUB_REPO get() = value("GITHUB_REPO")
    val GITHUB_BRANCH get() = value("GITHUB_BRANCH").ifEmpty { "main" }
    val voice get() = TENCENT_SECRET_ID.isNotEmpty() && TENCENT_SECRET_KEY.isNotEmpty() && TENCENT_VOICEPRINT_GROUP.isNotEmpty()
    val speechBase get() = value("STT_BASE_URL")
    val speechModel get() = value("STT_MODEL")
    val speechKey get() = value("STT_API_KEY")
    val customSpeech get() = speechBase.startsWith("https://") && speechModel.isNotBlank() && speechKey.isNotBlank()
    val stt get() = customSpeech || DOUBAO_API_KEY.isNotEmpty()
    val llm get() = API_BASE_URL.startsWith("https://") && API_KEY.isNotEmpty() && LLM_MODEL.isNotEmpty()
    val retentionDays get() = value("LOCAL_RETENTION_DAYS").ifBlank { "30" }.toIntOrNull()?.takeIf { it in 0..9999 } ?: 0
    val sync get() = GITHUB_TOKEN.isNotEmpty() && GITHUB_OWNER.isNotEmpty() && GITHUB_REPO.isNotEmpty()
    val talk get() = values.optBoolean("NOLEE_TALK_ENABLED")

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    fun load(context: Context) {
        val incoming = File(context.filesDir, "providers.import")
        val saved = AtomicFile(File(context.filesDir, "providers.enc"))
        val result = File(context.filesDir, "setup.status")
        if (!incoming.exists() && !saved.baseFile.exists()) return
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val key = secret()
            if (incoming.exists()) {
                val bytes = incoming.readBytes()
                JSONObject(bytes.decodeToString())
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val encrypted = cipher.iv + cipher.doFinal(bytes)
                val stream = saved.startWrite()
                try {
                    stream.write(encrypted)
                    saved.finishWrite(stream)
                } catch (e: Exception) {
                    saved.failWrite(stream)
                    throw e
                }
            }
            val data = saved.readFully()
            val decoder = Cipher.getInstance("AES/GCM/NoPadding")
            decoder.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data.copyOfRange(0, 12)))
            values = JSONObject(decoder.doFinal(data, 12, data.size - 12).decodeToString())
            result.writeText("OK")
        } catch (e: Exception) {
            values = JSONObject()
            result.writeText("FAILED")
        } finally {
            incoming.delete()
        }
    }
}
