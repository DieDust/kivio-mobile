package app.kivio.agent

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID

internal fun payload(vararg values:Pair<String,Any?>)=JSONObject().apply{for((k,v) in values)put(k,v)}
internal fun event(name:String)=payload("type" to name,"event_id" to UUID.randomUUID().toString())

internal data class VoiceSpec(val id:String,val name:String,val out:Boolean,val base:String,
  val model:String,val voice:String="",val appId:String="",val secret:String="",val language:String="",val service:String="") {
  override fun toString()=id+if(out)" output" else " input"
  val transcribeClip get()=!out && id=="openai" && base==routerBase
  val rate get()=if(out || (id=="openai" && !transcribeClip))24000 else 16000
  val transport get()=when{
    transcribeClip -> "停顿后转写"
    !out || id=="qwen" || id=="doubao" -> "WebSocket"
    id=="minimax" -> "SSE"
    else -> "PCM 流"
  }
  fun validate(){
    val url=base.toHttpUrl()
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query==null && url.fragment==null)
    require(secret.isNotBlank() && secret.all{it.code in 33..126} && appId.all{it.code in 33..126})
    require(modelIdValid(model) && !VoiceCatalog.blocked(model,out,transcribeClip))
    if(out && id!="deepgram")require(voice.isNotBlank() && voice.length<=150)
  }

  fun request(quietMs:Long=WakeTiming.quiet):Request.Builder{
    validate()
    val url=base.toHttpUrl().newBuilder()
    val result=Request.Builder()
    when(id){
      "qwen"->url.addPathSegments("api-ws/v1/realtime").addQueryParameter("model",model)
      "openai"->when{
        out->url.addPathSegments("audio/speech")
        transcribeClip->url.addPathSegments("audio/transcriptions")
        else->url.addPathSegment("realtime").addQueryParameter("intent","transcription")
      }
      "doubao"->url.addPathSegments(if(out)"api/v3/tts/bidirection" else "api/v3/sauc/bigmodel_async")
      "deepgram"->{
        url.addPathSegment(if(out)"speak" else "listen").addQueryParameter("model",model)
          .addQueryParameter("encoding","linear16").addQueryParameter("sample_rate",rate.toString())
        if(out)url.addQueryParameter("container","none") else url.addQueryParameter("interim_results","true")
          .addQueryParameter("endpointing",quietMs.toString()).addQueryParameter("language",language.ifBlank{"multi"})
      }
      "minimax"->url.addPathSegment("t2a_v2")
      else->error("Unknown voice transport")
    }
    when(id){
      "doubao"->{
        if(appId.isBlank())result.header("X-Api-Key",secret)
        else result.header("X-Api-App-Key",appId).header("X-Api-Access-Key",secret)
        result.header("X-Api-Resource-Id",model).header("X-Api-Connect-Id",UUID.randomUUID().toString())
          .header("X-Api-Request-Id",UUID.randomUUID().toString())
      }
      "deepgram"->result.header("Authorization","Token $secret")
      else->result.header("Authorization","Bearer $secret")
    }
    return result.url(url.build())
  }
  fun startSession(quietMs:Long=WakeTiming.quiet):JSONObject{
    val vad=payload("type" to "server_vad","silence_duration_ms" to quietMs,"threshold" to 0.35)
    val config=when {
      out->payload("mode" to "server_commit","voice" to voice,"response_format" to "pcm",
        "language_type" to "Auto","sample_rate" to rate)
      id=="openai"->payload("type" to "transcription","audio" to payload("input" to payload(
        "format" to payload("type" to "audio/pcm","rate" to rate),
        "transcription" to payload("model" to model,"language" to language.ifBlank{null}),
        "turn_detection" to if(manualEndpoint)JSONObject.NULL else vad)))
      else->payload("input_audio_format" to "pcm","sample_rate" to rate,"input_audio_transcription" to payload("language" to language.ifBlank{null}),"turn_detection" to vad)
    }
    return event("session.update").put("session",config)
  }
  val manualEndpoint get()=transcribeClip || id=="openai" && ModelUse.name(model).startsWith("gpt-live-transcribe")

  fun speech(text:String)=when(id){
    "deepgram"->payload("text" to text)
    "minimax"->payload("model" to model,"text" to text,"stream" to true,
      "stream_options" to payload("exclude_aggregated_audio" to true),"voice_setting" to payload("voice_id" to voice),
      "audio_setting" to payload("format" to "pcm","channel" to 1,"sample_rate" to rate),"output_format" to "hex")
    else->payload("model" to model,"voice" to voice,"input" to text,"response_format" to "pcm")
  }
  companion object {
    fun presets(out:Boolean)=listOfNotNull(
      VoiceSpec("qwen","通义千问",out,"https://dashscope.aliyuncs.com",
        if(out)"qwen3-tts-flash-realtime" else "qwen3-asr-flash-realtime","Cherry"),
      VoiceSpec("doubao","豆包",out,"https://openspeech.bytedance.com",
        if(out)"seed-tts-2.0" else "volc.seedasr.sauc.duration","zh_female_vv_uranus_bigtts"),
      VoiceSpec("openai","OpenAI 兼容",out,"https://api.openai.com/v1",
        if(out)"gpt-4o-mini-tts" else "gpt-live-transcribe","alloy"),
      if(out)VoiceSpec("minimax","MiniMax",true,"https://api.minimaxi.com/v1","speech-2.8-hd","female-shaonv") else null,
      VoiceSpec("deepgram","Deepgram",out,"https://api.deepgram.com/v1",if(out)"aura-2-thalia-en" else "nova-3")
    )
  }
}
