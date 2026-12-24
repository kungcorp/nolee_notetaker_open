package ai.nolee.notetaker.model

import android.content.Context
import ai.nolee.notetaker.network.TencentVoiceprintClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class VoiceReview(val id:String,val clipPath:String,val sample:String)

object VoiceReviewStore {
    suspend fun load(context:Context)=withContext(Dispatchers.IO){RuntimeState.voiceReviews.value=read(context)}
    fun add(context:Context,id:String,clip:File,sample:String){
        val meta=File(clip.parentFile,"$id.json");if(!meta.exists())meta.writeText(JSONObject().put("id",id).put("clip",clip.absolutePath).put("sample",sample).toString())
    }
    suspend fun enroll(context:Context,review:VoiceReview,name:String)=withContext(Dispatchers.IO){
        val clip=File(review.clipPath);val voiceId=TencentVoiceprintClient().enroll(clip,"p_${UUID.randomUUID().toString().replace("-","").take(20)}")
        val sessionId=review.id.take(19);val person=VoicePersonStore.createProvisional(context,voiceId,clip,name.trim(),sessionId,review.sample,0,"Manual review")
        VoicePersonStore.confirm(context,person.id,name.trim());File(clip.parentFile,"${review.id}.json").delete();load(context);VoicePersonStore.refreshCapacity(context)
    }
    suspend fun assignToOwner(context:Context,review:VoiceReview)=withContext(Dispatchers.IO){
        val owner=OwnerProfileStore.load(context);require(owner.voicePrintId.isNotBlank()){ "Enroll the owner voice first" };val clip=File(review.clipPath);require(clip.isFile){ "Voice sample is no longer available" }
        TencentVoiceprintClient().update(clip,owner.voicePrintId,OwnerProfileStore.nick(owner.name));RuntimeState.ownerProfile.value=OwnerProfileStore.recordSample(context,owner.name,owner.voicePrintId)
        File(clip.parentFile,"${review.id}.json").delete();clip.delete();load(context);VoicePersonStore.refreshCapacity(context)
    }
    private fun read(context:Context)=File(context.filesDir,"voice-reviews").listFiles{f->f.extension=="json"}?.sortedBy{it.lastModified()}?.mapNotNull{f->runCatching{val j=JSONObject(f.readText());VoiceReview(j.getString("id"),j.getString("clip"),j.optString("sample"))}.getOrNull()}.orEmpty()
}
