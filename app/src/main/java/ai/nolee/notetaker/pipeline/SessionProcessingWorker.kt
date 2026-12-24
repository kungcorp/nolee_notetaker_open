package ai.nolee.notetaker.pipeline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import ai.nolee.notetaker.R
import ai.nolee.notetaker.model.ProcessingQueueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class ArchiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(SessionProcessingWorker.KEY_SESSION_ID) ?: return@withContext Result.failure()
        val pending = File(applicationContext.filesDir, "pending/$id")
        val archive = File(applicationContext.filesDir, "audio/$id")
        if (!pending.isDirectory || File(pending, ".active").exists()) return@withContext Result.success()
        try {
            ai.nolee.notetaker.audio.LocalArchive.save(pending, archive)
            if (ai.nolee.notetaker.ProviderConfig.stt) {
                SessionWorkScheduler.process(applicationContext, id)
            } else {
                pending.delete()
                ProcessingQueueStore.setState(applicationContext, id, ProcessingQueueStore.COMPLETED, "Saved offline")
            }
            Result.success()
        } catch (e: Exception) {
            ProcessingQueueStore.setState(applicationContext, id, ProcessingQueueStore.FAILED, "Archive failed. Raw audio retained.")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

class SessionProcessingWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result{
        val sessionId=inputData.getString(KEY_SESSION_ID)?:return Result.failure()
        setForeground(foregroundInfo(sessionId))
        ProcessingQueueStore.setState(applicationContext,sessionId,ProcessingQueueStore.PROCESSING,"Transcribing and organising recording")
        val outcome=SessionProcessor(applicationContext,reportRuntimeStatus=false).finish(sessionId)
        return if(outcome.success){
            ProcessingQueueStore.setState(applicationContext,sessionId,ProcessingQueueStore.COMPLETED,outcome.message);Result.success()
        }else if(runAttemptCount<5){
            ProcessingQueueStore.setState(applicationContext,sessionId,ProcessingQueueStore.WAITING,"${outcome.message}; retry ${runAttemptCount+1} scheduled");Result.retry()
        }else{
            // A failed node must not poison the serial WorkManager chain. The pending directory
            // remains intact and the next connectivity recovery can append it for another pass.
            ProcessingQueueStore.setState(applicationContext,sessionId,ProcessingQueueStore.FAILED,outcome.message);Result.success()
        }
    }

    private fun foregroundInfo(sessionId:String):ForegroundInfo{
        val manager=applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,ai.nolee.notetaker.model.RuntimeState.language.value.label("Recording processing"),NotificationManager.IMPORTANCE_LOW))
        val notification=NotificationCompat.Builder(applicationContext,CHANNEL).setSmallIcon(R.drawable.ic_stat_nolee).setContentTitle(ai.nolee.notetaker.model.RuntimeState.language.value.label("Nolee Notetaker")).setContentText(ai.nolee.notetaker.model.RuntimeState.language.value.choose("Processing recording ","正在处理录音 ")+"${sessionId.replace('T',' ')}").setOngoing(true).build()
        return if(Build.VERSION.SDK_INT>=29)ForegroundInfo(22,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)else ForegroundInfo(22,notification)
    }

    companion object { const val KEY_SESSION_ID="session_id";private const val CHANNEL="processing" }
}

object SessionWorkScheduler{
    private const val LEGACY_TAG="nolee-session-processing"
    private const val TAG="nolee-session-processing-v2"
    private const val CHAIN="nolee-session-processing-serial-v2"
    private const val SESSION_TAG_PREFIX="nolee-session-v2:"
    private const val MIGRATION_PREFS="session_work_scheduler"
    private const val MIGRATED="serial_queue_v2"
    private val migrationLock=Mutex()

    @Synchronized fun enqueue(context:Context,sessionId:String,endMs:Long=System.currentTimeMillis()){
        ProcessingQueueStore.enqueue(context,sessionId,endMs)
        val request = OneTimeWorkRequestBuilder<ArchiveWorker>()
            .setInputData(workDataOf(SessionProcessingWorker.KEY_SESSION_ID to sessionId))
            .addTag(TAG).build()
        WorkManager.getInstance(context).enqueueUniqueWork("archive-$sessionId", ExistingWorkPolicy.KEEP, request)
    }

    @Synchronized fun process(context: Context, sessionId: String) {
        val manager=WorkManager.getInstance(context);val sessionTag=SESSION_TAG_PREFIX+sessionId
        val existing=runCatching{manager.getWorkInfosByTag(sessionTag).get()}.getOrDefault(emptyList())
        if(existing.any{!it.state.isFinished}){
            if(existing.none{it.state==androidx.work.WorkInfo.State.RUNNING})ProcessingQueueStore.setState(context,sessionId,ProcessingQueueStore.QUEUED,"Waiting for processor")
            return
        }
        val request=OneTimeWorkRequestBuilder<SessionProcessingWorker>()
            .setInputData(workDataOf(SessionProcessingWorker.KEY_SESSION_ID to sessionId)).addTag(TAG).addTag(sessionTag)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build()
        // Wait for WorkManager's database transaction so simultaneous network/startup scans
        // observe this request and cannot append the same session twice.
        manager.beginUniqueWork(CHAIN + sessionId,ExistingWorkPolicy.APPEND_OR_REPLACE,request).enqueue().result.get()
    }

    suspend fun enqueuePending(context:Context)=withContext(Dispatchers.IO){
        migrateLegacyQueue(context)
        File(context.filesDir,"pending").listFiles{file->file.isDirectory}?.sortedBy{it.lastModified()}?.forEach{dir->
            val active=File(dir,".active")
            if(active.exists()&&System.currentTimeMillis()-active.lastModified()<2*60_000)return@forEach
            active.delete();enqueue(context,dir.name,dir.lastModified().takeIf{it>0}?:System.currentTimeMillis())
        }
    }

    suspend fun cancelAll(context:Context)=withContext(Dispatchers.IO){
        val manager=WorkManager.getInstance(context)
        manager.cancelAllWorkByTag(LEGACY_TAG).result.get()
        manager.cancelAllWorkByTag(TAG).result.get()
    }

    private suspend fun migrateLegacyQueue(context:Context)=migrationLock.withLock{
        val prefs=context.getSharedPreferences(MIGRATION_PREFS,Context.MODE_PRIVATE);if(prefs.getBoolean(MIGRATED,false))return@withLock
        withContext(Dispatchers.IO){WorkManager.getInstance(context).cancelAllWorkByTag(LEGACY_TAG).result.get()}
        prefs.edit().putBoolean(MIGRATED,true).commit()
    }
}
