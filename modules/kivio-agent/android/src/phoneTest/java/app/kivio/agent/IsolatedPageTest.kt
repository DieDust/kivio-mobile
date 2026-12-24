package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class IsolatedPageTest {
  private val clock=TargetApp("com.google.android.deskclock","Clock")
  private val files=TargetApp("com.google.android.documentsui","Files")
  private val show=GoalStep("phone","clock","stopwatch",surface="background")
  private val goal=OnScreenGoal.isolatedPage(show,clock)!!
  private fun face(selected:Boolean)=ObservedPage(clock.packageId,42,
    listOf(Control(4,"Stopwatch","tab","tab_menu_stopwatch",selected,"20 20 90 55","tap")),
    listOf("Stopwatch","00"),indicators=mapOf("fab" to setOf("Start"),
      "stopwatch_time_wrapper" to emptySet(),"stopwatch_time_text" to setOf("00"),
      "stopwatch_hundredths_text" to setOf("00")))
  private fun ledger()=TaskEvidence().apply{start(listOf(TaskEvidence.Item(clock,"读取秒表",destination=goal)))}

  @Test fun useOnlyExplicitBoundPageIds(){
    assertNull(OnScreenGoal.isolatedPage(show.copy(tool="open"),clock))
    assertNull(OnScreenGoal.isolatedPage(show.copy(surface="visible"),clock))
    assertNull(OnScreenGoal.isolatedPage(show.copy(value="inspect"),clock))
    assertNull(OnScreenGoal.isolatedPage(show.copy(value="",objective="stopwatch"),clock))
    assertNull(OnScreenGoal.isolatedPage(show.copy(target="files"),clock))
    assertNull(OnScreenGoal.isolatedPage(show,clock.copy(packageId="other.clock")))
    assertNull(OnScreenGoal.isolatedPage(show,files))
    assertEquals(goal,OnScreenGoal.isolatedPage(show.copy(surface=""),clock))
  }
  @Test fun zeroRequiresBothCountersAndTheSelectedPage(){
    val p=face(true)
    assertEquals(listOf("秒表读数 0.00"),PageFacts.state(p))
    val missing=listOf("fab","stopwatch_time_wrapper","stopwatch_time_text","stopwatch_hundredths_text")
    for(key in missing)assertTrue(PageFacts.state(p.copy(indicators=p.indicators-key)).isEmpty())
    assertTrue(PageFacts.state(face(false)).isEmpty())
    assertTrue(PageFacts.state(p.copy(indicators=p.indicators+("stopwatch_time_text" to setOf("09")))).isEmpty())
    assertTrue(PageFacts.state(p.copy(blocked=true)).isEmpty())
  }
  @Test fun selectedReadOnlyTabAndPartiallyDrawnFrame(){
    val meter=PageFacts.Clock(clock.packageId)
    for((id,labels) in face(true).indicators)if(id!="stopwatch_hundredths_text")meter.see(id,labels.toList())
    val p=face(false).copy(nodes=emptyList())
    val partial=p.copy(indicators=meter.observed())
    assertTrue(PageFacts.waitForValue(partial,0))
    assertFalse(PageFacts.waitForValue(partial,5))
    assertTrue(PageFacts.state(partial).isEmpty())
    meter.see("stopwatch_hundredths_text",listOf("00"))
    meter.see("tab_menu_stopwatch",listOf("Stopwatch"),selected=false)
    assertTrue(PageFacts.state(p.copy(indicators=meter.observed())).isEmpty())
    meter.see("tab_menu_stopwatch",emptyList(),selected=true)
    assertEquals(listOf("秒表读数 0.00"),PageFacts.state(p.copy(indicators=meter.observed())))
    assertTrue(PageFacts.state(partial).isEmpty())
  }
  @Test fun clockDoesNotInventHiddenFractions(){
    val p=face(true)
    val mask=(p.indicators-"stopwatch_hundredths_text")+("tab_menu_stopwatch" to emptySet<String>())
    val noFraction=p.copy(indicators=mask)
    assertEquals(listOf("秒表读数 00（整秒）"),PageFacts.state(noFraction))
    assertTrue(PageFacts.state(noFraction.copy(indicators=mask-"stopwatch_time_wrapper")).isEmpty())
    assertTrue(PageFacts.state(noFraction.copy(indicators=mask+("stopwatch_time_text" to setOf("10")))).isEmpty())
    assertTrue(PageFacts.state(noFraction.copy(indicators=mask+("stopwatch_hundredths_text" to setOf("?")))).isEmpty())
    assertTrue(PageFacts.state(noFraction.copy(indicators=mask+("left_button" to setOf("??")))).isEmpty())
    val paused=mask+mapOf("left_button" to setOf("Reset"),"stopwatch_time_text" to setOf("01:35"))
    assertEquals(listOf("秒表已暂停","秒表读数 01:35（整秒）"),PageFacts.state(p.copy(indicators=paused)))
  }
  @Test fun aVisibleDialIsBoundToItsExactAppAndActiveDestination(){
    val meter=PageFacts.Clock(clock.packageId)
    meter.see("stopwatch_time_wrapper",emptyList())
    meter.see("stopwatch_time_text",listOf("01:22"))
    assertNull(PageFacts.dialSnapshot(clock.packageId,meter.observed()))
    meter.see("tab_menu_stopwatch",emptyList(),true)
    val fields=meter.observed()
    assertNull(PageFacts.dialSnapshot("other.clock",fields))
    assertNull(PageFacts.dialSnapshot(clock.packageId,fields-"stopwatch_time_wrapper"))
    assertNull(PageFacts.dialSnapshot(clock.packageId,fields+("stopwatch_time_text" to setOf("00","03"))))
    assertNull(PageFacts.dialSnapshot(clock.packageId,fields+("stopwatch_time_text" to setOf("Start"))))
    val task=ledger()
    assertFalse(task.verifyDial(clock,fields))
    task.observe(clock,face(false))
    assertTrue(task.verifyDial(clock,fields))
    assertFalse(task.verifyDial(clock,fields))
    assertTrue(task.directResult().orEmpty().contains("01:22（整秒快照）"))
    val different=TaskEvidence().apply{
      start(listOf(TaskEvidence.Item(clock,"读闹钟",destination=goal.copy(destination="alarms"))))
      observe(clock,face(false))
    }
    assertFalse(different.verifyDial(clock,fields))
  }
  @Test fun isolatedPageNeedsFreshProofBeforeItIsShownAsDone(){
    val ledger=ledger()
    val page=face(false)
    val stage=OnScreenStage(ledger.destination(clock)!!)
    assertFalse(ledger.verifyPage(clock,face(true)))
    ledger.observe(clock,page)
    assertEquals(OnScreenStage.Outcome.Wait,stage.observe(page))
    val action=stage.observe(page) as OnScreenStage.Outcome.Act
    assertEquals("tap",action.decision.type)
    assertEquals(4,action.decision.id)
    assertFalse(ledger.verifyPage(clock,page))
    assertFalse(ledger.verifyPage(clock,face(true).copy(app=files.packageId)))
    assertFalse(ledger.verifyPage(clock,face(true).copy(blocked=true)))
    assertNull(ledger.directResult())
    assertTrue(stage.observe(face(true)) is OnScreenStage.Outcome.Done)
    assertTrue(ledger.verifyPage(clock,face(true)))
    assertTrue(ledger.directResult()!!.contains("0.00"))
    assertEquals("done",ledger.checklist(clock).getJSONObject(0).getString("state"))
    ledger.forgetPages()
    assertNull(ledger.directResult())
  }
  @Test fun revisionAndDeferralBothInvalidateThePageAdapter(){
    for(revise in listOf(false,true)){
      val ledger=ledger()
      ledger.observe(clock,face(true))
      if(revise)assertTrue(ledger.guide(clock,"改查其他信息")) else ledger.deferPage(clock)
      assertNull(ledger.destination(clock))
      assertFalse(ledger.verifyPage(clock,face(true)))
      assertNull(ledger.directResult())
    }
  }
  @Test fun twoApplicationsMustFinishInPlanOrder(){
    val ledger=TaskEvidence()
    ledger.start(listOf(TaskEvidence.Item(files,"打开文件",opening=true),
      TaskEvidence.Item(clock,"读秒表",destination=goal)))
    ledger.observe(clock,face(true))
    assertFalse(ledger.verifyPage(clock,face(true)))
    ledger.observe(files,ObservedPage(files.packageId,18,emptyList(),emptyList()))
    assertTrue(ledger.verifyPage(clock,face(true)))
    val summary=ledger.directResult()!!
    assertTrue(summary.contains("Files"))
    assertTrue(summary.contains("0.00"))
    assertTrue(summary.indexOf("Files") < summary.indexOf("Clock"))
  }
}
