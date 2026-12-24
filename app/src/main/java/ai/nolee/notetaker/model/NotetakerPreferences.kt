package ai.nolee.notetaker.model

import android.content.Context
import ai.nolee.notetaker.UiLanguage
import ai.nolee.notetaker.ui.FaceTheme
import ai.nolee.notetaker.ProviderConfig
import ai.nolee.notetaker.network.NoleeTalkClient
import java.io.File

object NotetakerPreferences {
    private const val PREFS = "nolee_notetaker_preferences"
    private const val SILENT_MODE = "silent_mode"
    private const val AUTO_RECORD = "auto_record"
    private const val ONBOARDING_COMPLETE = "onboarding_complete"
    private const val WEB_SEARCH = "web_search"
    private const val VOICE = "nolee_ai_voice"
    private const val HOME_SCREEN = "home_screen"
    private const val WATCH_DARK = "watch_dark"

    fun loadLanguage(context: Context) {
        // One-time setup override, independent of cloud settings and later in-app changes.
        val request = File(context.filesDir, "language.import")
        if (request.isFile) {
            val requested = runCatching { request.readText().trim() }.getOrNull()
            UiLanguage.entries.firstOrNull { it.tag == requested }?.let { setLanguage(context, it) }
            request.delete()
        }
        val tag = context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString("language",null)
        RuntimeState.language.value = UiLanguage.entries.firstOrNull { it.tag == tag } ?: UiLanguage.ENGLISH
    }

    fun setLanguage(context: Context, value: UiLanguage) {
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString("language",value.tag).apply()
        RuntimeState.language.value = value
    }

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadLanguage(context)
        RuntimeState.silentMode.value = prefs.getBoolean(SILENT_MODE, false)
        RuntimeState.autoRecordEnabled.value = prefs.getBoolean(AUTO_RECORD, false)
        RuntimeState.onboardingComplete.value = prefs.getBoolean(ONBOARDING_COMPLETE, false)
        RuntimeState.webSearch.value = prefs.getBoolean(WEB_SEARCH, true)
        RuntimeState.voice.value = voice(context)
        RuntimeState.rotation.value = ScreenRotation.fromStored(prefs.getString(HOME_SCREEN, null))
        RuntimeState.theme.value = FaceTheme.entries.firstOrNull { it.name == prefs.getString("theme",null) }
            ?: if (prefs.getBoolean(WATCH_DARK, false)) FaceTheme.INK else FaceTheme.PAPER
        RuntimeState.inverted.value = prefs.getBoolean("inverted",false)
        RuntimeState.talkEnabled.value = prefs.getBoolean("talk_enabled",ProviderConfig.talk)
    }

    fun setSilentMode(context: Context, enabled: Boolean) {
        RuntimeState.silentMode.value = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(SILENT_MODE, enabled).apply()
    }

    fun setSpokenAnswers(context: Context, enabled: Boolean) = setSilentMode(context, !enabled)

    fun setWebSearch(context: Context, enabled: Boolean) {
        RuntimeState.webSearch.value = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(WEB_SEARCH, enabled).apply()
    }

    fun voice(context: Context): String {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(VOICE, NoleeTalkClient.DEFAULT_VOICE) ?: NoleeTalkClient.DEFAULT_VOICE
        return NoleeTalkClient.VOICES.firstOrNull { it.equals(stored, ignoreCase = true) }
            ?: NoleeTalkClient.DEFAULT_VOICE
    }

    fun setVoice(context: Context, name: String): String {
        val chosen = NoleeTalkClient.VOICES.firstOrNull { it.equals(name, ignoreCase = true) }
            ?: NoleeTalkClient.DEFAULT_VOICE
        RuntimeState.voice.value = chosen
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(VOICE, chosen).apply()
        return chosen
    }

    fun setAutoRecord(context:Context,enabled:Boolean){
        RuntimeState.autoRecordEnabled.value=enabled
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(AUTO_RECORD,enabled).apply()
    }

    fun setScreenRotation(context: Context, screen: ScreenRotation) {
        RuntimeState.rotation.value = screen
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(HOME_SCREEN, screen.stored).apply()
    }

    fun setTheme(context: Context, theme: FaceTheme) {
        RuntimeState.theme.value = theme
        RuntimeState.inverted.value = false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("theme",theme.name).putBoolean("inverted",false).apply()
    }

    fun invert(context: Context) {
        val change = !RuntimeState.inverted.value
        RuntimeState.inverted.value = change
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("inverted",change).apply()
    }

    fun setTalk(context: Context, enabled: Boolean) {
        RuntimeState.talkEnabled.value = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("talk_enabled",enabled).apply()
    }

    fun completeOnboarding(context:Context){
        RuntimeState.onboardingComplete.value=true
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(ONBOARDING_COMPLETE,true).apply()
    }
}

enum class ScreenRotation(val degrees: Int, val orientation: Int) {
    UPRIGHT(0, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
    LEFT(90, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
    DOWN(180, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT),
    RIGHT(270, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);

    val stored get() = degrees.toString()
    companion object {
        fun fromStored(value: String?): ScreenRotation =
            if (value == "dock") LEFT else entries.firstOrNull { it.stored == value } ?: UPRIGHT
    }
}
