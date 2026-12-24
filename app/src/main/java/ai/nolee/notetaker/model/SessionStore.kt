package ai.nolee.notetaker.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object SessionStore {
    suspend fun load(context:Context)=withContext(Dispatchers.IO){
        val dir=File(context.filesDir,"sessions")
        val items=dir.listFiles{f->f.extension=="md"&&!f.name.startsWith("daily-")}?.sortedByDescending{it.name}?.map{file->
            val text=file.readText();val title=Regex("(?m)^# (.+)$").find(text)?.groupValues?.get(1)?:file.nameWithoutExtension
            val summary=Regex("(?s)## Summary\\s+(.+?)(?:\\n##|$)").find(text)?.groupValues?.get(1)?.trim().orEmpty()
            SessionItem(file.nameWithoutExtension,title,summary,file.absolutePath,false,SessionFolders.parse(text))
        }.orEmpty();RuntimeState.sessions.value=items
    }
}
