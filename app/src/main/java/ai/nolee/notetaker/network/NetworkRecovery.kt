package ai.nolee.notetaker.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.pipeline.SessionProcessor
import ai.nolee.notetaker.pipeline.SessionWorkScheduler
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*

class NetworkRecovery(private val context:Context){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var retry:Job?=null
    private val callback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network)=schedule("available")
        override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){if(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))schedule("validated")}
        override fun onLost(network:Network){AppDiagnostics.event("network","lost");RuntimeState.status.value=if(RuntimeState.recording.value)"Recording offline — processing will retry" else "Offline — pending work preserved"}
    }
    fun start(){val manager=context.getSystemService(ConnectivityManager::class.java);manager.registerDefaultNetworkCallback(callback);schedule("startup")}
    private fun schedule(reason:String){retry?.cancel();retry=scope.launch{delay(1_500);var attempt=0;while(isActive&&attempt<6){attempt++;try{AppDiagnostics.event("network","recovery_started",mapOf("reason" to reason,"attempt" to attempt));SessionWorkScheduler.enqueuePending(context);AppDiagnostics.event("network","recovery_completed",mapOf("attempt" to attempt));return@launch}catch(cancelled:CancellationException){throw cancelled}catch(error:Exception){AppDiagnostics.error("network_recovery",error,mapOf("attempt" to attempt));delay((5_000L shl (attempt-1)).coerceAtMost(5*60_000L))}}}}
}
