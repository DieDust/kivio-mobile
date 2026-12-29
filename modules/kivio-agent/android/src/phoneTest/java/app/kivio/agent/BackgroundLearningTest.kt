package app.kivio.agent

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackgroundLearningTest {
  private val host=Any()
  private val queue=BackgroundLearning(host,2)
  private fun CountDownLatch.awaitWork()=assertTrue("background operation timed out",await(5,TimeUnit.SECONDS))
  private fun drain(){
    val done=CountDownLatch(1)
    assertTrue(queue.submit(queue.stamp,{true},{Unit},{Unit},{_,_->done.countDown()}))
    done.awaitWork()
  }

  @Test fun aBusyTurnDefersPublicationButRevocationAndExplicitEditsStillWin(){
    for(scenario in listOf("idle","revoked","edited")){
      val published=AtomicInteger()
      var busy=true
      var current=true
      assertTrue(queue.submitWhenIdle(queue.stamp,{current},{busy},{1},{it},{_,_->published.incrementAndGet()}))
      drain()
      assertEquals(0,published.get())
      synchronized(host){
        if(scenario=="revoked")queue.invalidate()
        if(scenario=="edited")current=false
        busy=false
        queue.resume()
        queue.resume()
      }
      drain()
      assertEquals(scenario,if(scenario=="idle")1 else 0,published.get())
    }
  }

  @Test fun delayedWorkHoldsNeitherTheHostMonitorNorTheReplyThread(){
    val started=CountDownLatch(1)
    val release=CountDownLatch(1)
    val worker=AtomicReference<Thread>()
    val caller=Thread.currentThread()
    val wrote=AtomicInteger()
    try{
      synchronized(host){
        assertTrue(queue.submit(queue.stamp,{true},{1},{
          worker.set(Thread.currentThread())
          started.countDown()
          release.awaitWork()
          it
        },{_,_->wrote.incrementAndGet()}))
      }
      started.awaitWork()
      assertNotSame(caller,worker.get())
      synchronized(host){
        assertEquals(1L,release.count)
        assertEquals(0,wrote.get())
        queue.invalidate()
      }
    }finally{release.countDown()}
    drain()
    assertEquals(0,wrote.get())
  }

  @Test fun consecutiveVerifiedRunsReadTheLatestBookAndEmitJustOneTemplate(){
    val done=CountDownLatch(3)
    var raw=MobileSkills.empty().toString()
    val ticket=queue.stamp
    val methods=listOf("battery","storage")
    synchronized(host){
      repeat(3){
        assertTrue(queue.submit(ticket,{true},{raw},{before->
          MobileSkills.learn(JSONObject(before),methods)?.toString()
        },{before,next->
          assertEquals(raw,before)
          raw=next
          done.countDown()
        }))
      }
    }
    done.awaitWork()
    val book=JSONObject(raw)
    assertEquals(3,book.getJSONArray("patterns").getJSONObject(0).getInt("count"))
    assertEquals(1,book.getJSONArray("custom").length())
    assertNotNull(MobileSkills.reusable(book,methods))
    assertFalse(raw.contains("recordId"))
  }

  @Test fun changedOwnerOrConsentAndInvalidTicketsCannotWrite(){
    var allowed=true
    val writes=AtomicInteger()
    val starts=AtomicInteger()
    val old=queue.stamp
    queue.invalidate()
    assertTrue(queue.submit(old,{true},{starts.incrementAndGet()},{it},{_,_->writes.incrementAndGet()}))
    assertTrue(queue.submit(queue.stamp,{allowed},{1},{
      synchronized(host){allowed=false}
      it
    },{_,_->writes.incrementAndGet()}))
    drain()
    assertEquals(0,starts.get())
    assertEquals(0,writes.get())
  }

  @Test fun noInlineExecutionOnOverflowAndFailuresDoNotPoisonTheQueue(){
    val started=CountDownLatch(1)
    val release=CountDownLatch(1)
    val processed=CountDownLatch(2)
    val leaked=AtomicInteger()
    try{
      assertTrue(queue.submit(queue.stamp,{true},{1},{
        started.countDown()
        release.awaitWork()
        if(it==1)error("optional hint failed")
        it
      },{_,_->leaked.incrementAndGet()}))
      started.awaitWork()
      repeat(2){
        assertTrue(queue.submit(queue.stamp,{true},{1},{it},{_,_->processed.countDown()}))
      }
      assertFalse(queue.submit(queue.stamp,{true},{1},{leaked.incrementAndGet()},{_,_->leaked.incrementAndGet()}))
    }finally{release.countDown()}
    processed.awaitWork()
    assertEquals(0,leaked.get())
  }
}
