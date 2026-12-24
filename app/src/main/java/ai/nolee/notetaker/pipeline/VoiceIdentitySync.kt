package ai.nolee.notetaker.pipeline

import android.content.Context
import ai.nolee.notetaker.model.NotetakerPreferences
import ai.nolee.notetaker.model.OwnerProfileStore
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.network.TencentVoiceprintClient
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The owner's voiceprint lives in Tencent, not on the device. A fresh install or a local reset
 * therefore does not have to re-run the three-sentence enrolment - the enrolment is still there,
 * nicknamed "nolee_owner|<name>", and can simply be adopted.
 *
 * Deleting the voiceprint is a separate, explicit action (Settings -> reset -> voice identity).
 */
object VoiceIdentitySync {

    /** Samples recorded here are unknown, so a restored profile counts as a finished enrolment. */
    private const val RESTORED_SAMPLES=3

    /** Bounded so a first launch with no network does not stall behind the socket timeout. */
    private const val LOOKUP_TIMEOUT_MS=6_000L

    /**
     * Adopt an existing owner voiceprint when this device has none. No-op when the owner is
     * already known, when Tencent is unconfigured, or when a reset is still tearing the cloud
     * side down - restoring mid-teardown would race the deletion.
     */
    suspend fun restoreOwner(context:Context):Boolean=withContext(Dispatchers.IO){
        if(OwnerProfileStore.load(context).voicePrintId.isNotBlank())return@withContext false
        val client=TencentVoiceprintClient()
        if(!client.configured)return@withContext false

        // Launch waits on this so onboarding is never shown to an already-enrolled wearer, which
        // means an offline first launch would otherwise sit on the socket timeout. Give up early
        // and let onboarding proceed; the next launch restores instead.
        val owner=withTimeoutOrNull(LOOKUP_TIMEOUT_MS){runCatching{client.listVoiceprints(false)}
            .onFailure{AppDiagnostics.error("voice_identity_restore",it)}
            .getOrNull()}
            ?.firstOrNull{OwnerProfileStore.isOwnerNick(it.speakerName)}
            ?:return@withContext false

        // Enrolments made before the nick carried a name restore the print but not the label;
        // the wearer is still identified, and Settings can rename without re-recording.
        val name=OwnerProfileStore.nameFromNick(owner.speakerName).ifBlank{"Owner"}
        RuntimeState.ownerProfile.value=
            OwnerProfileStore.restore(context,name,owner.voicePrintId,RESTORED_SAMPLES)
        NotetakerPreferences.completeOnboarding(context)
        AppDiagnostics.event("voice_identity","owner_restored",
            mapOf("voice_print_id" to owner.voicePrintId,"named" to name.isNotBlank()))
        RuntimeState.status.value="Owner voice restored from Tencent"
        true
    }
}
