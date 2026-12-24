package app.kivio.agent

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONObject

/** Volcengine v3 length-prefixed packets, network byte order. */
internal object SpeechWire {
  const val MAX_PACKET=2*1024*1024
  data class Frame(val event:Int,val audio:Boolean,val last:Boolean,val body:ByteArray)

  fun recognition(data:ByteArray,config:Boolean=false,last:Boolean=false):ByteArray{
    val compressed=ByteArrayOutputStream().also{GZIPOutputStream(it).use{gz->gz.write(data)}}.toByteArray()
    val header=when {config->0x11101100;last->0x11220100;else->0x11200100}
    return ByteBuffer.allocate(8+compressed.size).putInt(header).putInt(compressed.size).put(compressed).array()
  }
  fun config():ByteArray{
    val data=payload("user" to payload("uid" to java.util.UUID.randomUUID().toString()),
      "audio" to payload("rate" to 16000,"format" to "pcm","codec" to "raw","bits" to 16,"channel" to 1),
      "request" to payload("model_name" to "bigmodel","result_type" to "full","enable_nonstream" to true,
        "show_utterances" to true,"end_window_size" to 750,"enable_itn" to true,"enable_punc" to true))
    return recognition(data.toString().toByteArray(),config=true)
  }

  fun speech(code:Int,sid:String?=null,body:JSONObject=JSONObject()):ByteArray{
    val buf=ByteArrayOutputStream()
    DataOutputStream(buf).use { stream->
      fun field(bytes:ByteArray){stream.writeInt(bytes.size);stream.write(bytes)}
      stream.writeInt(0x11141000)
      stream.writeInt(code)
      if(sid!=null)field(sid.toByteArray())
      field(body.toString().toByteArray())
    }
    return buf.toByteArray()
  }

  fun read(data:ByteArray):Frame{
    require(data.size in 8..MAX_PACKET)
    val input=ByteBuffer.wrap(data)
    val version=input.get().toInt() and 255
    val kind=input.get().toInt() and 255
    val compression=input.get().toInt() and 15
    val offset=(version and 15)*4
    require(version shr 4==1 && offset in 4..data.size-4 && compression<=1)
    val type=kind shr 4
    require(type==9 || type==11)
    input.position(offset)
    fun field():ByteArray{
      require(input.remaining()>=4)
      val length=input.int
      require(length in 0..input.remaining())
      return ByteArray(length).also{input.get(it)}
    }
    if(kind and 1!=0)input.int
    val code=if(kind and 4==0)0 else input.int.also{field()}
    val bytes=field()
    val body=if(compression==0)bytes else GZIPInputStream(bytes.inputStream()).use{gz->
      val result=ByteArrayOutputStream()
      val part=ByteArray(8192)
      while(true){
        val n=gz.read(part)
        if(n<0)break
        require(result.size()+n<=MAX_PACKET)
        result.write(part,0,n)
      }
      result.toByteArray()
    }
    return Frame(code,type==11,kind and 2!=0,body)
  }
  fun mini(data:String):ByteArray?{
    if(!data.startsWith("data:"))return null
    val line=data.removePrefix("data:").trim()
    if(line.isEmpty() || line=="[DONE]")return null
    val packet=JSONObject(line)
    check((packet.optJSONObject("base_resp")?.optInt("status_code")?:0)==0)
    val audio=packet.optJSONObject("data")?:return null
    if(audio.optInt("status")==2)return null // Some gateways repeat all earlier samples at end.
    val hex=audio.optString("audio")
    require(hex.length%2==0 && hex.length<=MAX_PACKET)
    return ByteArray(hex.length/2){i->(hex[2*i].digitToInt(16)*16+hex[2*i+1].digitToInt(16)).toByte()}
  }
}

/** Full snapshots (Qwen, Doubao) replace the partial. OpenAI sends incremental deltas. */
internal class Transcript {
  private var committed=""
  var preview=""
    private set
  var done=false
    private set
  fun update(p:JSONObject,last:Boolean=false){
    if(done)return
    when(p.optString("type")){
      "conversation.item.input_audio_transcription.text"->preview=p.optString("text")+p.optString("stash")
      "conversation.item.input_audio_transcription.delta"->preview+=p.optString("delta")
      "conversation.item.input_audio_transcription.completed"->{preview=p.optString("transcript");done=true}
      "error","conversation.item.input_audio_transcription.failed"->error("Transcription failed")
      "Results"->{
        val text=p.optJSONObject("channel")?.optJSONArray("alternatives")?.optJSONObject(0)?.optString("transcript").orEmpty()
        preview=(committed+" "+text).trim()
        if(p.optBoolean("is_final"))committed=preview
        done=(p.optBoolean("speech_final") || p.optBoolean("from_finalize")) && preview.isNotBlank()
      }
      ""->{
        val result=p.optJSONObject("result")
        if(result!=null)preview=result.optString("text",preview)
        val phrases=result?.optJSONArray("utterances")
        done=last || (phrases!=null && phrases.optJSONObject(phrases.length()-1)?.optBoolean("definite")==true)
      }
    }
    require(preview.length<=8000)
  }
}
