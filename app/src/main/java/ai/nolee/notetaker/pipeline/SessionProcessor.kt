package ai.nolee.notetaker.pipeline

import android.content.Context
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.model.OwnerProfileStore
import ai.nolee.notetaker.model.SessionFolders
import ai.nolee.notetaker.model.Filing
import ai.nolee.notetaker.model.Filing.Evidence
import ai.nolee.notetaker.model.SessionIds
import ai.nolee.notetaker.model.VocabularyStore
import ai.nolee.notetaker.ProviderConfig
import ai.nolee.notetaker.audio.LocalArchive
import ai.nolee.notetaker.model.SessionItem
import ai.nolee.notetaker.model.SessionStore
import ai.nolee.notetaker.model.VoiceReviewStore
import ai.nolee.notetaker.model.VoicePersonStore
import ai.nolee.notetaker.network.AiClient
import ai.nolee.notetaker.network.GitHubClient
import ai.nolee.notetaker.recording.WavFile
import ai.nolee.notetaker.audio.AudioArchiveStore
import ai.nolee.notetaker.audio.AudioReference
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class SessionProcessingResult(val success:Boolean,val message:String)

class SessionProcessor(private val context:Context,private val reportRuntimeStatus:Boolean=true){
    companion object { private val serial=Mutex();const val SEGMENT_MS=300_000L;private const val MAX_SUMMARY_INPUT_CHARS=100_000 }
    private val ai=AiClient();private val github=GitHubClient();private val identities=VoiceIdentityManager(context)

    private fun removeFiles(id: String) {
        require(SessionIds.startedAt(id) != null && File(id).name == id)
        val index = UtteranceIndex(context)
        try {
            index.removeSession(id)
        } finally {
            index.close()
        }
        File(context.filesDir, "hidden-actions/$id").delete()
        File(context.filesDir, "sessions/$id.md").delete()
        File(context.filesDir, "audio/$id").deleteRecursively()
    }

    suspend fun deleteLocal(id: String) = serial.withLock {
        withContext(Dispatchers.IO) {
            require(SessionIds.startedAt(id) != null && File(id).name == id)
            File(context.filesDir, "pending/$id").deleteRecursively()
            removeFiles(id)
            SessionStore.load(context)
        }
    }

    private fun vault() = listOf(ProviderConfig.GITHUB_OWNER, ProviderConfig.GITHUB_REPO,
        ProviderConfig.GITHUB_BRANCH).joinToString("/")

    suspend fun expireSynced() = withContext(Dispatchers.IO) {
        val root = context.filesDir
        val archives = File(root, "audio").listFiles().orEmpty()
        for (archive in archives) {
            val id = archive.name
            if (SessionIds.startedAt(id) == null) continue
            serial.withLock {
                val receipt = File(archive, ".sync-receipt")
                if (!receipt.isFile) return@withLock
                val lines = receipt.readLines()
                if (lines.size != 3 || lines[1] != vault()) return@withLock
                val folder = lines[2]
                val pending = File(root, "pending/$id")
                val local = File(root, "sessions/$id.md")
                val uploaded = lines[0].toLongOrNull() ?: return@withLock
                if (folder !in SessionFolders.ALL || !File(archive, ".ready").exists() ||
                    !Retention.due(System.currentTimeMillis(), uploaded, ProviderConfig.retentionDays, pending.exists())) return@withLock
                if (github.matches("sessions/$folder/$id.md", local) && !pending.exists()) {
                    removeFiles(id)
                    SessionStore.load(context)
                }
            }
        }
    }

    suspend fun refile(id: String, folder: String) = serial.withLock {
        withContext(Dispatchers.IO) {
            require(SessionIds.startedAt(id) != null && File(id).name == id)
            val out = File(context.filesDir, "sessions/$id.md")
            val original = out.readText()
            // Keep a reversible local edit outside Markdown, GitHub and audio exports.
            val hidden = File(context.filesDir, "hidden-actions/$id")
            val previous = if (hidden.exists()) hidden.readText() else ""
            val edited = Filing.change(original, folder, previous)
            if (folder == SessionFolders.AMBIENT && Filing.actions(original).isNotEmpty()) {
                hidden.parentFile?.mkdirs()
                saveText(hidden, Filing.actions(original))
            }
            File(context.filesDir, "audio/$id/.sync-receipt").delete()
            saveText(out, edited)
            if (folder != SessionFolders.AMBIENT) hidden.delete()
            SessionStore.load(context)
        }
    }

