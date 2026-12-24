package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AskChoicesTest {
  private fun ask(vararg names:Any):GoalPlan=GoalPlan.decode(JSONObject()
    .put("tool","ask").put("value","选哪一种？").put("choices",JSONArray(names.toList())).toString())

  @Test fun orderedQuotesInTheUserRequestBecomeTextReplies(){
    val plan=ask("简版","详细版")
    val help=checkNotNull(AskChoices.help(plan.steps.single().value,plan.askOptions,"请按「简版」还是「详细版」的格式写"))
    assertTrue(help.answerOnly)
    assertEquals(listOf("简版","详细版"),help.choices.map{it.name})
    assertEquals("详细版",help.supplement(1,null))
    assertEquals("我的格式",help.supplement(1," 我的格式 "))
    assertNull(help.supplement(2,null))
    assertNull(help.supplement(ReviewSpec.DECLINE,null))
    assertFalse(TaskHelp.appChoice("App?",listOf("One","Two"),true).answerOnly)
  }

  @Test fun structuredAskKeepsAppLookupSeparate(){
    val plan=GoalPlan.decode("""{"steps":[{"tool":"ask","value":"Which?"}],"choices":["Blue","Pink","Green"]}""")
    assertEquals(3,AskChoices.help("Which?",plan.askOptions,"Choose Blue, Pink, or Green")?.choices?.size)
    assertTrue(GoalPlan.decode("""{"tool":"ask","value":"Which?","apps":["A"],"choices":["A","B"]}""").askOptions.isEmpty())
    assertEquals(listOf("A","B"),GoalPlan.decode("""{"tool":"ask","value":"Which?","options":["A","B"]}""").askOptions)
    assertTrue(GoalPlan.decode("""{"tool":"ask","value":"Which?","choices":["B","C"],"options":["A","B"]}""").askOptions.isEmpty())
    assertTrue(GoalPlan.decode("""{"tool":"chat","choices":["A","B"]}""").askOptions.isEmpty())
    assertFalse(ask("C++","C#").encode().contains("choices"))
    assertNotNull(AskChoices.help("Which?",ask("C++","C#").askOptions,"C++ or C#"))
  }

  @Test fun absentInventedAndUnrelatedOptionsLeaveTheFreeFormQuestion(){
    val names=ask("East","West").askOptions
    for(text in listOf("Only East","East was closed. I went West.","NorthEast or West","West or East","East or Western"))
      assertNull(AskChoices.help("Which?",names,text))
    for(plan in listOf(ask(),ask("A"),ask("A","a"),ask("A","B","C","D","E","F"),
      ask("A","B".repeat(25)),ask("A","B\u200e"),ask("A","B\nC"),ask("A",JSONObject().put("label","B")))){
      assertEquals("ask",plan.steps.single().tool)
      assertTrue(plan.askOptions.isEmpty())
    }
  }

  @Test fun preferenceSuggestionsAreSeparateAndNeverExecutable(){
    val plan=GoalPlan.decode("""{"tool":"ask","value":"想看哪种形式？","preferences":["概览","表格","逐项说明"]}""")
    assertTrue(plan.askOptions.isEmpty())
    val help=checkNotNull(AskChoices.preferences("想看哪种形式？",plan.preferences,false))
    assertTrue(help.answerOnly)
    assertEquals("建议选项",help.detail)
    assertEquals("表格",help.supplement(1,null))
    assertEquals("分两段",help.supplement(1,"分两段"))
    assertFalse(plan.encode().contains("preferences"))
    for(extra in listOf("apps","choices","options")){
      val other=GoalPlan.decode("""{"tool":"ask","value":"Which?","preferences":["A","B"],"$extra":["C","D"]}""")
      assertTrue(other.preferences.isEmpty())
      assertTrue(other.askOptions.isEmpty())
      assertTrue(other.appOptions.isEmpty())
    }
    assertTrue(GoalPlan.decode("""{"tool":"ask","value":"Which?","preferences":["A",{"id":2}]}""").preferences.isEmpty())
    assertTrue(GoalPlan.decode("""{"tool":"chat","preferences":["A","B"]}""").preferences.isEmpty())
  }

  @Test fun aSecondQuestionRetainsTheSelectedAppAndAnswerRestrictions(){
    val root=TurnQuestion(JSONObject(),"main","","selector",1L,"给好友发「周五见」。","用哪个应用？")
    val apps=TaskHelp.appChoice("用哪个应用？",listOf("QQ","微信"),false)
    val pick=checkNotNull(apps.pick(root,null))
    val tail=JSONObject()
    val next=checkNotNull(root.further(tail,"selector",2L,"QQ","发给哪位好友？",pick.limit("QQ")))
    assertTrue(next.current(tail,"main","","selector",3L))
    assertEquals("QQ",next.context("selector")!!.getJSONArray("answers").getString(0))
    val limit=checkNotNull(next.limit)
    fun plan(target:String)=GoalPlan(listOf(GoalStep("message",target,"周五见","芝盟")),continues=true)
    assertTrue(limit.accepts(plan("QQ")){it})
    assertFalse(limit.accepts(plan("微信")){it})
    assertFalse(limit.accepts(plan("QQ")){null})
    val third=checkNotNull(next.further(JSONObject(),"selector",4L,"芝盟","用哪个写法？"))
    assertEquals(limit,third.limit)
    assertFalse(third.current(tail,"main","","selector",5L))
    val revised=checkNotNull(apps.pick(next,null)).limit("微信")
    assertTrue(revised.accepts(plan("微信")){it})
    val info=checkNotNull(root.further(JSONObject(),"selector",2L,"表格","要多详细？",TaskHelp.Limit()))
    assertFalse(checkNotNull(apps.pick(info,null)).limit("QQ").accepts(plan("QQ")){it})
    assertNull(next.further(JSONObject(),"different",3L,"芝盟","还有什么？"))
  }

  @Test fun appAndTextLabelsCannotBeMixedAcrossEnvelopes(){
    for(extra in listOf("apps","choices","options","preferences")){
      val plan=GoalPlan.decode("""{"steps":[{"tool":"ask","value":"Which?","apps":["A","B"]}],"$extra":["C","D"]}""")
      assertTrue(plan.appOptions.isEmpty() && plan.askOptions.isEmpty() && plan.preferences.isEmpty())
    }
    val plan=GoalPlan.decode("""{"steps":[{"tool":"ask","value":"Which?"}],"apps":["Notes","Bad\u202EName","notes"]}""")
    assertEquals(listOf("Notes"),plan.appOptions)
  }

  @Test fun onlyAStructuredMissingChannelSelectsLocalMessagingAdapters(){
    fun choices(extra:String)=GoalPlan.decode("""{"tool":"ask","value":"Which service?"$extra}""").appOptions
    val slot=",\"slot\":\"message_app\""
    assertTrue(GoalPlan.decode("""{"tool":"ask","value":"Which?","slot":"message_app"}""").messagePicker)
    assertTrue(choices(slot).isEmpty())
    assertTrue(choices(slot+""","apps":["unavailable","WeChat"]""").isEmpty())
    assertTrue(choices("").isEmpty())
    assertTrue(choices(slot+""","choices":["A","B"]""").isEmpty())
    assertTrue(choices(",\"slot\":\"recipient\"").isEmpty())
  }

  @Test fun otherPreferenceAlsoUsesOriginalRequestAndDoesNotAuthorizeActions(){
    val q=TurnQuestion(JSONObject(),"main","","selector",0L,"比较两种方法","model question")
    val help=checkNotNull(AskChoices.preferences("偏好",listOf("列表","表格"),false))
    val chat=GoalPlan(listOf(GoalStep("chat")))
    for(words in listOf(null,"两个短段")){
      val pick=checkNotNull(help.pick(q,words))
      val reply=checkNotNull(help.supplement(1,words))
      assertTrue(pick.accepts(chat,reply){error("no app access")})
      for(tool in listOf("message","open","phone","approve_message","computer","timer")){
        val plan=GoalPlan(listOf(GoalStep(tool,"QQ")),continues=true)
        assertFalse(pick.accepts(plan,reply){error("no app access")})
      }
      val prompt=q.answerPrompt("selector",chat,reply,true)
      assertTrue(prompt.startsWith(q.goal) && prompt.endsWith(reply))
      assertFalse(prompt.contains("model question"))
      assertEquals(reply,q.answerPrompt("another",chat,reply,true))
      assertEquals(reply,q.answerPrompt("selector",chat,reply,false))
      assertTrue(q.answerPrompt("selector",chat.copy(continues=true),reply,false).startsWith(q.goal))
    }
  }

  @Test fun aChosenAppMustMatchTheCurrentInstalledTargetAfterReplanning(){
    val q=TurnQuestion(JSONObject(),"main","","main",0L,"给好友发消息","选择应用")
    val help=TaskHelp.appChoice("选择应用",listOf("QQ","WeChat"),false)
    val pick=checkNotNull(help.pick(q,null))
    assertNull(help.pick(q,"不同应用"))
    val apps=listOf(TargetApp("com.tencent.mm","WeChat"),TargetApp("com.tencent.mobileqq","改过名称的应用"))
    fun resolve(name:String)=TaskRouter.options(listOf(name),apps).singleOrNull()
    assertEquals("QQ",resolve("QQ"))
    val plan=GoalPlan(listOf(GoalStep("message","微信","你好","小本")),continues=true)
    assertTrue(pick.accepts(plan,"WeChat",::resolve))
    assertFalse(pick.accepts(plan,"QQ",::resolve))
    assertFalse(pick.accepts(plan,"WeChat"){null})
    assertFalse(pick.accepts(plan.copy(continues=false),"WeChat",::resolve))
    assertFalse(pick.accepts(plan.copy(tail=GoalStep("timer")),"WeChat",::resolve))
    assertFalse(pick.accepts(GoalPlan(listOf(GoalStep("phone","微信"),GoalStep("open","QQ")),continues=true),"WeChat",::resolve))
    assertFalse(pick.accepts(GoalPlan(listOf(GoalStep("approve_message")),continues=true),"WeChat",::resolve))
  }

  @Test fun pickingNeverApprovesSendingOrAnotherAction(){
    for(tool in listOf("message","approve_message","cancel_message","phone","open","screen_image","computer","timer","linux"))
      assertFalse(AskChoices.informational(GoalPlan(listOf(GoalStep(tool)))))
    assertFalse(AskChoices.informational(GoalPlan(listOf(GoalStep("chat")),tail=GoalStep("timer"))))
    assertTrue(AskChoices.informational(GoalPlan(listOf(GoalStep("chat")))))
    assertTrue(AskChoices.informational(ask("A","B")))
  }

  @Test fun repliesStayWithTheExactUnexpiredClarification(){
    val first=JSONObject()
    val question=TurnQuestion(first,"profile","actor","model",50L,"Compare A or B","Which?")
    assertTrue(question.current(first,"profile","actor","model",51L))
    assertFalse(question.current(JSONObject(),"profile","actor","model",51L))
    assertFalse(question.current(first,"other","actor","model",51L))
    assertFalse(question.current(first,"profile","actor","other",51L))
    assertFalse(question.current(first,"profile","actor","model",50L+SetupTicket.TTL))
    val more=checkNotNull(question.further(JSONObject(),"model",60L,"B","What format?"))
    assertEquals("Compare A or B\nB",more.words)
    assertNull(more.message)
    assertNull(more.context("another"))
  }
}
