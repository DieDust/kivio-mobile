package app.kivio.agent

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Pure host contracts. No real tasks, input events or command execution. */
class DisplayBackTest {
  private val pkg="com.twitter.android"
  private val entry="$pkg/.Alias"
  private val base="$pkg/.Main"
  private val profile="$pkg/.Profile"
  private fun frame(display:Int=9,id:Int=54,user:Int=0,depth:Int=2,visible:Boolean=true,
                    children:IntArray?=intArrayOf(id),top:String?=profile,bottom:String?=base)=
    DisplayLaunch.Back.Stack(display,id,user,depth,visible,children,top,bottom)
  private val home=frame(0,12,depth=1,top="other/.Home",bottom="other/.Home")
  private val first=frame(depth=1,top=base)
  private val initial=DisplayLaunch.Back.before(9,listOf(home))
  private fun grant()=checkNotNull(DisplayLaunch.Back.bind(9,entry,base,initial,listOf(home,first)))
  private class Lease:DisplayLaunch.Session{
    var active=true
    var primary=true
    var locked=false
    var client=true
    override fun display()=active
    override fun primaryUser()=primary
    override fun lockState()=if(locked)DisplayTasks.LOCKED else DisplayTasks.OK
    override fun owner()=client
  }

  @Test fun preexistingTasksAndUnverifiedLaunchesHaveNoNavigationGrant(){
    assertEquals(DisplayTasks.HANDOFF+1,DisplayTasks.BACK)
    assertNull(DisplayLaunch.Back.before(0,listOf(home)))
    assertNull(DisplayLaunch.Back.before(9,null))
    assertNull(DisplayLaunch.Back.before(9,emptyList()))
    assertNull(DisplayLaunch.Back.before(9,listOf(home,first)))
    assertNull(DisplayLaunch.Back.before(9,listOf(home,frame(display=2,visible=false))))
    val previous=DisplayLaunch.Back.before(9,listOf(frame(0,11,children=intArrayOf(54),top=null,bottom=null)))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,previous,listOf(first)))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,null,listOf(first)))
    assertNull(DisplayLaunch.Back.bind(9,"other/.Alias",base,initial,listOf(first)))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,initial,null))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,initial,listOf(frame())))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,initial,listOf(frame(depth=1,top=profile))))
    assertNull(DisplayLaunch.Back.bind(9,entry,base,initial,listOf(first,first)))
    assertNotNull(grant())
  }

  @Test fun noOtherTaskUserPackageOrUnprovablePreviousActivityReceivesBack(){
    for(scene in listOf(frame(display=0),frame(display=-1),frame(display=10),frame(id=45),
        frame(user=1),frame(visible=false),frame(depth=1),frame(depth=3),frame(depth=0),
        frame(children=null),frame(children=intArrayOf(53)),frame(children=intArrayOf(54,55)),
        frame(top=null),frame(bottom=null),frame(top="other/.Profile"),frame(bottom="other/.Main"),
        frame(top="$pkg.extra/.Profile"),frame(bottom="$pkg/.Other"),frame(top=base),frame(top=entry))){
      assertEquals(DisplayTasks.STALE,grant().run(9,pkg,entry,Lease(),{listOf(scene)},{error("not our previous page")}))
    }
    for(scene in listOf(listOf(home,frame(),frame(id=43)),listOf(frame(),frame(display=0)),
      listOf(frame(),frame(display=10)),emptyList(),null)){
      assertEquals(DisplayTasks.STALE,grant().run(9,pkg,entry,Lease(),{scene},{error("multiple or missing tasks")}))
    }
    for((id,app,target) in listOf(Triple(0,pkg,entry),Triple(-1,pkg,entry),Triple(10,pkg,entry),
      Triple(9,"other",entry),Triple(9,pkg,base),Triple(9,pkg,"other/.Alias"))){
      assertEquals(DisplayTasks.STALE,grant().run(id,app,target,Lease(),{error("wrong owner")},{error("unexpected input")}))
    }
  }

  @Test fun pauseLockAndNavigationChangesDuringTheRoundTripRetireTheGrant(){
    for(lease in listOf(Lease().apply{locked=true},Lease().apply{active=false},
      Lease().apply{primary=false},Lease().apply{client=false})){
      assertNotEquals(DisplayTasks.OK,grant().run(9,pkg,entry,lease,{listOf(frame())},{error("invalid lease")}))
    }
    for(changed in listOf(frame(top="$pkg/.Different"),frame(depth=3),frame(id=88),null)){
      val permit=grant()
      var reads=0
      assertEquals(DisplayTasks.STALE,permit.run(9,pkg,entry,Lease(),{
        if(++reads==1)listOf(frame()) else changed?.let{listOf(it)}
      },{error("stale preflight")}))
      assertEquals(DisplayTasks.STALE,permit.run(9,pkg,entry,Lease(),{error("already consumed")},{error("retry")}))
    }
    val paused=Lease()
    var reads=0
    assertEquals(DisplayTasks.STALE,grant().run(9,pkg,entry,paused,{
      if(++reads==2)paused.active=false
      listOf(frame())
    },{error("lease ended during metadata refresh")}))
    val locked=Lease()
    reads=0
    assertEquals(DisplayTasks.LOCKED,grant().run(9,pkg,entry,locked,{
      if(++reads==2)locked.locked=true
      listOf(frame())
    },{error("locked during metadata refresh")}))
  }

  @Test fun exactlyOneFixedDisplayKeyEvenOnFailureOrALostReply(){
    for(id in listOf(0,-1,Int.MIN_VALUE)){
      assertThrows(IllegalArgumentException::class.java){DisplayLaunch.Back.command(id)}
    }
    for(result in listOf(DisplayTasks.OK,DisplayTasks.COMMAND_TIMEOUT,DisplayTasks.UNVERIFIED,-1)){
      val permit=grant()
      var count=0
      val answer=runCatching{
        permit.run(9,pkg,entry,Lease(),{listOf(home,frame())},{display->
          count++
          assertEquals(listOf("/system/bin/input","-d","9","keyevent","4"),DisplayLaunch.Back.command(display).toList())
          if(result<0)throw java.io.IOException()
          result
        })
      }
      if(result<0)assertTrue(answer.exceptionOrNull() is java.io.IOException) else assertEquals(result,answer.getOrThrow())
      assertEquals(DisplayTasks.STALE,permit.run(9,pkg,entry,Lease(),{error("retry")},{error("second event")}))
      assertEquals(1,count)
    }
  }

  @Test fun ambiguousCommandResponsesNeverConfirmNavigation(){
    class Input(val status:Int,val text:String,val duration:Long):Process(){
      var closed=false
      override fun getInputStream()=ByteArrayInputStream(text.toByteArray())
      override fun getErrorStream()=ByteArrayInputStream(byteArrayOf())
      override fun getOutputStream()=ByteArrayOutputStream()
      override fun waitFor()=error("unbounded wait")
      override fun waitFor(timeout:Long,unit:TimeUnit)=duration<=unit.toMillis(timeout)
      override fun exitValue()=status
      override fun destroy(){closed=true}
    }
    for((process,expected) in listOf(Input(0,"",100) to DisplayTasks.OK,
      Input(1,"",100) to DisplayTasks.UNVERIFIED,Input(0,"unknown option -d",100) to DisplayTasks.UNVERIFIED,
      Input(0,"",2000) to DisplayTasks.COMMAND_TIMEOUT)){
      assertEquals(expected,DisplayLaunch.await(process,true))
      assertTrue(process.closed)
    }
  }
}