    suspend fun finish(id:String):SessionProcessingResult=serial.withLock{withContext(Dispatchers.IO){
        val dir=File(context.filesDir,"pending/$id")
        try{
            val archive = File(context.filesDir, "audio/$id")
            if (!dir.exists() || !ProviderConfig.stt || !File(archive, ".ready").exists()) {
                return@withContext SessionProcessingResult(true, "Local only")
            }
            val segments = archive.listFiles { f -> f.extension == "opus" }.orEmpty().sortedBy { it.name }
            require(segments.isNotEmpty()) { "Audio unavailable" }
            for (segment in segments) {
                val index = indexOf(segment)
                val part = File(archive, segment.nameWithoutExtension + ".txt")
                if (part.exists()) continue
                val wav = File(dir, "decode.tmp")
                try {
                    LocalArchive.toWav(segment, wav)
                    val result = ai.transcribeDetailed(wav, true, index * SEGMENT_MS)
                    val (text, labels, evidence) = resolveSpeakerLabels(wav, id, index, result)
                    val audio = AudioArchiveStore.archive(context, wav, id, index, index * SEGMENT_MS, result.utterances, labels)
                    indexUtterances(id, index, audio, result, labels)
                    saveText(File(archive, segment.nameWithoutExtension + ".speakers"), evidence.name)
                    saveText(part, text.ifBlank { result.text })
                } finally {
                    wav.delete()
                }
            }
            val transcriptFiles = segments.map { File(archive, it.nameWithoutExtension + ".txt") }
            val transcript = joinSegments(transcriptFiles.map { it.readText() })
            val out = File(context.filesDir, "sessions/$id.md")
            out.parentFile?.mkdirs()
            val completed = File(archive, ".summarized")
            if (!out.exists()) saveText(out, metadata(id, SessionFolders.INBOX, JSONObject()) + "# $id\n\n## Transcript\n\n$transcript\n")
            if (transcript.isBlank()) {
                dir.deleteRecursively()
                return@withContext SessionProcessingResult(true, "Audio retained · no speech")
            }
            if (ProviderConfig.llm && !completed.exists()) {
                updateStatus("Organising")
                val result = if (transcript.length <= MAX_SUMMARY_INPUT_CHARS) {
                    ai.summarize(transcript, wearerLabel(), VocabularyStore.rule(context))
                } else {
                    transcriptFiles.forEachIndexed { i, f ->
                        f.copyTo(File(dir, "transcript-${i.toString().padStart(3, '0')}.txt"), overwrite = true)
                    }
                    ai.summarizeSession(summarizeTranscriptBatches(dir, true), wearerLabel(), VocabularyStore.rule(context))
                }
                require(result.optString("summary").isNotBlank()) { "Summary missing" }
                result.put("transcript", transcript)
                val participation = Filing.combine(segments.map { segment ->
                    val file = File(archive, segment.nameWithoutExtension + ".speakers")
                    runCatching { Evidence.valueOf(file.readText()) }.getOrDefault(Evidence.UNKNOWN)
                })
                val manual = Filing.manual(out.readText())
                val folder = Filing.decide(result.optString("folder"), participation, manual)
                val note = markdown(id, folder, result, emptyList())
                saveText(out, if (manual == null) note else Filing.change(note, manual))
                completed.createNewFile()
            }
            SessionStore.load(context)
            if (ProviderConfig.sync) {
                updateStatus("Syncing")
                val body = out.readText()
                // Preserve the remote path on refile. Sync the corrected frontmatter in place.
                val location = File(archive, ".sync-folder")
                val remoteFolder = if (location.exists()) SessionFolders.normalize(location.readText()) else SessionFolders.parse(body)
                check(github.put("sessions/$remoteFolder/$id.md", body, "Save $id")) { "GitHub sync pending" }
                saveText(location, remoteFolder)
                if (body.contains("\n## Transcript\n") && body.substringAfter("\n## Transcript\n").isNotBlank()) {
                    saveText(File(archive, ".sync-receipt"), listOf(System.currentTimeMillis().toString(),
                        vault(), remoteFolder).joinToString("\n"))
                }
            }
            dir.deleteRecursively()
            SessionProcessingResult(true, if (ProviderConfig.sync) "Saved and synced" else "Saved locally")
        }catch(e:Exception){AppDiagnostics.error("session_processor",e,mapOf("session_id" to id));updateStatus("Processing paused: ${e.message}");SessionProcessingResult(false,e.message?:e.javaClass.simpleName)}
        finally{VoiceReviewStore.load(context)}
    }}

    private fun saveText(file: File, text: String) {
        val temp = File(file.parentFile, file.name + ".part")
        temp.writeText(text)
        check(temp.renameTo(file)) { "Cannot save note" }
    }

