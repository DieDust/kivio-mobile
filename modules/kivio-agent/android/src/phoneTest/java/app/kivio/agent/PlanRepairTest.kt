package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PlanRepairTest {
  @Test fun retryNamesTheConstraintWithoutIncludingTheRejectedOutput(){
    val invalid=mapOf(
      "" to PlanRepair.EMPTY, "private text" to PlanRepair.FORMAT,
      """{"tool":"private"}""" to PlanRepair.TOOL,
      """{"tool":"open"}""" to PlanRepair.TARGET,
      """{"tool":"phone","target":"clock","surface":"private"}""" to PlanRepair.SURFACE,
      """{"tool":"phone","target":"private","locate":true}""" to PlanRepair.LOOKUP,
      """{"tool":"message","target":"QQ","recipient":"private","objective":"Other","value":"Hi"}""" to PlanRepair.MESSAGE,
      """{"tool":"computer","entity":"private"}""" to PlanRepair.COMPUTER,
      """{"tool":"timer","value":"private"}""" to PlanRepair.TIME,
      """{"tool":"alarm","value":"36:00"}""" to PlanRepair.TIME,
      """{"tool":"ask"}""" to PlanRepair.VALUE,
      """{"tool":"search","target":"private","value":""}""" to PlanRepair.SOURCE,
      """[{"tool":"open","target":"private"},{"tool":"open","target":"private"}]""" to PlanRepair.SEQUENCE)
    for((raw,issue) in invalid){
      val feedback=mutableListOf<PlanRepair?>()
      val plan=GoalPlan.decide("fast","main",{false}){id,reason->
        feedback.add(reason)
        if(id=="fast")raw else """{"tool":"chat"}"""
      }
      assertEquals(raw,listOf(null,issue),feedback)
      assertEquals("chat",plan.steps.single().tool)
      assertTrue(issue.instruction.length in 10..110)
      assertFalse(issue.instruction.contains("private"))
    }
  }
  @Test fun unavailableIsNotAnInvalidPlanAndNoDuplicateOfflinePass(){
    val feedback=mutableListOf<PlanRepair?>()
    GoalPlan.decide("fast","main",{false}){id,reason->
      feedback.add(reason)
      if(id=="fast")throw PlanFailure("timeout")
      """{"tool":"chat"}"""
    }
    assertEquals(listOf(null,PlanRepair.FALLBACK),feedback)
    assertTrue(PlanRepair.FALLBACK.instruction.isEmpty())
    for(model in listOf(OFFLINE,"main")){
      var runs=0
      val failure=runCatching{GoalPlan.decide(model,model,{false}){_,_->runs++;"""{"tool":"clock"}"""}}.exceptionOrNull()
      assertEquals("format",(failure as PlanFailure).kind)
      assertEquals(if(model==OFFLINE)1 else 2,runs)
    }
  }
  @Test fun cancellationStopsTheCorrection(){
    var count=0
    val failure=runCatching{GoalPlan.decide("fast","main",{count>0}){_,_->count++;"""{"tool":"open"}"""}}.exceptionOrNull()
    assertEquals("cancelled",(failure as PlanFailure).kind)
    assertEquals(1,count)
  }
}
