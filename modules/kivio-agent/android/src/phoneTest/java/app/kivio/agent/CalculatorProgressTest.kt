package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class CalculatorProgressTest {
  private val previous=CalculatorGoal.formula("37×42")!!
  private val goal=CalculatorGoal.formula("32×14")!!
  private val app=TargetApp("org.fossify.math","Calculator")
  private val keys=listOf("3","2","×","1","4","=").mapIndexed { i,label->
    Control(i+1,label,"Button","btn_$label",false,"0 0 10 10","tap")
  }
  private val old=ObservedPage(app.packageId,7,keys,emptyList(),mathInput="37 × 42",mathResult="1,554")
  private fun page(result:String="0")=old.copy(mathInput="",mathResult=result)
  private fun stage()=OnScreenStage(OnScreenGoal(app,"calculate",goal.formula,goal))

  @Test fun settlingKeysCannotBeDispatchedOrRepeated() {
    val run = CalculatorProgress(goal)
    val start = page()
    val key = checkNotNull(goal.next(start))
    val moved = keys.first().copy(bounds="0 5 10 15")
    assertFalse(run.stableKey(start,start.copy(nodes=listOf(moved)+keys.drop(1)),key))
    assertFalse(run.stableKey(start,start.copy(nodes=keys+keys.first().copy(id=20)),key))
    assertFalse(run.stableKey(start,start.copy(window=71),key))
    assertFalse(run.stableKey(start,start.copy(blocked=true),key))
    assertFalse(run.stableKey(start,page("3"),key))
    assertTrue(run.stableKey(start,start,key))
    run.pressed(start,key)
    assertEquals(CalculatorProgress.State.WAIT,run.observe(start))
    assertEquals(CalculatorProgress.State.READY,run.observe(page("3")))
  }

  @Test fun readinessRequiresTheActualInitialKeyAndBlankEntry(){
    val run=CalculatorProgress(goal)
    assertFalse(run.readyAtLaunch(page().copy(nodes=emptyList())))
    assertFalse(run.readyAtLaunch(page().copy(blocked=true)))
    assertFalse(run.readyAtLaunch(page("3")))
    assertFalse(run.readyAtLaunch(old))
    assertFalse(run.readyAtLaunch(page().copy(nodes=keys+keys.first())))
    assertTrue(run.readyAtLaunch(page()))
    val intervals=(0..10).mapNotNull{CalculatorProgress.acknowledgement(it)}
    assertTrue(intervals.first()<100)
    assertTrue(intervals.sum()>=7*260)
    assertEquals(intervals,intervals.sorted())
    assertTrue((0..CalculatorProgress.LAUNCH_ATTEMPTS).sumOf{CalculatorProgress.launchDelay(it)}>=760+12*420)
    val tap=checkNotNull(goal.next(page()))
    run.pressed(page(),tap)
    for(i in intervals)assertEquals(CalculatorProgress.State.WAIT,run.observe(page()))
    assertEquals(CalculatorProgress.State.READY,run.observe(page("3")))
    assertEquals(CalculatorProgress.State.KEEP,run.observe(page("33")))
  }

  @Test fun neverTreatAnOldOrGrowingAnswerAsAnEmptyCalculator(){
    val run=stage()
    assertNull(goal.next(old))
    assertNull(goal.next(old.copy(mathResult="15,543")))
    assertEquals(OnScreenStage.Outcome.Wait,run.observe(old))
    assertEquals(OnScreenStage.Outcome.NewEntry,run.observe(old))
    repeat(10){assertEquals(OnScreenStage.Outcome.Wait,run.observe(old))}
    assertEquals(OnScreenStage.Outcome.Wait,run.observe(page()))
    assertEquals(1,(run.observe(page()) as OnScreenStage.Outcome.Act).decision.id)
    assertTrue(run.observe(old.copy(mathResult="15,543")) is OnScreenStage.Outcome.Stop)
  }

  @Test fun savedProofIsSingleUseShortLivedAndIndependentOfWindowRecreation(){
    fun proof()=PreviousCalculation().apply{remember(0,old,previous,100)}
    val saved=proof()
    assertTrue(saved.consume(0,old.copy(window=22),250))
    assertFalse(saved.consume(0,old,260))
    assertFalse(proof().consume(3,old,150))
    assertFalse(proof().consume(0,old,600101))
    assertFalse(proof().consume(0,old,90))
    assertFalse(proof().consume(0,old.copy(blocked=true),130))
    assertFalse(proof().consume(0,old.copy(mathResult="15543"),130))
    assertFalse(proof().consume(0,old.copy(mathInput="42×37"),130))
    assertFalse(proof().consume(0,old.copy(app="another.app"),130))
  }

  @Test fun doNotAppendToAnUnfinishedExpressionEvenWithTheRightPrefix(){
    for(value in listOf("3","32","32×1","81","15,543","7÷2","32×14")){
      val phase=stage()
      assertTrue(phase.observe(page(value)) is OnScreenStage.Outcome.Stop)
    }
    val run=stage()
    assertEquals(OnScreenStage.Outcome.Wait,run.observe(page()))
    assertTrue(run.observe(page()) is OnScreenStage.Outcome.Act)
    assertTrue(run.observe(page("32")) is OnScreenStage.Outcome.Stop)
  }

  @Test fun aPreviousMatchingEquationCanBeReadWithoutClaimingItAsOurOwn(){
    val input=CalculatorProgress(previous)
    assertEquals(CalculatorProgress.State.VERIFIED,input.observe(old))
    assertFalse(input.submitted)
    assertEquals(CalculatorProgress.State.NEW_ENTRY,input.observe(old.copy(mathResult="15543")))
    assertEquals(CalculatorProgress.State.WAIT,input.observe(page("")))
  }

  @Test fun zeroDecimalAndMultipleIdenticalDigitsRequirePositiveProgress(){
    val calc=CalculatorGoal.formula("0.33×2")!!
    val input=CalculatorProgress(calc)
    val pad=listOf("0",".","3","×","2","=").mapIndexed{i,label->keys[i].copy(label=label,key="btn_$label")}
    for(value in listOf("0","0.","0.3","0.33","0.33×","0.33×2")){
      val current=page(value).copy(nodes=pad)
      assertEquals(CalculatorProgress.State.READY,input.observe(current))
      val next=calc.next(current)!!
      if(value=="0")assertEquals(2,next.id)
      input.pressed(current,next)
      assertEquals(CalculatorProgress.State.WAIT,input.observe(current))
    }
    assertEquals(CalculatorProgress.State.VERIFIED,input.observe(page("0.66").copy(mathInput="0.33×2")))
  }
}
