package ai.nolee.notetaker.pipeline

import android.content.Context
import ai.nolee.notetaker.model.SessionIds
import ai.nolee.notetaker.model.VoicePersonStore
import ai.nolee.notetaker.model.VoiceReviewStore
import ai.nolee.notetaker.model.OwnerProfileStore
import ai.nolee.notetaker.network.AiClient
import ai.nolee.notetaker.network.TencentVoiceprintClient
import ai.nolee.notetaker.validation.AppDiagnostics
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

data class VoiceIdentityResolution(val label:String,val contextTag:String,val matched:Boolean,val confirmedOther:Boolean=false)

class VoiceIdentityManager(private val context:Context){
    private val tencent=TencentVoiceprintClient()

    suspend fun resolve(sessionId:String,segmentIndex:Int,speaker:String,clip:File,utterances:List<AiClient.Utterance>):VoiceIdentityResolution{
        val text=utterances.joinToString(" "){it.text}.trim();val duration=utterances.sumOf{(it.endMs-it.startMs).coerceAtLeast(0)};val contextTag=contextLabel(text,sessionId)
        val candidates=try{tencent.identifyCandidates(clip,3)}catch(error:Exception){
            if(runCatching{tencent.managedCount()}.getOrNull()==0)emptyList()else{AppDiagnostics.error("voice_identity_match",error,mapOf("session_id" to sessionId,"segment" to segmentIndex));VoiceReviewStore.add(context,reviewId(sessionId,segmentIndex,speaker),clip,text.take(180));return VoiceIdentityResolution("Uncertain person",contextTag,false)}
        }
        val top=candidates.firstOrNull();val runnerUp=candidates.getOrNull(1);val margin=if(top==null)0.0 else top.score-(runnerUp?.score?:0.0)
        if(top!=null&&top.score>=82.0&&margin>=8.0){
            val owner=OwnerProfileStore.load(context);if((owner.voicePrintId.isNotBlank()&&top.voicePrintId==owner.voicePrintId)||OwnerProfileStore.isOwnerNick(top.speakerName)||owner.name.isNotBlank()&&top.speakerName.equals(owner.name,true)){clip.delete();return VoiceIdentityResolution(owner.name.ifBlank{"Owner"},"Owner",true)}
            var person=VoicePersonStore.findByVoicePrintId(context,top.voicePrintId)
            if(person==null){
                val knownName=top.speakerName.takeIf{it.isNotBlank()&&!it.startsWith("p_")};person=VoicePersonStore.createProvisional(context,top.voicePrintId,clip,knownName?:contextTag,sessionId,text,duration,contextTag)
                if(knownName!=null){VoicePersonStore.confirm(context,person.id,knownName,propagate=false);person=VoicePersonStore.findByVoicePrintId(context,top.voicePrintId)}
            }else person=VoicePersonStore.recordMatch(context,person.id,clip,sessionId,text,duration,contextTag,top.score)
            if(person!=null)return VoiceIdentityResolution(person.label,contextTag,true,person.status==VoicePersonStore.CONFIRMED)
        }
        if(top!=null&&top.score>=70.0){
            val possible=VoicePersonStore.findByVoicePrintId(context,top.voicePrintId)?.label?:top.speakerName.takeUnless{it.startsWith("p_")}.orEmpty().ifBlank{"known person"}
            VoiceReviewStore.add(context,reviewId(sessionId,segmentIndex,speaker),clip,text.take(180));return VoiceIdentityResolution("Possible $possible",contextTag,false)
        }
        val meaningful=duration>=6_000&&(utterances.size>=2||text.length>=40)
        if(!meaningful){clip.delete();return VoiceIdentityResolution("Brief encounter",contextTag,false)}
        val used=runCatching{tencent.managedCount()}.getOrNull();if(used!=null&&used>=TencentVoiceprintClient.MANAGED_CAPACITY){
            VoiceReviewStore.add(context,reviewId(sessionId,segmentIndex,speaker),clip,text.take(180));return VoiceIdentityResolution("New person — voiceprint capacity nearly full",contextTag,false)
        }
        return try{
            val nick="p_${UUID.randomUUID().toString().replace("-","").take(20)}";val voiceId=tencent.enroll(clip,nick);check(voiceId.isNotBlank()){ "Tencent returned no voiceprint ID" }
            val person=VoicePersonStore.createProvisional(context,voiceId,clip,contextTag,sessionId,text,duration,contextTag)
            VoicePersonStore.refreshCapacity(context);VoiceIdentityResolution(person.label,contextTag,false)
        }catch(error:Exception){
            AppDiagnostics.error("voice_identity_enroll",error,mapOf("session_id" to sessionId,"segment" to segmentIndex));VoiceReviewStore.add(context,reviewId(sessionId,segmentIndex,speaker),clip,text.take(180));VoiceIdentityResolution("New person",contextTag,false)
        }
    }

    private fun reviewId(sessionId:String,index:Int,speaker:String)="$sessionId-${index.toString().padStart(3,'0')}-$speaker"
    private fun contextLabel(text:String,sessionId:String):String{
        val q=text.lowercase(Locale.ROOT);val place=when{
            listOf("coffee","café","cafe","latte","咖啡").any{it in q}->"Person at café"
            listOf("meeting","project","client","deadline","工作","会议","項目","项目").any{it in q}->"Possible coworker"
            listOf("menu","order","restaurant","bill","餐厅","餐廳","点菜","埋单","買單").any{it in q}->"Person at restaurant"
            listOf("price","receipt","checkout","多少钱","收据","付款").any{it in q}->"Shop encounter"
            else->"New person"
        }
        val date=SessionIds.startedAt(sessionId)?.format(DateTimeFormatter.ofPattern("MMM d"))
        return if(place=="New person"&&date!=null)"New person · $date" else place
    }
}
