package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class SearchTransportTest {
  @Test fun aBrokenConnectionDoesNotRequestANewPlannerOrChangeTheTask(){
    val repair=mutableListOf<PlanRepair?>()
    var reconnects=0
    val plan=GoalPlan.decide("chat","chat",{false},{reconnects++;true}){_,feedback->
      repair.add(feedback)
      if(repair.size==1)throw PlanFailure.InterruptedWeb()
      """{"tool":"search_web","site":"cobalt.dev","query":"cobalt release table","requireBody":true}"""
    }
    assertEquals(listOf(null,null),repair)
    assertEquals(1,reconnects)
    assertEquals("cobalt.dev",plan.steps.single().requiredSite)
    assertEquals("cobalt release table",plan.steps.single().value)
  }
  @Test fun reconnectIsBoundedByTheExistingBudgetAndCannotRunWhenCancelled(){
    for(stop in listOf(false,true)){
      var attempts=0
      var reconnects=0
      var cancelled=false
      val issue=assertThrows(PlanFailure::class.java){
        GoalPlan.decide("chat","chat",{cancelled},{reconnects++;cancelled=stop;true}){_,_->
          attempts++
          throw PlanFailure.InterruptedWeb()
        }
      }
      assertEquals(if(stop)"cancelled" else "network",issue.kind)
      assertEquals(if(stop)1 else 2,attempts)
      assertEquals(1,reconnects)
    }
  }
}
