package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlanningProtocolTest {
  private var now=123L
  private val pause=ToolPause { now }
  private fun input(id:String="primary")=JSONObject().put("provider",JSONObject().put("id",id))
    .put("prompt","Explain this example").put("instructions","").put("context",JSONObject().put("status",""))
  private fun packet(input:JSONObject)=JSONObject().put("goal",input.getString("prompt")).toString()
  private val rejected=JSONObject().put("errorKind","tools_unsupported").put("status",400).put("error","private")
  private val request=JSONObject().put("needsPlan",true)
  private val answer=JSONObject().put("text","An explanation").put("calls",JSONArray()).put("snapshot","new")
  private val argument="""{"steps":[{"tool":"open","target":"clock"}]}"""

  @Test fun explicitRefusalSkipsOnlyTheIncompatibleCallForOneProfileAndExpires(){
    var calls=0
    fun first(id:String,result:JSONObject):DialogueTurn{
      val body=input(id)
      val turn=DialogueTurn(body,pause=pause)
      turn.first(packet(body),"",ReplyMeter()){calls++;result.toString()}
      assertFalse(turn.streaming)
      return turn
    }
    assertTrue(first("a",rejected).withoutTools)
    assertEquals(1,calls)
    assertTrue(first("a",answer).withoutTools)
    assertEquals(1,calls)
    assertEquals("new",first("b",answer).reply!!.getString("snapshot"))
    now+=59_999L
    assertTrue(first("a",answer).withoutTools)
    assertEquals(2,calls)
    now++
    assertEquals("new",first("a",answer).reply!!.getString("snapshot"))
    assertEquals(3,calls)
    repeat(17){pause.reject("profile-$it")}
    assertFalse(pause.active("profile-0"))
    assertTrue(pause.active("profile-16"))
  }

  @Test fun plainReplyRetainsTheOriginalConversationAndFinalInstructions(){
    for(key in listOf("snapshot","imported")){
      val body=input().put(key,if(key=="snapshot")"old" else JSONArray().put(JSONObject().put("text","old")))
      val turn=DialogueTurn(body,pause=ToolPause())
      assertNull(turn.first(packet(body),"",ReplyMeter()){wire->
        assertTrue(JSONObject(wire).has(key))
        JSONObject().put("needsPlan",true).put("toolsUnsupported",true).toString()
      })
      assertFalse(turn.requestedTools)
      body.put("instructions","final instructions")
      body.getJSONObject("context").put("native_planned",true)
      val plain=turn.plainAnswer(body)!!
      assertTrue(plain.getBoolean("text_only") && plain.getBoolean("chat_only"))
      assertFalse(body.has("text_only") || body.has("chat_only") || plain.has("dialogue"))
      for(field in listOf(key,"provider","instructions","prompt","context"))
        assertEquals(body.get(field).toString(),plain.get(field).toString())
      assertNull(turn.plainAnswer(input("different")))
      assertNull(turn.plainAnswer(input().put("recalled",JSONArray().put("note"))))
      for(field in listOf("observations","document","status")){
        val observed=input()
        observed.getJSONObject("context").put(field,if(field=="observations")true else "evidence")
        assertNull(turn.plainAnswer(observed))
      }
    }
  }

  @Test fun ordinaryProtocolErrorsUseIsolatedPlanningWithoutDisablingFutureTools(){
    for(status in listOf(400,405,415,422,501)){
      val body=input().put("snapshot","old")
      val turn=DialogueTurn(body,pause=pause)
      assertNull(turn.first(packet(body),"",ReplyMeter()){
        JSONObject().put("errorKind","invalid").put("error","tools not supported here")
          .put("status",status).put("toolsUnsupported","true").toString()
      })
      assertTrue(turn.withoutTools)
      assertFalse(turn.requestedTools)
      assertFalse(pause.active("primary"))
      assertEquals("old",turn.plainAnswer(body)!!.getString("snapshot"))
    }
  }

  @Test fun anUnclassifiedRejectionUsesOnlyThisTurnAndCannotReplayWork(){
    val body=input()
    val result=JSONObject(request.toString()).put("withoutTools",true)
    val turn=DialogueTurn(body,pause=pause)
    assertNull(turn.first(packet(body),"",ReplyMeter()){result.toString()})
    assertTrue(turn.withoutTools)
    assertNotNull(turn.plainAnswer(body))
    assertFalse(pause.active("primary"))
    for(field in listOf("action","draft","calls")){
      val partial=JSONObject(rejected.toString()).put(field,JSONArray().put("work"))
      val attempt=DialogueTurn(body,pause=pause)
      val error=assertThrows(PlanFailure::class.java){attempt.first(packet(body),"",ReplyMeter()){partial.toString()}}
      assertFalse(error.canRepair)
      assertNull(attempt.plainAnswer(body))
      assertFalse(pause.active("primary"))
    }
  }

  @Test fun onlyACleanHandoffMayReferenceAReviewableDraft(){
    for(history in listOf(false,true)){
      val body=input().apply{if(history)put("snapshot","old")}
      fun check(result:JSONObject,reference:Boolean){
        val turn=DialogueTurn(body,pause=pause)
        assertNull(turn.first(packet(body),"",ReplyMeter()){result.toString()})
        assertEquals(reference,turn.requestedTools)
        assertNull(turn.reply)
        assertNull(turn.plainAnswer(body))
        assertFalse(pause.active("primary"))
      }
      check(request,false)
      check(JSONObject(request.toString()).put("performance",JSONObject.NULL),false)
      check(JSONObject(request.toString()).put("performance",JSONObject()),false)
      check(JSONObject(request.toString()).put("performance",JSONObject()).put("requestedTools",false),false)
      check(JSONObject(request.toString()).put("requestedTools",true),history)
      if(history)check(JSONObject().put("proposal",argument),false)
      for(bad in listOf(JSONObject().put("needsPlan","true"),JSONObject().put("needsPlan",false),
          JSONObject().put("needsPlan",true).put("proposal",argument),JSONObject().put("needsPlan",true).put("action","old"),
          JSONObject().put("needsPlan",true).put("text",argument),
          JSONObject().put("needsPlan",true).put("withoutTools",true).put("requestedTools",true))){
        val turn=DialogueTurn(body,pause=pause)
        val error=assertThrows(PlanFailure::class.java){turn.first(packet(body),"",ReplyMeter()){bad.toString()}}
        assertEquals("format",error.kind)
        assertFalse(turn.requestedTools)
        assertNull(turn.reply)
      }
    }
  }

  @Test fun partialTextAndArbitraryMessagesNeverActivateARefusalOrAPlan(){
    for((status,kind) in mapOf(401 to "auth",403 to "auth",404 to "model",408 to "timeout",
      413 to "context",429 to "limit",502 to "service")){
      val body=input()
      val turn=DialogueTurn(body,pause=pause)
      val error=assertThrows(PlanFailure::class.java){
        turn.first(packet(body),"",ReplyMeter()){
          JSONObject(answer.toString()).put("error","private tools not supported")
            .put("errorKind","invalid").put("status",status).put("proposal",argument).toString()
        }
      }
      assertEquals(kind,error.kind)
      assertNull(turn.reply)
      assertNull(turn.plainAnswer(body))
      assertFalse(pause.active("primary"))
      assertFalse(error.describe(false).contains("private"))
    }
    for(marker in listOf("cancelled","已停止后台任务","后台任务已变更","已停止，本轮未加入模型上下文。")){
      val e=assertThrows(PlanFailure::class.java){PlanWire.answer(JSONObject(rejected.toString()).put("error",marker))}
      assertEquals("cancelled",e.kind)
      assertFalse(e.canFallback)
    }
    assertEquals("network",PlanWire.failure(JSONObject().put("errorKind","connection")))
  }

  @Test fun theReceiptReflectsRequestsNotConfiguredPreferences(){
    fun route(first:String,fail:String,failedClassifier:Boolean=false):Pair<String,String>{
      val usage=PlanUsage()
      val ids=mutableListOf<String>()
      GoalPlan.decide(first,"normal",{false}){id,repair->
        ids+=id
        usage.model(id,"normal",failedClassifier)
        if(repair==null && fail.isNotBlank())throw PlanFailure(fail)
        argument
      }
      assertEquals(if(fail.isEmpty())listOf(first) else listOf(first,"normal"),ids)
      return usage.role to usage.fallback
    }
    assertEquals("decision" to "",route("selector",""))
    assertEquals("chat" to "chat",route("selector","timeout"))
    assertEquals("chat" to "",route("normal","format"))
    assertEquals("chat" to "",route("normal",""))
    assertEquals("chat" to "chat",route("normal","",true))
    assertEquals("decision",PlanUsage().apply{direct(false)}.role)
    assertEquals("rule",PlanUsage().apply{direct(true)}.role)
    val plain=PlanUsage().apply{model("normal","normal",false);isolated()}
    assertEquals("chat" to "no_tools",plain.role to plain.fallback)
  }

  @Test fun receiptsKeepTheRouteAndNeverExportTheProfile(){
    val planner="private-planner-id"
    val normal="private-chat-id"
    val usage=PlanUsage()
    val events=RunTrace()
    usage.model(planner,normal,false)
    events.planning(42L,usage.role,usage.fallback)
    usage.model(normal,normal,false)
    events.planning(61L,usage.role,usage.fallback)
    val plain=PlanUsage().apply{model(normal,normal,false);isolated()}
    events.planning(73L,plain.role,plain.fallback)
    events.planning(89L,planner,normal)
    val rows=events.snapshot()
    assertEquals("decision",rows.getJSONObject(0).getString("role"))
    assertFalse(rows.getJSONObject(0).has("fallback"))
    assertEquals("chat",rows.getJSONObject(1).getString("role"))
    assertEquals("chat",rows.getJSONObject(1).getString("fallback"))
    assertEquals("no_tools",rows.getJSONObject(2).getString("fallback"))
    assertFalse(rows.toString().contains("private-"))
  }

  @Test fun aPartialPlanCannotOverrideAStopEvenIfItContainsValidContent(){
    val calls=mutableListOf<String>()
    val error=assertThrows(PlanFailure::class.java){
      GoalPlan.decide("selector","chat",{false}){id,_->
        calls+=id
        PlanWire.answer(JSONObject().put("errorKind","revoked").put("content",argument))
      }
    }
    assertEquals("cancelled",error.kind)
    assertEquals(listOf("selector"),calls)
  }
}
