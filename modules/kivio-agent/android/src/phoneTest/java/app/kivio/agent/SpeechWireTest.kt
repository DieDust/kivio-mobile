package app.kivio.agent

import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.TimeUnit

class SpeechWireTest {
  private fun profile(id:String,out:Boolean)=VoiceSpec.presets(out).single{it.id==id}
    .copy(secret="test-fake",base="https://voice.invalid/custom")
  @Test fun speechClipIsUploadedOnlyAfterFinishingWithCorrectAudioFormat(){
    val req=local(MockResponse().setBody("""{"text":"打开 Camera"}""")){client->
      val p=profile("openai",false).copy(base=routerBase,model="openai/whisper-1")
      val turn=Transcript()
      SpeechPipe(p,client).use{session->
        session.begin()
        session.append(pcm)
        session.drain(turn)
        assertFalse(turn.done)
        session.finishInput()
        session.drain(turn,true)
        assertTrue(turn.done)
        assertEquals("打开 Camera",turn.preview)
      }
    }
    assertEquals("/api/v1/audio/transcriptions",req.path)
    assertEquals("POST",req.method)
    val json=JSONObject(req.body.readUtf8())
    assertFalse(json.has("language"))
    assertEquals("wav",json.getJSONObject("input_audio").getString("format"))
    val bytes=Base64.getDecoder().decode(json.getJSONObject("input_audio").getString("data"))
    val header=ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    assertEquals(16000,header.getInt(24))
    assertEquals(pcm.size,header.getInt(40))
    assertArrayEquals(pcm,bytes.copyOfRange(44,bytes.size))
  }
  private val prefix="conversation.item.input_audio_transcription."
  private val pcm=ByteArray(4096){(it%127).toByte()}
  private fun local(mock:MockResponse,run:(OkHttpClient)->Unit):okhttp3.mockwebserver.RecordedRequest{
    MockWebServer().use {server->
      server.enqueue(mock)
      server.start()
      // Restrict all protocol fixtures to the in-process server.
      val client=OkHttpClient.Builder().addInterceptor {chain->
        val req=chain.request()
        check(req.url.host=="voice.invalid" || req.url.host=="openrouter.ai")
        chain.proceed(req.newBuilder().url(server.url(req.url.encodedPath+(req.url.encodedQuery?.let{"?"+it}?:""))).build())
      }.build()
      try{
        run(client)
        return checkNotNull(server.takeRequest(3,TimeUnit.SECONDS))
      }finally{
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdownNow()
      }
    }
  }
  @Test fun credentialsAndSettings(){
    for(out in listOf(true,false))for(p in VoiceSpec.presets(out)){
      val spec=profile(p.id,out)
      val request=spec.request().build()
      assertTrue(request.url.isHttps)
      assertFalse(request.url.toString().contains("test-fake"))
      assertFalse(spec.toString().contains("test-fake"))
      for(url in listOf("http://host","https://key@host","https://host/path?s=key","https://host/#key")){
        assertThrows(IllegalArgumentException::class.java){spec.copy(base=url).request()}
      }
    }
    val dou=profile("doubao",false)
    assertEquals("test-fake",dou.request().build().header("X-Api-Key"))
    val legacy=dou.copy(appId="demo").request().build()
    assertNull(legacy.header("X-Api-Key"))
    assertEquals("test-fake",legacy.header("X-Api-Access-Key"))
    assertEquals(24000,profile("openai",false).rate)
    assertEquals(16000,profile("qwen",false).rate)
    assertTrue(profile("openai",false).copy(model="gpt-live-transcribe").startSession()
      .getJSONObject("session").getJSONObject("audio").getJSONObject("input").isNull("turn_detection"))
  }
  @Test fun incrementalAndReplacementTranscripts(){
    val q=Transcript()
    q.update(event(prefix+"text").put("text","茶").put("stash","杯"))
    assertEquals("茶杯",q.preview)
    q.update(event(prefix+"text").put("text","茶壶"))
    q.update(event(prefix+"completed").put("transcript","茶壶。"))
    q.update(event(prefix+"text").put("text","late"))
    assertTrue(q.done)
    assertEquals("茶壶。",q.preview)
    val a=Transcript()
    a.update(event(prefix+"delta").put("delta","hello"))
    a.update(event(prefix+"delta").put("delta","!"))
    assertEquals("hello!",a.preview)
    assertFalse(a.done)
    assertThrows(IllegalStateException::class.java){a.update(event("error"))}
  }

