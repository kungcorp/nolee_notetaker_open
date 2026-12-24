package ai.nolee.notetaker.network

import ai.nolee.notetaker.ProviderConfig

import android.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class VoiceMatch(val voicePrintId:String,val speakerName:String,val score:Double)
data class VoiceCandidate(val voicePrintId:String,val speakerName:String,val score:Double)
data class TencentVoiceprint(val voicePrintId:String,val speakerName:String)
class TencentVoiceprintException(val code:String,message:String):Exception("$code: $message")

class TencentVoiceprintClient {
    private val http=OkHttpClient()
    private val host="asr.tencentcloudapi.com"
    private val service="asr"
    private val version="2019-06-14"
    val configured get()=ProviderConfig.TENCENT_SECRET_ID.isNotBlank()&&ProviderConfig.TENCENT_SECRET_KEY.isNotBlank()&&ProviderConfig.TENCENT_VOICEPRINT_GROUP.isNotBlank()
    private val managedGroups get()=VoiceprintGroupPool.groups(ProviderConfig.TENCENT_VOICEPRINT_GROUP)

    suspend fun listGroups():List<String>{
        val response=call("VoicePrintGroupList",JSONObject())
        val data=response.optJSONObject("Data")?:return emptyList()
        val groups=data.optJSONArray("GroupIds")?:return emptyList()
        return (0 until groups.length()).map{groups.optString(it)}
    }

    suspend fun identify(wav:File,threshold:Double=75.0):VoiceMatch?{
        val top=identifyCandidates(wav,1).firstOrNull()?:return null
        return if(top.score>=threshold)VoiceMatch(top.voicePrintId,top.speakerName,top.score)else null
    }

    suspend fun identifyCandidates(wav:File,topN:Int=3):List<VoiceCandidate>{
        if(!configured)return emptyList()
        val data=Base64.encodeToString(wav.readBytes(),Base64.NO_WRAP);val limit=topN.coerceIn(1,10)
        val existing=listGroups().toSet();val groups=managedGroups.filter{it in existing}
        return coroutineScope{
            groups.map{group->async{identifyGroup(data,group,limit)}}.awaitAll().flatten()
        }.filter{it.voicePrintId.isNotBlank()}.groupBy{it.voicePrintId}.mapNotNull{(_,matches)->matches.maxByOrNull{it.score}}.sortedByDescending{it.score}.take(limit)
    }

    suspend fun enroll(wav:File,name:String):String{
        val existing=listGroups().toSet();val relevant=managedGroups.filter{it in existing}
        val counts=coroutineScope{relevant.map{group->async{group to countGroup(group)}}.awaitAll().toMap()}
        val group=VoiceprintGroupPool.enrollmentGroup(ProviderConfig.TENCENT_VOICEPRINT_GROUP,existing,counts)
            ?:throw TencentVoiceprintException("LimitExceeded.ManagedVoicePrintFull","Nolee voiceprint pool is full (${VoiceprintGroupPool.TOTAL_CAPACITY}/${VoiceprintGroupPool.TOTAL_CAPACITY})")
        val body=JSONObject().put("VoiceFormat",1).put("SampleRate",16000)
            .put("Data",Base64.encodeToString(wav.readBytes(),Base64.NO_WRAP))
            .put("SpeakerNick",name.take(32)).put("GroupId",group)
        return call("VoicePrintEnroll",body).optJSONObject("Data")?.optString("VoicePrintId").orEmpty()
    }

    suspend fun update(wav:File,voicePrintId:String,nick:String){
        val body=JSONObject().put("VoiceFormat",1).put("SampleRate",16000).put("VoicePrintId",voicePrintId)
            .put("Data",Base64.encodeToString(wav.readBytes(),Base64.NO_WRAP)).put("SpeakerNick",nick.take(32))
        call("VoicePrintUpdate",body)
    }

    suspend fun delete(voicePrintId:String){call("VoicePrintDelete",JSONObject().put("VoicePrintId",voicePrintId).put("DelMod",0))}

    suspend fun count(groupOnly:Boolean=true):Int{
        val body=JSONObject().put("CountMod",if(groupOnly)1 else 0)
        if(groupOnly)body.put("GroupId",ProviderConfig.TENCENT_VOICEPRINT_GROUP)
        return call("VoicePrintCount",body).optJSONObject("Data")?.optInt("Total")?:0
    }

