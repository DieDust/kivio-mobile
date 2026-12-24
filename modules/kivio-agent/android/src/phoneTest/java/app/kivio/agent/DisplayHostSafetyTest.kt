package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class DisplayHostSafetyTest {
  @Test fun protectTheVisiblePrimaryTaskEvenWhenAnotherPackageCoversItsBase(){
    fun occupied(top:String?,base:String?)=DisplayLaunch.primaryMatch("mock.chat",top,base,32,null)
    assertTrue(occupied("mock.chat","other.app"))
    assertTrue(occupied("other.app","mock.chat"))
    assertTrue(occupied(null,"mock.chat"))
    assertTrue(occupied("mock.chat",null))
    assertFalse(occupied("mock.chat.tools","other.app"))
    assertFalse(occupied(null,null))
  }

  @Test fun aCoveredTaskOrAnotherInstanceCannotConfirmTheMove(){
    fun moved(top:String?,id:Int,expected:Int=32)=
      DisplayLaunch.primaryMatch("mock.chat",top,"mock.chat",id,expected)
    assertTrue(moved("mock.chat",32))
    assertFalse(moved("other.app",32))
    assertFalse(moved(null,32))
    assertFalse(moved("mock.chat",33))
    assertFalse(moved("mock.chat",0,0))
    assertFalse(moved("mock.chat",-1,-1))
  }

  @Test fun aClaimedSurfaceIsReleasedEvenIfIdentityChecksPreventCreation(){
    val steps=mutableListOf<String>()
    DisplayHost.Release.finish(null,{steps.add("surface")},{steps.add("end")})
    assertEquals(listOf("surface","end"),steps)
    steps.clear()
    DisplayHost.Release.finish(null,null){steps.add("end")}
    assertEquals(listOf("end"),steps)
  }

  @Test fun eachCleanupRunsExactlyOnceAfterAnyFailure(){
    for(mask in 0..7){
      val steps=mutableListOf<String>()
      fun action(name:String,bit:Int)=DisplayHost.Release {
        steps.add(name)
        if((mask and bit)!=0)throw IllegalStateException(name)
      }
      val outcome=runCatching {
        DisplayHost.Release.finish(action("display",1),action("surface",2),action("end",4))
      }
      assertEquals(listOf("display","surface","end"),steps)
      assertEquals(mask==0,outcome.isSuccess)
    }
  }
}