  @Test fun streamDictationAcrossRealWebSocket(){
    for(id in listOf("openai","qwen")){
      val mock=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
        override fun onMessage(webSocket:WebSocket,text:String){
          val packet=JSONObject(text)
          when(packet.getString("type")){
            "session.update"->webSocket.send(event("session.updated").toString())
            "input_audio_buffer.append"->{
              if(!pcm.contentEquals(Base64.getDecoder().decode(packet.getString("audio"))))return
              webSocket.send(event(prefix+"delta").put("delta","hi").toString())
            }
            "session.finish","input_audio_buffer.commit"->webSocket.send(event(prefix+"completed").put("transcript","hi there").toString())
          }
        }
      })
      val req=local(mock){client->
        SpeechPipe(profile(id,false),client).use{pipe->
          val text=Transcript()
          pipe.begin()
          pipe.append(pcm)
          pipe.drain(text,true)
          assertEquals("hi",text.preview)
          assertFalse(text.done)
          pipe.finishInput()
          pipe.drain(text,true)
          assertTrue(text.done)
          assertEquals("hi there",text.preview)
        }
      }
      assertEquals("Bearer test-fake",req.getHeader("Authorization"))
    }
  }

  @Test fun doubaoCompressedRecognitionAndCorruptFrames(){
    val bytes=SpeechWire.recognition(payload("result" to payload("text" to "实时")).toString().toByteArray(),last=true)
    bytes[1]=0x92.toByte()
    val packet=SpeechWire.read(bytes)
    assertTrue(packet.last)
    val q=Transcript()
    q.update(JSONObject(String(packet.body)),packet.last)
    assertEquals("实时",q.preview)
    assertTrue(q.done)
    assertThrows(IllegalArgumentException::class.java){SpeechWire.read(bytes.copyOf(bytes.size-1))}
    assertThrows(IllegalArgumentException::class.java){SpeechWire.read(bytes.copyOf().apply{this[1]=0xf0.toByte()})}
    val over=SpeechWire.recognition(ByteArray(SpeechWire.MAX_PACKET+1)).apply{this[1]=0x90.toByte()}
    assertThrows(IllegalArgumentException::class.java){SpeechWire.read(over)}
  }

  @Test fun bidirectionalSpeechSession(){
    val mock=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
      override fun onMessage(webSocket:WebSocket,bytes:ByteString){
        val code=ByteBuffer.wrap(bytes.toByteArray()).getInt(4)
        val reply=when(code){1->50;100->150;200->352;102->152;else->return}
        val body=if(reply==352)pcm else byteArrayOf()
        val header=if(reply==352)0x11b40000 else 0x11941000
        webSocket.send(ByteBuffer.allocate(16+body.size).putInt(header).putInt(reply).putInt(0)
          .putInt(body.size).put(body).array().toByteString())
      }
    })
    var packets=0
    local(mock){client->
      SpeechPipe(profile("doubao",true),client).use{pipe->
        pipe.synthesize("测试".repeat(105)){audio->assertArrayEquals(pcm,audio);packets++}
      }
    }
    assertEquals(2,packets)
  }

  @Test fun pcmAndSseStreams(){
    val samples=java.io.ByteArrayOutputStream()
    local(MockResponse().setHeader("Content-Type","audio/pcm")
      .setChunkedBody(okio.Buffer().write(pcm),63)){client->
      SpeechPipe(profile("openai",true),client).use{it.synthesize("hi",samples::write)}
    }
    assertArrayEquals(pcm,samples.toByteArray())
    val line="data: "+payload("data" to payload("audio" to "00010aff","status" to 1)).toString()+"\n\n"
    samples.reset()
    local(MockResponse().setHeader("Content-Type","text/event-stream")
      .setChunkedBody(line+line.replace(":1",":2"),7)){client->
      SpeechPipe(profile("minimax",true),client).use{it.synthesize("hi",samples::write)}
    }
    assertArrayEquals(byteArrayOf(0,1,10,-1),samples.toByteArray())
    assertThrows(IllegalArgumentException::class.java){SpeechWire.mini(line.replace("00010aff","00ff1"))}
  }

  @Test fun cancelDropsAQueuedPartialAndClosesTheStream(){
    val mock=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
      override fun onMessage(webSocket:WebSocket,text:String){
        webSocket.send(event("session.updated").toString())
        webSocket.send(event(prefix+"delta").put("delta","late text").toString())
      }
    })
    local(mock){client->
      val text=Transcript()
      val input=SpeechPipe(profile("qwen",false),client)
      input.begin()
      input.close()
      assertThrows(IllegalStateException::class.java){input.drain(text,true)}
      assertEquals("",text.preview)
    }
  }

  @Test fun qwenSendsTextThenConsumesMultipleChunks(){
    val mock=MockResponse().withWebSocketUpgrade(object:WebSocketListener(){
      override fun onMessage(webSocket:WebSocket,text:String){
        when(JSONObject(text).getString("type")){
          "session.update"->webSocket.send(event("session.updated").toString())
          "input_text_buffer.append"->webSocket.send(event("response.audio.delta").put("delta",Base64.getEncoder().encodeToString(pcm)).toString())
          "session.finish"->webSocket.send(event("session.finished").toString())
        }
      }
    })
    val data=java.io.ByteArrayOutputStream()
    local(mock){client->
      SpeechPipe(profile("qwen",true),client).use{it.synthesize("一".repeat(181),data::write)}
    }
    assertArrayEquals(pcm+pcm,data.toByteArray())
  }

  @Test fun endpointCommitsDeepgramWords(){
    fun part(text:String,last:Boolean)=payload("type" to "Results","is_final" to true,
      "speech_final" to last,"channel" to payload("alternatives" to org.json.JSONArray().put(payload("transcript" to text))))
    val q=Transcript()
    q.update(part("Hello",false))
    q.update(part("world",true))
    assertTrue(q.done)
    assertEquals("Hello world",q.preview)
  }
}
