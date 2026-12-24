package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PendingWakeReplyTest {
  @Test fun nothingPersistsAcrossTurnsAndNoAnswerIsRedisplayed(){
    val pending=PendingWakeReply()
    val a=Any()
    val b=Any()
    pending.submit(a)
    assertFalse(pending.take(a,20))
    pending.complete(b,30)
    assertFalse(pending.take(a,40))
    pending.complete(a,50)
    assertTrue(pending.take(a,51))
    assertFalse(pending.take(a,52))
    pending.submit(b)
    pending.complete(b,60)
    pending.submit(a)
    assertFalse(pending.take(b,65))
    pending.complete(a,70)
    assertFalse(pending.take(b,71))
    assertFalse(pending.take(a,72))
  }
  @Test fun identityAndMonotonicExpiryGuardTheReply(){
    val pending=PendingWakeReply()
    val first=String(charArrayOf('a'))
    val second=String(charArrayOf('a'))
    for((turn,now,expected) in listOf(Triple(second,1L,false),Triple(first,0L,false),
        Triple(first,300000L,true),Triple(first,300001L,false))){
      pending.submit(first)
      pending.complete(first,1L)
      assertEquals(expected,pending.take(turn,now))
    }
  }
}
