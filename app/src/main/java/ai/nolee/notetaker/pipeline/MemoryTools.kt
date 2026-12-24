package ai.nolee.notetaker.pipeline

import android.content.Context
import ai.nolee.notetaker.audio.AudioArchiveStore
import ai.nolee.notetaker.audio.AudioReference
import ai.nolee.notetaker.model.RuntimeState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MemoryTools(private val context:Context){
    private val references=linkedMapOf<String,AudioReference>()
    var requestedPlayback:AudioReference?=null;private set

    fun currentEvidenceId():String?=RuntimeState.lastAudioMatches.value.firstOrNull()?.let(::remember)

    suspend fun execute(name:String,args:JSONObject):String=when(name){
        "search_memory"->search(args)
        "get_adjacent_context"->adjacent(args)
        "list_recent_sessions"->recent(args.optInt("limit",8))
        "play_audio"->play(args.optString("audio_id").ifBlank{currentEvidenceId().orEmpty()})
        else->JSONObject().put("error","Unknown tool: $name").toString()
    }

    fun resolveEvidence(id:String?):AudioReference?=id?.let{references[it]}?:RuntimeState.lastAudioMatches.value.firstOrNull()?.takeIf{id==remember(it)}

    private suspend fun search(args:JSONObject):String{
        val query=buildString{append(args.optString("query"));args.optString("speaker").takeIf{it.isNotBlank()}?.let{append(" speaker ").append(it)};args.optString("date").takeIf{it.isNotBlank()}?.let{append(' ').append(it)};args.optString("time").takeIf{it.isNotBlank()}?.let{append(' ').append(it)}}
        val result=MemoryRetriever.retrieveDetailed(context,query);val limit=args.optInt("limit",8).coerceIn(1,20)
        val items=JSONArray();result.audioMatches.take(limit).forEach{ref->items.put(JSONObject().put("audio_id",remember(ref)).put("session_id",ref.sessionId).put("speaker",ref.speaker).put("session_start_ms",ref.sessionStartMs).put("session_end_ms",ref.sessionEndMs).put("text",ref.text))}
        return JSONObject().put("query",query).put("passages",result.context.substringBefore("\n\nRetained audio evidence")).put("audio_matches",items).toString()
    }

    private fun adjacent(args:JSONObject):String{
        val selected=references[args.optString("audio_id")]?:return JSONObject().put("error","Unknown audio_id").toString()
        val window=args.optLong("window_ms",30_000).coerceIn(5_000,300_000)
        val items=AudioArchiveStore.references(context).filter{it.sessionId==selected.sessionId&&it.sessionEndMs>=selected.sessionStartMs-window&&it.sessionStartMs<=selected.sessionEndMs+window}.sortedBy{it.sessionStartMs}
        return JSONObject().put("session_id",selected.sessionId).put("utterances",JSONArray().apply{items.forEach{ref->put(JSONObject().put("audio_id",remember(ref)).put("speaker",ref.speaker).put("session_start_ms",ref.sessionStartMs).put("text",ref.text))}}).toString()
    }

    private fun recent(limit:Int):String{val items=RuntimeState.sessions.value.take(limit.coerceIn(1,20));return JSONObject().put("sessions",JSONArray().apply{items.forEach{put(JSONObject().put("session_id",it.id).put("title",it.title).put("summary",it.summary))}}).toString()}

    private fun play(id:String):String{
        val ref=references[id]?:RuntimeState.lastAudioMatches.value.firstOrNull()?.takeIf{id==remember(it)}
        if(ref==null)return JSONObject().put("error","Unknown audio_id; search memory first").toString()
        requestedPlayback=ref
        return JSONObject().put("status","accepted").put("audio_id",remember(ref)).put("speaker",ref.speaker).put("text",ref.text).put("note","The app will open local playback with scrubbing after this tool turn completes").toString()
    }

    private fun remember(ref:AudioReference):String{val id="${ref.sessionId}:${ref.segmentIndex}:${ref.startMs}";references[id]=ref;return id}
}
