package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class MathSequenceTest {
  private val math=TargetApp("org.fossify.math","Calculator")
  private val clock=TargetApp("com.android.deskclock","Clock")
  private val equation=CalculatorGoal.formula("19*7")!!
  private val keypad=listOf(Control(1,"7","Button","btn_7",false,"0 0 10 10","tap"))
  private val result=ObservedPage(math.packageId,3,keypad,listOf("133"),mathInput="19 × 7",mathResult="133")
  private val time=ObservedPage(clock.packageId,8,emptyList(),listOf("19:19.82"))
  private fun proof(open:Boolean=false)=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(math,"19*7",calculation=equation),TaskEvidence.Item(clock,"读秒表",open)))
  }

  @Test fun unchangedKeysDoNotMeanThatInputMadeNoProgress(){
    val old=result.copy(mathInput="",mathResult="19×")
    val live=old.copy(mathResult="19×7")
    val tap=Decision("tap",1)
    assertEquals(old.structure,live.structure)
    assertNotEquals(old.actionState,live.actionState)
    assertTrue(live.changedSince(old,tap))
    assertFalse(live.stillApplies(old,tap))
    assertFalse(old.changedSince(old,tap))
    assertFalse(live.copy(blocked=true).changedSince(old,tap))
    assertFalse(live.copy(app="elsewhere").changedSince(old,tap))
    assertFalse(old.copy(mathResult="").changedSince(old,tap))
  }

  @Test fun verifiedFirstStepDoesNotEndCalculationAndClockTask(){
    val proof=proof()
    assertFalse(proof.verifyCalculation(math,result,true))
    proof.observe(math,result)
    assertSame(equation,proof.calculation(math))
    assertFalse(proof.verifyCalculation(math,result,false))
    assertFalse(proof.verifyCalculation(math,result.copy(mathInput="7*19"),true))
    assertFalse(proof.verifyCalculation(math,result.copy(app=clock.packageId),true))
    assertFalse(proof.verifyCalculation(math,result.copy(blocked=true),true))
    proof.accept(math,result,result,listOf(TaskEvidence.Claim(1,"133")),emptyList())
    assertEquals(0,proof.count)
    assertTrue(proof.verifyCalculation(math,result,true))
    assertFalse(proof.verifyCalculation(math,result,true))
    assertEquals(clock,proof.nextApp())
    assertNull(proof.directResult())
    val data=proof.requirements(listOf(math,clock))
    assertEquals("19×7 = 133",data.getJSONObject(0).getString("verifiedCalculation"))
    assertFalse(data.getJSONObject(1).getBoolean("checked"))
    proof.observe(clock,time)
    assertEquals(listOf(2),proof.review().missing)
    proof.accept(clock,time,time,listOf(TaskEvidence.Claim(2,"19:19.82")),emptyList())
    assertTrue(proof.review().missing.isEmpty())
    assertNull(proof.directResult())
    proof.clear()
    assertNull(proof.calculation(math))
    assertNull(proof.nextApp())
  }

  @Test fun allLocalStepsRequireProofAndMayFinishWithoutSendingScreenData(){
    val proof=proof(true)
    proof.observe(math,result)
    assertTrue(proof.verifyCalculation(math,result,true))
    assertNull(proof.directResult())
    proof.observe(clock,time)
    assertTrue(proof.directResult()!!.contains("133"))
    assertTrue(proof.directResult()!!.contains("Clock"))
  }

  @Test fun unfamiliarCalculatorReturnsToModelWithoutReportingSuccess(){
    val proof=proof()
    proof.observe(math,result)
    proof.deferCalculation(math)
    assertNull(proof.calculation(math))
    assertEquals(listOf(1,2),proof.review().missing)
    assertFalse(proof.verifyCalculation(math,result,true))
    assertNull(proof.directResult())
  }
}
