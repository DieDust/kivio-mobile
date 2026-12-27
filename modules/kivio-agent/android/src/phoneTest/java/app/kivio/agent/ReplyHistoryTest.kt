package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReplyHistoryTest {
  @Test fun switchingModelsPreservesTheTranscriptButNeverReplaysToolResults(){
    val original=rows()
    val changed=ReplyHistory.switchModel(original,true)
    assertEquals(original.length(),changed.length())
    assertEquals("delivery",changed.getJSONObject(0).getString("task"))
    val context=DesktopCopy.seed(changed)!!
    assertFalse(context.toString().contains("delivery"))
    assertFalse(context.toString().contains("alpha"))
    assertTrue(context.toString().contains("bravo"))
    assertFalse(original.getJSONObject(0).has("priorProvider"))
  }
  @Test fun restrictedVoiceAndLegacyContextNeverReenterSdkViaDeletionOrProfileChanges(){
    val turns=rows()
    turns.getJSONObject(1).put("contextRestricted",true).put("contextText",true)
    for(history in listOf(turns,ReplyHistory.without(turns,0),ReplyHistory.prefix(turns,3,true),
        ReplyHistory.prefix(turns,3,false),ReplyHistory.switchModel(turns,true))){
      assertFalse(DesktopCopy.seed(history).toString().contains("bravo"))
    }
  }

  @Test fun crossingServicesDoesNotSendPriorMessagesEvenOnTheNextSwitch(){
    val transcript=rows().put(JSONObject().put("prompt","q").put("text","imported").put("imported",true))
    val changed=ReplyHistory.switchModel(transcript,false)
    assertNull(DesktopCopy.seed(changed))
    changed.put(JSONObject().put("prompt","new").put("text","recent"))
    val next=ReplyHistory.switchModel(changed,true)
    val context=DesktopCopy.seed(next)!!
    assertEquals(1,context.length())
    assertEquals("recent",context.getJSONObject(0).getString("text"))
    assertFalse(DesktopCopy.seed(ReplyHistory.prefix(next,next.length(),true)).toString().contains("bravo"))
  }

  private fun rows()=JSONArray("""[
    {"prompt":"one","text":"alpha","recordId":"a","task":"delivery","action":{"value":"do not replay"},"file":"receipt","device":true},
    {"prompt":"two","text":"bravo","recordId":"b","duration":2000,"marked":[0]},
    {"prompt":"three","text":"charlie","recordId":"c","performance":{"outputTokens":70,"modelMs":1500}}
  ]""")
  @Test fun staleActionsCannotHitAReplacement() {
    val request=JSONObject().put("record","b").put("anchor","c")
    val items=rows()
    assertEquals(1,ReplyHistory.index(items,request))
    val next=ReplyHistory.without(items,1)
    assertTrue(runCatching{ReplyHistory.index(next,request)}.isFailure)
    assertTrue(runCatching{ReplyHistory.index(items,request.put("anchor","b"))}.isFailure)
    assertTrue(runCatching{ReplyHistory.without(next,2)}.isFailure)
  }
  @Test fun deletingMiddleRemovesItFromContextButKeepsFollowingText() {
    val items=rows()
    val next=ReplyHistory.without(items,1)
    assertEquals(2,next.length())
    assertEquals(3,items.length())
    assertFalse(next.toString().contains("bravo"))
    val model=DesktopCopy.seed(next)!!
    assertEquals(1,model.length())
    assertEquals("charlie",model.getJSONObject(0).getString("text"))
    assertFalse(model.toString().contains("delivery"))
    assertFalse(model.toString().contains("performance"))
  }
  @Test fun branchHasIndependentIdentityAndOnlyEligibleText() {
    val items=rows()
    val next=ReplyHistory.prefix(items,2,true)
    assertEquals(2,next.length())
    assertNotEquals("b",ReplyHistory.record(next.getJSONObject(1)))
    assertEquals(2000,next.getJSONObject(1).getInt("duration"))
    for(field in listOf("action","task","file","ticket","skill"))assertFalse(next.getJSONObject(0).has(field))
    assertFalse(next.toString().contains("charlie"))
    assertFalse(next.toString().contains("do not replay"))
    assertEquals("alpha",next.getJSONObject(0).getString("text"))
    val model=DesktopCopy.seed(next)!!
    assertEquals(1,model.length())
    assertEquals("bravo",model.getJSONObject(0).getString("text"))
    assertNull(DesktopCopy.seed(ReplyHistory.prefix(next,1,true)))
    assertNull(DesktopCopy.seed(ReplyHistory.prefix(items,0,true)))
  }
  @Test fun rephraseRequiresExplicitConsentAndCannotIncludeToolMetadata() {
    val rows=rows()
    assertTrue(runCatching{ReplyHistory.request(rows.getJSONObject(0),false)}.isFailure)
    val request=ReplyHistory.request(rows.getJSONObject(0),true)
    assertFalse(request.contains("do not replay"))
    assertTrue(request.contains("alpha"))
    assertEquals("two",ReplyHistory.request(rows.getJSONObject(1),false))
  }
}
