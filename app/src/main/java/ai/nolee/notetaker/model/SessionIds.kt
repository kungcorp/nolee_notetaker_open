package ai.nolee.notetaker.model

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A session id is `yyyy-MM-dd'T'HH-mm-ss-<device>`, e.g. `2026-08-26T14-03-11-a1b2`.
 *
 * The device suffix exists because every watch signed into the same vault mints ids from its own
 * clock at one-second resolution. Two devices starting a recording in the same second used to
 * produce the same filename, and the second upload silently overwrote the first. The suffix also
 * answers "which watch recorded this", which is why it is mirrored into the file's frontmatter.
 *
 * Ids written before the suffix existed have none, so every parser here tolerates both forms.
 * Parse timestamps through [startedAt] rather than `LocalDateTime.parse`, which throws on a suffix.
 */
object SessionIds {
    private const val PREFS="device_identity"
    private const val KEY_ID="short_id"
    private val FORMAT=DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss")
    private val ID=Regex("^(\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2})(?:-([0-9a-z]{2,8}))?$")

    /** Stable for the life of an install; survives app updates, resets with the device. */
    fun deviceId(context:Context):String{
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        prefs.getString(KEY_ID,null)?.takeIf{it.isNotBlank()}?.let{return it}
        val android=runCatching{
            Settings.Secure.getString(context.contentResolver,Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val short=(android.ifBlank{Build.FINGERPRINT})
            .lowercase(Locale.ROOT).filter{it in "0123456789abcdef"}
            .takeLast(4).ifBlank{"0000"}
        prefs.edit().putString(KEY_ID,short).apply()
        return short
    }

    /** Human-facing: what goes in frontmatter, so a transcript names the watch that heard it. */
    fun deviceLabel(context:Context):String="${Build.MODEL} (${deviceId(context)})"

    fun newId(context:Context):String=
        LocalDateTime.now().format(FORMAT)+"-"+deviceId(context).take(4)+java.util.UUID.randomUUID().toString().take(4)

    /** The timestamp half, or null when the id is not a session id at all. */
    fun startedAt(id:String):LocalDateTime?=
        ID.find(id.trim())?.groupValues?.get(1)?.let{
            runCatching{LocalDateTime.parse(it,FORMAT)}.getOrNull()
        }

    fun startedAtMillis(id:String,fallback:Long):Long=
        startedAt(id)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()?:fallback

    /** Which device minted the id; blank for ids written before the suffix existed. */
    fun deviceOf(id:String):String=ID.find(id.trim())?.groupValues?.get(2).orEmpty()
}
