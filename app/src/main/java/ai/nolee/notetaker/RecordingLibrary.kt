package ai.nolee.notetaker

import android.media.MediaPlayer
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.nolee.notetaker.model.SessionFolders
import kotlinx.coroutines.*
import java.io.File

private data class Entry(val id:String, val title:String?, val folder:String, val body:List<String>)

private fun readEntry(root:File, id:String, full:Boolean):Entry {
    val file = File(root,"sessions/$id.md")
    val lines = runCatching {
        file.useLines { if(full) it.toList() else it.take(40).toList() }
    }.getOrDefault(emptyList())
    val start = lines.indexOfFirst { it.startsWith("# ") }
    val title = lines.getOrNull(start)?.removePrefix("# ")
    val folder = if(start<0) "Local" else SessionFolders.label(SessionFolders.parse(lines.joinToString("\n")))
    return Entry(id,title,folder,if(full && start>=0) lines.drop(start+1).filter { it.isNotBlank() } else emptyList())
}

private fun String.replaceRangeIfTime() = if(length==16) replaceRange(13,14,":") else this

@Composable
internal fun RecordingLibrary(selected:String?, open:(String)->Unit) {
    val root = LocalContext.current.filesDir
    val rows by produceState<List<Entry>?>(null,selected) {
        value = null
        var previous = emptyList<Pair<String,Long>>()
        while(true) {
            withContext(Dispatchers.IO) {
                val ids = if(selected!=null) listOf(selected) else File(root,"audio").listFiles().orEmpty()
                    .filter { File(it,".ready").exists() }.map { it.name }.sortedDescending()
                val stamp = ids.map { it to File(root,"sessions/$it.md").lastModified() }
                if(stamp!=previous || value==null) {
                    value = ids.map { readEntry(root,it,selected!=null) }
                    previous = stamp
                }
            }
            delay(3000)
        }
    }
    val entries = rows ?: return
    val language = LocalLanguage.current
    fun Entry.displayTitle() = title ?: language.label("Recording") + " " + id.take(16).replace("T"," ").replaceRangeIfTime()
    if(selected==null) {
        if(entries.isEmpty()) Text(ui("No recordings yet"),color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=10.sp)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(entries,key={it.id}) { entry ->
                NavButton(entry.displayTitle(),entry.id.take(16).replace("T"," ").replaceRangeIfTime()+" / "+ui(entry.folder),recording=true){open(entry.id)}
            }
        }
    } else {
        val entry = entries.singleOrNull()?.takeIf { it.id==selected } ?: return
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(entry.displayTitle(),color=MaterialTheme.colorScheme.onBackground,fontSize=12.sp,fontWeight=FontWeight.Bold,lineHeight=15.sp,maxLines=3,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            AudioControl(File(root,"audio/$selected"))
            LazyColumn(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                items(entry.body) { line ->
                    val heading = line.startsWith("## ")
                    Text(if(heading) ui(line.drop(3)).uppercase() else line,
                        modifier=Modifier.padding(top=if(heading) 6.dp else 0.dp),
                        color=if(heading) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily=if(heading) FontFamily.Monospace else FontFamily.Default,
                        fontWeight=if(heading) FontWeight.Bold else FontWeight.Normal,
                        fontSize=10.sp,lineHeight=14.sp)
                }
            }
        }
    }
}

@Composable
private fun AudioControl(folder:File) {
    var player by remember(folder) { mutableStateOf<MediaPlayer?>(null) }
    var error by remember(folder) { mutableStateOf(false) }
    fun stop() {
        player?.release()
        player=null
    }
    DisposableEffect(folder) { onDispose { stop() } }
    fun play(files:List<File>, index:Int) {
        stop()
        val segment = files.getOrNull(index) ?: return
        runCatching {
            val audio = MediaPlayer()
            player=audio
            audio.setOnCompletionListener { if(player===it) play(files,index+1) }
            audio.setOnErrorListener { p,_,_ -> if(player===p){stop();error=true}; true }
            audio.setDataSource(segment.absolutePath)
            audio.setOnPreparedListener { if(player===it) it.start() }
            audio.prepareAsync()
        }.onFailure { stop();error=true }
    }
    Text(ui(if(player!=null) "■  STOP" else "▶  PLAY AUDIO"),
        modifier=Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .border(1.dp,MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(4.dp)).clickable {
                if(player!=null) stop() else {
                    val files = folder.listFiles().orEmpty().filter { it.extension=="opus" }.sortedBy { it.name }
                    error=files.isEmpty()
                    play(files,0)
                }
            }.padding(12.dp),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=10.sp)
    if(error) Text(ui("Audio unavailable"),color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=9.sp)
}
