package app.kivio.transport

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ResumePoolTest {
  @Test fun backgroundDoesNotInterruptActiveSocketsOrRepeatCleanupOnEveryRetry() {
    var discarded = 0
    val pool = ResumePool { discarded++ }
    pool.beforeDial()
    pool.onBackground()
    pool.onBackground()
    assertEquals(0, discarded)
    repeat(5) { pool.beforeDial() }
    assertEquals(1, discarded)
    pool.onBackground()
    pool.beforeDial()
    assertEquals(2, discarded)
  }

  @Test fun foregroundLinkLossCleansTheIdlePoolExactlyOnceBeforeRedial() {
    var resets = 0
    val pool = ResumePool { resets++ }
    repeat(3) { pool.beforeDial() }
    pool.onTransportLoss()
    pool.onTransportLoss()
    assertEquals(0, resets)
    pool.beforeDial()
    assertEquals(1, resets)
    pool.beforeDial()
    assertEquals(1, resets)
    pool.onBackground()
    pool.onTransportLoss()
    pool.beforeDial()
    assertEquals(2, resets)
  }

  @Test fun twoHostsCannotDialUntilStaleIdleSocketsAreDiscarded() {
    val discarded = AtomicInteger()
    val done = AtomicInteger()
    val started = CountDownLatch(1)
    val live = CountDownLatch(1)
    val pool = ResumePool {
      started.countDown()
      live.await(3, TimeUnit.SECONDS)
      discarded.incrementAndGet()
    }
    pool.onBackground()
    val jobs = List(4) { thread { pool.beforeDial(); if(discarded.get()==1) done.incrementAndGet() } }
    assertTrue(started.await(3, TimeUnit.SECONDS))
    live.countDown()
    jobs.forEach { it.join(3000) }
    assertEquals(1, discarded.get())
    assertEquals(4, done.get())
  }
}
