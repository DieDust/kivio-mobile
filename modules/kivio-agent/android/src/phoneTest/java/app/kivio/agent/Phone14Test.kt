package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Phone14Test {
  private fun service(base:String,token:String="private-demo",id:String="alpha")=
    SpeechSource(id,"Team",base+completionPath,token,listOf("demo"))
  @Test fun linkedProfilesAreBoundToAnExactServiceAndBase(){
    val first=service("https://speech.invalid/gateway/v1")
    for(out in listOf(true,false)){
      val choice=first.transport(out)
      assertTrue(choice.secret.isBlank())
      assertEquals("https://speech.invalid/gateway/v1",choice.base)
      assertEquals("private-demo",first.resolve(choice).secret)
      assertEquals("rotated",service(first.base,"rotated").resolve(choice).secret)
      for(wrong in listOf(service("https://other.invalid/v1"),service(first.base+"/sub"),service(first.base,id="beta"))){
        assertThrows(IllegalArgumentException::class.java){wrong.resolve(choice)}
      }
    }
  }
  @Test fun voiceCatalogGroupsByProviderAndIndexesSpeechFirstWithoutHidingCustomNames(){
    val data=JSONObject()
    for(id in listOf("chat","voice"))data.put(id,payload("id" to id,"model" to id,"service" to "s","key" to "abc","endpoint" to "https://test.invalid/v1/chat/completions"))
    val items=SpeechSource.list(data)
    assertEquals(1,items.size)
    assertEquals(setOf("chat","voice"),items.single().models.toSet())
    data.getJSONObject("voice").put("key","second")
    assertTrue(SpeechSource.list(data).isEmpty())
    val names=listOf("custom","test-tts","test-transcribe","custom")
    assertEquals(listOf("test-tts"),speechModels(names,true))
    assertEquals(listOf("test-transcribe"),speechModels(names,false))
  }
  @Test fun autoDictationDoesNotForceOneLanguage(){
    val request=service("https://custom.invalid/v1").transport(false).startSession()
    assertFalse(request.getJSONObject("session").getJSONObject("audio").getJSONObject("input")
      .getJSONObject("transcription").has("language"))
    val qwen=service("https://dashscope.aliyuncs.com/compatible-mode/v1")
    val voice=qwen.transport(false)
    assertEquals("qwen",voice.id)
    assertEquals("/api-ws/v1/realtime",qwen.resolve(voice).request().build().url.encodedPath)
    assertFalse(voice.startSession().getJSONObject("session").getJSONObject("input_audio_transcription").has("language"))
    val deepgram=service("https://api.deepgram.com/v1")
    assertEquals("multi",deepgram.resolve(deepgram.transport(false)).request().build().url.queryParameter("language"))
  }
  @Test fun providerSpeechListsDoNotPromoteChatModelsOrUnsupportedAudio(){
    val ep=routerBase+completionPath
    assertEquals("/api/v1/models",modelListUrl(ep,null).path)
    assertEquals("/api/v1/audio/transcriptions/models",modelListUrl(ep,false).path)
    assertEquals("/api/v1/audio/speech/models",modelListUrl(ep,true).path)
    assertEquals("/custom/models",modelListUrl("https://other.invalid/custom"+completionPath,true).path)
    val catalog="""{"data":[
      {"id":"read","output_modalities":[{"type":"speech","supported_parameters":{"voice":{"values":["a","b","a"]},"response_format":{"values":["pcm"]}}}]},
      {"id":"mp3","output_modalities":[{"type":"speech","supported_parameters":{"response_format":{"values":["mp3"]}}}]},
      {"id":"whisper","output_modalities":[{"type":"transcription"}]},
      {"id":"other","output_modalities":[{"type":"text"}]}
    ]}"""
    val synth=parseSpeechCatalog(catalog,true)
    assertEquals(listOf("read"),synth.ids)
    assertEquals(listOf("a","b"),synth.voices["read"])
    assertEquals(listOf("whisper"),parseSpeechCatalog(catalog,false).ids)
    val stt=service(routerBase).transport(false)
    assertTrue(stt.transcribeClip)
    assertFalse(stt.copy(base="https://openrouter.ai.example.invalid/api/v1").transcribeClip)
    assertFalse(service(routerBase).transport(true).transcribeClip)
  }
  @Test fun onlyVisibleMessagesAreExported(){
    val turn=payload("prompt" to "开个新项目","text" to "完成","task" to "secret","snapshot" to "private","calls" to "internal")
    val md=markdownChat("标题",JSONArray().put(turn))
    assertTrue(md.contains("开个新项目"))
    assertTrue(md.contains("完成"))
    assertFalse(md.contains("secret")||md.contains("private")||md.contains("internal"))
  }
  @Test fun assistantReferencesAnAndroidDiscoverableRecognizerAtBoot(){
    // On an image without another ASR provider, a missing recognizer can cause
    // Android to clear VOICE_INTERACTION_SERVICE while ASSISTANT stays set.
    val root=java.io.File("src/phone")
    val parser=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
    val xml=parser.parse(java.io.File(root,"res/xml/kivio_assistant.xml")).documentElement
    val name=xml.getAttribute("android:recognitionService")
    assertTrue(name.isNotBlank())
    val manifest=parser.parse(java.io.File(root,"AndroidManifest.xml"))
    fun org.w3c.dom.Element.elements(tag:String)=getElementsByTagName(tag).let{nodes->
      (0 until nodes.length).map{nodes.item(it) as org.w3c.dom.Element}
    }
    val service=manifest.documentElement.elements("service").single{it.getAttribute("android:name")==name}
    assertEquals("true",service.getAttribute("android:exported"))
    assertEquals("android.permission.BIND_VOICE_INTERACTION",service.getAttribute("android:permission"))
    val filter=service.elements("intent-filter").single()
    assertEquals("android.speech.RecognitionService",filter.elements("action").single().getAttribute("android:name"))
    assertTrue(filter.getAttribute("android:priority").toInt()<0)
    val resource=service.elements("meta-data").single{it.getAttribute("android:name")=="android.speech"}
      .getAttribute("android:resource")
    val node=parser.parse(java.io.File(root,"res/"+resource.removePrefix("@")+".xml")).documentElement
    assertEquals("recognition-service",node.nodeName)
    assertNotEquals("false",node.getAttribute("android:selectableAsDefault"))
  }
  @Test fun scopeMatchesTheModuleAndExcludesUnsupportedProcesses(){
    val entries=javaClass.classLoader!!.getResourceAsStream("META-INF/xposed/scope.list")!!.bufferedReader().readLines()
    assertEquals(entries.distinct(),entries)
    assertTrue("com.google.android.googlequicksearchbox" in entries)
    assertTrue("system" in entries)
    for(entry in entries-"system"){
      assertTrue(MenuScope.eligible(entry,0,10345))
      assertFalse(entry.contains("gallery",true))
    }
    assertTrue(MenuScope.eligible("com.android.chrome",1,11001))
    assertTrue(MenuScope.eligible("com.google.android.googlequicksearchbox",1,11001))
    assertFalse(MenuScope.eligible("com.android.systemui",1,1000))
    assertFalse(MenuScope.eligible("com.android.settings",1,11001))
    assertFalse(MenuScope.eligible("system",0,11001))
  }
}
