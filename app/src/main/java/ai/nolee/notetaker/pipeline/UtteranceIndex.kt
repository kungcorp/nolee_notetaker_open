package ai.nolee.notetaker.pipeline

import android.content.ContentValues
import android.content.Context
import ai.nolee.notetaker.model.SessionIds
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ai.nolee.notetaker.audio.AudioArchiveStore
import ai.nolee.notetaker.audio.AudioReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MemoryEvidence(val id:String,val sessionId:String,val segmentIndex:Int,val timestampMs:Long,val speaker:String,val text:String,val audioPath:String,val startMs:Long,val endMs:Long,val sessionStartMs:Long,val sessionEndMs:Long,val score:Double)
data class IndexedSearchResult(val evidence:List<MemoryEvidence>,val elapsedMs:Long)

class UtteranceIndex(context:Context):SQLiteOpenHelper(context,"utterance-index.db",null,1){
    private val appContext=context.applicationContext
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE utterances(id TEXT PRIMARY KEY,session_id TEXT NOT NULL,segment_index INTEGER NOT NULL,timestamp_ms INTEGER NOT NULL,speaker TEXT NOT NULL,text TEXT NOT NULL,audio_path TEXT NOT NULL,start_ms INTEGER NOT NULL,end_ms INTEGER NOT NULL,session_start_ms INTEGER NOT NULL,session_end_ms INTEGER NOT NULL)")
        db.execSQL("CREATE VIRTUAL TABLE utterances_fts USING fts4(id,content,tokenize=unicode61)")
        db.execSQL("CREATE INDEX utterance_time ON utterances(timestamp_ms DESC)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){db.execSQL("DROP TABLE IF EXISTS utterances_fts");db.execSQL("DROP TABLE IF EXISTS utterances");onCreate(db)}

    fun removeSession(session: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM utterances_fts WHERE id IN (SELECT id FROM utterances WHERE session_id=?)", arrayOf(session))
            db.delete("utterances", "session_id=?", arrayOf(session))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsert(ref:AudioReference){
        val id=id(ref);val timestamp=sessionEpoch(ref.sessionId)+ref.sessionStartMs
        writableDatabase.beginTransaction();try{
            writableDatabase.insertWithOnConflict("utterances",null,ContentValues().apply{put("id",id);put("session_id",ref.sessionId);put("segment_index",ref.segmentIndex);put("timestamp_ms",timestamp);put("speaker",ref.speaker);put("text",ref.text);put("audio_path",ref.audioPath);put("start_ms",ref.startMs);put("end_ms",ref.endMs);put("session_start_ms",ref.sessionStartMs);put("session_end_ms",ref.sessionEndMs)},SQLiteDatabase.CONFLICT_REPLACE)
            writableDatabase.delete("utterances_fts","id=?",arrayOf(id));writableDatabase.insert("utterances_fts",null,ContentValues().apply{put("id",id);put("content",searchable("${ref.speaker} ${ref.text}"))});writableDatabase.setTransactionSuccessful()
        }finally{writableDatabase.endTransaction()}
    }

    suspend fun backfill()=withContext(Dispatchers.IO){AudioArchiveStore.references(appContext).forEach(::upsert);backfillMarkdown()}

    suspend fun search(query:String,limit:Int=12):IndexedSearchResult=withContext(Dispatchers.IO){
        val started=System.nanoTime();val terms=queryTerms(query);val date=parseDate(query);val rows=linkedMapOf<String,MemoryEvidence>()
        if(terms.isNotEmpty()){
            val expression=terms.take(12).joinToString(" OR "){"\"${it.replace("\"","")}*\""}
            readableDatabase.rawQuery("SELECT u.* FROM utterances_fts JOIN utterances u ON u.id=utterances_fts.id WHERE utterances_fts.content MATCH ? LIMIT 120",arrayOf(expression)).use{cursor->while(cursor.moveToNext()){decode(cursor,terms,date)?.let{rows[it.id]=it}}}
            if(rows.isEmpty()){
                val selected=terms.take(12);val where=selected.joinToString(" OR "){"LOWER(text) LIKE ? OR LOWER(speaker) LIKE ?"};val args=selected.flatMap{listOf("%$it%","%$it%")}.toTypedArray()
                readableDatabase.rawQuery("SELECT * FROM utterances WHERE $where ORDER BY timestamp_ms DESC LIMIT 120",args).use{cursor->while(cursor.moveToNext()){decode(cursor,terms,date)?.let{rows[it.id]=it}}}
            }
        }
        val seeds=rows.values.filter{it.score>=8.5&&(date==null||epochDate(it.timestampMs)==date)}.sortedWith(compareByDescending<MemoryEvidence>{it.score}.thenByDescending{it.timestampMs}).take(4)
        val contextual=linkedMapOf<String,MemoryEvidence>();seeds.forEach{seed->contextual[seed.id]=seed;adjacent(seed,30_000).forEach{neighbor->contextual.putIfAbsent(neighbor.id,neighbor)}}
        IndexedSearchResult(contextual.values.take(limit),(System.nanoTime()-started)/1_000_000)
    }

