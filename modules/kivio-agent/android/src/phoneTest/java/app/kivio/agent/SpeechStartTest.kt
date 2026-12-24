package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SpeechStartTest {
  @Test fun speechDuringHandshakeKeepsItsFirstSamplesAndOrder(){
    val ready=CountDownLatch(1)
    val sent=mutableListOf<Int>()
    SpeechStart(16000,{ready.await()},{true},{sent.add(it.first().toInt())}).use { start->
      val frame=byteArrayOf(13)
      assertFalse(start.offer(frame))
      frame[0]=14
      assertFalse(start.offer(frame))
      frame[0]=0
      assertTrue(sent.isEmpty())
      ready.countDown()
      start.flush()
      assertTrue(start.offer(byteArrayOf(15)))
      assertEquals(listOf(13,14,15),sent)
    }
  }

  @Test fun releaseDuringSetupCancelsConnectionAndDropsPendingAudio(){
    val started=CountDownLatch(1)
    val stopped=CountDownLatch(1)
    val start=SpeechStart(24000,{
      started.countDown()
      try{CountDownLatch(1).await()}finally{stopped.countDown()}
    },{true},{fail("must not send")})
    start.use{
      assertTrue(started.await(2,TimeUnit.SECONDS))
      assertFalse(start.offer(byteArrayOf(7)))
    }
    assertTrue(stopped.await(2,TimeUnit.SECONDS))
    assertTrue(runCatching{start.flush()}.isFailure)
  }

  @Test fun lockOrRevocationStopsTheFlush(){
    var allowed=true
    val ready=CountDownLatch(1)
    val sent=mutableListOf<Int>()
    SpeechStart(16000,{ready.await()},{allowed},{sent.add(it.first().toInt());allowed=false}).use{
      it.offer(byteArrayOf(1));it.offer(byteArrayOf(2))
      ready.countDown()
      assertTrue(runCatching{it.flush()}.isFailure)
      assertEquals(listOf(1),sent)
    }
  }

  @Test fun failedHandshakeNeverUploads(){
    SpeechStart(16000,{error("offline")},{true},{fail("must not send")}).use{
      assertTrue(runCatching{it.offer(byteArrayOf(1));it.flush()}.isFailure)
    }
  }

  @Test fun stalledProviderCannotBuildAnUnboundedQueue(){
    SpeechStart(16000,{CountDownLatch(1).await()},{true},{fail()}).use{
      assertFalse(it.offer(ByteArray(16000*2*8)))
      assertTrue(runCatching{it.offer(byteArrayOf(1))}.isFailure)
    }
  }

  @Test fun fileRecognitionDoesNotAllocateAConnection(){
    val seen=mutableListOf<Int>()
    SpeechStart(16000,null,{true},{seen.add(it.first().toInt())}).use{
      assertTrue(it.offer(byteArrayOf(1)))
      it.flush()
      assertEquals(listOf(1),seen)
    }
  }
}
