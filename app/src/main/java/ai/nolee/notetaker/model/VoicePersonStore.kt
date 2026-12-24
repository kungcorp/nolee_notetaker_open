package ai.nolee.notetaker.model

import android.content.Context
import ai.nolee.notetaker.network.TencentVoiceprintClient
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object VoicePersonStore {
    const val PROVISIONAL="Provisional"
    const val CONFIRMED="Confirmed"
    private const val PROVISIONAL_TTL_MS=30L*24*60*60*1000
    private val lock=Any()

    fun load(context:Context)=synchronized(lock){publish(read(context))}
    fun findByVoicePrintId(context:Context,id:String)=synchronized(lock){read(context).firstOrNull{it.voicePrintId==id}}

    fun createProvisional(context:Context,voicePrintId:String,clip:File,label:String,sessionId:String,text:String,durationMs:Long,contextTag:String):VoicePerson=synchronized(lock){
        val now=System.currentTimeMillis();val id="person_${UUID.randomUUID().toString().replace("-","").take(16)}";val sample=storeSample(context,id,clip,sessionId,text,now)
        val person=VoicePerson(id,voicePrintId,label,PROVISIONAL,now,now,listOf(sessionId),durationMs,listOf(contextTag).filter{it.isNotBlank()},listOfNotNull(sample),0.0)
        val items=read(context)+person;write(context,items);publish(items);person
    }

    fun recordMatch(context:Context,personId:String,clip:File,sessionId:String,text:String,durationMs:Long,contextTag:String,score:Double):VoicePerson?=synchronized(lock){
        val items=read(context).toMutableList();val index=items.indexOfFirst{it.id==personId};if(index<0)return@synchronized null
        val old=items[index];val sessions=(old.encounterSessionIds+sessionId).distinct();val newSample=storeSample(context,old.id,clip,sessionId,text,System.currentTimeMillis())
        val samples=(old.samples+listOfNotNull(newSample)).sortedByDescending{it.createdMs}.let{all->all.drop(3).forEach{File(it.path).delete()};all.take(3)}
        val updated=old.copy(lastSeenMs=System.currentTimeMillis(),encounterSessionIds=sessions,totalSpeechMs=old.totalSpeechMs+durationMs,contexts=(old.contexts+contextTag).filter{it.isNotBlank()}.distinct().takeLast(6),samples=samples,lastScore=score)
        items[index]=updated;write(context,items);publish(items);updated
    }

    /**
     * @param propagate push the name into the person's Tencent nick, which is the only store every
     * device shares - without it a name confirmed on one watch leaves the others calling them
     * "New person". Pass false when the name was itself just read off the nick.
     */
    suspend fun confirm(context:Context,personId:String,name:String,propagate:Boolean=true)=withContext(Dispatchers.IO){
        val person=synchronized(lock){
            val items=read(context).toMutableList();val index=items.indexOfFirst{it.id==personId}
            if(index<0)null else{
                items[index]=items[index].copy(label=name.trim(),status=CONFIRMED);write(context,items);publish(items);items[index]
            }
        }?:return@withContext
        if(!propagate||person.voicePrintId.isBlank())return@withContext
        val sample=person.samples.firstOrNull{File(it.path).isFile}?:run{
            AppDiagnostics.event("voice_identity","nick_not_propagated",
                mapOf("person" to personId,"reason" to "no retained sample"));return@withContext
        }
        runCatching{TencentVoiceprintClient().update(File(sample.path),person.voicePrintId,name.trim().take(32))}
            .onFailure{AppDiagnostics.error("voice_nick_propagate",it,mapOf("person" to personId))}
    }

    suspend fun forget(context:Context,personId:String)=withContext(Dispatchers.IO){
        val person=synchronized(lock){read(context).firstOrNull{it.id==personId}}?:return@withContext
        if(person.voicePrintId.isNotBlank())TencentVoiceprintClient().delete(person.voicePrintId)
        synchronized(lock){val items=read(context).filterNot{it.id==personId};File(context.filesDir,"voice-people/${person.id}").deleteRecursively();write(context,items);publish(items)}
        refreshCapacity(context)
    }

    suspend fun merge(context:Context,sourceId:String,targetId:String)=withContext(Dispatchers.IO){
        require(sourceId!=targetId);val snapshot=synchronized(lock){read(context)};val source=snapshot.firstOrNull{it.id==sourceId}?:return@withContext;val target=snapshot.firstOrNull{it.id==targetId}?:return@withContext
        if(source.voicePrintId.isNotBlank())TencentVoiceprintClient().delete(source.voicePrintId)
        synchronized(lock){
            val items=read(context).toMutableList();val sourceNow=items.firstOrNull{it.id==sourceId}?:return@synchronized;val targetIndex=items.indexOfFirst{it.id==targetId};if(targetIndex<0)return@synchronized
            val targetDir=File(context.filesDir,"voice-people/$targetId").apply{mkdirs()};val moved=sourceNow.samples.mapNotNull{s->runCatching{val from=File(s.path);val to=File(targetDir,"merged-${s.createdMs}.wav");from.copyTo(to,overwrite=true);VoiceSample(to.absolutePath,s.sessionId,s.text,s.createdMs)}.getOrNull()}
            val allSamples=(items[targetIndex].samples+moved).sortedByDescending{it.createdMs};allSamples.drop(3).forEach{File(it.path).delete()}
            items[targetIndex]=items[targetIndex].copy(status=if(target.status==CONFIRMED||source.status==CONFIRMED)CONFIRMED else PROVISIONAL,firstSeenMs=minOf(target.firstSeenMs,source.firstSeenMs),lastSeenMs=maxOf(target.lastSeenMs,source.lastSeenMs),encounterSessionIds=(target.encounterSessionIds+source.encounterSessionIds).distinct(),totalSpeechMs=target.totalSpeechMs+source.totalSpeechMs,contexts=(target.contexts+source.contexts).distinct().takeLast(6),samples=allSamples.take(3),lastScore=maxOf(target.lastScore,source.lastScore))
            items.removeAll{it.id==sourceId};File(context.filesDir,"voice-people/$sourceId").deleteRecursively();write(context,items);publish(items)
        }
        refreshCapacity(context)
    }

    suspend fun mergeIntoOwner(context:Context,personId:String)=withContext(Dispatchers.IO){
        val owner=OwnerProfileStore.load(context);require(owner.voicePrintId.isNotBlank()){ "Enroll the owner voice first" }
        val person=synchronized(lock){read(context).firstOrNull{it.id==personId}}?:return@withContext
        val sample=person.samples.firstOrNull{File(it.path).isFile}?:error("This person has no retained voice sample")
        TencentVoiceprintClient().update(File(sample.path),owner.voicePrintId,OwnerProfileStore.nick(owner.name))
        if(person.voicePrintId.isNotBlank()&&person.voicePrintId!=owner.voicePrintId)TencentVoiceprintClient().delete(person.voicePrintId)
        synchronized(lock){val items=read(context).filterNot{it.id==personId};File(context.filesDir,"voice-people/${person.id}").deleteRecursively();write(context,items);publish(items)}
        RuntimeState.ownerProfile.value=OwnerProfileStore.recordSample(context,owner.name,owner.voicePrintId);refreshCapacity(context)
    }

    suspend fun removeSample(context:Context,personId:String,samplePath:String)=withContext(Dispatchers.IO){synchronized(lock){
        val items=read(context).toMutableList();val index=items.indexOfFirst{it.id==personId};if(index<0)return@synchronized
        File(samplePath).delete();items[index]=items[index].copy(samples=items[index].samples.filterNot{it.path==samplePath});write(context,items);publish(items)
    }}

    suspend fun prune(context:Context)=withContext(Dispatchers.IO){
        val cutoff=System.currentTimeMillis()-PROVISIONAL_TTL_MS
        val expired=synchronized(lock){read(context).filter{it.status==PROVISIONAL&&it.encounterSessionIds.size<=1&&it.lastSeenMs<cutoff}}
        expired.forEach{person->runCatching{TencentVoiceprintClient().delete(person.voicePrintId)};synchronized(lock){File(context.filesDir,"voice-people/${person.id}").deleteRecursively()}}
        if(expired.isNotEmpty())synchronized(lock){val ids=expired.map{it.id}.toSet();val items=read(context).filterNot{it.id in ids};write(context,items);publish(items)}
    }

    suspend fun refreshCapacity(context:Context)=withContext(Dispatchers.IO){RuntimeState.voiceprintCapacityUsed.value=runCatching{TencentVoiceprintClient().managedCount()}.getOrNull()}

    private fun storeSample(context:Context,personId:String,source:File,sessionId:String,text:String,createdMs:Long):VoiceSample?{
        if(!source.exists())return null;val dir=File(context.filesDir,"voice-people/$personId").apply{mkdirs()};val target=File(dir,"sample-$createdMs.wav")
        return runCatching{source.copyTo(target,overwrite=true);source.delete();VoiceSample(target.absolutePath,sessionId,text.take(180),createdMs)}.getOrNull()
    }
    private fun file(context:Context)=File(context.filesDir,"voice-people.json")
    private fun read(context:Context):List<VoicePerson>{val source=file(context);if(!source.exists())return emptyList();return runCatching{val a=JSONArray(source.readText());(0 until a.length()).map{i->decode(a.getJSONObject(i))}}.getOrDefault(emptyList())}
    private fun write(context:Context,items:List<VoicePerson>){file(context).writeText(JSONArray().apply{items.forEach{put(encode(it))}}.toString())}
    private fun publish(items:List<VoicePerson>){RuntimeState.voicePeople.value=items.sortedWith(compareByDescending<VoicePerson>{it.status==CONFIRMED}.thenByDescending{it.lastSeenMs})}
    private fun encode(p:VoicePerson)=JSONObject().put("id",p.id).put("voice_print_id",p.voicePrintId).put("label",p.label).put("status",p.status).put("first_seen_ms",p.firstSeenMs).put("last_seen_ms",p.lastSeenMs).put("sessions",JSONArray(p.encounterSessionIds)).put("total_speech_ms",p.totalSpeechMs).put("contexts",JSONArray(p.contexts)).put("samples",JSONArray().apply{p.samples.forEach{s->put(JSONObject().put("path",s.path).put("session_id",s.sessionId).put("text",s.text).put("created_ms",s.createdMs))}}).put("last_score",p.lastScore)
    private fun decode(j:JSONObject)=VoicePerson(j.getString("id"),j.optString("voice_print_id"),j.optString("label","Unknown person"),j.optString("status",PROVISIONAL),j.optLong("first_seen_ms"),j.optLong("last_seen_ms"),(0 until j.optJSONArray("sessions").let{it?.length()?:0}).map{j.getJSONArray("sessions").optString(it)},j.optLong("total_speech_ms"),(0 until j.optJSONArray("contexts").let{it?.length()?:0}).map{j.getJSONArray("contexts").optString(it)},(0 until j.optJSONArray("samples").let{it?.length()?:0}).map{i->j.getJSONArray("samples").getJSONObject(i)}.map{s->VoiceSample(s.optString("path"),s.optString("session_id"),s.optString("text"),s.optLong("created_ms"))},j.optDouble("last_score"))
}