    suspend fun managedCount():Int{
        if(!configured)return 0
        val existing=listGroups().toSet()
        return coroutineScope{managedGroups.filter{it in existing}.map{group->async{countGroup(group)}}.awaitAll().sum()}
    }

    suspend fun listVoiceprints(groupOnly:Boolean=false):List<TencentVoiceprint>{
        val body=JSONObject().put("CountMod",if(groupOnly)1 else 0)
        if(groupOnly)body.put("GroupId",ProviderConfig.TENCENT_VOICEPRINT_GROUP)
        val list=call("VoicePrintCount",body).optJSONObject("Data")?.optJSONArray("VoicePrintList")?:return emptyList()
        return (0 until list.length()).mapNotNull{i->list.optJSONObject(i)?.let{TencentVoiceprint(it.optString("VoicePrintId"),it.optString("SpeakerNick"))}}.filter{it.voicePrintId.isNotBlank()}
    }

    private suspend fun identifyGroup(data:String,group:String,topN:Int):List<VoiceCandidate>{
        val body=JSONObject().put("VoiceFormat",1).put("SampleRate",16000).put("Data",data).put("GroupId",group).put("TopN",topN)
        val tops=call("VoicePrintGroupVerify",body).optJSONObject("Data")?.optJSONArray("VerifyTops")?:return emptyList()
        return (0 until tops.length()).map{i->val top=tops.getJSONObject(i);val raw=top.optString("Score","0").toDoubleOrNull()?:0.0;VoiceCandidate(top.optString("VoicePrintId"),top.optString("SpeakerId"),if(raw<=1.0)raw*100 else raw)}
    }

    private suspend fun countGroup(group:String):Int{
        val body=JSONObject().put("CountMod",1).put("GroupId",group)
        return call("VoicePrintCount",body).optJSONObject("Data")?.optInt("Total")?:0
    }

    private suspend fun call(action:String,payload:JSONObject):JSONObject=withContext(Dispatchers.IO){
        check(configured){"Tencent voiceprint credentials are not configured"}
        val body=payload.toString();val timestamp=Instant.now().epochSecond
        val date=DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(timestamp))
        val contentType="application/json; charset=utf-8";val canonicalHeaders="content-type:$contentType\nhost:$host\nx-tc-action:${action.lowercase()}\n"
        val signedHeaders="content-type;host;x-tc-action"
        val canonicalRequest="POST\n/\n\n$canonicalHeaders\n$signedHeaders\n${sha256(body.toByteArray())}"
        val scope="$date/$service/tc3_request";val stringToSign="TC3-HMAC-SHA256\n$timestamp\n$scope\n${sha256(canonicalRequest.toByteArray())}"
        val secretDate=hmac(("TC3"+ProviderConfig.TENCENT_SECRET_KEY).toByteArray(),date)
        val secretService=hmac(secretDate,service);val secretSigning=hmac(secretService,"tc3_request")
        val signature=hmac(secretSigning,stringToSign).joinToString(""){"%02x".format(it)}
        val auth="TC3-HMAC-SHA256 Credential=${ProviderConfig.TENCENT_SECRET_ID}/$scope, SignedHeaders=$signedHeaders, Signature=$signature"
        val request=Request.Builder().url("https://$host/").post(body.toRequestBody(contentType.toMediaType()))
            .header("Authorization",auth).header("Content-Type",contentType).header("Host",host)
            .header("X-TC-Action",action).header("X-TC-Timestamp",timestamp.toString()).header("X-TC-Version",version)
            .header("X-TC-Region",ProviderConfig.TENCENT_REGION).build()
        http.newCall(request).execute().use{r->
            val text=r.body?.string().orEmpty();val root=JSONObject(text);val response=root.optJSONObject("Response")?:error("Invalid Tencent response")
            response.optJSONObject("Error")?.let{throw TencentVoiceprintException(it.optString("Code","UnknownError"),it.optString("Message","Tencent voiceprint request failed"))}
            if(!r.isSuccessful)error("Tencent HTTP ${r.code}")
            response
        }
    }
    private fun sha256(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun hmac(key:ByteArray,data:String):ByteArray=Mac.getInstance("HmacSHA256").run{init(SecretKeySpec(key,"HmacSHA256"));doFinal(data.toByteArray())}

    companion object { const val MANAGED_CAPACITY=VoiceprintGroupPool.TOTAL_CAPACITY }
}
