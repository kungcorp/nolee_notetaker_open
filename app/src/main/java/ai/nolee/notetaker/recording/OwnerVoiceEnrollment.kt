package ai.nolee.notetaker.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.app.ActivityCompat
import ai.nolee.notetaker.model.OwnerProfileStore
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.network.TencentVoiceprintClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

object OwnerVoiceEnrollment {
    val sentences=listOf(
        "Every morning, I check the weather, make coffee, and plan the day ahead.",
        "Could you remind me to bring the blue folder when I leave the house?",
        "Quiet voices, quick questions, and joyful laughter all sound different."
    )
    suspend fun captureAndEnroll(context:Context,name:String)=withContext(Dispatchers.IO){
        require(name.isNotBlank()){ "Enter the owner's name" }
        require(ActivityCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){"Microphone permission missing"}
        val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
        val recorder=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2)
        val file=File(context.cacheDir,"owner-${System.currentTimeMillis()}.wav");val wav=WavFile(file);val buffer=ByteArray(min)
        try{
            RuntimeState.status.value="Speak naturally for 8 seconds";recorder.startRecording()
            val end=android.os.SystemClock.elapsedRealtime()+8_000
            while(android.os.SystemClock.elapsedRealtime()<end){val n=recorder.read(buffer,0,buffer.size);if(n>0)wav.write(buffer,n) else delay(10)}
        }finally{runCatching{recorder.stop()};recorder.release();wav.close()}
        RuntimeState.status.value="Enrolling owner voice"
        val current=OwnerProfileStore.load(context);val client=TencentVoiceprintClient();val voiceId=if(current.voicePrintId.isBlank())client.enroll(file,OwnerProfileStore.nick(name))else{client.update(file,current.voicePrintId,OwnerProfileStore.nick(name));current.voicePrintId};check(voiceId.isNotBlank()){ "Tencent returned no voiceprint ID" }
        file.delete();val profile=OwnerProfileStore.recordSample(context,name.trim(),voiceId);RuntimeState.ownerProfile.value=profile
        RuntimeState.status.value="Owner voice sample ${profile.samples}/3 saved"
        profile
    }
}
