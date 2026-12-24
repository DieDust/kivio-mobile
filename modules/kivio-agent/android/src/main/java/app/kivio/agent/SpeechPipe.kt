package app.kivio.agent

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Worker-only consumer. Network callbacks never touch the microphone, the audio track or views. */
internal class SpeechPipe(private val profile:VoiceSpec, private val transport:OkHttpClient=http,
  private val quietMs:Long=WakeTiming.quiet):Closeable{
  companion object {
    private val http=OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS).readTimeout(18,TimeUnit.SECONDS)
      .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
  }
  private val clip=if(profile.transcribeClip)okio.Buffer() else null
  private val frames=ArrayBlockingQueue<ByteArray>(192)
  private val buffered=AtomicInteger()
  @Volatile private var socket:WebSocket?=null
  @Volatile private var call:Call?=null
  @Volatile private var closed=false
  private val session=UUID.randomUUID().toString()

  private fun socket(){
    check(!closed)
    val ws=transport.newWebSocket(profile.request(quietMs).build(),object:WebSocketListener(){
      private fun receive(bytes:ByteArray){
        if(closed)return
        if(bytes.size>SpeechWire.MAX_PACKET || buffered.addAndGet(bytes.size)>8*1024*1024 || !frames.offer(bytes))close()
      }
      override fun onOpen(webSocket:WebSocket,response:Response){receive(byteArrayOf(1))}
      override fun onMessage(webSocket:WebSocket,text:String)=receive(text.toByteArray())
      override fun onMessage(webSocket:WebSocket,bytes:ByteString)=receive(bytes.toByteArray())
      override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){receive(byteArrayOf())}
      override fun onClosing(webSocket:WebSocket,code:Int,reason:String){receive(byteArrayOf())}
    })
    socket=ws
    if(closed){ws.cancel();throw IOException()}
    check(next(12000).contentEquals(byteArrayOf(1)))
  }
  private fun next(ms:Long=16000):ByteArray{
    check(!closed)
    val data=frames.poll(ms,TimeUnit.MILLISECONDS)?:throw IOException()
    buffered.addAndGet(-data.size)
    check(data.isNotEmpty() && !closed)
    return data
  }
  private fun send(data:ByteArray){
    val ws=checkNotNull(socket)
    check(!closed && ws.queueSize()<512000 && ws.send(data.toByteString()))
  }
  private fun send(data:JSONObject){
    val ws=checkNotNull(socket)
    check(!closed && ws.queueSize()<512000 && ws.send(data.toString()))
  }
  private fun configure(){
    send(profile.startSession(quietMs))
    repeat(8){
      when(JSONObject(String(next())).optString("type")){
        "session.updated","transcription_session.updated"->return
        "error"->throw IOException()
      }
    }
    throw IOException()
  }
  fun begin(){
    check(!closed)
    if(clip!=null)return
    socket()
    when(profile.id){
      "doubao"->send(SpeechWire.config())
      "deepgram"->Unit
      else->configure()
    }
  }
  fun append(pcm:ByteArray){
    if(clip!=null){
      check(!closed && clip.size+pcm.size<=profile.rate*2*31)
      clip.write(pcm)
      return
    }
    when(profile.id){
      "doubao"->send(SpeechWire.recognition(pcm))
      "deepgram"->send(pcm)
      else->send(event("input_audio_buffer.append").put("audio",Base64.getEncoder().encodeToString(pcm)))
    }
  }
  private fun transcribe(audio:okio.Buffer){
    check(!closed && audio.size>0 && audio.size%2L==0L)
    val n=audio.size.toInt()
    val wav=okio.Buffer().writeUtf8("RIFF").writeIntLe(n+36).writeUtf8("WAVEfmt ")
      .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(profile.rate)
      .writeIntLe(profile.rate*2).writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(n)
    wav.writeAll(audio)
    val content=payload("model" to profile.model,"input_audio" to payload(
      "format" to "wav","data" to wav.readByteString().base64()))
    val body=content.toString().toRequestBody("application/json".toMediaType())
    val request=transport.newCall(profile.request().post(body).build())
    call=request
    if(closed)request.cancel()
    request.execute().use{response->
      check(response.isSuccessful && !closed)
      val source=checkNotNull(response.body).source()
      check(!source.request(256*1024L))
      val text=JSONObject(source.readUtf8()).getString("text")
      check(!closed && text.length<=8000)
      val complete=payload("type" to "conversation.item.input_audio_transcription.completed","transcript" to text)
        .toString().toByteArray()
      buffered.addAndGet(complete.size)
      check(frames.offer(complete))
    }
  }
  fun finishInput(){
    if(clip!=null)return transcribe(clip)
    when(profile.id){
      "doubao"->send(SpeechWire.recognition(byteArrayOf(),last=true))
      "deepgram"->send(payload("type" to "Finalize"))
      "qwen"->send(event("session.finish"))
      else->send(event("input_audio_buffer.commit"))
    }
  }
  fun drain(result:Transcript,wait:Boolean=false){
    check(!closed)
    if(!wait && frames.isEmpty())return
    do {
      val message=next(if(wait)5000 else 150)
      if(profile.id=="doubao"){
        val packet=SpeechWire.read(message)
        result.update(JSONObject(String(packet.body)),packet.last)
      } else {
        val json=JSONObject(String(message))
        if(json.optString("type")=="session.finished" && !result.done)throw IOException()
        result.update(json)
      }
    }while(!result.done && frames.isNotEmpty())
  }
  fun synthesize(text:String,play:(ByteArray)->Unit){
    when(profile.id){
      "doubao"->doubao(text,play)
      "qwen"->qwen(text,play)
      else->post(text,play)
    }
  }
  private fun qwen(text:String,play:(ByteArray)->Unit){
    socket()
    configure()
    chunks(text).forEach{send(event("input_text_buffer.append").put("text",it))}
    send(event("session.finish"))
    while(true){
      val data=JSONObject(String(next()))
      when(data.optString("type")){
        "response.audio.delta"->play(Base64.getDecoder().decode(data.getString("delta")))
        "session.finished"->return
        "error"->throw IOException()
      }
    }
  }
  private fun chunks(text:String):List<String>{
    val parts=mutableListOf<String>()
    var start=0
    while(start<text.length){
      var end=minOf(text.length,start+180)
      if(text[end-1].isHighSurrogate() && end<text.length)end--
      parts.add(text.substring(start,end))
      start=end
    }
    return parts
  }
  private fun doubao(text:String,play:(ByteArray)->Unit){
    socket()
    fun sendEvent(id:Int,value:String?=null){
      val params=payload("speaker" to profile.voice,"audio_params" to payload("format" to "pcm","sample_rate" to profile.rate))
      if(value!=null)params.put("text",value)
      val data=payload("event" to id,"namespace" to "BidirectionalTTS","user" to payload("uid" to session),"req_params" to params)
      send(SpeechWire.speech(id,session,data))
    }
    send(SpeechWire.speech(1))
    var started=false
    while(true){
      val frame=SpeechWire.read(next())
      when(frame.event){
        50->sendEvent(100)
        150->{
          check(!started)
          started=true
          chunks(text).forEach{sendEvent(200,it)}
          send(SpeechWire.speech(102,session))
        }
        352->if(frame.audio)play(frame.body)
        152->{send(SpeechWire.speech(2));return}
        51,52,153->throw IOException()
      }
    }
  }

  private fun post(text:String,play:(ByteArray)->Unit){
    val body=profile.speech(text).toString().toRequestBody("application/json".toMediaType())
    val request=transport.newCall(profile.request().post(body).build())
    call=request
    if(closed)request.cancel()
    request.execute().use{result->
      check(result.isSuccessful)
      val source=checkNotNull(result.body).source()
      val type=result.header("Content-Type").orEmpty().lowercase()
      if(profile.id=="minimax"){
        check("event-stream" in type)
        while(!closed && !source.exhausted()){
          val line=source.readUtf8LineStrict(SpeechWire.MAX_PACKET.toLong())
          SpeechWire.mini(line)?.let(play)
        }
      }else{
        check(type.startsWith("audio/pcm") || type.startsWith("audio/raw") || type.startsWith("audio/l16") ||
          type.startsWith("application/octet-stream") || type.startsWith("audio/linear16"))
        val data=ByteArray(8192)
        while(!closed){
          val n=source.read(data)
          if(n<0)break
          if(n>0)play(data.copyOf(n))
        }
      }
    }
  }
  override fun close(){
    closed=true
    call?.cancel()
    socket?.cancel()
    frames.clear()
    frames.offer(byteArrayOf())
  }
}
