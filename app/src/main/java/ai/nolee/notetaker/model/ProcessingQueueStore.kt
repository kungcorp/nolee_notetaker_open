package ai.nolee.notetaker.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object ProcessingQueueStore {
    const val QUEUED="Queued"
    const val PROCESSING="Processing"
    const val WAITING="Waiting to retry"
    const val COMPLETED="Completed"
    const val FAILED="Failed"
    private val lock=Any()
    private val sessionFormat=DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss")

    fun load(context:Context)=synchronized(lock){publish(read(context))}

    fun enqueue(context:Context,sessionId:String,endMs:Long=System.currentTimeMillis())=update(context,sessionId){old->
        if(old?.state==COMPLETED)return@update old
        BackgroundQueueItem(sessionId,old?.recordingStartMs?:startMillis(sessionId),endMs.coerceAtLeast(old?.recordingEndMs?:0),QUEUED,"Saving audio locally",System.currentTimeMillis())
    }

    fun setState(context:Context,sessionId:String,state:String,message:String)=update(context,sessionId){old->
        val now=System.currentTimeMillis();BackgroundQueueItem(sessionId,old?.recordingStartMs?:startMillis(sessionId),old?.recordingEndMs?.takeIf{it>0}?:now,state,message,now)
    }

    private fun update(context:Context,sessionId:String,transform:(BackgroundQueueItem?)->BackgroundQueueItem)=synchronized(lock){
        val items=read(context).toMutableList();val index=items.indexOfFirst{it.sessionId==sessionId};val updated=transform(items.getOrNull(index));if(index>=0)items[index]=updated else items+=updated
        val trimmed=items.sortedByDescending{it.recordingStartMs}.take(100);write(context,trimmed);publish(trimmed)
    }

    private fun startMillis(id:String)=SessionIds.startedAtMillis(id,System.currentTimeMillis())
    private fun file(context:Context)=File(context.filesDir,"processing-queue.json")
    private fun read(context:Context):List<BackgroundQueueItem>{
        val source=file(context);if(!source.exists())return emptyList()
        return runCatching{val array=JSONArray(source.readText());(0 until array.length()).map{i->array.getJSONObject(i)}.map{j->BackgroundQueueItem(j.getString("session_id"),j.getLong("recording_start_ms"),j.getLong("recording_end_ms"),j.getString("state"),j.optString("message"),j.getLong("updated_ms"))}}.getOrDefault(emptyList())
    }
    private fun write(context:Context,items:List<BackgroundQueueItem>){file(context).writeText(JSONArray().apply{items.forEach{item->put(JSONObject().put("session_id",item.sessionId).put("recording_start_ms",item.recordingStartMs).put("recording_end_ms",item.recordingEndMs).put("state",item.state).put("message",item.message).put("updated_ms",item.updatedMs))}}.toString())}
    private fun publish(items:List<BackgroundQueueItem>){RuntimeState.backgroundQueue.value=items.sortedByDescending{it.recordingStartMs}}
}
