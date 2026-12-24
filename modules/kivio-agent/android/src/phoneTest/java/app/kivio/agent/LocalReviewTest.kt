package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class LocalReviewTest {
  @Test fun theSecondReadingCanRejectAnUnrelatedDeviceRequest(){
    val raw=GoalPlan(listOf(GoalStep("status",value="time")))
    val rejected=LocalReview.refine(raw){spec->
      assertSame(LocalReview.readings,spec)
      assertTrue("回答" in spec.options)
      "回答"
    }.steps.single()
    assertEquals("chat",rejected.tool)
    assertEquals("",rejected.value)
    assertTrue(runCatching{LocalReview.refine(raw){"回答、时间"}}.isFailure)
  }
  @Test fun wakeScreenRequiresTwoConsistentPredictionsAndCannotPromoteChat(){
    for(tool in listOf("screen_text","screen_image")){
      val plan=GoalPlan(listOf(GoalStep(tool)))
      val unchanged=LocalReview.refine(plan){spec->
        if(spec===LocalReview.origin)return@refine "画面"
        assertSame(LocalReview.screen,spec)
        assertEquals(listOf("看屏幕","不用看"),spec.options)
        "看屏幕"
      }
      assertEquals(tool,unchanged.steps.single().tool)
      assertEquals("chat",LocalReview.refine(plan){if(it===LocalReview.origin)"画面" else "不用看"}.steps.single().tool)
      for(veto in listOf("对话","设备")){
        assertEquals("chat",LocalReview.refine(plan){
          assertSame(LocalReview.origin,it)
          veto
        }.steps.single().tool)
      }
      assertTrue(runCatching{LocalReview.refine(plan){"电脑任务"}}.isFailure)
    }
    val ordinary=GoalPlan(listOf(GoalStep("chat")))
    assertSame(ordinary,LocalReview.refine(ordinary){error("no upgrade")})
  }

  @Test fun aFullReportAndTheTextOfALivePageCannotBeSubstitutedForOneAnother(){
    fun choose(vararg responses:String):GoalStep{
      val items=responses.iterator()
      val plan=LocalIntent.resolve("查询"){spec->
        items.next().also{assertTrue(it in spec.options)}
      }
      assertFalse(items.hasNext())
      return plan!!.steps.single()
    }
    assertEquals(GoalStep("status",value="all"),choose("手机状态","设备"))
    assertEquals(GoalStep("screen_text"),choose("页面文字","画面","看屏幕"))
    assertEquals(GoalStep("chat"),choose("页面文字","画面","不用看"))
    assertEquals(GoalStep("chat"),choose("页面文字","设备"))
    assertEquals(GoalStep("chat"),choose("页面文字","对话"))
    assertEquals(GoalStep("chat"),choose("手机状态","画面"))
    assertEquals(GoalStep("chat"),choose("手机状态","对话"))
    assertEquals(GoalStep("status",value="time"),choose("时间"))
    assertTrue(runCatching{LocalIntent.resolve("查询"){"页面文字、时间"}}.isFailure)
  }

  @Test fun readingsReportOnlyTheChosenFieldsAndNeverExpandAnUnknownValue(){
    fun selected(fields:String)=LocalReview.refine(GoalPlan(listOf(GoalStep("status",value="all")))){
      if(it===LocalReview.origin)return@refine "设备"
      assertSame(LocalReview.readings,it)
      fields
    }.steps
    assertEquals(listOf("battery","storage"),DeviceReadings.direct(selected("电量、可用空间")))
    assertEquals(listOf("time","memory","charging"),DeviceReadings.direct(selected("时间、内存、充电、时间")))
    assertEquals(DeviceReadings.all,DeviceReadings.direct(selected("手机状态")))
    for(invalid in listOf("","时间、","电量、手机状态","电话","时间、时间、时间、时间、时间、时间"))
      assertTrue(runCatching{selected(invalid)}.isFailure)
  }

  @Test fun computerViewsAreLocalNavigationAndDoNotCarryShellInput(){
    for((label,choice,mode) in listOf(
      Triple("打开电脑终端","电脑终端","terminal"),
      Triple("打开电脑工作区","电脑工作区","open"),
      Triple("打开电脑文件","电脑文件","files"),
      Triple("查询电脑改动","电脑改动","diff"),
      Triple("打开电脑文件","电脑终端","open")
    )){
      val raw="查看我的电脑"
      val apps=LocalGoal.vocabulary(raw,emptyList())
      val plan=LocalGoal.decode(label,raw,apps){ error("no local screen action") }
      val step=LocalReview.refine(plan){ spec->
        assertSame(LocalReview.desktop,spec)
        assertTrue(choice in spec.options)
        choice
      }.steps.single()
      assertEquals("computer",step.tool)
      assertEquals(mode,step.delivery)
      assertEquals("",step.target)
      assertEquals("",step.objective)
      assertEquals("",step.machine)
      assertEquals("",step.value)
    }
  }

  @Test fun aConflictingReviewCannotTransferAnUnrequestedTask(){
    for(delivery in listOf("open","files","diff","terminal","")){
      val raw=GoalPlan(listOf(GoalStep("computer",delivery=delivery)))
      val step=LocalReview.refine(raw){"电脑任务"}.steps.single()
      assertEquals("ask",step.tool)
      assertEquals("",step.delivery)
    }
    val job=GoalPlan(listOf(GoalStep("computer",delivery="request")))
    assertEquals("open",LocalReview.refine(job){"电脑终端"}.steps.single().delivery)
    assertEquals("request",LocalReview.refine(job){"电脑任务"}.steps.single().delivery)
  }

  @Test fun secondReadIsScopedToTheSelectedToolAndRetainsTheOriginalRequest(){
    fun review(tool:String,choice:String)=LocalReview.refine(GoalPlan(listOf(GoalStep(tool)))){spec->
      if(spec===LocalReview.origin)return@refine "设备"
      assertTrue(choice in spec.options)
      assertTrue(spec.grammar.contains("\""+choice+"\""))
      choice
    }.steps.single()
    for((choice,field) in mapOf("电量" to "battery","时间" to "time","可用空间" to "storage","手机状态" to "all"))
      assertEquals(field,review("status",choice).value)
    assertEquals("chat",review("computer","不执行").tool)
    assertEquals("ask",review("computer","手机").tool)
    assertEquals("open",review("computer","电脑终端").delivery)
    val job=LocalReview.refine(GoalPlan(listOf(GoalStep("computer",delivery="request")))){"电脑任务"}.steps.single()
    assertEquals("request",job.delivery)
    val q="请在电脑里整理文件，只给我看方案。"
    assertEquals(q,job.handoff(q).getString("prompt"))
    assertEquals("",job.objective)
    for(steps in listOf(listOf(GoalStep("chat")),listOf(GoalStep("phone","files")),
      listOf(GoalStep("open","clock")),listOf(GoalStep("status"),GoalStep("calculate",value="7*6")))){
      val plan=GoalPlan(steps)
      assertSame(plan,LocalReview.refine(plan){error("unexpected review")})
    }
  }
}
