package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlanSequenceTest {
  private fun decide(raw:String)=GoalPlan.decide("m","m",{false}){_,_->raw}
  private val file="""{"tool":"phone","target":"园地","value":"inspect","objective":"查审核结果","lookup":{"kind":"file","name":"季度报表.pdf"}}"""
  private val post="""{"tool":"message","target":"QQ","objective":"芝萌","value":"我到了"}"""
  private val next="""{"tool":"timer","value":"10","objective":"十分钟"}"""
  private val calc="""{"tool":"calculate","target":"calculator","value":"2*11"}"""

  @Test fun evidenceIsDifferentFromLocation(){
    val read=decide(file)
    val a=read.device.single().lookup!!
    assertFalse(a.locate)
    assertTrue(a.mayRead("季度报表.pdf"))
    assertFalse(a.mayRead("季度报表.apk"))
    assertFalse(a.mayRead("季度报表.exe.pdf"))
    val beside=JSONObject(file).put("locate",true)
    assertTrue(decide(beside.toString()).device.single().lookup!!.locate)
    beside.getJSONObject("lookup").put("locate",false)
    assertTrue(runCatching{decide(beside.toString())}.isFailure)
    assertTrue(runCatching{decide(JSONObject(file).put("locate","true").toString())}.isFailure)
  }
  @Test fun missingAppAsksForJustOneSlot(){
    val obj=JSONObject(file).apply{remove("target")}
    val step=decide(obj.toString()).steps.single()
    assertEquals("ask",step.tool)
    assertTrue(step.value.contains("应用"))
    assertTrue(step.value.contains("季度报表.pdf"))
  }
  @Test fun oneStepCannotArmAnUnrelatedFollowUp(){
    val p=decide("[$post,$next]")
    assertEquals("我到了",MessageRequest.decode(p)?.content)
    assertEquals("10",PlanSequence.timer(p.tail!!,"先发消息，再设十分钟计时",p.steps.single()))
    assertNull(PlanSequence.timer(p.tail!!,"先发消息，再设二十分钟计时",p.steps.single()))
    assertNull(PlanSequence.timer(p.tail!!,"先发消息，再设十分钟或者九分钟计时",p.steps.single()))
    assertNull(PlanSequence.timer(p.tail!!,"先发消息，再设0小时，十分钟计时",p.steps.single()))
    assertNull(PlanSequence.timer(p.tail!!,"先发消息，内容是十分钟",p.steps.single().copy(value="十分钟")))
    assertNull(GoalPlan.decode(p.encode()).tail)
    for(raw in listOf("[$next,$post]","[$post,$calc]","[$calc,$post]","[$post,$next,$next]","[$next,$calc]"))
      assertTrue(runCatching{decide(raw)}.isFailure)
    val give=decide("""[$calc,{"tool":"open","target":"园地"}]""")
    assertEquals("open",give.tail?.tool)
    assertEquals("calculate",give.steps.single().tool)
    assertNull(decide("""[$calc,{"tool":"open","target":"园地","surface":"background"}]""").tail)
  }

  @Test fun nextStepIsLiveAndSingleUse(){
    val owner=Any()
    val job=PlanSequence.Pending(owner,GoalStep("timer",value="10"),"timer","10","时间","a","b","m","sensitive",120)
    assertFalse(job.available(Any(),"a","b","m","sensitive",130))
    assertFalse(job.available(owner,"a","c","m","sensitive",130))
    assertFalse(job.available(owner,"a","b","q","sensitive",130))
    assertFalse(job.available(owner,"a","b","m","full",130))
    assertFalse(job.available(owner,"a","b","m","sensitive",120+SetupTicket.TTL))
    assertTrue(job.available(owner,"a","b","m","sensitive",130))
    assertTrue(job.consume())
    assertFalse(job.consume())
    assertFalse(job.available(owner,"a","b","m","sensitive",135))
  }
  @Test fun preserveAnswersWithoutInferringAuthority(){
    val first=JSONObject()
    val second=JSONObject()
    val q=TurnQuestion(first,"main","bot","main",11,"查小本发的消息","在哪个应用？",configured="selector")
    assertTrue(q.current(first,"main","bot","selector",30))
    assertFalse(q.current(first,"main","bot","other",30))
    assertNull(q.context("selector"))
    val q2=q.further(second,"main",33,"园地","备注是？")!!
    assertTrue(q2.current(second,"main","bot","selector",42))
    val body=q2.context("main")!!
    assertEquals("园地",body.getJSONArray("answers").getString(0))
    val x=decide(JSONObject(file).put("continues",true).toString())
    assertTrue(q2.continuation("main",x,"小笨").contains("园地"))
    assertEquals("小笨",q2.continuation("main",x.copy(continues=false),"小笨"))
    assertEquals("小笨",q2.continuation("other",x,"小笨"))
    assertEquals("小笨",q2.continuation("main",decide(JSONObject(post).put("continues",true).toString()),"小笨"))
  }
  @Test fun fuzzyAppNamesNeverLaunchWithoutAChoice(){
    val apps=listOf(TargetApp("fictional.a","飞行笔记"),TargetApp("fictional.b","飞行影像"))
    val words="帮我打开飞行笔计"
    val options=TaskRouter.unresolved(listOf(GoalStep("open","飞行笔计")),apps,words,false){
      when(it){"飞行笔计","飞行笔记"->"feixingbiji";else->"feixingyingxiang"}
    }!!
    assertEquals("飞行笔记",options.supplement(0,null))
    assertNull(options.supplement(-1,null))
    assertNull(TaskRouter.bind("飞行笔计",apps,words))
    assertNull(TaskRouter.bind("飞行",apps.take(1),"打开飞行"))
    assertEquals(apps.first(),TaskRouter.bind("飞行笔记",apps,"打开飞行笔记"))
  }
}
