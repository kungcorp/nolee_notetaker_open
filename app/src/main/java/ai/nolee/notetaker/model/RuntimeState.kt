package ai.nolee.notetaker.model

import ai.nolee.notetaker.audio.AudioReference
import kotlinx.coroutines.flow.MutableStateFlow

data class SessionItem(val id: String, val title: String, val summary: String, val markdownPath: String, val uploaded: Boolean, val folder: String = SessionFolders.INBOX)
data class PlaybackState(val active:Boolean=false,val playing:Boolean=false,val positionMs:Int=0,val durationMs:Int=0,val label:String="")
data class BackgroundQueueItem(val sessionId:String,val recordingStartMs:Long,val recordingEndMs:Long,val state:String,val message:String,val updatedMs:Long)
data class VoiceSample(val path:String,val sessionId:String,val text:String,val createdMs:Long)
data class VoicePerson(val id:String,val voicePrintId:String,val label:String,val status:String,val firstSeenMs:Long,val lastSeenMs:Long,val encounterSessionIds:List<String>,val totalSpeechMs:Long,val contexts:List<String>,val samples:List<VoiceSample>,val lastScore:Double)
data class TalkCitation(val id:String,val label:String,val text:String,val playable:Boolean=true)

object RuntimeState {
    val language = MutableStateFlow(ai.nolee.notetaker.UiLanguage.ENGLISH)
    val recording = MutableStateFlow(false)
    val processing = MutableStateFlow(false)
    val status = MutableStateFlow("Ready")
    val audioLevel = MutableStateFlow(0f)
    val sessions = MutableStateFlow<List<SessionItem>>(emptyList())
    val chatReply = MutableStateFlow("")
    val talkCitations = MutableStateFlow<List<TalkCitation>>(emptyList())
    val talkSources = MutableStateFlow<List<String>>(emptyList())
    val silentMode = MutableStateFlow(false)
    val webSearch = MutableStateFlow(true)
    val voice = MutableStateFlow("Serena")
    val autoRecordEnabled = MutableStateFlow(false)
    val rotation = MutableStateFlow(ScreenRotation.UPRIGHT)
    val theme = MutableStateFlow(ai.nolee.notetaker.ui.FaceTheme.PAPER)
    val inverted = MutableStateFlow(false)
    val talkEnabled = MutableStateFlow(false)
    val settingsOpen = MutableStateFlow(false)
    val onboardingComplete = MutableStateFlow(false)
    val resetInProgress = MutableStateFlow(false)
    val voiceReviews = MutableStateFlow<List<VoiceReview>>(emptyList())
    val ownerProfile = MutableStateFlow(OwnerProfile("",0))
    val lastAudioMatches = MutableStateFlow<List<AudioReference>>(emptyList())
    val playback = MutableStateFlow(PlaybackState())
    val backgroundQueue = MutableStateFlow<List<BackgroundQueueItem>>(emptyList())
    val voicePeople = MutableStateFlow<List<VoicePerson>>(emptyList())
    /** Bumped by a camera-lid long touch (F6). A counter, not a flag, so a repeat still fires. */
    val openSettings = MutableStateFlow(0)
    val voiceprintCapacityUsed = MutableStateFlow<Int?>(null)
}
