package ai.nolee.notetaker.validation

import android.app.ActivityManager
import android.content.*
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File
import java.time.Instant

class ValidationMetrics(private val context:Context,sessionId:String){
    private val file=File(context.filesDir,"validation/$sessionId.csv").apply{parentFile?.mkdirs();writeText("timestamp,battery_percent,battery_temp_c,thermal_status,avail_mem_mb,low_mem\n")}
    fun sample(){
        val battery=context.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED));val level=battery?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)?:-1;val scale=battery?.getIntExtra(BatteryManager.EXTRA_SCALE,100)?:100;val pct=if(level>=0)level*100/scale else -1;val temp=(battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)?:0)/10f
        val pm=context.getSystemService(PowerManager::class.java);val thermal=if(Build.VERSION.SDK_INT>=29)pm.currentThermalStatus else -1
        val info=ActivityManager.MemoryInfo();context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        file.appendText("${Instant.now()},$pct,$temp,$thermal,${info.availMem/1024/1024},${info.lowMemory}\n")
    }
}
