package app.kivio.agent

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.*
import org.junit.Test

class DisplayIsolationTest {
  private class SystemWindow(
    var reads:MutableList<Int> = mutableListOf(2),
    var exception:Exception? = null
  ): DisplayIsolation.Window {
    var open = true
    var writes = 0
    var attempts = 0
    val waits = mutableListOf<Int>()
    override fun live()=open
    override fun hide(id:Int){
      assertEquals(81,id)
      writes++
      exception?.let{throw it}
    }
    override fun policy(id:Int):Int{
      assertEquals(81,id)
      attempts++
      return if(reads.size>1) reads.removeAt(0) else reads.first()
    }
    fun verify()=DisplayIsolation.verify(81,this){waits.add(it)}
  }
  @Test fun immediateReadyNeverWaitsOrWritesAgain(){
    val window=SystemWindow()
    assertEquals(DisplayIsolation.Result.READY,window.verify())
    assertEquals(1,window.writes)
    assertTrue(window.waits.isEmpty())
  }
  @Test fun noPrimaryOrUnknownDisplay(){
    for(id in listOf(-1,0)){
      val window=SystemWindow()
      assertEquals(DisplayIsolation.Result.CLOSED,DisplayIsolation.verify(id,window){fail()})
      assertEquals(0,window.writes)
    }
  }
  @Test fun newlyCreatedDisplayMayHaveFallbackPolicyUntilCacheRefresh(){
    val lag=SystemWindow(mutableListOf(1,2))
    assertEquals(DisplayIsolation.Result.READY,lag.verify())
    assertEquals(1,lag.writes)
    assertEquals(listOf(16),lag.waits)
    val delayed=SystemWindow(mutableListOf(1,1,0,1,2))
    assertEquals(DisplayIsolation.Result.READY,delayed.verify())
    assertEquals(3,delayed.writes)
    val unknown=SystemWindow(exception=InvocationTargetException(IllegalArgumentException()))
    assertEquals(DisplayIsolation.Result.READY,DisplayIsolation.verify(81,unknown){unknown.exception=null})
    assertEquals(2,unknown.writes)
  }
  @Test fun unrecoveredDisplayNeverGetsAnApp(){
    for(policy in listOf(0,1,-1,3)){
      val window=SystemWindow(mutableListOf(policy))
      assertEquals(DisplayIsolation.Result.PENDING,window.verify())
      assertTrue(window.waits.sum() in 1..800)
    }
    val denied=SystemWindow(exception=InvocationTargetException(SecurityException()))
    assertEquals(DisplayIsolation.Result.DENIED,denied.verify())
    assertEquals(1,denied.writes)
    assertEquals(DisplayIsolation.Result.UNAVAILABLE,SystemWindow(exception=NoSuchMethodException()).verify())
  }
  @Test fun standaloneDisplayNeverNeedsTheApplicationCache() {
    val window = SystemWindow()
    var called = false
    val result = DisplayIsolation.connect(81, { window }, {
      called = true
      throw InvocationTargetException(IllegalStateException("Application memory is not initialized"))
    }, { it as SystemWindow }, { fail() })
    assertFalse(called)
    assertEquals(DisplayIsolation.Result.READY, result)
    assertEquals(1, window.writes)
    assertEquals(1, window.attempts)
  }

  @Test fun cacheIsOnlyAFallbackForUnavailableServiceDiscovery() {
    val window = SystemWindow()
    val fallback = DisplayIsolation.connect(81, { throw NoSuchMethodException() }, { window },
      { it as SystemWindow }, { fail() })
    assertEquals(DisplayIsolation.Result.READY, fallback)
    val unbound = DisplayIsolation.connect(81, { null },
      { throw InvocationTargetException(IllegalStateException("no process cache")) },
      { error("must not attempt to bind") }, { fail() })
    assertEquals(DisplayIsolation.Result.SERVICE, unbound)
    val missing = DisplayIsolation.connect(81, { window }, { error("no retry") },
      { throw NoSuchMethodException() }, { fail() })
    assertEquals(DisplayIsolation.Result.UNAVAILABLE, missing)
    assertEquals(1, window.writes)
  }

  @Test fun cannotRetryAPermissionDenialOrTouchThePrimaryDisplay() {
    val rejected = DisplayIsolation.connect(81,
      { throw InvocationTargetException(InvocationTargetException(SecurityException())) },
      { error("cannot retry denied access") }, { error("cannot bind") }, { fail() })
    assertEquals(DisplayIsolation.Result.DENIED, rejected)
    val writeDenied = DisplayIsolation.connect(81, { SystemWindow(exception = SecurityException()) },
      { error("cannot retry denied operation") }, { it as SystemWindow }, { fail() })
    assertEquals(DisplayIsolation.Result.DENIED, writeDenied)
    val primary = DisplayIsolation.connect(0, { error("invalid display") }, { error("invalid display") },
      { error("invalid display") }, { fail() })
    assertEquals(DisplayIsolation.Result.CLOSED, primary)
  }

  @Test fun cancelledWhileWaiting(){
    val w=SystemWindow(mutableListOf(1,2))
    assertEquals(DisplayIsolation.Result.CLOSED,DisplayIsolation.verify(81,w){w.open=false})
    assertEquals(1,w.attempts)
  }
}
