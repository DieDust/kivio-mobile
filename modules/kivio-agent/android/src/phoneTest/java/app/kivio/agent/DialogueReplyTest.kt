package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DialogueReplyTest {
  private val owner="chat"
  private fun sdk(goal:String)=JSONObject().put("provider",JSONObject().put("id",owner))
    .put("prompt",goal).put("context",JSONObject().put("status",""))
  private fun pair(q:String,a:String)=JSONObject().put("prompt",q).put("text",a)
    .put("device",false).put("calls",JSONArray()).put("activity",JSONArray())
  private val topic=pair("你知道蓝彗星吗","你说的是哪一种？可能是天体、品牌，或其他含义。请告诉我语境。")
  private val correction=pair("一个乐队","你想让我帮你推荐乐队，还是介绍某个乐队？")
  private val query="""{"tool":"search","target":"网页","value":"蓝彗星 乐队","objective":"辨认可能的乐队","replyTo":2}"""

  private fun plan(input:JSONObject,history:JSONArray,respond:(JSONObject,PlanRepair?)->String):GoalPlan{
    val recent=checkNotNull(RecentDialogue.project(input,history,false))
    val goal=input.getString("prompt")
    return GoalPlan.decide(owner,owner,{false},{false},null,null,recent,goal){profile,repair,rows->
      assertEquals(owner,profile)
      val turn=DialogueReply.attach(JSONObject().put("goal",goal),rows,recent.replyWindow)
      val wire=GoalPlan.request(turn.toString(),repair)
      if(rows!=null){
        assertTrue(DialogueReply.needsPlan(turn))
        assertTrue("replyTo" in wire.getString("system"))
        assertFalse("蓝彗星" in wire.getString("system"))
      }
      respond(JSONObject(wire.getString("input")),repair)
    }
  }

  @Test fun aNaturalQuestionGetsItsOriginalUserMessageBeforeAShortReplyAndLaterCorrection(){
    val first=sdk(topic.getString("prompt"))
    assertNull(RecentDialogue.project(first,JSONArray(),false))
    val initial=DialogueTurn(first,pause=ToolPause())
    initial.first(JSONObject().put("goal",first.getString("prompt")).toString(),GoalPlan.taskRules,ReplyMeter()){
      assertEquals("你知道蓝彗星吗",JSONObject(it).getString("prompt"))
      JSONObject().put("text",topic.getString("text")).put("snapshot","saved").put("calls",JSONArray()).toString()
    }
    val history=JSONArray().put(topic)
    val second=sdk("一个乐队").put("snapshot",initial.reply!!.getString("snapshot"))
    val answer=plan(second,history){turn,repair->
      assertNull(repair)
      assertEquals("一个乐队",turn.getString("goal"))
      val row=turn.getJSONArray("recentDialogue").getJSONObject(0)
      assertEquals("你知道蓝彗星吗",row.getString("prompt"))
      assertEquals(topic.getString("text"),row.getString("text"))
      """{"tool":"chat","replyTo":1}"""
    }
    assertEquals(1,answer.replyDepth)
    assertFalse(answer.continues)
    val plain=checkNotNull(ChatMode.plain(second))
    assertEquals("saved",plain.getString("snapshot"))
    assertTrue(plain.getBoolean("chat_only") && plain.getBoolean("text_only"))
    assertFalse(plain.has("imported"))
    val third=sdk("我是说蓝彗星是指这个")
    val lookup=plan(third,history.put(correction)){turn,repair->
      assertNull(repair)
      assertEquals(third.getString("prompt"),turn.getString("goal"))
      assertEquals(third.getJSONArray("imported").toString(),turn.getJSONArray("recentDialogue").toString())
      assertEquals(2,turn.getInt("replyWindow"))
      query
    }
    assertEquals(2,lookup.replyDepth)
    assertEquals("蓝彗星 乐队",PublicSearch.planned(lookup.steps.single(),third.getString("prompt")).text)
    assertFalse(lookup.continues)
    assertTrue("倒数第 2" in DialogueReply.instruction(lookup.replyDepth))
  }

  @Test fun implicitQuestionsAndOtherTopicsHaveOneRepairBeforeDispatch(){
    for((subject,answer) in listOf("三毛" to "作家","Mercury" to "the planet")){
      val h=JSONArray().put(pair(subject,"请补充你指的类别"))
      var attempts=0
      val result=plan(sdk(answer),h){turn,repair->
        assertEquals(answer,turn.getString("goal"))
        if(++attempts==1)"""{"tool":"ask","value":"你要做什么","replyTo":1}"""
        else {
          assertEquals(PlanRepair.REPLY,repair)
          """{"tool":"chat","replyTo":1}"""
        }
      }
      assertEquals(2,attempts)
      assertEquals(1,result.replyDepth)
    }
  }

  @Test fun missingOrInvalidReferenceCannotErasePriorWordsOrAuthorizeAnotherSearch(){
    val request=sdk("一个乐队")
    var count=0
    val result=plan(request,JSONArray().put(topic)){_,_->
      if(++count==1)"""{"tool":"chat"}""" else query
    }
    assertEquals(2,count)
    assertEquals("chat",result.steps.single().tool)
    assertEquals("你知道蓝彗星吗",request.getJSONArray("imported").getJSONObject(0).getString("prompt"))
    assertNull(ChatMode.plain(request.put("recalled",JSONArray().put("private"))))
  }

  @Test fun cancellationOrAnIndependentQuestionCannotBindAnOlderTask(){
    for(latest in listOf("取消","换个话题，三角形有几条边")){
      val result=plan(sdk(latest),JSONArray().put(topic)){_,_->"""{"tool":"chat","replyTo":0}"""}
      assertEquals(0,result.replyDepth)
      assertFalse(result.continues)
      assertTrue(result.device.isEmpty())
    }
    assertFalse(DialogueReply.needsPlan(DialogueReply.attach(JSONObject(),null,2)))
    assertNull(DialogueReply.directQuestion("""{"tool":"phone","value":"inspect","lookup":{"kind":"file","name":"old"}}"""))
    assertEquals("具体哪类",DialogueReply.directQuestion("""{"steps":[{"tool":"ask","value":"具体哪类"}]}"""))
  }

  @Test fun modelIndexAndExtraSearchStepsCannotOverrideAUserVeto(){
    val denied=pair("不要联网，你知道蓝彗星吗","你说的是哪一种？")
    for(raw in listOf(JSONObject(query).put("replyTo",0),JSONObject(query).put("skill","other"),
      JSONObject().put("steps",JSONArray().put(JSONObject(query)).put(JSONObject(query).put("value","其他词"))))){
      val stopped=plan(sdk("一个乐队"),JSONArray().put(denied).put(correction)){_,_->raw.toString()}
      assertEquals("chat",stopped.steps.single().tool)
      assertTrue(stopped.skill.isEmpty())
    val oldName=pair("代号 OrionAlpha 是什么？","这是一个旧话题。")
    val leaked=plan(sdk("一个乐队"),JSONArray().put(oldName)){_,_->JSONObject(query).put("replyTo",0).toString()}
    assertEquals("chat",leaked.steps.single().tool)
    }
    val stopped=plan(sdk("一个乐队，不要上网"),JSONArray().put(topic)){_,_->JSONObject(query).put("replyTo",1).toString()}
    assertEquals("chat",stopped.steps.single().tool)
    assertFalse(ChatMode.allowPlan(true,false,"",false))
  }

  @Test fun theCompatibilityFallbackKeepsTheSameSnapshotWithoutRegisteringToolsAgain(){
    val pause=ToolPause()
    pause.reject(owner)
    val current=sdk("the planet").put("snapshot","the-same-session")
    val request=checkNotNull(DialogueTurn(current,pause=pause).plainAnswer(current))
    assertTrue(request.getBoolean("text_only") && request.getBoolean("chat_only"))
    assertEquals("the-same-session",request.getString("snapshot"))
    assertEquals("the planet",request.getString("prompt"))
    current.getJSONObject("context").put("observations",true)
    assertNull(ChatMode.plain(current))
  }
}
