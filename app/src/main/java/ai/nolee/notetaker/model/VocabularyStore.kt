package ai.nolee.notetaker.model

import android.content.Context

/**
 * Names that speech-to-text reliably mishears, and the device's own label.
 *
 * Why this is data rather than a constant in the prompt: the summary is what retrieval searches,
 * so a name the transcriber mangles is a name the wearer cannot find later. One real session
 * about Nolee came back as "No lie" six times against two correct spellings. That will happen to
 * every new product, company or place name, and hardcoding each one means a rebuild.
 *
 * Three sources feed the vocabulary, cheapest first:
 *  - [terms], edited in Settings, for products and places nothing else knows about;
 *  - the owner's name and every confirmed person, which the app already tracks and which are
 *    exactly the proper nouns that get misheard;
 *  - nothing else. Correcting the transcript itself needs ASR hotwords, which live in
 *    Volcengine's self-learning console rather than here.
 */
object VocabularyStore {
    private const val PREFS="nolee_notetaker_preferences"
    private const val KEY_TERMS="vocabulary_terms"
    private const val KEY_DEVICE="device_name"

    /**
     * Just the correct spellings, one per line - deliberately the same shape as a Doubao hotword
     * table, so one list of names serves both jobs: the table biases the transcriber, this list
     * fixes the summary when the table loses. Listing the wrong variants as well was noise; the
     * model can recognise a mangled name without being told every way it can be mangled.
     */
    val DEFAULT_TERMS=emptyList<String>()

    private fun prefs(context:Context)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)

    fun terms(context:Context):List<String>{
        val raw=prefs(context).getString(KEY_TERMS,null)?:return DEFAULT_TERMS
        // Entries were once `Name - misheard as "..."`. Keep only the name, so a list saved
        // before the format changed reads the same as one saved after it.
        return raw.split("\n").map{it.substringBefore(" - ").trim()}
            .filter{it.isNotBlank()}.distinct()
    }

    fun setTerms(context:Context,raw:String){
        prefs(context).edit().putString(KEY_TERMS,raw.trim()).apply()
    }

    fun termsText(context:Context)=terms(context).joinToString("\n")

    /** What lands in a session's frontmatter. Blank until the wearer names this watch. */
    fun deviceName(context:Context):String=
        prefs(context).getString(KEY_DEVICE,"").orEmpty().trim()

    fun setDeviceName(context:Context,name:String){
        prefs(context).edit().putString(KEY_DEVICE,name.trim()).apply()
    }

    /**
     * The vocabulary clause for the summariser, or blank when there is nothing to correct.
     * People are folded in automatically so naming someone in the registry also teaches the
     * transcriber's corrector who they are.
     */
    fun rule(context:Context):String{
        val people=(listOf(OwnerProfileStore.load(context).name)+
            RuntimeState.voicePeople.value.filter{it.status==VoicePersonStore.CONFIRMED}.map{it.label})
            .map{it.trim()}.filter{it.length>1}.distinct()
        val entries=terms(context)+people.map{"$it - a person the wearer knows"}
        if(entries.isEmpty())return ""
        return buildString{
            append("Speech-to-text frequently mishears the names below. Spell them this way in every field you generate, however the transcript spells them:\n")
            entries.forEach{append("- ").append(it).append("\n")}
            append("Correct a name only where the context is plainly that person or product, never when the same sound is an ordinary word or a different name. Leave the transcript itself exactly as transcribed.")
        }
    }
}
