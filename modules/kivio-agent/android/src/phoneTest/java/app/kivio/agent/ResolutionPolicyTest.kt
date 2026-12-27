package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ResolutionPolicyTest {
  private val owner="same-chat"
  @Test fun aBrokenPlannerCanYieldAnIndependentIdentificationWithoutAThirdDecisionOrTools(){
    val goal="你听说过青山湖剧院吗？"
    val malformed=PlanFailure("format")
    for(reason in listOf(malformed,PlanFailure("empty"))){
      val plan=checkNotNull(ResolutionPolicy.unplannedAnswer(goal,reason,false))
      assertEquals(listOf(GoalStep("chat")),plan.steps)
      assertNull(ResolutionPolicy.unplannedAnswer(goal,reason,true))
    }
    for(reason in listOf("plan_auth","locked","cancelled","network","sources","plan_limit"))
      assertNull(ResolutionPolicy.unplannedAnswer(goal,PlanFailure(reason),false))
    for(text in listOf("帮我打开地图","你知道我的联系人吗","你知道官网的原文吗","介绍一下今天的天气",
        "你知道甲乙和丙丁吗","帮我找一下这个","What is my account?","Who is online?",
        "你知道这周天气吗","你知道当前汇率吗","What is next month’s schedule?"))
      assertNull(text,ResolutionPolicy.unplannedAnswer(text,malformed,false))
    val input=JSONObject().put("prompt",goal).put("context",JSONObject().put("native_planned",true))
    val answer=ChatMode.unplannedAnswer(input)
    assertTrue(answer.getBoolean("chat_only") && answer.getBoolean("text_only"))
    assertFalse(input.has("chat_only") || input.has("text_only"))
    for(field in listOf("snapshot","dialogue","recalled","imported"))
      assertTrue(runCatching{ChatMode.unplannedAnswer(JSONObject(input.toString()).put(field,"private"))}.isFailure)
  }
  @Test fun aRepeatedPublicChoiceCanOnlyContinueTheLiteralSubjectAlreadySupplied(){
    val original="查一下这个设计项目的来历"
    val current="我说的是 Copper Sky"
    val reference=ResearchFollowUp.Read(original,"Sky",current,unresolved=true)
    val clue=recent(gap(original,"Copper Sky | Copper Earth"),current)?.clue(owner)
    val ask=GoalPlan(listOf(GoalStep("ask",value="请选择一个项目")),continues=true,
      askOptions=listOf("Copper Sky","Copper Earth"))
    assertTrue(ResolutionPolicy.answered(ask,reference,clue))
    assertEquals("Copper Sky",ResolutionPolicy.recover(current,original,clue){error("no extra model")}?.steps?.single()?.value)
    for(other in listOf(ask.copy(askOptions=listOf("Sky","Earth")),ask.copy(askOptions=listOf("Copper sky","Copper Sky")),
        ask.copy(appOptions=listOf("Reader")),ask.copy(learnChoice=true),ask.copy(preferences=listOf("yes")),
        ask.copy(steps=listOf(GoalStep("phone"))),ask.copy(imageAfterSearch=true))){
      assertFalse(ResolutionPolicy.answered(other,reference,clue))
    }
    assertFalse(ResolutionPolicy.answered(ask,reference,null))
    assertFalse(ResolutionPolicy.answered(ask,null,clue))
    assertFalse(ResolutionPolicy.answered(ask,ResearchFollowUp.Read(original,"",current,true),clue))
    assertFalse(ResolutionPolicy.answered(ask,ResearchFollowUp.Read(original,"Sky",current,false),clue))
  }
  private fun gap(question:String,answer:String)=JSONObject()
    .put("prompt",question).put("text",answer).put("completed",false).put("device",true)
    .put("calls",JSONArray()).put("receipt",true).put("activity",JSONArray()
      .put(JSONObject().put("kind","plan"))
      .put(JSONObject().put("kind","search").put("state","partial").put("target","网页")))
  private fun recent(row:JSONObject,current:String)=RecentDialogue.project(JSONObject().put("prompt",current)
    .put("provider",JSONObject().put("id",owner)),JSONArray().put(row),pending=false)

  @Test fun aUserSuppliedNameSurvivesAnUnfinishedPublicReceiptAcrossScripts(){
    for((user,old,subject) in listOf(
      Triple("我想了解你提到的 Ms. Blue Comet 这个乐队","| 蓝彗星小姐（Ms. BLUE COMET） | 摘要 |","Ms. Blue Comet"),
      Triple("我是指Northwind Labs的项目","| Northwind Labs | SkyArc |","Northwind Labs"),
      Triple("我选星海研究院","介绍「星海研究院」和「极地站」","星海研究院"),
      Triple("I meant Blue Planet","| BLUE PLANET | Summary |","Blue Planet")
    )){
      val prev="帮我介绍一下这个公开项目"
      val row=gap(prev,old+"\nPRIVATE_PAYLOAD")
      val context=checkNotNull(recent(row,user))
      assertNull(context.clue("other"))
      assertEquals(subject,context.clue(owner))
      assertFalse("PRIVATE_PAYLOAD" in context.read(owner).toString())
      val follow=ResearchFollowUp.Read(prev,"project",user,true,true)
      assertEquals(subject,follow.reference(context,owner).getString("candidate"))
      val resolved=ResolutionPolicy.recover(user,prev,context.clue(owner)){error("extra model")}
      val raw=checkNotNull(resolved).steps.single().json().toString()
      val step=GoalPlan.decode(raw).steps.single()
      assertEquals("search",step.tool)
      assertEquals("网页",step.target)
      assertEquals(subject,step.value)
      assertTrue(step.requireBody && prev in step.objective && "PRIVATE_PAYLOAD" !in raw)
    }
  }

  @Test fun sharedConversationPhrasesAndCategoriesAreNotCompetingEntities(){
    val question="你知道星矢档案馆吗？"
    val name="Dr. Blue Sky"
    val turn="就是你说的那个"+name+"这个档案馆"
    for(text in listOf("你说的应该是 DR. BLUE SKY。","就是你说的那个 Dr. Blue Sky。",
        "你说的就是 DR. BLUE SKY。这个档案馆仅是可能的候选。")){
      val context=checkNotNull(recent(gap(question,text),turn))
      assertEquals(name,context.clue(owner))
      assertTrue(ResolutionPolicy.confirmation(turn,question,context.clue(owner)))
    }
    assertNull(ResolutionPolicy.sharedSpan("就是你说的那个 Blue Sky 和 Nova", "你说的应该是 Blue Sky 或 Nova",question))
    assertNull(ResolutionPolicy.sharedSpan(turn,"你说的是另一家机构。",question))
    assertEquals("Blue Sky",ResolutionPolicy.sharedSpan("I meant Blue Sky","I meant the observatory Blue Sky."))
  }

  @Test fun mergedScopeRetainsTheShapeOfTheLatestTurnButNoAdditionalAuthority(){
    val subject="你知道蓝色档案馆吗？"
    val prompt="我说的是 Blue Sky"
    val ref=ResearchFollowUp.Read(subject,"Archive",prompt,true)
    val step=GoalStep("search","网页","Blue Sky archives","核对名称",requireBody=true)
    val query=PublicSearch.planned(step,"$prompt $subject")
    assertFalse(query.nameLookup)
    val focused=ref.focus(query)
    assertEquals("bluesky",focused.nameKey)
    assertEquals(query,focused.copy(nameKey=null))
    assertSame(query,ResearchFollowUp.Read(subject,"",prompt,true).focus(query))
    assertSame(query,ResearchFollowUp.Read(subject,"Archive",prompt+" 的开放时间",true).focus(query))
    val restricted=query.copy(requiredSite="blue.dev")
    assertSame(restricted,ref.focus(restricted))
  }

  @Test fun onlyAnUnqualifiedPublicConfirmationCanReuseANamedSubject(){
    val previous="你听说过蔚蓝档案馆吗？"
    val name="Blue Planet"
    val correction="就是你提到的那个 Blue Planet 这个档案馆"
    val plan=ResolutionPolicy.recover(correction,previous,name){error("No extra decision")}
    assertTrue(ResolutionPolicy.confirmation(correction,previous,name))
    assertEquals(name,plan?.steps?.single()?.value)
    assertFalse(plan!!.steps.single().requireBody)
    for(turn in listOf("我指的是 Blue Planet 的开放时间","我指的是 Blue Planet 和 Nova",
      "打开 Blue Planet","我指的是 Blue Planet 官网","不是 Blue Planet","我指的是 Blue Planet 并下载")){
      assertFalse(turn,ResolutionPolicy.confirmation(turn,previous,name))
    }
    assertFalse(ResolutionPolicy.confirmation(correction,"查一下档案馆的官网原文",name))
    assertFalse(ResolutionPolicy.confirmation(correction,previous,"Other Name"))
  }

  @Test fun unresolvedAnswersAreNotSearchAuthorityForUnrelatedOrRestrictedTurns(){
    val user="我说的是 Northwind Labs"
    val answer="Northwind Labs"
    for(row in listOf(
      gap("只在指定平台查一下",answer),
      gap("介绍这个公司",answer).put("privateResult",true),
      gap("介绍这个公司",answer).put("priorProvider",true),
      gap("介绍这个公司",answer).apply{getJSONArray("activity").put(JSONObject().put("kind","phone"))},
      gap("介绍这个公司",answer).apply{getJSONArray("activity").getJSONObject(1).put("target","X (Web)")},
      gap("介绍这个公司","https://example.org/NorthwindLabs")
    ))assertNull(recent(row,user)?.clue(owner))
    assertNull(ResolutionPolicy.sharedSpan("Northwind 和 Blue Planet","Northwind | Blue Planet"))
    for(task in listOf("不是 Northwind","不要再搜 Northwind","付款给 Northwind","send Northwind","打开 Northwind","Northwind 账户"))
      assertNull(ResolutionPolicy.recover(task,"上轮问题","Northwind"){error("unsafe retry")})
    assertFalse(ResearchFollowUp.Read("指定网站","","继续",true).unrestricted)
  }

  @Test fun recoveryIsReadOnlyAndRequiresTheUsersOwnSubject(){
    val task="帮我查查 Northwind 的历史"
    val good="""{"tool":"search_web","query":"Northwind"}"""
    assertEquals("Northwind",ResolutionPolicy.recover(task,null,null){good}?.steps?.single()?.value)
    assertEquals("chat",ResolutionPolicy.recover("再解释简短一点",null,null){"""{"tool":"chat"}"""}?.steps?.single()?.tool)
    for(command in listOf("""{"tool":"phone","target":"app"}""","""{"tool":"approve_message"}""",
        """{"tool":"search_web","query":"Unrelated"}""","""{"tool":"search_web","query":"Northwind","url":"https://example.org"}""",
        """{"tool":"chat","steps":[]}""","{}","invalid")){
      assertNull(ResolutionPolicy.recover(task,null,null){command})
    }
    assertTrue(ResolutionPolicy.informationOnly(GoalPlan(listOf(GoalStep("ask",value="谁？")))))
    assertFalse(ResolutionPolicy.informationOnly(GoalPlan(listOf(GoalStep("ask")),askOptions=listOf("a","b"))))
  }
}
