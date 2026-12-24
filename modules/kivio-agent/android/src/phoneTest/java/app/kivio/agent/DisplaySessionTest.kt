package app.kivio.agent

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.*
import org.junit.Test

class DisplaySessionTest {
  private val checks=listOf(DisplayTasks.DISPLAY_CHECK,DisplayTasks.USER_CHECK,
    DisplayTasks.LOCK_CHECK,DisplayTasks.CLIENT_CHECK)

  private class Session(var rejected:Int=0,var error:Throwable?=null):DisplayLaunch.Session {
    val queried=mutableListOf<Int>()
    private fun query(code:Int):Boolean {
      queried+=code
      if(rejected!=code)return true
      error?.let{throw it}
      return false
    }
    override fun display()=query(DisplayTasks.DISPLAY_CHECK)
    override fun primaryUser()=query(DisplayTasks.USER_CHECK)
    var state=DisplayTasks.OK
    override fun lockState()=if(query(DisplayTasks.LOCK_CHECK))state else DisplayTasks.LOCKED
    override fun owner()=query(DisplayTasks.CLIENT_CHECK)
  }

  @Test fun aValidLeaseDoesNotCacheUserOrLockStateAcrossChecks(){
    val session=Session()
    assertEquals(DisplayTasks.OK,DisplayLaunch.check(session))
    assertEquals(checks,session.queried)
    val failures=listOf(DisplayTasks.STALE,DisplayTasks.INACTIVE_USER,DisplayTasks.LOCKED,DisplayTasks.STALE)
    for((index,check) in checks.withIndex()){
      session.queried.clear()
      session.rejected=check
      assertEquals(failures[index],DisplayLaunch.check(session))
      assertEquals(checks.take(index+1),session.queried)
    }
  }

  @Test fun aMissingContextOrBrokenFrameworkIsNotProofOfAnUnlockedDevice(){
    for(check in checks){
      for(error in listOf(NullPointerException(),IllegalStateException(),NoClassDefFoundError())){
        assertEquals(check,DisplayLaunch.check(Session(check,error)))
      }
      assertEquals(DisplayTasks.DENIED,DisplayLaunch.check(Session(check,InvocationTargetException(SecurityException()))))
    }
  }

  @Test fun lockReplyIsScopedAndCannotRequestAnAlternateLaunch(){
    val session=Session()
    for(state in listOf(DisplayTasks.OK,DisplayTasks.LOCKED,DisplayTasks.STALE,
      DisplayTasks.LOCK_CHECK,DisplayTasks.MISSING_TASK_API,DisplayTasks.NO_COMMAND,
      DisplayTasks.CONFIRMED,0,-1,Int.MAX_VALUE)){
      session.queried.clear()
      session.state=state
      val expected=if(state in setOf(DisplayTasks.OK,DisplayTasks.LOCKED,DisplayTasks.STALE))state
        else DisplayTasks.LOCK_CHECK
      assertEquals(expected,DisplayLaunch.check(session))
      assertEquals(if(state==DisplayTasks.OK)checks else checks.dropLast(1),session.queried)
    }
  }

  @Test fun appChecksFreshLockStateAndRevocationAroundEachRead(){
    var live=true
    var count=0
    fun probe(screen:Int=7)=DisplayAuthority.lockState(screen,{live && screen==7}){++count==1}
    for(other in listOf(-1,0,6,8))assertEquals(DisplayTasks.STALE,probe(other))
    assertEquals(0,count)
    assertEquals(DisplayTasks.OK,probe())
    assertEquals(DisplayTasks.LOCKED,probe())
    assertEquals(DisplayTasks.LOCK_CHECK,DisplayAuthority.lockState(7,{live}){error("unavailable")})
    assertEquals(DisplayTasks.LOCK_CHECK,DisplayAuthority.lockState(7,{live}){throw NoClassDefFoundError()})
    assertEquals(DisplayTasks.STALE,DisplayAuthority.lockState(7,{live}){live=false;true})
    assertEquals(DisplayTasks.STALE,probe())
    assertEquals(2,count)
  }

  @Test fun ambiguousDispatchStatesNeverOfferAnotherLaunchOrInspectAnOldTask(){
    val arrival=DisplayArrival()
    for(code in checks+listOf(DisplayTasks.INACTIVE_USER,DisplayTasks.LOCKED,DisplayTasks.ENTRY_QUERY,
      DisplayTasks.DISPATCH_ERROR,DisplayTasks.REPLY_ERROR,DisplayTasks.VERIFY_ERROR,
      DisplayTasks.APP_LAUNCH_ERROR,DisplayTasks.COMMAND_ERROR,DisplayTasks.HOST_ERROR)){
      assertFalse(arrival.mayOfferMain(code))
      assertEquals(code,DisplayLaunch.confirm(code,true,{error("unexpected task lookup")},{fail()}))
      assertEquals(code,DisplayLaunch.failure(code,IllegalStateException()))
      assertEquals(DisplayTasks.DENIED,DisplayLaunch.failure(code,SecurityException()))
    }
  }

  @Test fun failuresHaveDistinctMessagesWithoutRawExceptions(){
    val arrival=DisplayArrival()
    val codes=checks+listOf(DisplayTasks.INACTIVE_USER,DisplayTasks.LOCKED,DisplayTasks.ENTRY_QUERY,
      DisplayTasks.DISPATCH_ERROR,DisplayTasks.REPLY_ERROR,DisplayTasks.VERIFY_ERROR,
      DisplayTasks.APP_LAUNCH_ERROR,DisplayTasks.HOST_ERROR)
    for(english in listOf(true,false)){
      val messages=codes.map{
        val code=DisplayLaunch.failure(it,IllegalStateException("private diagnostic"))
        arrival.launchFailure("Demo","shizuku",code,english)
      }
      assertEquals(codes.size,messages.distinct().size)
      assertTrue(messages.all{"Shizuku" in it && "Demo" in it && "private" !in it})
    }
  }
}
