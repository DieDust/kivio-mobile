package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderRegistryTest {
  private val service=ServiceConfig("Test","https://service.invalid/v1"+completionPath,"test-key",emptyList(),activate=false)
  private val data=JSONObject().put("active",OFFLINE).put("profiles",JSONObject())
  private fun active()=data.getString("active")

  @Test fun providerCanBeSavedBeforeAnyModelAndSharesCredentialsWithoutLeakingToJs(){
    val id=updateModels(data,null,service)
    assertEquals(OFFLINE,active())
    assertEquals(0,data.getJSONObject("profiles").length())
    val old=registry(data).single()
    assertEquals(id,old.id)
    assertTrue(old.models.isEmpty())
    val asr=old.transport(false)
    assertEquals("test-key",old.resolve(asr).secret)
    assertFalse(publicRegistry(listOf(old)).toString().contains("test-key"))
    assertEquals(id,updateModels(data,id,service.copy(models=listOf("gpt-live-transcribe","gpt-4o-mini-tts","chat-1"))))
    assertEquals("chat-1",registeredGroup(data,active()).first().getString("model"))
    assertEquals(id,registry(data).single().id)
    assertEquals("test-key",registry(data).single().resolve(asr).secret)
    assertEquals(3,publicRegistry(registry(data)).getJSONObject(0).getJSONArray("models").length())
    updateModels(data,id,service)
    assertEquals(OFFLINE,active())
    assertTrue(registry(data).single().models.isEmpty())
    updateModels(data,id,null)
    assertTrue(registry(data).isEmpty())
  }

  @Test fun addingSpeechOrAnAlternateServiceDoesNotHijackCurrentConversation(){
    val a=updateModels(data,null,service.copy(models=listOf("a")))
    val before=active()
    val b=updateModels(data,null,service.copy(name="B",models=listOf("b","gpt-live-1.2")))
    assertEquals(before,active())
    updateModels(data,b,service.copy(models=listOf("b","b2","whisper-1")))
    assertEquals(before,active())
    updateModels(data,a,service.copy(models=listOf("whisper-1","gpt-live-1.2")))
    assertEquals(OFFLINE,active())
    assertFalse(ModelUse.canChat("openai/gpt-live-1.2"))
    updateModels(data,b,service.copy(models=listOf("whisper-1","b2"),activate=true))
    assertEquals("b2",registeredGroup(data,active()).first().getString("model"))
  }

  @Test fun rotatingKeysKeepsRoleAssignmentsOnlyInsideTheSameGroupAndEndpoint(){
    val group=updateModels(data,null,service.copy(models=listOf("main","plan","light")))
    val before=registeredGroup(data,group)
    val oldMain=active()
    val oldPlanner=before.first{it.getString("model")=="plan"}.getString("id")
    val oldLight=before.first{it.getString("model")=="light"}.getString("id")
    updateModels(data,null,service.copy(name="Other",models=listOf("plan","light")))
    updateModels(data,group,service.copy(key="new-key",models=listOf("light","main","plan")))
    val change=changedProfiles(group,before,data.getJSONObject("profiles"))
    assertEquals(active(),change.replacement[oldMain])
    assertEquals("plan",registeredGroup(data,group).first{it.getString("id")==change.replacement[oldPlanner]}.getString("model"))
    assertEquals("light",registeredGroup(data,group).first{it.getString("id")==change.replacement[oldLight]}.getString("model"))
    val old=registeredGroup(data,group)
    updateModels(data,group,service.copy(url="https://new.invalid/v1"+completionPath,models=listOf("main","light","plan")))
    assertTrue(changedProfiles(group,old,data.getJSONObject("profiles")).replacement.isEmpty())
    assertEquals(OFFLINE,active())
  }

  @Test fun removingAnAssignedChatModelDoesNotActivateItsSibling(){
    val group=updateModels(data,null,service.copy(models=listOf("main","other")))
    updateModels(data,group,service.copy(models=listOf("other")))
    assertEquals(OFFLINE,active())
  }

  @Test fun rotateKeysUpdatesSpeechButChangingEndpointRequiresNewApproval(){
    val id=updateModels(data,null,service)
    val old=registry(data).single().transport(true)
    updateModels(data,id,service.copy(key="changed",models=listOf("my-model")))
    assertEquals("changed",registry(data).single().resolve(old).secret)
    updateModels(data,id,service.copy(url="https://other.invalid/v1"+completionPath))
    assertTrue(runCatching{registry(data).single().resolve(old)}.isFailure)
  }

  @Test fun voiceMenusHideOtherModalitiesAndPreferStableSupportedAliases(){
    val list=listOf("chat","gpt-4o-transcribe-diarize","openai/gpt-4o-mini-tts","gpt-live-1.2",
      "gpt-live-transcribe-2026-07-01","gpt-transcribe","gpt-live-transcribe","gpt-4o-mini-transcribe",
      "gpt-image-1","whisper-1","gpt-live-transcribe")
    assertEquals("gpt-live-transcribe",speechModels(list,false).first())
    assertEquals("gpt-transcribe",speechModels(list,false,true).first())
    assertFalse(speechModels(list,false,true).any{it.contains("live")})
    assertEquals(listOf("openai/gpt-4o-mini-tts"),speechModels(list,true))
    assertTrue(VoiceCatalog.blocked("gpt-live-1.2",false,false))
    assertTrue(VoiceCatalog.blocked("gpt-4o",false,false))
    assertFalse(VoiceCatalog.blocked("compatible-acme",false,false))
    assertEquals(ModelUse.INPUT,ModelUse.of("qwen3-asr-flash-realtime"))
    assertEquals(ModelUse.OUTPUT,ModelUse.of("qwen3-tts-flash-realtime"))
    for(out in listOf(true,false))VoiceSpec.presets(out).forEach{
      it.copy(secret="test-key").validate()
    }
  }
}
