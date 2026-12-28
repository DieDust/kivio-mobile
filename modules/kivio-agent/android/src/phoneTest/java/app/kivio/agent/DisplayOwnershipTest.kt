package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class DisplayOwnershipTest {
  private val book=DisplayOwnership()
  private fun claim(name:String)=checkNotNull(book.claim(name,2000,88))

  @Test fun cancellationBeforeReadyCannotDispatchOrHandOffResourcesEarly(){
    val first=claim("old")
    book.stop(first)
    assertFalse(book.ready(first,9))
    assertFalse(book.active(first,9))
    book.closed(first,true)
    assertNull(book.claim("new",2000,88))
    assertNull(book.end("old",2000,89,true))
    assertNull(book.end("old",0,88,true))
    assertSame(first,book.end("old",2000,88,true))
    assertNull(book.end("old",2000,88,true))
    assertFalse(book.pending())
  }

  @Test fun displayAndProcessNumbersCanBeReusedWithoutCrossingARelease(){
    val first=claim("old")
    assertTrue(book.ready(first,9))
    assertFalse(book.ready(first,10))
    assertSame(first,book.end("old",2000,88,true))
    assertFalse(book.active(first,9))
    assertTrue(book.pending())
    book.closed(first,true)
    val next=claim("new")
    assertTrue(book.ready(next,9))
    book.stop(first)
    book.lost(first,9,true)
    book.closed(first,true)
    assertNull(book.end("old",2000,88,true))
    assertTrue(book.active(next,9))
    assertFalse(book.active(first,9))
    assertFalse(book.active(next,10))
  }

  @Test fun noReuseAfterUnconfirmedHostOrLocalCleanup(){
    val instance=claim("first")
    assertTrue(book.ready(instance,7))
    assertSame(instance,book.end("first",2000,88,false))
    book.closed(instance,true)
    assertNull(book.claim("second",2000,89))
    book.lost(instance,7,false)
    assertTrue(book.pending())
    book.lost(instance,7,true)
    assertFalse(book.pending())
    val other=claim("other")
    book.closed(other,false)
    book.end("other",2000,88,true)
    assertTrue(book.pending())
  }

  @Test fun theHostReportsTheOutcomeOnceEvenWhenEitherReleaseThrows(){
    for(mask in 0..3){
      val calls=mutableListOf<String>()
      fun release(name:String,bit:Int)=DisplayHost.Release {
        calls+=name
        check(mask and bit==0)
      }
      val result=runCatching{
        DisplayHost.Release.confirm(release("display",1),release("surface",2)){ok->calls+=ok.toString()}
      }
      assertEquals(listOf("display","surface",(mask==0).toString()),calls)
      assertEquals(mask==0,result.isSuccess)
    }
  }

  @Test fun asyncDisplayTeardownAndPreReadyHostDeathRecoverOnceAbsent(){
    val first=claim("async-teardown")
    assertTrue(book.ready(first,11))
    book.closed(first,true)
    // DisplayManagerService has not finished removing display 11 yet when binder death fires.
    book.lost(first,11,false)
    assertTrue(book.pending())
    assertTrue(book.recheck{false})
    // Once DisplayManager confirms display 11 is gone, recheck unlocks the slot.
    assertFalse(book.recheck{it===first && it.display==11})
    assertFalse(book.pending())

    // A host dying between open and ready also unlocks once confirmed dead and absent.
    val second=claim("pre-ready-death")
    book.closed(second,true)
    // Live host (not marked dead) cannot be unlocked by recheck.
    assertTrue(book.recheck{true})
    book.lostBeforeReady(second,false)
    assertTrue(book.pending())
    assertFalse(book.recheck{it===second && it.display==-1})
    assertFalse(book.pending())
  }
}
