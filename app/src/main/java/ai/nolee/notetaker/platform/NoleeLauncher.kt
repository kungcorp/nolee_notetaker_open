package ai.nolee.notetaker.platform

import android.content.Context
import android.net.Uri
import android.os.Bundle
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Client for the Nolee Launcher platform API.
 *
 * The Launcher is the single Device Owner and owns HOME, lock task and the kiosk allowlist. The
 * Notetaker is an ordinary APK that asks for the privileged transitions it needs. It must never
 * call `DevicePolicyManager` itself — there is one Device Owner per device and it is not us.
 *
 * A ContentProvider rather than an Intent because Android refuses to start a Launcher activity
 * while a strict kiosk session is running, and because `Binder.getCallingUid()` is the only way
 * the Launcher can tell that a request came from the app it kiosked.
 *
 * Contract: `Nolee_Launcher/Kiosk_Contract.md` §4. Owner-facing copy: `/sdcard/AGENTS.md` §9.
 */
object NoleeLauncher {
    private val URI: Uri = Uri.parse("content://io.kungcorp.nolee.launcher.state")

    /** `disabled` · `active` · `interrupted` · `recovery`, plus what the framework actually reports. */
    data class Status(
        val target: String?,
        val lockTask: String,
        val foreground: String?,
        val devAccess: Boolean,
        val status: String,
    ) {
        val kiosked: Boolean get() = status == "active"
    }

    /** A refusal always carries a [reason]; nothing in this API fails silently. */
    data class Result(val ok: Boolean, val reason: String?)

    suspend fun status(context: Context): Status? = call(context, "status")?.let {
        Status(
            target = it.getString("target"),
            lockTask = it.getString("lock_task") ?: "none",
            foreground = it.getString("foreground"),
            devAccess = it.getBoolean("dev_access"),
            status = it.getString("status") ?: "disabled",
        )
    }

    /** Ask to run fullscreen. The owner must already have approved this package in Launcher → Kiosk. */
    suspend fun requestKiosk(context: Context): Result = result(call(context, "request_kiosk"))

    /** Ask the Launcher to end the session. Authorizing the person is this app's job, not the Launcher's. */
    suspend fun exitKiosk(context: Context): Result = result(call(context, "exit_kiosk"))

    /**
     * Turn the display off. The power button is consumed by the vendor firmware and never reaches
     * an app, so this call is the only way the Notetaker can sleep the screen.
     */
    suspend fun sleepScreen(context: Context): Result = result(call(context, "sleep_screen"))

    private suspend fun call(context: Context, method: String): Bundle? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.call(URI, method, null, null) }
            .onFailure { AppDiagnostics.error("launcher_api_$method", it) }
            .getOrNull()
    }

    private fun result(bundle: Bundle?) = Result(
        ok = bundle?.getBoolean("ok") == true,
        reason = bundle?.getString("reason") ?: if (bundle == null) "Nolee Launcher did not answer." else null,
    )
}
