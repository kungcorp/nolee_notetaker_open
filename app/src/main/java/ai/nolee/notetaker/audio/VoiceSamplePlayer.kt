package ai.nolee.notetaker.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

object VoiceSamplePlayer{
    private var player:MediaPlayer?=null
    fun play(context:Context,path:String){
        player?.release();player=MediaPlayer().apply{
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            setDataSource(path);prepare();setOnCompletionListener{it.release();if(player===it)player=null};start()
        }
    }
}
