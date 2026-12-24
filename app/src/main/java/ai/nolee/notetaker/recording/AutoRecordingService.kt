package ai.nolee.notetaker.recording

import android.Manifest
import android.app.*
import android.content.Context
import ai.nolee.notetaker.model.SessionIds
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ai.nolee.notetaker.MainActivity
import ai.nolee.notetaker.R
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.pipeline.SessionWorkScheduler
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.sqrt

class AutoRecordingService:Service(){
    companion object{
        private const val ACTION_RUN="ai.nolee.notetaker.AUTO_RUN";private const val ACTION_PAUSE="ai.nolee.notetaker.AUTO_PAUSE";private const val PREFS="nolee_notetaker_preferences";private const val KEY="auto_record"
        fun setEnabled(context:Context,enabled:Boolean){if(enabled)resume(context)else pause(context)}
        fun resume(context:Context){if(context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean(KEY,false))ContextCompat.startForegroundService(context,Intent(context,AutoRecordingService::class.java).setAction(ACTION_RUN))}
        fun pause(context:Context){context.startService(Intent(context,AutoRecordingService::class.java).setAction(ACTION_PAUSE))}
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO);private var job:Job?=null;private var recorder:AudioRecord?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){super.onCreate();(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel("auto_record",ai.nolee.notetaker.model.RuntimeState.language.value.label("Automatic recording"),NotificationManager.IMPORTANCE_LOW))}
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{if(intent?.action==ACTION_PAUSE){shutdown();return START_NOT_STICKY};if(job==null)startMonitor();return START_STICKY}
    private fun startMonitor(){
        if(ActivityCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){AppDiagnostics.error("auto_record",SecurityException("Microphone permission missing"));stopSelf();return}
        startForeground(22,notification());val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);recorder=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2);recorder!!.startRecording();RuntimeState.recording.value=false;RuntimeState.status.value="Idle";AppDiagnostics.event("auto_record","monitoring_started");job=scope.launch{monitor(min.coerceAtLeast(2048))}
    }
    private suspend fun monitor(bufferSize:Int){
        val buffer=ByteArray(bufferSize);val preRoll=ByteArrayOutputStream(32_000);var noise=.008;var speechMs=0L;var silenceMs=0L;var session:Session?=null;var nextSample=0L
        try{while(currentCoroutineContext().isActive){val n=recorder?.read(buffer,0,buffer.size)?:-1;if(n<=0)continue;val frameMs=n*1000L/(16000*2);val level=rms(buffer,n);val threshold=(noise*1.65).coerceIn(.0105,.032);val voice=level>threshold;val now=android.os.SystemClock.elapsedRealtime()
            if(session==null){if(!voice)noise=noise*.995+level*.005;appendRing(preRoll,buffer,n,32_000);speechMs=if(voice)speechMs+frameMs else 0;if(now>=nextSample){AppDiagnostics.event("auto_record","level_sample",mapOf("level" to level,"noise" to noise,"threshold" to threshold));nextSample=now+5_000};if(speechMs>=160){session=Session(applicationContext,preRoll.toByteArray());preRoll.reset();silenceMs=0;RuntimeState.recording.value=true;RuntimeState.status.value="Recording";AppDiagnostics.event("auto_record","voice_started",mapOf("threshold" to threshold,"level" to level))}}
            else{session.write(buffer,n);RuntimeState.audioLevel.value=(level/.28).toFloat().coerceIn(0f,1f);silenceMs=if(voice)0 else silenceMs+frameMs;if(silenceMs>=4_500){val queued=session.finish();session=null;RuntimeState.recording.value=false;RuntimeState.audioLevel.value=0f;RuntimeState.status.value=if(queued)"Saved · queued" else "Idle";speechMs=0;silenceMs=0;AppDiagnostics.event("auto_record","silence_stopped",mapOf("queued" to queued))}}
        }}finally{session?.finish();RuntimeState.recording.value=false;RuntimeState.audioLevel.value=0f;AppDiagnostics.event("auto_record","monitoring_stopped")}
    }
    private fun shutdown(){job?.cancel();job=null;runCatching{recorder?.stop()};recorder?.release();recorder=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
    override fun onDestroy(){if(job!=null)shutdown();scope.cancel();super.onDestroy()}
    private fun notification():Notification{val pi=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE);return NotificationCompat.Builder(this,"auto_record").setSmallIcon(R.drawable.ic_stat_nolee).setContentTitle(ai.nolee.notetaker.model.RuntimeState.language.value.label("Nolee auto record")).setContentText(ai.nolee.notetaker.model.RuntimeState.language.value.label("Listening for speech")).setOngoing(true).setContentIntent(pi).build()}
    private fun rms(data:ByteArray,n:Int):Double{var sum=0.0;var i=0;while(i+1<n){val sample=((data[i+1].toInt()shl 8)or(data[i].toInt()and 255)).toShort().toDouble();sum+=sample*sample;i+=2};return sqrt(sum/(n/2).coerceAtLeast(1))/32768.0}
    private fun appendRing(ring:ByteArrayOutputStream,data:ByteArray,n:Int,max:Int){if(ring.size()+n>max){val old=ring.toByteArray();ring.reset();val keep=(max-n).coerceAtLeast(0);if(keep>0)ring.write(old,old.size-keep,keep)};ring.write(data,0,n.coerceAtMost(max))}
    private class Session(private val context:Context,preRoll:ByteArray){
        private val id=SessionIds.newId(context);private val dir=File(context.filesDir,"pending/$id").apply{mkdirs()};private val active=File(dir,".active").apply{writeText(System.currentTimeMillis().toString())};private var index=0;private var wav=WavFile(segmentFile());private var segmentBytes=0;private var totalBytes=0
        init{wav.write(preRoll);segmentBytes+=preRoll.size;totalBytes+=preRoll.size}
        fun write(data:ByteArray,n:Int){wav.write(data,n);segmentBytes+=n;totalBytes+=n;if(totalBytes%(16000*2*30)<n)active.writeText(System.currentTimeMillis().toString());if(segmentBytes>=16000*2*60*5){closeSegment();index++;wav=WavFile(segmentFile());segmentBytes=0}}
        fun finish():Boolean{if(segmentBytes>0)closeSegment()else segmentFile().delete();active.delete();return if(totalBytes>32_000){SessionWorkScheduler.enqueue(context,id);true}else{dir.deleteRecursively();false}}
        private fun closeSegment(){val file=wav.close();AppDiagnostics.event("recording","segment_closed",mapOf("session_id" to id,"index" to index,"bytes" to file.length(),"source" to "auto"))}
        private fun segmentFile()=File(dir,"segment-${index.toString().padStart(3,'0')}.wav")
    }
}
