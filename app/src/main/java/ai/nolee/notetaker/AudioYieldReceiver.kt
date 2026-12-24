package ai.nolee.notetaker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ai.nolee.notetaker.recording.RecordingService
import ai.nolee.notetaker.recording.AutoRecordingService

class AudioYieldReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION) return
        // stopService is legal from a background receiver and is a no-op when already stopped.
        // Starting either service with a STOP action is forbidden for an idle background uid.
        context.stopService(Intent(context, AutoRecordingService::class.java))
        context.stopService(Intent(context, RecordingService::class.java))
    }

    companion object {
        const val ACTION = "io.kungcorp.nolee.AUDIO_YIELD"
    }
}
