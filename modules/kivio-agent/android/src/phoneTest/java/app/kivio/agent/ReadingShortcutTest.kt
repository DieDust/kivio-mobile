package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReadingShortcutTest {
  @Test fun aCloudSuggestionCanOnlyApplyToFreshDirectReadings(){
    fun repeatFor(fields:String)=GoalPlan.decode("""{"repeatReading":true,$fields}""").repeatReading
    assertTrue(repeatFor(""""tool":"status","value":"charging,storage""""))
    for(tool in listOf("chat","open","phone","screen_image","screen_text","timer")){
      assertFalse(repeatFor(""""tool":"$tool","target":"clock","value":"1""""))
    }
    assertFalse(repeatFor(""""tool":"status","value":"analysis""""))
    assertFalse(GoalPlan.decode("""{"tool":"status","value":"time"}""").repeatReading)
    assertFalse(GoalPlan.decode("""{"tool":"status","value":"time","repeatReading":"true"}""").repeatReading)
  }
  private val tag="0123456789abcdef".repeat(4)
  private val now=1_800_000_000_000L
  private val base=MobileSkills.empty().put("remember",true)
  private val codes=listOf("time","battery")
  private val request="How much charge is left and what time is it?"
  private fun sign(value:String=tag)=ReadingShortcut.prepare(base,request,true){value}!!
  private fun verified():JSONObject {
    val book=MobileSkills.learn(base,codes)!!
    sign().record(book,codes,now)
    return book
  }

  @Test fun skipOnlyPlanningPreserveOrderAndNeverRememberAReading(){
    val saved=verified()
    val hit=sign().lookup(saved,now+1000)!!
    assertEquals("status",hit.steps.single().tool)
    assertEquals(codes,DeviceReadings.direct(hit.steps))
    assertEquals("",hit.steps.single().target)
    assertNull(sign("f".repeat(64)).lookup(saved,now+1000))
    assertFalse(saved.toString().contains(request))
    assertFalse(saved.toString().contains("status"))
    assertFalse(MobileSkills.view(saved).toString().contains(tag))
    assertFalse(MobileSkills.menu(saved,"").toString().contains(tag))
    assertFalse(MobileSkills.view(saved).toString().contains("reading"))
    assertTrue(saved.toString().contains(tag))
    assertNull(sign().lookup(saved,now-1000))
    assertNull(sign().lookup(saved,now+7*86400000L))
    assertTrue(MobileSkills.prune(saved,now+7*86400000L))
    assertFalse(saved.toString().contains(tag))
  }
  @Test fun optOutForgottenPatternMalformedDataAndPrivateContextsNeverMatch(){
    var signed=false
    assertNull(ReadingShortcut.prepare(MobileSkills.empty().put("remember",false),request,true){signed=true;tag})
    assertNull(ReadingShortcut.prepare(base,request,false){signed=true;tag})
    assertNull(ReadingShortcut.prepare(base,"",true){signed=true;tag})
    assertNull(ReadingShortcut.prepare(base,"x".repeat(161),true){signed=true;tag})
    assertFalse(signed)
    assertNull(ReadingShortcut.prepare(base,request,true){error("unavailable")})
    assertNull(ReadingShortcut.prepare(base,request,true){"plain request"})
    val saved=verified()
    val disabled=MobileSkills.reconcile(MobileSkills.view(saved).put("remember",false),saved)
    assertNull(sign().lookup(disabled,now))
    assertFalse(disabled.toString().contains(tag))
    val forgotten=MobileSkills.reconcile(MobileSkills.view(saved).put("patterns",JSONArray()),saved)
    assertNull(sign().lookup(forgotten,now))
    val attempted=MobileSkills.view(saved)
    attempted.getJSONArray("patterns").getJSONObject(0).put("reading",JSONObject().put("tag","f".repeat(64)))
    assertNotNull(sign().lookup(MobileSkills.reconcile(attempted,saved),now))
    for(source in listOf("timer","time|alarm","battery|open","time|time","battery|credentials","screen_image","time")){
      val broken=JSONObject(saved.toString())
      broken.getJSONArray("patterns").getJSONObject(0).getJSONObject("reading").put("fields",source)
      assertNull(sign().lookup(broken,now))
    }
  }
  @Test fun actionsCannotBeSavedAndOnlyOneLatestMatchCanRemain(){
    for(code in listOf("search","files.downloads","clock.timers","screen_text","calculate","open","phone","inspect")){
      val book=MobileSkills.learn(base,listOf(code))!!
      sign().record(book,listOf(code),now)
      assertNull(sign().lookup(book,now))
      assertFalse(book.toString().contains(tag))
    }
    var repeated=verified()
    for(i in 1..30){
      repeated=MobileSkills.learn(repeated,codes)!!
      sign().record(repeated,codes,now+i)
    }
    assertEquals(1,repeated.getJSONArray("patterns").length())
    assertEquals(1,Regex(tag).findAll(repeated.toString()).count())
    val other=MobileSkills.learn(repeated,listOf("memory"))!!
    sign().record(other,listOf("memory"),now+60L)
    assertEquals(listOf("memory"),DeviceReadings.direct(sign().lookup(other,now+61L)!!.steps))
    assertEquals(1,Regex(tag).findAll(other.toString()).count())
  }
}
