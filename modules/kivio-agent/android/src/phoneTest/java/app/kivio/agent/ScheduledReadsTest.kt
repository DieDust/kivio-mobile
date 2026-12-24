package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScheduledReadsTest {
  private val status=GoalStep("status",value="battery,charging")
  private val search=GoalStep("search","GitHub","Kivio")
  private fun allow(vararg parts:GoalStep)=ScheduledReads.allowed(GoalPlan(parts.toList()))

  @Test fun onlyBoundedReadPlansRunUnattended() {
    assertTrue(allow(GoalStep("chat")))
    assertTrue(allow(status))
    assertTrue(allow(search,status))
    assertTrue(allow(GoalStep("status")))
    assertFalse(allow())
    assertFalse(allow(search,GoalStep("chat")))
    assertFalse(allow(GoalStep("status",value="messages")))
    assertFalse(allow(GoalStep("search","SMS","recent")))
    for(kind in listOf("phone","linux","computer","screen_image","screen_text","open","map","calendar","ask","unknown"))
      assertFalse(allow(status,GoalStep(kind)))
  }

  @Test fun serviceMismatchRequiresReviewAndNoPlaintextEndpointIsPersisted() {
    fun config(id:String)=JSONObject().put("id",id).put("endpoint","https://example.invalid/api").put("model","A")
    val a=config("one")
    val b=config("two")
    val reference=ScheduledReads.binding(a,b)
    assertFalse(reference.contains("example"))
    assertEquals(64,reference.length)
    assertEquals(reference,ScheduledReads.binding(a,b.put("key","dummy")))
    assertNotEquals(reference,ScheduledReads.binding(a,config("two").put("model","B")))
    assertNotEquals(reference,ScheduledReads.binding(a.put("endpoint","https://sample.invalid"),b))
    assertNotEquals(reference,ScheduledReads.binding(config("two"),config("one")))
  }
}
