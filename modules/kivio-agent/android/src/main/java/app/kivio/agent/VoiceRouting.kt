package app.kivio.agent

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import org.json.JSONObject
import java.net.URI

/** A saved link contains the service id and pinned endpoint, never a copy of the credential. */
internal class SpeechSource(val id:String,val name:String,val endpoint:String,val key:String,val models:List<String>) {
  val base get()=endpoint.removeSuffix(completionPath)
  fun transport(out:Boolean):VoiceSpec {
    val host=URI(base).host.orEmpty().lowercase()
    val protocol=when {
      host in setOf("dashscope.aliyuncs.com","dashscope-intl.aliyuncs.com","dashscope-us.aliyuncs.com") &&
        base.endsWith("/compatible-mode/v1")->"qwen"
      host=="api.deepgram.com"->"deepgram"
      host=="openspeech.bytedance.com"->"doubao"
      out && host in setOf("api.minimaxi.com","api.minimax.io")->"minimax"
      else->"openai"
    }
    val url=if(protocol=="qwen") base.removeSuffix("/compatible-mode/v1") else base
    return VoiceSpec.presets(out).first{it.id==protocol}.copy(base=url,service=id)
  }
  fun resolve(p:VoiceSpec):VoiceSpec {
    val transport=transport(p.out)
    require(id==p.service && id.isNotBlank() && transport.id==p.id && transport.base==p.base)
    return p.copy(secret=key)
  }
  companion object {
    fun list(profiles:JSONObject)=profiles.keys().asSequence().map{profiles.getJSONObject(it)}
      .groupBy{it.optString("service",it.getString("id"))}.mapNotNull{(id,group)->
        val p=group.first()
        val url=p.getString("endpoint")
        val key=p.getString("key")
        if(id.isBlank() || completionEndpoint(url)!=url || group.any{it.getString("endpoint")!=url || it.getString("key")!=key})return@mapNotNull null
        SpeechSource(id,p.optString("name").ifBlank{URI(url).host},url,key,group.map{it.getString("model")}.filter{it.isNotBlank()}.distinct())
      }
  }
}

internal fun speechModels(ids:List<String>,out:Boolean,file:Boolean=false) = VoiceCatalog.options(ids,out,file)

internal fun speechEngine(c:Context)=if(VoiceOptions.selected(c,false).isNotBlank())VoicePolicy.Engine.STREAM
  else VoicePolicy.engine(VoicePolicy.local(c),VoicePolicy.system(c),
    c.getSharedPreferences("kivio-device",0).getString("voiceSystem","0")=="1")

internal fun preferredSpeech(c:Context)=c.getSharedPreferences("kivio-device",0).getString("speechLanguage",null)

internal fun speechTag(tag:String?):String? {
  if(tag.isNullOrBlank() || tag.length>64)return null
  return runCatching{java.util.Locale.Builder().setLanguageTag(tag).build()}
    .getOrNull()?.takeIf{it.language.isNotBlank()}?.toLanguageTag()
}

internal fun listenIntent(local:Boolean, explicit:String?=null,live:Boolean=false)=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
  putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
  // Omitting EXTRA_LANGUAGE selects the device locale. Do not narrow the
  // recognizer's installed languages to a hard-coded list.
  val fixed=speechTag(explicit)
  if(fixed!=null)putExtra(RecognizerIntent.EXTRA_LANGUAGE,fixed)
  if(Build.VERSION.SDK_INT>=34 && fixed==null){
    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION,true)
    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
  }
  putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,WakeTiming.endpoint(live))
  putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,WakeTiming.endpoint(live))
  putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
  putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,local)
}
