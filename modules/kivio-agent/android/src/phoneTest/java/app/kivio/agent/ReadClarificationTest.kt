package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Production planner and receipt checker, with a local scripted exchange. */
class ReadClarificationTest {
  private val weather=TargetApp("org.example.weather","Weather")
  private val other=TargetApp("org.example.other","Other")
  private val goal=TaskEvidence.Item(weather,"天气怎样")
  private val forecast="岳阳楼区 · 多云 · 43°F · 22:30 更新"
  private val saved=ObservedPage(weather.packageId,10,emptyList(),listOf("已保存",forecast))
  private val cover=saved.copy(text=listOf("定位服务不可用"))
  private val question="可以用已保存地点的结果吗？"
  private var ticks=0L
  private fun proof(vararg goals:TaskEvidence.Item)=TaskEvidence{ticks}.apply{
    start(goals.toList().ifEmpty{listOf(goal)})
    observe(weather,saved)
  }
  private fun TaskEvidence.answer(before:ObservedPage=saved,now:ObservedPage=before,reply:String="可以"){
    askRead(weather,before,now,question)
    assertTrue(guide(weather,reply))
  }
  private fun TaskEvidence.prior(page:ObservedPage=cover)=guidedPages(weather,page,emptyList())
  private fun TaskEvidence.forecastRef(page:ObservedPage=cover)=references(weather,page,prior(page)).singleOrNull{it.quote==forecast}

  @Test fun theAnswerCarriesTheActualQuestionAndStableWordsAcrossAChangedPage(){
    val checker=proof()
    checker.answer()
    ticks+=3400
    val prior=checker.prior()
    val refs=checker.references(weather,cover,prior)
    val trail=PageProgress().apply{clarification=checker.clarification(weather,cover,prior)}
    val planner=AgentPlanner{request->
      val messages=request.getJSONArray("messages")
      val state=JSONObject(messages.getJSONObject(1).getString("content"))
      val context=state.getJSONObject("clarification")
      assertEquals(question,context.getString("question"))
      assertEquals("可以",context.getString("reply"))
      assertEquals(1,context.getInt("step"))
      val priorPage=context.getJSONArray("priorObservations").getJSONObject(0)
      assertEquals(1,priorPage.getInt("page"))
      assertEquals(3,priorPage.getInt("observedSecondsAgo"))
      assertTrue(messages.getJSONObject(0).getString("content").contains("不授予权限"))
      val id=refs.indexOfFirst{it.quote==forecast}+1
      assertTrue(id>0)
      val output=JSONObject().put("type","done").put("value","已保存的地点显示多云，当前位置未核实")
        .put("checks",JSONArray().put(JSONObject().put("step",1).put("ref",id)))
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",output.toString()))))
    }
    val answer=planner.decide(JSONObject().put("model","fixture"),guidedPrompt(goal.objective,"可以"),
      listOf(weather),weather,cover,emptyList(),false,null,prior,requirements=checker.requirements(listOf(weather)),
      references=refs,trail=trail)
    assertEquals(1,answer.checks.single().page)
    assertEquals(0,checker.count)
    checker.accept(weather,cover,cover,answer.checks,prior)
    assertEquals(1,checker.count)
    assertNull(checker.clarification(weather,cover,prior))
  }

  @Test fun unchangedPageUsesLiveEvidenceAndASecondSupplementCanUseAnEarlierVerifiedPage(){
    val checker=proof()
    checker.record(weather,saved)
    checker.answer(cover)
    assertNotNull(checker.forecastRef())
    checker.answer(cover,reply="可以用的，刚刚我都看到了")
    val prior=checker.prior()
    assertEquals("可以用的，刚刚我都看到了",checker.clarification(weather,cover,prior)!!.getString("reply"))
    assertNotNull(checker.forecastRef())
    assertNull(checker.forecastRef(saved)!!.page)
    assertTrue(checker.prior(saved).none{forecast in it.text})
  }

