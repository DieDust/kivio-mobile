package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TextQuestionTest {
  private val owner="main"
  private val original="你知道蓝彗星吗"
  private val question="你说的是哪一种？"
  private val reply="一个乐队"
  private fun input(profile:String=owner,prompt:String=reply)=JSONObject()
    .put("provider",JSONObject().put("id",profile)).put("prompt",prompt).put("context",JSONObject())

  private fun ask(prompt:String=original,text:String=question,continues:Boolean=false)=
    GoalPlan(listOf(GoalStep("ask",value=text)),continues=continues).let{plan->
      val result=JSONObject().put("question",owner).put("text",text)
      RecentDialogue.markQuestion(result,owner,prompt,plan)
      JSONObject().put("prompt",prompt).put("text",text).put("receipt",true).put("completed",false)
        .put("calls",JSONArray()).put("textQuestionOwner",result.opt("textQuestionOwner"))
    }

  private fun pairs(rows:JSONArray,vararg expected:Pair<String,String>){
    assertEquals(expected.size,rows.length())
    expected.forEachIndexed{i,(prompt,text)->
      val row=rows.getJSONObject(i)
      assertEquals(2,row.length())
      assertEquals(prompt,row.getString("prompt"))
      assertEquals(text,row.getString("text"))
    }
  }

  @Test fun typedAnswerKeepsTheQuestionWhenTheChatPlanOmitsContinues(){
    val row=ask()
    assertEquals(owner,row.getString("textQuestionOwner"))
    val pending=TurnQuestion(row,owner,"",owner,0,original,question)
    val sdk=input().put("snapshot","stale-action")
    val recent=checkNotNull(RecentDialogue.project(sdk,JSONArray().put(row),pending=true))
    val plan=GoalPlan.decide(owner,owner,{false},{false},null,null,recent,reply){id,repair,rows->
      val turn=JSONObject().put("goal",reply).put("previous",pending.context(id))
        .put("recentDialogue",rows).put("replyWindow",recent.replyWindow)
      val wire=JSONObject(GoalPlan.request(turn.toString(),repair).getString("input"))
      assertEquals(reply,wire.getString("goal"))
      pairs(wire.getJSONArray("recentDialogue"),original to question)
      """{"tool":"chat","replyTo":1}"""
    }
    assertFalse(plan.continues)
    assertEquals(1,plan.replyDepth)
    assertEquals(reply,pending.answerPrompt(owner,plan,reply,false))
    assertEquals(reply,sdk.getString("prompt"))
    assertFalse(sdk.has("snapshot"))
    pairs(sdk.getJSONArray("imported"),original to question)
  }

  @Test fun consecutiveQuestionsSurviveExpiryAndRestartAsOrderedTextOnly(){
    val follow="请补充地区"
    val last=ask(reply,follow,continues=true)
    val live=TurnQuestion(last,owner,"",owner,0,reply,follow)
    assertFalse(live.current(last,owner,"",owner,SetupTicket.TTL))
    val stored=JSONArray().put(ask()).put(last).toString()
    for(pending in listOf(true,false)){
      val sdk=input(prompt="日本")
      val recent=checkNotNull(RecentDialogue.project(sdk,JSONArray(stored),pending))
      assertEquals(2,recent.replyWindow)
      val turn=JSONObject().put("goal","日本").put("recentDialogue",recent.read(owner))
      val answer=DialogueTurn(sdk,pause=ToolPause()).first(turn.toString(),"",ReplyMeter()){raw->
        val request=JSONObject(raw)
        assertEquals("日本",request.getString("prompt"))
        pairs(request.getJSONArray("imported"),original to question,reply to follow)
        assertFalse(request.has("previous"))
        """{"text":"答复","calls":[],"snapshot":"saved"}"""
      }
      assertNotNull(answer)
    }
  }

  @Test fun legacyOtherProfilesAndNonTextQuestionsCannotAcquireHistory(){
    val legacy=ask().apply{remove("textQuestionOwner")}
    val picker=GoalPlan(listOf(GoalStep("ask",value=question)),appOptions=listOf("A","B"))
    val result=JSONObject().put("question",owner).put("text",question)
    RecentDialogue.markQuestion(result,owner,original,picker)
    assertFalse(result.has("textQuestionOwner"))
    for(row in listOf(legacy,ask("查找联系人小林"),ask(text="请补充验证码"))){
      assertFalse(row.has("textQuestionOwner"))
      val sdk=input()
      assertNull(RecentDialogue.project(sdk,JSONArray().put(row),pending=false))
      assertFalse(sdk.has("imported"))
    }
    val history=JSONArray().put(ask())
    assertNull(RecentDialogue.capture(history,owner)?.read("other"))
    for(rows in listOf(history,ReplyHistory.switchModel(history,false))){
      val sdk=input("other")
      assertNull(RecentDialogue.project(sdk,rows,pending=false))
      assertFalse(sdk.has("imported"))
    }
  }

  @Test fun invalidMarkedReceiptBlocksTheOlderQuestionEvenWhilePending(){
    val contacts=JSONArray().put(JSONObject().put("kind","personal_search").put("target","contacts"))
    for(row in listOf(ask().put("privateResult",true),ask().put("contextRestricted",true),
        ask().put("action",JSONObject().put("recipient","小林")),ask().put("activity",contacts),
        ask().put("textQuestionOwner","other"),ask().put("file","notes.txt"))){
      val sdk=input()
      val history=JSONArray().put(ask()).put(row)
      assertNull(RecentDialogue.project(sdk,history,pending=true))
      assertFalse(sdk.has("imported"))
      val recent=checkNotNull(RecentDialogue.project(sdk,history.put(ask()),pending=true))
      pairs(checkNotNull(recent.read(owner)),original to question)
      pairs(sdk.getJSONArray("imported"),original to question)
    }
  }
}
