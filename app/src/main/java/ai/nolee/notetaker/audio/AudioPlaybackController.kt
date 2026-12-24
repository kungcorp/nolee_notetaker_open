package ai.nolee.notetaker.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import ai.nolee.notetaker.model.PlaybackState
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*
import java.io.File

class AudioPlaybackController(private val context: Context) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private var player:MediaPlayer?=null
    private var loudnessEnhancer:LoudnessEnhancer?=null
    private var progress:Job?=null

    fun play(reference:AudioReference,paddingMs:Long=4_000){
        release()
        val file=File(reference.audioPath)
        if(!file.exists()){RuntimeState.status.value="Retained audio is no longer available";return}
        try{
            val start=(reference.startMs-paddingMs).coerceAtLeast(0).toInt()
            player=MediaPlayer().apply{
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                setDataSource(file.absolutePath);prepare();seekTo(start)
                setOnCompletionListener{completed->RuntimeState.playback.value=RuntimeState.playback.value.copy(playing=false,positionMs=duration);RuntimeState.status.value="Playback ready";progress?.cancel();progress=null;loudnessEnhancer?.release();loudnessEnhancer=null;completed.release();player=null}
                setOnErrorListener{failed,what,extra->AppDiagnostics.error("archive_playback",IllegalStateException("MediaPlayer $what/$extra"));RuntimeState.status.value="Playback failed: $what/$extra";progress?.cancel();progress=null;loudnessEnhancer?.release();loudnessEnhancer=null;failed.release();player=null;true}
                start()
            }
            val p=player!!
            loudnessEnhancer=runCatching{LoudnessEnhancer(p.audioSessionId).apply{setTargetGain(1_200);enabled=true}}
                .onFailure{AppDiagnostics.error("archive_playback_gain",it)}.getOrNull()
            RuntimeState.playback.value=PlaybackState(true,true,start,p.duration,"${reference.speaker}: ${reference.text}")
            RuntimeState.status.value="Playing retained audio"
            AppDiagnostics.event("archive_playback","started",mapOf("session_id" to reference.sessionId,"segment" to reference.segmentIndex,"start_ms" to start,"gain_db" to 12))
            progress=scope.launch{while(isActive&&player!=null){val current=runCatching{p.currentPosition}.getOrDefault(0);RuntimeState.playback.value=RuntimeState.playback.value.copy(positionMs=current,playing=p.isPlaying);delay(250)}}
        }catch(error:Exception){AppDiagnostics.error("archive_playback",error);RuntimeState.status.value="Playback failed: ${error.message}";release()}
    }

    fun seek(positionMs:Int){player?.seekTo(positionMs.coerceIn(0,(player?.duration?:0).coerceAtLeast(0)));RuntimeState.playback.value=RuntimeState.playback.value.copy(positionMs=positionMs)}
    fun skip(deltaMs:Int)=seek((player?.currentPosition?:0)+deltaMs)
    fun toggle(){player?.let{if(it.isPlaying)it.pause()else it.start();RuntimeState.playback.value=RuntimeState.playback.value.copy(playing=it.isPlaying)}}
    fun release(){progress?.cancel();progress=null;loudnessEnhancer?.release();loudnessEnhancer=null;player?.release();player=null;RuntimeState.playback.value=PlaybackState()}
}
