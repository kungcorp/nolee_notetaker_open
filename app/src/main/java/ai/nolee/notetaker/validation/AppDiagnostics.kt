package ai.nolee.notetaker.validation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import ai.nolee.notetaker.model.RuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

data class DiagnosticError(val timestamp:String,val component:String,val message:String)

object AppDiagnostics {
    private const val TAG="NoleeNotetaker"
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private lateinit var context:Context
    private var started=false
    private val lock=Any()

    fun start(appContext:Context){
        synchronized(lock){if(started)return;started=true;context=appContext.applicationContext;prune();installCrashHandler()}
        event("app","process_started",mapOf("version" to ai.nolee.notetaker.BuildConfig.VERSION_NAME))
        scope.launch{while(isActive){battery();delay(5*60_000)}}
    }

    fun event(component:String,event:String,fields:Map<String,Any?> = emptyMap()){
        val json=JSONObject().put("timestamp",Instant.now().toString()).put("elapsed_ms",android.os.SystemClock.elapsedRealtime()).put("level","info").put("component",component).put("event",event)
        fields.forEach{(k,v)->json.put(k,v?.toString())};appendEvent(json);Log.i(TAG,"$component/$event ${fields.entries.joinToString{it.key+"="+it.value}}")
    }

    fun error(component:String,error:Throwable,fields:Map<String,Any?> = emptyMap()){
        val json=JSONObject().put("timestamp",Instant.now().toString()).put("elapsed_ms",android.os.SystemClock.elapsedRealtime()).put("level","error").put("component",component).put("error_type",error.javaClass.name).put("message",error.message.orEmpty().take(1000)).put("stack",error.stackTraceToString().take(12_000))
        fields.forEach{(k,v)->json.put(k,v?.toString())};appendEvent(json);Log.e(TAG,component,error)
    }

    fun recentErrors(limit:Int=40):List<DiagnosticError>{
        if(!::context.isInitialized)return emptyList()
        return directory().listFiles{file->file.name.startsWith("events-")&&file.extension=="jsonl"}.orEmpty().sortedByDescending{it.name}.flatMap{file->file.readLines().asReversed().mapNotNull{line->runCatching{JSONObject(line)}.getOrNull()?.takeIf{it.optString("level")=="error"}?.let{DiagnosticError(it.optString("timestamp"),it.optString("component","app"),it.optString("message","Unknown error"))}}}.take(limit)
    }

    private fun appendEvent(json:JSONObject)=synchronized(lock){directory().resolve("events-${LocalDate.now()}.jsonl").appendText(json.toString()+"\n")}
    private fun battery(){
        try{
            val intent=context.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED));val manager=context.getSystemService(BatteryManager::class.java)
            val level=intent?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)?:-1;val scale=intent?.getIntExtra(BatteryManager.EXTRA_SCALE,100)?:100;val percent=if(level>=0)level*100.0/scale else -1.0
            val plugged=intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)?:0;val status=intent?.getIntExtra(BatteryManager.EXTRA_STATUS,-1)?:-1;val temp=(intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)?:0)/10f;val voltage=intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1)?:-1
            val current=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);val charge=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);val thermal=if(Build.VERSION.SDK_INT>=29)context.getSystemService(PowerManager::class.java).currentThermalStatus else -1
            val file=directory().resolve("battery-${LocalDate.now()}.csv");synchronized(lock){if(!file.exists())file.writeText("timestamp,elapsed_ms,battery_percent,plugged,status,temp_c,voltage_mv,current_now_ua,charge_counter_uah,thermal_status,recording,processing\n");file.appendText("${Instant.now()},${android.os.SystemClock.elapsedRealtime()},${"%.2f".format(percent)},$plugged,$status,$temp,$voltage,$current,$charge,$thermal,${RuntimeState.recording.value},${RuntimeState.processing.value}\n")}
        }catch(e:Exception){error("battery_sampler",e)}
    }
    private fun directory()=File(context.filesDir,"diagnostics").apply{mkdirs()}
    private fun prune(){val cutoff=System.currentTimeMillis()-30L*24*60*60*1000;directory().listFiles()?.filter{it.lastModified()<cutoff}?.forEach{it.delete()}}
    private fun installCrashHandler(){val previous=Thread.getDefaultUncaughtExceptionHandler();Thread.setDefaultUncaughtExceptionHandler{thread,error->error("uncaught",error,mapOf("thread" to thread.name));previous?.uncaughtException(thread,error)}}
}
