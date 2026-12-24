package ai.nolee.notetaker.recording

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import ai.nolee.notetaker.MainActivity
import ai.nolee.notetaker.R
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.model.SessionIds
import ai.nolee.notetaker.pipeline.SessionProcessor
import ai.nolee.notetaker.pipeline.SessionWorkScheduler
import ai.nolee.notetaker.validation.ValidationMetrics
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.sqrt

class RecordingService : Service() {
    companion object { const val ACTION_START="ai.nolee.notetaker.START"; const val ACTION_STOP="ai.nolee.notetaker.STOP" }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var recorder:AudioRecord?=null
    private var job:Job?=null
    private var wakeLock:android.os.PowerManager.WakeLock?=null

    override fun onBind(intent: Intent?): IBinder?=null
    override fun onCreate(){super.onCreate(); createChannel()}
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){ACTION_START,null->start();ACTION_STOP->stop()}
        return START_STICKY
    }
    private fun start(){
        if(job!=null)return
        startForeground(21,notification(ai.nolee.notetaker.model.RuntimeState.language.value.label("Recording — tap Stop in Nolee Notetaker")))
        val pm=getSystemService(POWER_SERVICE) as android.os.PowerManager
        wakeLock=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"NoleeNotetaker:recording").apply{acquire()}
        if(ActivityCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){AppDiagnostics.error("recording",SecurityException("Microphone permission missing"));RuntimeState.status.value="Microphone permission missing";stopSelf();return}
        val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
        recorder=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2)
        recorder!!.startRecording();RuntimeState.recording.value=true;RuntimeState.status.value="Recording";AppDiagnostics.event("recording","started")
        job=scope.launch(start=CoroutineStart.ATOMIC){capture(min.coerceAtLeast(2048))}
    }
    private suspend fun capture(bufferSize:Int){
        val sessionId=SessionIds.newId(this)
        val metrics=ValidationMetrics(applicationContext,sessionId);var nextMetric=0L
        val dir=File(filesDir,"pending/$sessionId").apply{mkdirs()};val activeFile=File(dir,".active").apply{writeText(System.currentTimeMillis().toString())}
        var index=0;var wav=WavFile(File(dir,"segment-${index.toString().padStart(3,'0')}.wav"));var segmentBytes=0;var nextHeartbeat=0L
        val rotateBytes=16000*2*60*5;val buffer=ByteArray(bufferSize)
        try{
            while(currentCoroutineContext().isActive){
                val n=recorder?.read(buffer,0,buffer.size)?:-1;if(n<=0)continue
                wav.write(buffer,n);segmentBytes+=n
                var sum=0.0;var i=0;while(i+1<n){val sample=((buffer[i+1].toInt() shl 8) or (buffer[i].toInt() and 255)).toShort();sum+=sample.toDouble()*sample;i+=2}
                RuntimeState.audioLevel.value=(sqrt(sum/(n/2).coerceAtLeast(1))/9000.0).toFloat().coerceIn(0f,1f)
                val now=android.os.SystemClock.elapsedRealtime();if(now>=nextMetric){metrics.sample();nextMetric=now+60_000};if(now>=nextHeartbeat){activeFile.writeText(System.currentTimeMillis().toString());nextHeartbeat=now+30_000}
                if(segmentBytes>=rotateBytes){queueSegment(sessionId,index,wav.close());index++;wav=WavFile(File(dir,"segment-${index.toString().padStart(3,'0')}.wav"));segmentBytes=0}
            }
        }finally{val last=wav.close();if(segmentBytes>0)queueSegment(sessionId,index,last)else last.delete();File(dir,".active").delete();RuntimeState.audioLevel.value=0f;withContext(NonCancellable){SessionWorkScheduler.enqueue(applicationContext,sessionId);job=null;wakeLock?.takeIf{it.isHeld}?.release();wakeLock=null;RuntimeState.status.value="Saved · queued";stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}}
    }
    private fun queueSegment(sessionId:String,index:Int,file:File) { AppDiagnostics.event("recording","segment_closed", mapOf("session_id" to sessionId,"index" to index,"bytes" to file.length())) }
    private fun stop(){if(job==null)return;AppDiagnostics.event("recording","stop_requested");recorder?.stop();recorder?.release();recorder=null;RuntimeState.recording.value=false;RuntimeState.status.value="Finalising recording";job?.cancel()}
    override fun onDestroy(){if(job!=null)stop();super.onDestroy()}
    private fun createChannel(){(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel("recording",ai.nolee.notetaker.model.RuntimeState.language.value.label("Recording"),NotificationManager.IMPORTANCE_LOW))}
    private fun notification(text:String):Notification{val pi=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE);return NotificationCompat.Builder(this,"recording").setSmallIcon(R.drawable.ic_stat_nolee).setContentTitle(ai.nolee.notetaker.model.RuntimeState.language.value.label("Nolee Notetaker")).setContentText(text).setOngoing(true).setContentIntent(pi).build()}
}
