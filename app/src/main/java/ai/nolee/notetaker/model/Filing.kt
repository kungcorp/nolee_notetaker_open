package ai.nolee.notetaker.model

/** Only positive identification of every speaker can establish absence. */
object Filing {
    enum class Evidence { OWNER, OTHERS, UNKNOWN }

    fun combine(parts: List<Evidence>): Evidence = when {
        Evidence.OWNER in parts -> Evidence.OWNER
        parts.isNotEmpty() && parts.all { it == Evidence.OTHERS } -> Evidence.OTHERS
        else -> Evidence.UNKNOWN
    }

    fun decide(suggestion: String, evidence: Evidence, manual: String?): String = when {
        manual in SessionFolders.CLASSIFIABLE -> requireNotNull(manual)
        evidence == Evidence.OTHERS -> SessionFolders.AMBIENT
        else -> SessionFolders.normalize(suggestion)
    }

    private val folderLine = Regex("(?m)^folder: [^\\n]*$")
    private const val marker = "\n## Transcript\n"
    private const val manualLine = "folder_source: manual"

    fun manual(note: String): String? =
        if (note.startsWith("---\n") && manualLine in note.substringBefore("\n---\n").lines())
            SessionFolders.parse(note).takeIf { it in SessionFolders.CLASSIFIABLE }
        else null

    private const val tasks = "\n## Action items\n"

    fun actions(note: String): String {
        val before = note.substringBefore(marker)
        val start = before.indexOf(tasks)
        if (start < 0) return ""
        val next = before.indexOf("\n## ", start + 1)
        return before.substring(start, if (next < 0) before.length else next)
    }

    fun change(note: String, folder: String, savedActions: String = ""): String {
        require(folder in SessionFolders.CLASSIFIABLE)
        val end = note.indexOf("\n---\n")
        require(note.startsWith("---\n") && end > 0)
        val header = note.substring(0, end)
        require(folderLine.containsMatchIn(header))
        val updated = folderLine.replaceFirst(header, "folder: \"" + folder + "\"") +
            if (manualLine in header.lines()) "" else "\n" + manualLine
        val body = note.substring(end)
        val transcript = body.indexOf(marker)
        require(transcript >= 0)
        val before = body.substring(0, transcript)
        val old = actions(body)
        val edited = when {
            folder == SessionFolders.AMBIENT && old.isNotEmpty() -> before.replaceFirst(old, "")
            folder != SessionFolders.AMBIENT && old.isEmpty() && savedActions.startsWith(tasks) -> before + savedActions
            else -> before
        }
        return updated + edited + body.substring(transcript)
    }
}
