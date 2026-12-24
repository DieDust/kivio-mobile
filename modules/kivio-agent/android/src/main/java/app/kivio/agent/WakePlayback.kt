package app.kivio.agent

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** The visible assistant owns a single, interruptible voice. No failover
 * to another cloud service or persistent queue of things to read. */
internal class WakePlayback(private val context:Context,private val ended:(Boolean)->Unit){
  private val main=Handler(Looper.getMainLooper())
  private val profile=VoiceOptions.selected(context,true)
  private var remote:StreamingVoice?=null
  private var system:TextToSpeech?=null
  private var initialized=false
  private var pending=""
  private var ticket=0L
  private var disposed=false
  var speaking=false
    private set

  fun prepare(){
    if(disposed || profile.isNotEmpty() || system!=null)return
    runCatching{
      system=TextToSpeech(context.applicationContext){status->
        main.post{
          val engine=system?:return@post
          if(disposed)return@post
          if(status!=TextToSpeech.SUCCESS){
            engine.shutdown()
            system=null
            finish(ticket,false)
            return@post
          }
          initialized=true
          engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
          engine.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
            override fun onStart(utteranceId:String?)=Unit
            override fun onDone(utteranceId:String?)=complete(utteranceId,true)
            @Deprecated("Legacy TTS callback")
            override fun onError(utteranceId:String?)=complete(utteranceId,false)
            override fun onError(utteranceId:String?,errorCode:Int)=complete(utteranceId,false)
            private fun complete(id:String?,ok:Boolean){
              val version=id?.toLongOrNull()?:return
              main.post{finish(version,ok)}
            }
          })
          if(speaking)read(engine)
        }
      }
    }.onFailure{system=null}
  }
  private fun read(engine:TextToSpeech){
    val text=pending
    pending=""
    if(text.isBlank())return finish(ticket,false)
    runCatching {
      val locales=context.resources.configuration.locales
      val preferences=buildList {
        speechTag(preferredSpeech(context))?.let{add(Locale.forLanguageTag(it))}
        for(i in 0 until locales.size())add(locales[i])
        if(isEmpty())add(Locale.getDefault())
      }
      val selected=PlaybackLocales.ranked(text,preferences).firstOrNull{
        engine.isLanguageAvailable(it)>=TextToSpeech.LANG_AVAILABLE &&
          engine.setLanguage(it)>=TextToSpeech.LANG_AVAILABLE
      }
      if(selected==null)return finish(ticket,false)
      engine.speak(text,TextToSpeech.QUEUE_FLUSH,null,ticket.toString())
    }.onFailure{finish(ticket,false)}.onSuccess{if(it!=TextToSpeech.SUCCESS)finish(ticket,false)}
  }

  fun say(text:String){
    if(disposed || text.isBlank())return
    interrupt()
    val turn=ticket
    speaking=true
    main.postDelayed({if(speaking && ticket==turn){interrupt();ended(false)}},34_000)
    if(profile!=VoiceOptions.selected(context,true))return finish(turn,false)
    if(profile.isNotEmpty()){
      val voice=StreamingVoice(context)
      remote=voice
      voice.speak(text){ok->if(remote===voice)finish(turn,ok)}
      return
    }
    pending=text
    prepare()
    val local=system?:return finish(turn,false)
    if(initialized)read(local)
  }
  private fun finish(version:Long,ok:Boolean){
    if(disposed || !speaking || version!=ticket)return
    speaking=false
    pending=""
    remote=null
    ended(ok)
  }
  fun interrupt(){
    ticket++
    speaking=false
    pending=""
    remote?.cancel()
    remote=null
    if(initialized)runCatching{system?.stop()}
  }
  fun release(){
    disposed=true
    interrupt()
    main.removeCallbacksAndMessages(null)
    runCatching{system?.shutdown()}
    system=null
    initialized=false
  }
}
