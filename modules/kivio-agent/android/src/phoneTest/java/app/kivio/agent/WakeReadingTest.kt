package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WakeReadingTest {
  @Test fun lateScreenCallbacksHaveABoundAndNeverNeedAFreshCapture(){
    assertTrue(WakeReading.waiting(10,false,false,false))
    assertTrue(WakeReading.waiting(200,true,false,true))
    assertFalse(WakeReading.waiting(201,true,false,false))
    assertFalse(WakeReading.waiting(201,false,true,true))
    assertFalse(WakeReading.waiting(WakeReading.ARRIVAL,false,false,false))
    assertFalse(WakeReading.waiting(-1,false,false,true))
    assertEquals(60000L,WakeReading.TTL)
  }
  @Test fun permissionIsNotACommandAndMissingEvidenceIsNotAnAnswer(){
    assertTrue(WakeReading.look("""{"state":"look"}"""))
    assertNull(WakeReading.reply("""{"state":"look"}"""))
    assertTrue(checkNotNull(WakeReading.reply("""{"state":"ask","text":"Which of the two questions?"}""")).ask)
    val ok=checkNotNull(WakeReading.reply("""{"state":"answer","text":"x = 4"}"""))
    assertFalse(ok.ask)
    assertEquals("x = 4",ok.text)
    for(invalid in listOf("ok","""{"state":"answer","text":" "}""","""{"state":"answer","text":4}""",
      """{"state":"answer","text":"x"}{"state":"look"}""","""{"state":"send","text":"never"}""")){
      assertFalse(WakeReading.look(invalid))
      assertNull(WakeReading.reply(invalid))
    }
  }
  @Test fun closeReleasesOnceAndNeverRecyclesAnImageWhileOcrIsStillUsingIt(){
    val freed=mutableListOf<Any>()
    val first=Any()
    val old=WakeResource(first){freed.add(it)}
    assertTrue(old.owns(first))
    assertFalse(old.owns(Any()))
    assertSame(first,old.borrow())
    assertSame(first,old.borrow())
    old.close()
    assertTrue(old.owns(first))
    assertNull(old.borrow())
    assertTrue(freed.isEmpty())
    old.release()
    assertTrue(freed.isEmpty())
    val next=Any()
    val replacement=WakeResource(next){freed.add(it)}
    old.release()
    old.close()
    assertFalse(old.owns(first))
    assertEquals(listOf(first),freed)
    replacement.close()
    assertNull(replacement.borrow())
    replacement.close()
    assertEquals(listOf(first,next),freed)
  }
  @Test fun aMissingDiagramCanUseOneAlreadyApprovedImageButNeverOnATextOnlyRequest(){
    for(raw in listOf("""{"state":"look"}""","""{"state":"ask","text":"Could you show the diagram?"}""")){
      assertTrue(WakeReading.retryWithImage(raw,true))
      assertFalse(WakeReading.retryWithImage(raw,false))
    }
    assertFalse(WakeReading.retryWithImage("""{"state":"answer","text":"3"}""",true))
    assertFalse(WakeReading.retryWithImage("invalid",true))
  }
  @Test fun oldChatsCannotBeFedToAnythingElseInTheSamePlan(){
    val good="""{"tool":"history","objective":"以前对话","value":"花园"}"""
    assertEquals("history",GoalPlan.decode(good).steps.single().tool)
    for(tool in listOf("screen_text","phone","message","status","search")){
      assertTrue(runCatching{GoalPlan.decode("""[$good,{"tool":"$tool","target":"clock"}]""")}.isFailure)
    }
    assertTrue(runCatching{GoalPlan.decode("""{"tool":"history"}""")}.isFailure)
  }
}
