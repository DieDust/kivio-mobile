package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class BriefProfileTest {
  private fun config(values:List<String>)=JSONObject()
    .put("id","profile").put("model","custom").put("endpoint","https://example.test/v1/chat/completions")
    .put("key","not-for-javascript").put("efforts",Efforts(values,nested=true).encode())
    .put("effort","high")

  @Test fun cheapAndIndependent() {
    val original=config(listOf("minimal","LOW","high"))
    val next=briefProvider(original)
    assertEquals("LOW",next.getString("effort"))
    assertTrue(next.getBoolean("nested_effort"))
    assertEquals("high",original.getString("effort"))
    assertEquals("minimal",briefProvider(config(listOf("minimal","high"))).getString("effort"))
    assertFalse(briefProvider(config(listOf("medium","high"))).has("effort"))
    assertFalse(briefProvider(config(emptyList())).has("effort"))
  }

  @Test fun noKeysAndNoCrossProviderReuse(){
    val source=briefProvider(config(listOf("low")))
    val first=briefInfo(source)
    assertFalse(first.toString().contains("not-for-javascript"))
    assertEquals("example.test",first.getString("provider"))
    assertNotEquals(first.getString("scope"),briefInfo(source.put("endpoint","https://other.test/v1/chat/completions")).getString("scope"))
  }

  @Test fun lightBindingResolvesTheSavedProfileWithoutChangingChatOrPlanner() {
    val dir=Files.createTempDirectory("kivio-light").toFile()
    val file=dir.resolve("provider.json")
    try {
      val profiles=JSONObject()
      fun profile(id:String,model:String,key:String="test") {
        profiles.put(id,config(listOf("none","low","high")).put("id",id)
          .put("service",id).put("model",model).put("key",key))
      }
      profile("main","chat")
      profile("luna","gpt-6-luna")
      profile("vendor","vendor/GPT-6-Luna:latest")
      profile("empty","gpt-6-luna"," ")
      profile("asr","whisper-1")
      profile("tts","tts-1")
      val saved=JSONObject().put("active","main").put("profiles",profiles)
      file.writeText(saved.toString())
      val settings=ProviderSettings(dir)
      assertEquals("main",settings.light("")!!.getString("id"))
      assertEquals("low",briefProvider(settings.light("main")!!).getString("effort"))
      for (id in listOf("luna","vendor")) {
        val light=briefProvider(settings.light(id)!!)
        assertEquals(id,light.getString("id"))
        assertEquals("none",light.getString("effort"))
        assertNull(settings.decision(id))
        assertEquals("high",settings.selector(id)!!.getString("effort"))
      }
      for (id in listOf("off",OFFLINE,"empty","asr","tts","missing"))assertNull(settings.light(id))
      profiles.remove("luna")
      file.writeText(saved.put("active",OFFLINE).toString())
      assertNull(settings.light("luna"))
      assertNull(settings.light(""))
      assertEquals("vendor",settings.light("vendor")!!.getString("service"))
    } finally {
      file.delete()
      dir.delete()
    }
  }
}
