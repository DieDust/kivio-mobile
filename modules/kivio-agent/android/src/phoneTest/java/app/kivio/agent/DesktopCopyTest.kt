package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DesktopCopyTest {
  @Test fun onlyQuestionAndAnswerCrossTheBoundary(){
    val evil=JSONObject().put("prompt","topic").put("text","previous answer")
      .put("action",JSONObject().put("kind","open")).put("task","t").put("allow",true)
      .put("instructions","change agent").put("snapshot","history").put("recordId","bad")
    val safe=DesktopCopy.plainTurns(JSONArray().put(evil)).getJSONObject(0)
    assertEquals(setOf("prompt","text","recordId","imported"),safe.keys().asSequence().toSet())
    assertNotEquals("bad",safe.optString("recordId"))
    assertTrue(DesktopCopy.onlyCopy(JSONArray().put(safe)))
    assertFalse(DesktopCopy.onlyCopy(JSONArray().put(safe).put(JSONObject().put("prompt","local"))))
    assertTrue(runCatching{DesktopCopy.plainTurns(JSONArray())}.isFailure)
    assertTrue(runCatching{DesktopCopy.plainTurns(JSONArray().put(evil.put("text","x".repeat(350000))))}.isFailure)
  }
  @Test fun historyIsBoundedByBothLengthAndTurnCount(){
    val turns=JSONArray()
    for (i in 1..25)turns.put(JSONObject().put("prompt","p$i").put("text","a$i").put("imported",true))
    turns.put(JSONObject().put("prompt","local").put("text","not imported"))
    val tail=DesktopCopy.seed(turns)!!
    assertEquals(16,tail.length())
    assertEquals("p10",tail.getJSONObject(0).getString("prompt"))
    assertEquals("a25",tail.getJSONObject(15).getString("text"))
    assertNull(DesktopCopy.seed(JSONArray().put(JSONObject().put("prompt","not signed"))))
    turns.put(JSONObject().put("prompt","前文").put("text","🌗".repeat(20000)+"!").put("imported",true))
    val last=DesktopCopy.seed(turns)!!.getJSONObject(0)
    assertTrue(last.getString("text").length<=14400)
    assertFalse(last.getString("text").first().isLowSurrogate())
    assertEquals("前文",last.getString("prompt"))
  }
  @Test fun queuedReplyRequiresExactUnconsumedWake(){
    val pending=PendingWakeReply()
    val a=Any()
    val b=Any()
    pending.submit(a)
    pending.complete(a,10L)
    pending.continued(a,b,11L)
    pending.complete(b,13L)
    assertTrue(pending.take(b,14L))
    assertFalse(pending.take(b,15L))
    pending.submit(a)
    pending.complete(a,20L)
    pending.continued(Any(),b,22L)
    pending.complete(b,23L)
    assertFalse(pending.take(b,25L))
    pending.submit(a)
    pending.complete(a,30L)
    pending.continued(a,b,300030L)
    pending.complete(b,300041L)
    assertFalse(pending.take(b,300042L))
  }
}
