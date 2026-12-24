package app.kivio.agent
import org.junit.Assert.*
import org.junit.Test

class WakeDraftTest {
  private fun plan(tool:String)=GoalPlan(listOf(GoalStep(tool)))
  @Test fun onlyOriginatingSessionCanReviseAnUnpublishedTurn(){
    val job=WakeDraft("session","frame")
    assertFalse(job.replace("newSession","other"))
    assertFalse(job.replace("","other"))
    assertFalse(job.replace("session",""))
    assertTrue(job.replace("session","specific"))
    assertFalse(job.replace("session","also"))
    assertFalse(job.release(plan("phone")))
    assertFalse(job.release(plan("chat")))
    assertFalse(job.reserved("unrelated"))
    assertTrue(job.ownsTicket())
    assertTrue(job.reserved("specific"))
    job.transfer("specific")
    assertFalse(job.reserved("specific"))
    assertFalse(job.ownsTicket())
  }
  @Test fun afterDispatchToolsAndConsentsAreNeverReplayed(){
    for(tool in listOf("open","search","screen_image","screen_text","calendar","calculate","computer","phone")){
      val job=WakeDraft("session","")
      assertTrue(job.release(plan(tool)))
      assertFalse(job.replace("session","guide"))
      assertTrue(job.ownsTicket())
    }
    val chat=WakeDraft("session","same")
    assertTrue(chat.release(plan("chat")))
    assertTrue(chat.replace("session","guide"))
    assertTrue(chat.ownsTicket())
    assertThrows(IllegalStateException::class.java){chat.transfer("other")}
  }
}
