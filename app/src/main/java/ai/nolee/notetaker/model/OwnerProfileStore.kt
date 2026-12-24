package ai.nolee.notetaker.model

import android.content.Context

data class OwnerProfile(val name:String,val samples:Int,val voicePrintId:String="")

object OwnerProfileStore {
    private const val PREFS="owner_voice"

    /**
     * The owner's Tencent voiceprint is nicknamed "nolee_owner|<name>". The prefix identifies
     * the wearer; the suffix carries the display name, which otherwise lives only in local
     * prefs and would be lost on a reinstall or factory reset. Tencent caps a nick at 32 chars.
     */
    const val NICK_PREFIX="nolee_owner"
    private const val NICK_MAX=32

    fun nick(name:String):String=(NICK_PREFIX+"|"+name.trim()).take(NICK_MAX)
    fun isOwnerNick(nick:String):Boolean=nick.trim().startsWith(NICK_PREFIX)
    fun nameFromNick(nick:String):String=nick.trim().substringAfter("|","").trim()

    /** Re-establish a known enrolment without re-recording it. */
    fun restore(context:Context,name:String,voicePrintId:String,samples:Int):OwnerProfile{
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putString("name",name).putInt("samples",samples).putString("voice_print_id",voicePrintId).apply()
        return OwnerProfile(name,samples,voicePrintId)
    }
    fun load(context:Context):OwnerProfile{
        val p=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        return OwnerProfile(p.getString("name","").orEmpty(),p.getInt("samples",0),p.getString("voice_print_id","").orEmpty())
    }
    fun recordSample(context:Context,name:String,voicePrintId:String):OwnerProfile{
        val current=load(context);val updated=OwnerProfile(name,current.samples+1,voicePrintId)
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString("name",name).putInt("samples",updated.samples).putString("voice_print_id",voicePrintId).apply()
        return updated
    }
}