    fun adjacent(selected:MemoryEvidence,windowMs:Long=45_000):List<MemoryEvidence>{val items=mutableListOf<MemoryEvidence>();readableDatabase.rawQuery("SELECT * FROM utterances WHERE session_id=? AND session_end_ms>=? AND session_start_ms<=? ORDER BY session_start_ms",arrayOf(selected.sessionId,(selected.sessionStartMs-windowMs).toString(),(selected.sessionEndMs+windowMs).toString())).use{c->while(c.moveToNext())decode(c,emptySet(),null)?.let(items::add)};return items}

    private fun decode(c:android.database.Cursor,terms:Set<String>,date:LocalDate?):MemoryEvidence?{
        fun s(name:String)=c.getString(c.getColumnIndexOrThrow(name))
        fun l(name:String)=c.getLong(c.getColumnIndexOrThrow(name))
        val text=s("text");val normalized=searchable("${s("speaker")} $text")
        var score=terms.sumOf { term -> if(normalized.contains(term)){if(text.lowercase(Locale.ROOT).contains(term))9.0 else 5.0}else 0.0 }
        val timestamp=l("timestamp_ms");if(date!=null&&epochDate(timestamp)==date)score+=25
        score+=1.0/(1.0+((System.currentTimeMillis()-timestamp).coerceAtLeast(0)/86_400_000.0)*.03)
        return MemoryEvidence(s("id"),s("session_id"),l("segment_index").toInt(),timestamp,s("speaker"),text,s("audio_path"),l("start_ms"),l("end_ms"),l("session_start_ms"),l("session_end_ms"),score)
    }
    private fun queryTerms(text:String):Set<String>{val stop=setOf("a","an","the","i","me","my","we","our","you","your","he","she","they","it","is","are","was","were","what","when","where","which","who","why","how","did","does","do","tell","said","say","about","from","that","this","with","have","has","just","please","could","would","should","memory","recording","today","yesterday","thing","part");val lower=text.lowercase(Locale.ROOT);val words=lower.split(Regex("[^\\p{L}\\p{N}]+")).filter{it.length>=2&&it !in stop};val han=CJK.findAll(lower).flatMap{match->val value=match.value;(0 until (value.length-1).coerceAtLeast(0)).map{value.substring(it,it+2)}};return(words+han).toSet()}
    private fun searchable(text:String):String{val lower=text.lowercase(Locale.ROOT);val bigrams=CJK.findAll(lower).flatMap{m->(0 until (m.value.length-1).coerceAtLeast(0)).map{m.value.substring(it,it+2)}}.joinToString(" ");return "$lower $bigrams"}
    private fun parseDate(query:String):LocalDate?{val q=query.lowercase(Locale.ROOT);val today=LocalDate.now();if("yesterday" in q||"昨天" in q)return today.minusDays(1);if("today" in q||"今天" in q)return today;return Regex("\\b20\\d{2}-\\d{1,2}-\\d{1,2}\\b").find(q)?.value?.let{runCatching{LocalDate.parse(it)}.getOrNull()}}
    private fun epochDate(ms:Long)=java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun backfillMarkdown(){val line=Regex("^\\[(20\\d{2}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})] ([^:]+): (.+)$");File(appContext.filesDir,"sessions").listFiles{f->f.isFile&&Regex("20\\d{2}-.*\\.md").matches(f.name)}.orEmpty().forEach{file->val sessionId=file.nameWithoutExtension;if(File(appContext.filesDir,"audio/$sessionId").exists())return@forEach;val base=sessionEpoch(sessionId);file.forEachLine{raw->line.matchEntire(raw)?.let{m->val at=runCatching{LocalDateTime.parse(m.groupValues[1],DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()}.getOrNull()?:return@let;val offset=(at-base).coerceAtLeast(0);upsert(AudioReference(sessionId,-1,"",0,0,offset,offset+1_000,m.groupValues[2],m.groupValues[3]))}}}}
    private fun sessionEpoch(id:String)=SessionIds.startedAtMillis(id,0)
    companion object{private val CJK=Regex("[\\u3400-\\u4DBF\\u4E00-\\u9FFF]+");fun id(ref:AudioReference)="${ref.sessionId}:${ref.segmentIndex}:${ref.startMs}:${ref.endMs}"}
}
