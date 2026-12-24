package ai.nolee.notetaker.model

/**
 * Where a session is filed in the memory vault. The summariser classifies every session into
 * one of these so retrieval can narrow by subtree instead of searching all of it.
 *
 * INBOX is not a classification the model may choose - it is the fallback for a response we
 * could not read, so a mislabelled session is never silently buried in AMBIENT.
 */
object SessionFolders {
    const val WORK="work"
    const val PERSONAL="personal"
    const val AMBIENT="ambient"
    const val INBOX="inbox"

    val CLASSIFIABLE=listOf(WORK,PERSONAL,AMBIENT)
    val ALL=CLASSIFIABLE+INBOX

    /** Model output -> a folder we are willing to write. Anything unrecognised lands in INBOX. */
    fun normalize(raw:String?):String{
        val value=raw?.trim()?.lowercase().orEmpty()
        return if(value in CLASSIFIABLE) value else INBOX
    }

    /** Read the folder back out of a session markdown file's frontmatter. */
    fun parse(markdown:String):String=
        normalize(Regex("(?m)^folder:\\s*\"?([A-Za-z]+)\"?\\s*$").find(markdown)?.groupValues?.get(1))

    fun label(folder:String):String=when(folder){
        WORK->"Work";PERSONAL->"Personal";AMBIENT->"Ambient";else->"Unsorted"
    }
}
