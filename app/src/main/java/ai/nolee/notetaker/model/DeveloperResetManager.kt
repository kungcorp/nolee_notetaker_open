package ai.nolee.notetaker.model

import android.content.Context
import ai.nolee.notetaker.pipeline.SessionWorkScheduler
import ai.nolee.notetaker.recording.AutoRecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DeveloperResetManager {
    suspend fun clearQueue(context:Context)=withContext(Dispatchers.IO){
        File(context.filesDir,"processing-queue.json").delete();RuntimeState.backgroundQueue.value=emptyList()
    }

    suspend fun clearLocalMemories(context:Context)=withContext(Dispatchers.IO){
        SessionWorkScheduler.cancelAll(context);clearQueue(context);listOf("pending","sessions","audio","hidden-actions","audio-fallback","voice-reviews").forEach{check(File(context.filesDir,it).deleteRecursively()) { "Could not clear $it" }}
        context.deleteDatabase("utterance-index.db")
        RuntimeState.sessions.value=emptyList();RuntimeState.voiceReviews.value=emptyList();RuntimeState.talkCitations.value=emptyList();RuntimeState.talkSources.value=emptyList();RuntimeState.lastAudioMatches.value=emptyList()
    }

    suspend fun clearVoiceIdentity(context:Context)=withContext(Dispatchers.IO){
        listOf("voice-people","voice-reviews").forEach{check(File(context.filesDir,it).deleteRecursively()) { "Could not clear $it" }};File(context.filesDir,"voice-people.json").delete()
        context.getSharedPreferences("owner_voice",Context.MODE_PRIVATE).edit().clear().commit()
        RuntimeState.voicePeople.value=emptyList();RuntimeState.voiceReviews.value=emptyList();RuntimeState.ownerProfile.value=OwnerProfile("",0,"");RuntimeState.voiceprintCapacityUsed.value=0
    }


    suspend fun fullReset(context:Context):Int=withContext(Dispatchers.IO){
        AutoRecordingService.pause(context)
        clearLocalMemories(context)
        clearVoiceIdentity(context)
        listOf("diagnostics","validation").forEach{check(File(context.filesDir,it).deleteRecursively()) { "Could not clear $it" }};context.cacheDir.listFiles()?.forEach{it.deleteRecursively()}
        context.getSharedPreferences("owner_voice",Context.MODE_PRIVATE).edit().clear().commit();context.getSharedPreferences("nolee_notetaker_preferences",Context.MODE_PRIVATE).edit().clear().commit()
        RuntimeState.silentMode.value=false;RuntimeState.webSearch.value=true;RuntimeState.voice.value="Serena";RuntimeState.autoRecordEnabled.value=false;RuntimeState.rotation.value=ScreenRotation.UPRIGHT;NotetakerPreferences.load(context);RuntimeState.ownerProfile.value=OwnerProfile("",0,"");RuntimeState.onboardingComplete.value=!ai.nolee.notetaker.ProviderConfig.voice
        
        0
    }
}
