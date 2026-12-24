package ai.nolee.notetaker.talk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.media.audiofx.Visualizer
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.content.ContextCompat
import ai.nolee.notetaker.model.NotetakerPreferences
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.network.NoleeTalkClient
import ai.nolee.notetaker.recording.WavFile
import ai.nolee.notetaker.recording.AutoRecordingService
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.sqrt
import java.util.ArrayDeque

class VoiceTurnController(private val context:Context){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val cloud=NoleeTalkClient()
    private var recorder:AudioRecord?=null
    private var captureJob:Job?=null
    private var requestJob:Job?=null
    private var followUpJob:Job?=null
    private var wav:WavFile?=null
    private var file:File?=null
    private var speechFile:File?=null
    private var speechPlayer:MediaPlayer?=null
    private var speechVisualizer:Visualizer?=null
    private var speechProgress:Job?=null
    @Volatile private var captureRms=0.0
    private val history=ArrayDeque<Pair<String,String>>()
    private var turnSequence=0L

    fun start(){
        try { startCapture(clearPrevious=true) }
        catch(e:Exception){
            AppDiagnostics.error("talk_capture",e)
            recorder?.release();recorder=null;wav?.close();wav=null
            RuntimeState.status.value="Talk: mic unavailable"
            AutoRecordingService.resume(context)
        }
    }
    private fun startCapture(clearPrevious:Boolean){
        if(captureJob!=null)return
        followUpJob?.cancel();followUpJob=null
        if(!clearPrevious) AutoRecordingService.pause(context)
        ++turnSequence;requestJob?.cancel();releaseSpeech("new_talk");if(clearPrevious){RuntimeState.chatReply.value="";RuntimeState.talkSources.value=emptyList()}
        if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){RuntimeState.status.value="Talk: mic permission";AutoRecordingService.resume(context);return}
        val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
        recorder=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2)
        file=File(context.cacheDir,"voice-turn.wav");wav=WavFile(file!!);recorder!!.startRecording();RuntimeState.status.value="Listening";AppDiagnostics.event("talk","capture_started")
        captureJob=scope.launch{val buffer=ByteArray(min.coerceAtLeast(2048));while(isActive){val count=recorder?.read(buffer,0,buffer.size)?:-1;if(count>0){wav?.write(buffer,count);captureRms=rms(buffer,count);RuntimeState.audioLevel.value=(captureRms/.28).toFloat().coerceIn(0f,1f)}}}
    }

    fun stop(){
        followUpJob?.cancel();followUpJob=null;val active=captureJob?:return;active.cancel();captureJob=null;recorder?.stop();recorder?.release();recorder=null;wav?.close();wav=null;RuntimeState.audioLevel.value=0f
        requestJob?.cancel();val turnId=++turnSequence;requestJob=scope.launch{val totalStarted=System.nanoTime();try{
            RuntimeState.processing.value=true;AppDiagnostics.event("talk","capture_stopped",mapOf("bytes" to (file?.length()?:0)))
            RuntimeState.status.value="Asking Nolee AI"
            val spoken=!RuntimeState.silentMode.value
            val web=RuntimeState.webSearch.value
            val reply=cloud.ask(file!!,spoken,web,NotetakerPreferences.voice(context),history.toList(),File(context.cacheDir,"reply-$turnId.wav")){RuntimeState.status.value=it}
            ensureActive()
            val question=reply.transcript.ifBlank{"(spoken question)"}
            AppDiagnostics.event("talk","answer_completed",mapOf("elapsed_ms" to elapsed(totalStarted),"provider" to "nolee","web" to web,"sources" to reply.sources.size))
            showAnswer(reply.answer,reply.sources);rememberTurn(question,reply.answer)
            val audio=reply.audio
            AppDiagnostics.event("talk","reply_audio",mapOf("requested" to spoken,"bytes" to (audio?.length() ?: 0L)))
            if(!spoken) scheduleFollowUp() else {
                val speech = audio ?: try {
                    offlineSpeech(context,reply.answer,File(context.cacheDir,"offline-$turnId.wav"))
                } catch(e:CancellationException){ throw e }
                  catch(e:Exception){ AppDiagnostics.error("offline_voice",e); null }
                ensureActive()
                if(speech!=null) play(speech) else RuntimeState.status.value="Talk: no audio"
            }
        }catch(error:CancellationException){AppDiagnostics.event("talk","cancelled");throw error
        }catch(error:Exception){AppDiagnostics.error("talk",error);RuntimeState.status.value=if(isOfflineError(error))"Offline — Talk needs a network" else error.message?:"Nolee AI could not complete the request"
        }finally{AppDiagnostics.event("talk","turn_finished",mapOf("elapsed_ms" to elapsed(totalStarted)));if(turnSequence==turnId){RuntimeState.processing.value=false;requestJob=null;if(speechPlayer==null&&captureJob==null&&followUpJob==null)AutoRecordingService.resume(context)}}}
    }

    fun stopPlayback(){releaseSpeech("stopped");RuntimeState.status.value="Ready";AutoRecordingService.resume(context)}
    fun dismissOverlay(){++turnSequence;followUpJob?.cancel();followUpJob=null;abandonFollowUp();history.clear();requestJob?.cancel();requestJob=null;RuntimeState.processing.value=false;releaseSpeech("dismissed");RuntimeState.chatReply.value="";RuntimeState.talkSources.value=emptyList();RuntimeState.status.value="Ready";AutoRecordingService.resume(context)}

    private fun showAnswer(answer:String,sources:List<String>){RuntimeState.chatReply.value=answer;RuntimeState.talkSources.value=sources}
    private fun rememberTurn(question:String,answer:String){history.addLast("user" to question);history.addLast("assistant" to answer);while(history.size>8)history.removeFirst()}
    private fun elapsed(started:Long)=(System.nanoTime()-started)/1_000_000
    private fun isOfflineError(error:Throwable)=generateSequence(error){it.cause}.any{it is java.net.UnknownHostException||it is java.net.ConnectException||it is java.net.SocketTimeoutException||it is java.io.InterruptedIOException}
    private suspend fun play(file:File)=withContext(Dispatchers.Main){
        releaseSpeech("replaced");val player=MediaPlayer().apply{setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());setDataSource(file.absolutePath);prepare()};speechPlayer=player;speechFile=file
        speechVisualizer=try{Visualizer(player.audioSessionId).apply{captureSize=Visualizer.getCaptureSizeRange()[1];setDataCaptureListener(object:Visualizer.OnDataCaptureListener{override fun onWaveFormDataCapture(v:Visualizer?,data:ByteArray?,rate:Int){if(data!=null){var sum=0.0;data.forEach{val n=(it.toInt()and 255)-128;sum+=n*n};RuntimeState.audioLevel.value=(sqrt(sum/data.size)/50).toFloat().coerceIn(0f,1f)}};override fun onFftDataCapture(v:Visualizer?,data:ByteArray?,rate:Int){}},Visualizer.getMaxCaptureRate()/2,true,false);enabled=true}}catch(error:Exception){AppDiagnostics.error("talk_visualizer",error);null}
        player.setOnCompletionListener{completed->AppDiagnostics.event("talk","tts_completed_playback",mapOf("position_ms" to runCatching{completed.currentPosition}.getOrDefault(0),"duration_ms" to runCatching{completed.duration}.getOrDefault(0)));releaseSpeech("completed");scheduleFollowUp()}
        player.setOnErrorListener{_,what,extra->AppDiagnostics.error("talk_playback",IllegalStateException("MediaPlayer error $what/$extra"));RuntimeState.status.value="Playback failed · check logs";releaseSpeech("error");AutoRecordingService.resume(context);true}
        RuntimeState.status.value="Speaking";AppDiagnostics.event("talk","tts_playback_started",mapOf("duration_ms" to player.duration,"bytes" to file.length()));player.start()
    }
    private fun releaseSpeech(reason:String){val player=speechPlayer;val position=player?.let{runCatching{it.currentPosition}.getOrDefault(0)}?:0;val duration=player?.let{runCatching{it.duration}.getOrDefault(0)}?:0;speechProgress?.cancel();speechProgress=null;speechVisualizer?.let{runCatching{it.release()}};speechVisualizer=null;player?.let{runCatching{it.release()}};speechPlayer=null;speechFile?.delete();speechFile=null;RuntimeState.audioLevel.value=0f;if(player!=null&&reason!="completed")AppDiagnostics.event("talk","tts_released",mapOf("reason" to reason,"position_ms" to position,"duration_ms" to duration))}
    private fun scheduleFollowUp(){
        followUpJob?.cancel();followUpJob=scope.launch{delay(180);followUpJob=null;startCapture(clearPrevious=false);if(captureJob==null)return@launch;followUpJob=coroutineContext[Job];RuntimeState.status.value="Follow-up · listening";context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(55,VibrationEffect.DEFAULT_AMPLITUDE));val opened=android.os.SystemClock.elapsedRealtime();var noise=.008;var heard=false;var speechMs=0L;var silenceMs=0L;var previous=opened
            while(isActive&&captureJob!=null){val now=android.os.SystemClock.elapsedRealtime();val frameMs=(now-previous).coerceIn(1,100);previous=now;val level=captureRms;val threshold=(noise*1.65).coerceIn(.0105,.032);val voice=level>threshold
                if(!heard){if(!voice)noise=noise*.995+level*.005;speechMs=if(voice)speechMs+frameMs else 0;if(speechMs>=160){heard=true;silenceMs=0;RuntimeState.status.value="Follow-up · recording";AppDiagnostics.event("talk","follow_up_voice_started",mapOf("wait_ms" to (now-opened),"threshold" to threshold,"level" to level))}else if(now-opened>=5_000){abandonFollowUp();break}}
                else{silenceMs=if(voice)0 else silenceMs+frameMs;if(silenceMs>=1_300){AppDiagnostics.event("talk","follow_up_silence_submitted",mapOf("silence_ms" to silenceMs,"duration_ms" to (now-opened)));stop();break}}
                delay(50)}
        }
    }
    private fun abandonFollowUp(){val active=captureJob?:return;active.cancel();captureJob=null;runCatching{recorder?.stop()};recorder?.release();recorder=null;wav?.close();wav=null;file?.delete();RuntimeState.audioLevel.value=0f;followUpJob=null;RuntimeState.status.value="Ready";AppDiagnostics.event("talk","follow_up_expired");AutoRecordingService.resume(context)}
    private fun rms(buffer:ByteArray,count:Int):Double{var sum=0.0;var i=0;while(i+1<count){val sample=((buffer[i+1].toInt()shl 8)or(buffer[i].toInt()and 255)).toShort();sum+=sample.toDouble()*sample;i+=2};return sqrt(sum/(count/2).coerceAtLeast(1))/32768.0}
}