  @Test fun userAndModelWordsCannotTurnIntoEvidenceAndAChangeDuringInferenceDropsOnlyStaleLines(){
    val checker=proof()
    checker.askRead(weather,saved,saved.copy(text=listOf("已保存","雨")),"已定位到另一个城市")
    assertTrue(checker.guide(weather,"晴天，温度 25 度"))
    val prior=checker.prior()
    assertEquals(listOf("已保存"),prior.map{it.text})
    for(unsupported in listOf(forecast,"雨","已定位到另一个城市","晴天，温度 25 度")){
      checker.accept(weather,cover,cover,listOf(TaskEvidence.Claim(1,unsupported,1)),prior)
      assertEquals(0,checker.count)
    }
  }

  @Test fun aQuestionCannotCarryAReceiptAcrossGoalsAppsOrATaskRestart(){
    val checker=proof(goal,TaskEvidence.Item(weather,"其他地点"),TaskEvidence.Item(other,"查资料"))
    checker.answer()
    val prior=checker.prior()
    assertEquals(1,checker.forecastRef()!!.step)
    val elsewhere=cover.copy(app=other.packageId)
    checker.observe(other,elsewhere)
    assertNull(checker.clarification(other,elsewhere,prior))
    assertTrue(checker.references(other,elsewhere,prior).none{it.quote==forecast})
    for(step in listOf(2,3))checker.accept(weather,cover,cover,listOf(TaskEvidence.Claim(step,forecast,1)),prior)
    checker.accept(other,elsewhere,elsewhere,listOf(TaskEvidence.Claim(1,forecast,1)),prior)
    assertEquals(0,checker.count)
    checker.start(listOf(goal))
    checker.observe(weather,cover)
    checker.accept(weather,cover,cover,listOf(TaskEvidence.Claim(1,forecast,1)),prior)
    assertEquals(0,checker.count)
    assertNull(checker.clarification(weather,cover,prior))
  }

  @Test fun expiryAndRevocationInvalidateEvenAnAlreadyOfferedReference(){
    for(revoke in listOf(false,true)){
      ticks=0L
      val checker=proof()
      checker.answer()
      val ref=checker.forecastRef()!!
      val prior=checker.prior()
      if(revoke)checker.forgetPages() else ticks+=120001L
      checker.accept(weather,cover,cover,listOf(ref),prior)
      assertEquals(0,checker.count)
      assertNull(checker.clarification(weather,cover,prior))
      assertNull(checker.forecastRef())
    }
  }

  @Test fun repeatedRepliesCannotRefreshAnOldObservation(){
    val checker=proof()
    checker.answer()
    ticks+=100000
    checker.answer(cover)
    assertNotNull(checker.forecastRef())
    ticks+=21000
    assertNull(checker.forecastRef())
    assertNotNull(checker.clarification(weather,cover,checker.prior()))
  }

  @Test fun aStableHeadingCarriesLocationContextButIsNotAWeatherResult(){
    val checker=proof()
    val place="保存地点 · 岳阳楼区"
    checker.answer(saved.copy(text=listOf(place,"多云 43°F"),headings=setOf(place)))
    val prior=checker.prior()
    assertTrue(prior.single().text.contains(place))
    val refs=checker.references(weather,cover,prior)
    assertTrue(refs.any{it.quote=="多云 43°F"})
    assertFalse(refs.any{it.quote==place})
    checker.accept(weather,cover,cover,listOf(TaskEvidence.Claim(1,place,1)),prior)
    assertEquals(0,checker.count)
  }

  @Test fun aCompactQuestionAppearsOnlyOnceAndDoesNotDemandARoute(){
    val brief=TaskHelp.clarification(question,false)
    assertEquals(question,brief.title)
    assertEquals("",brief.detail)
    val explanation="I can only see the saved location. Would you like me to check another location?"
    val long=TaskHelp.clarification(explanation,true)
    assertNotEquals(explanation,long.title)
    assertEquals(explanation,long.detail)
  }

  @Test fun privateDraftBlockedAndMismatchedWindowsDoNotCrossThePause(){
    for(page in listOf(saved.copy(blocked=true),saved.copy(hasDraft=true),saved.copy(hasEditor=true),
        saved.copy(text=listOf("验证码",forecast)),saved.copy(text=listOf("123456789012345",forecast)),
        saved.copy(window=11),saved.copy(app=other.packageId))){
      val checker=proof()
      checker.answer(saved,page)
      assertNull(checker.clarification(weather,cover,checker.prior()))
      assertNull(checker.forecastRef())
    }
  }
}