    /** The name the wearer gave this watch, falling back to the model and its id code. */
    private fun deviceLabel():String=
        VocabularyStore.deviceName(context).ifBlank{SessionIds.deviceLabel(context)}

    /** How VoiceIdentityManager labels the wearer once enrolled; blank when he is not. */
    private fun wearerLabel():String{
        val owner=OwnerProfileStore.load(context)
        if (!ProviderConfig.voice || owner.voicePrintId.isBlank()) return ""
        return owner.name.trim().ifBlank { "Owner" }
    }
    private fun indexOf(file:File)=Regex("(?:segment|transcript)-(\\d+)").find(file.name)?.groupValues?.get(1)?.toIntOrNull()?:0
    private fun indexUtterances(id:String,index:Int,audio:File,result:AiClient.TranscriptResult,labels:Map<String,String>){val store=UtteranceIndex(context);result.utterances.forEach{u->store.upsert(AudioReference(id,index,audio.absolutePath,u.startMs,u.endMs,index*SEGMENT_MS+u.startMs,index*SEGMENT_MS+u.endMs,labels[u.speaker]?:"Speaker ${u.speaker}",u.text))};store.close()}
    private fun batchSummaryFiles(dir:File)=dir.listFiles{f->Regex("batch-summary-\\d+-through-\\d+\\.txt").matches(f.name)}?.sortedBy{it.name}.orEmpty()
    private suspend fun summarizeTranscriptBatches(dir:File,includeRemainder:Boolean):List<String>{
        val existing=batchSummaryFiles(dir).toMutableList();var covered=existing.maxOfOrNull{Regex("through-(\\d+)").find(it.name)?.groupValues?.get(1)?.toIntOrNull()?:-1}?:-1
        val pending=dir.listFiles{f->f.name.startsWith("transcript-")&&f.extension=="txt"}?.sortedBy{it.name}?.filter{indexOf(it)>covered}.orEmpty().toMutableList()
        while(pending.isNotEmpty()){
            val availableChars=pending.sumOf{it.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()}
            if(!includeRemainder&&availableChars<MAX_SUMMARY_INPUT_CHARS)break
            val batch=mutableListOf<File>();var chars=0
            while(pending.isNotEmpty()){
                val nextChars=pending.first().length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if(batch.isNotEmpty()&&chars+nextChars>MAX_SUMMARY_INPUT_CHARS)break
                batch+=pending.removeAt(0);chars+=nextChars
            }
            val text=joinSegments(batch.map{it.readText()});if(text.isBlank()){covered=indexOf(batch.last());continue}
            val start=indexOf(batch.first());val end=indexOf(batch.last());val target=File(dir,"batch-summary-${start.toString().padStart(3,'0')}-through-${end.toString().padStart(3,'0')}.txt")
            updateStatus("Summarising transcript batch")
            target.writeText(retryProcessing("transcript_batch_${start}_$end"){ai.summarizeSegment(text,wearerLabel(),VocabularyStore.rule(context))});existing+=target;covered=end
        }
        return existing.sortedBy{it.name}.map{it.readText()}
    }
    private suspend fun <T> retryProcessing(stage:String,block:suspend()->T):T{
        var last:Exception?=null
        repeat(3){attempt->try{return block()}catch(error:Exception){if(error !is IOException&&error !is JSONException)throw error;last=error;AppDiagnostics.error(stage,error,mapOf("attempt" to attempt+1));if(attempt<2)delay(2_000L shl attempt)}}
        throw last?:IOException("$stage failed")
    }
    private suspend fun resolveSpeakerLabels(file:File,id:String,index:Int,result:AiClient.TranscriptResult):Triple<String,Map<String,String>,Evidence>{
        var text = formatTranscript(id,index,result.utterances)
        val labels = mutableMapOf<String,String>()
        if (!ProviderConfig.voice) return Triple(text, labels, Evidence.UNKNOWN)
        val ownerEnrolled = wearerLabel().isNotBlank()
        val speakers = result.utterances.groupBy { it.speaker }.map { (speaker, utterances) ->
            if (speaker.isBlank() || speaker == "?") return@map Evidence.UNKNOWN
            val clip = createVoiceClip(file,id,index,speaker,utterances.map { it.startMs to it.endMs })
                ?: return@map Evidence.UNKNOWN
            val resolution = identities.resolve(id,index,speaker,clip,utterances)
            labels[speaker] = resolution.label
            text = text.replace("Speaker $speaker:", resolution.label + ":")
            when {
                !ownerEnrolled || !resolution.matched -> Evidence.UNKNOWN
                resolution.confirmedOther -> Evidence.OTHERS
                resolution.contextTag == "Owner" -> Evidence.OWNER
                else -> Evidence.UNKNOWN
            }
        }
        return Triple(text, labels, Filing.combine(speakers))
    }
    private fun recordVoiceError(dir:File,index:Int,error:Exception){
        val message="Segment ${index+1}: ${error.message?:error.javaClass.simpleName}";File(dir,"voice-error-${index.toString().padStart(3,'0')}.txt").writeText(message);AppDiagnostics.error("voice_id",error,mapOf("segment" to index));updateStatus("Voice ID service error: ${error.message}")
    }
    private fun updateStatus(message:String){if(reportRuntimeStatus)RuntimeState.status.value=message}
    private fun formatTranscript(id:String,index:Int,utterances:List<AiClient.Utterance>):String{
        val start=SessionIds.startedAt(id)?:LocalDateTime.now();val clock=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return utterances.joinToString("\n"){u->"[${start.plusNanos((index*SEGMENT_MS+u.startMs)*1_000_000).format(clock)}] Speaker ${u.speaker}: ${u.text}"}
    }
    private fun createVoiceClip(source:File,id:String,index:Int,speaker:String,ranges:List<Pair<Long,Long>>):File?{
        val targetDir=File(context.filesDir,"voice-reviews").apply{mkdirs()};val target=File(targetDir,"$id-$index-${speaker.replace(Regex("[^A-Za-z0-9_]"),"_")}.wav")
        val out=WavFile(target);val input=RandomAccessFile(source,"r");var written=0L
        input.use{r->for((start,end) in ranges){if(written>=20*32_000)break;val from=44+(start.coerceAtLeast(0)*32).toLong();val count=((end-start).coerceAtLeast(0)*32).coerceAtMost(20*32_000-written).toInt();if(count<=0||from>=r.length())continue;r.seek(from);val bytes=ByteArray(count.coerceAtMost((r.length()-from).toInt()));r.readFully(bytes);out.write(bytes);written+=bytes.size}}
        out.close();if(written<32_000){target.delete();return null};return target
    }
    private fun metadata(id: String, folder: String, j: JSONObject): String = buildString {
        val archive = File(context.filesDir, "audio/$id")
        val durations = archive.listFiles { f -> f.extension == "duration" }.orEmpty()
        val ms = durations.sumOf { it.readText().toLongOrNull() ?: 0L }
        val start = SessionIds.startedAt(id)
        append("---\ndate: \"$id\"\nfolder: \"$folder\"\n")
        if (start != null && ms > 0 && durations.size == archive.listFiles { f -> f.extension == "opus" }.orEmpty().size) {
            val fmt = DateTimeFormatter.ISO_LOCAL_DATE_TIME
            append("started_at: \"" + start.format(fmt) + "\"\n")
            append("ended_at: \"" + start.plusNanos(ms * 1_000_000).format(fmt) + "\"\n")
        }
        if (folder == SessionFolders.AMBIENT) {
            val kinds = j.optJSONArray("ambient_kinds") ?: org.json.JSONArray()
            val allowed = setOf("music","podcast","television","film","radio","advertising","announcement","other people","unclear")
            val values = (0 until kinds.length()).map { kinds.optString(it) }.filter { it in allowed }.distinct()
            append("ambient: \"" + values.joinToString(",") + "\"\n")
        }
        append("device: " + JSONObject.quote(deviceLabel()) + "\n")
        append("participants: " + (j.optJSONArray("participants") ?: org.json.JSONArray()).toString() + "\n---\n\n")
    }

    private fun markdown(id:String,folder:String,j:JSONObject,warnings:List<String>)=buildString{
        append(metadata(id,folder,j))
        append("# ${j.optString("title","Untitled session")}\n\n## Summary\n${j.optString("summary")}\n\n## Key points\n");j.optJSONArray("key_points")?.let{a->for(i in 0 until a.length())append("- ${a.optString(i)}\n")};if(folder!=SessionFolders.AMBIENT){append("\n## Action items\n");j.optJSONArray("action_items")?.let{a->for(i in 0 until a.length())append("- [ ] ${a.optString(i)}\n")}};if(warnings.isNotEmpty()){append("\n## Processing warnings\n");warnings.forEach{append("- $it\n")}};append("\n## Transcript\n\n${j.optString("transcript")}\n")}
    private fun joinSegments(parts:List<String>)=parts.filter{it.isNotBlank()}.joinToString("\n")
}
