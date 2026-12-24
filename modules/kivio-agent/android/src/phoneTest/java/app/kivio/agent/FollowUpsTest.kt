package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class FollowUpsTest {
  private val a=FollowUp.make(" first ","chat:a")
  private val b=FollowUp.make("second","chat:a")
  private val c=FollowUp.make("third","chat:a")
  private val queue=FollowUps().add(a).add(b).add(c)
  @Test fun survivesReopenKeepsOrderAndNeverLeaksScopeToRows(){
    assertEquals(queue.entries,FollowUps.decode(queue.encode()).entries)
    assertEquals("first",queue.entries.first().text)
    assertFalse(queue.publicValues().toString().contains("chat:a"))
    assertNull(queue.available("chat:b"))
  }
  @Test fun movingToFrontIsStableAndOnlyRemovesOneEntry(){
    val promoted=queue.first(c.id)
    assertEquals(listOf(c.id,a.id,b.id),promoted.entries.map{it.id})
    assertEquals(listOf(a,b),promoted.drop(c.id).entries)
    assertEquals(listOf(a,c),queue.drop(b.id).entries)
    assertEquals(3,promoted.first(c.id).entries.size)
    assertTrue(runCatching{queue.add(b)}.isFailure)
  }
  @Test fun blankAndOversizeMessagesRejected(){
    assertTrue(runCatching{FollowUp.make("  ","c")}.isFailure)
    assertTrue(runCatching{FollowUp.make("a".repeat(8001),"c")}.isFailure)
    assertTrue(guidedPrompt("用户任务","改为三条").endsWith("改为三条"))
  }
  @Test fun aStaleCompletionCannotStealAGuideOrDrainAnotherThread(){
    val run=FollowUpRun()
    run.arm("A","r1",c.id)
    assertNull(run.guide("A","r2"))
    assertNull(run.guide("B","r1"))
    assertEquals(c.id,run.guide("A","r1"))
    run.arm("A","r2")
    assertFalse(run.owns("A","r1"))
    assertTrue(run.owns("A","r2"))
    run.clear()
    assertFalse(run.owns("A","r2"))
    assertFalse(FollowUpRun().owns("A","r2"))
  }
}
