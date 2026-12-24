package ai.nolee.notetaker.pipeline

import android.content.Context
import ai.nolee.notetaker.model.SessionIds
import ai.nolee.notetaker.audio.AudioArchiveStore
import ai.nolee.notetaker.audio.AudioReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object MemoryRetriever {
    data class RetrievalResult(val context:String,val audioMatches:List<AudioReference>)
    private val linePattern=Regex("^\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})]\\s+(.+)$")
    private val clockFormat=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private data class Line(val file:String,val index:Int,val time:LocalDateTime,val text:String,val all:List<String>)

    suspend fun retrieve(context:Context,query:String):String=retrieveDetailed(context,query).context

    suspend fun retrieveDetailed(context:Context,query:String):RetrievalResult=withContext(Dispatchers.IO){
        val now=LocalDateTime.now();val wantedDate=parseDate(query,now.toLocalDate());val wantedTime=parseTime(query)
        val tokens=query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter{it.length>=2&&it !in setOf("what","did","said","say","tell","me","at","the","about","from","remind","yesterday","today")}.toSet()
        val sources=mutableListOf<Pair<String,List<String>>>()
        File(context.filesDir,"sessions").listFiles{f->f.extension=="md"&&!f.name.startsWith("daily-")}?.forEach{sources+=it.nameWithoutExtension to it.readLines()}
        File(context.filesDir,"pending").listFiles{f->f.isDirectory}?.forEach{dir->
            val pending=dir.listFiles{f->f.name.startsWith("transcript-")&&f.extension=="txt"}?.sortedBy{it.name}?.flatMap{it.readLines()}.orEmpty()
            if(pending.isNotEmpty())sources+=dir.name to pending
        }
        val lines=sources.flatMap{(name,all)->all.mapIndexedNotNull{i,line->linePattern.find(line)?.let{m->runCatching{Line(name,i,LocalDateTime.parse(m.groupValues[1],clockFormat),m.groupValues[2],all)}.getOrNull()}}}
        val candidates=lines.mapNotNull{line->
            if(wantedDate!=null&&line.time.toLocalDate()!=wantedDate)return@mapNotNull null
            var score=tokens.count{line.text.lowercase(Locale.ROOT).contains(it)}*8.0
            if(wantedDate!=null)score+=20
            if(wantedTime!=null){val minutes=kotlin.math.abs(Duration.between(wantedTime,line.time.toLocalTime()).toMinutes());score+=(120-minutes).coerceAtLeast(0)/3.0;if(minutes>180&&score<25)return@mapNotNull null}
            if(wantedDate==null&&wantedTime==null)score-=Duration.between(line.time,now).toDays().coerceAtLeast(0)*0.05
            line to score
        }.sortedByDescending{it.second}.take(12)
        if(candidates.isEmpty())return@withContext RetrievalResult("No matching timestamped transcript passages were found.",emptyList())
        val expanded=linkedSetOf<String>();candidates.forEach{(line,_)->for(i in (line.index-2).coerceAtLeast(0)..(line.index+2).coerceAtMost(line.all.lastIndex)){if(linePattern.matches(line.all[i]))expanded+="${line.file}: ${line.all[i]}"}}
        val refs=AudioArchiveStore.references(context)
        val audioMatches=candidates.mapNotNull{(line,_)->
            val sessionStart=SessionIds.startedAt(line.file)?:return@mapNotNull null
            val targetMs=Duration.between(sessionStart,line.time).toMillis()
            refs.filter{it.sessionId==line.file}.minByOrNull{kotlin.math.abs(it.sessionStartMs-targetMs)}
        }.distinctBy{"${it.audioPath}:${it.startMs}"}.take(8)
        val audioIndex=audioMatches.mapIndexed{i,ref->"[AUDIO_$i] ${ref.sessionId} +${ref.sessionStartMs}ms ${ref.speaker}: ${ref.text}"}.joinToString("\n")
        RetrievalResult("Relevant transcript passages (use these as evidence; say when the match is approximate):\n"+expanded.take(40).joinToString("\n")+if(audioIndex.isBlank())"" else "\n\nRetained audio evidence (cite the best matching ID in your hidden evidence tag):\n$audioIndex",audioMatches)
    }

    private fun parseDate(query:String,today:LocalDate):LocalDate?{
        val q=query.lowercase(Locale.ROOT);if("yesterday" in q||"昨天" in q)return today.minusDays(1);if("today" in q||"今天" in q)return today
        Regex("\\b(20\\d{2}-\\d{1,2}-\\d{1,2})\\b").find(q)?.groupValues?.get(1)?.let{return runCatching{LocalDate.parse(it)}.getOrNull()}
        return null
    }
    private fun parseTime(query:String):LocalTime?{
        val q=query.lowercase(Locale.ROOT)
        Regex("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b").find(q)?.let{m->var h=m.groupValues[1].toInt();val minute=m.groupValues[2].toIntOrNull()?:0;if(m.groupValues[3]=="pm"&&h<12)h+=12;if(m.groupValues[3]=="am"&&h==12)h=0;return runCatching{LocalTime.of(h,minute)}.getOrNull()}
        Regex("(上午|下午)?\\s*(\\d{1,2})(?:[:：点](\\d{1,2}))?").find(q)?.let{m->var h=m.groupValues[2].toInt();val minute=m.groupValues[3].toIntOrNull()?:0;if(m.groupValues[1]=="下午"&&h<12)h+=12;return runCatching{LocalTime.of(h,minute)}.getOrNull()}
        return null
    }
}
