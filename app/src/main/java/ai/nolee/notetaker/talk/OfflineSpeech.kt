package ai.nolee.notetaker.talk

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

/** Only use an installed offline voice. A missing voice leaves the text answer intact. */
internal suspend fun offlineSpeech(context:Context, answer:String, target:File):File? {
    val ready = CompletableDeferred<Int>()
    val done = CompletableDeferred<Boolean>()
    val engine = TextToSpeech(context) { ready.complete(it) }
    try {
        return withTimeoutOrNull(15000L) {
            if(ready.await()!=TextToSpeech.SUCCESS) return@withTimeoutOrNull null
            val chinese = answer.any { it in '\u4e00'..'\u9fff' }
            val locale = if(chinese) Locale.SIMPLIFIED_CHINESE else Locale.US
            val voice = engine.voices.orEmpty().filter {
                it.locale.language==locale.language && !it.isNetworkConnectionRequired &&
                    "notInstalled" !in it.features.orEmpty()
            }.maxByOrNull { it.quality + if(it.locale==locale) 1000 else 0 }
            if(voice==null || engine.setVoice(voice)!=TextToSpeech.SUCCESS) {
                AppDiagnostics.event("talk","offline_voice_unavailable",mapOf("language" to locale.language))
                return@withTimeoutOrNull null
            }
            engine.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(id:String?) {}
                override fun onDone(id:String?) { done.complete(true) }
                @Deprecated("Android TTS callback")
                override fun onError(id:String?) { done.complete(false) }
            })
            val text = answer.take(TextToSpeech.getMaxSpeechInputLength())
            if(engine.synthesizeToFile(text,Bundle(),target,"reply")!=TextToSpeech.SUCCESS) return@withTimeoutOrNull null
            if(done.await() && target.length()>44) target else null
        }
    } finally {
        engine.stop()
        engine.shutdown()
    }
}
