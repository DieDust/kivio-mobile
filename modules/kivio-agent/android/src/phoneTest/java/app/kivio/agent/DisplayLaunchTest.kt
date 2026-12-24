package app.kivio.agent

import android.content.pm.PackageManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DisplayLaunchTest {
  @Test fun aFrameworkLeasePrecedesShizukuAndLegacyFailuresCannotConfirmALaunch(){
    val setup=TaskSetup(true,false,true,"authorized",true,true,systemDisplay=true)
    assertEquals("lsposed",setup.availableMode)
    assertEquals("shizuku",setup.copy(systemDisplay=false).availableMode)
    assertEquals("root",setup.copy(rootConfigured=true).availableMode)
    assertFalse(DisplayAuthority.allows(setup.mode,2000))
    assertFalse(DisplayAuthority.allows(setup.copy(systemDisplay=false).mode,1000))
    assertEquals(1,DisplayTasks.OK)
    assertEquals(3,DisplayTasks.UNSUPPORTED)
    for(old in 2..6){
      assertNotEquals(old,DisplayTasks.CONFIRMED)
      assertNotEquals(old,DisplayTasks.MISSING_TASK_API)
      assertEquals(old,DisplayLaunch.confirm(old,true,{error("legacy failure")},{fail()}))
    }
  }

  @Test fun explicitlyEnabledAliasOverridesOnlyItsManifestDefault(){
    assertTrue(DisplayLaunch.enabled(false,PackageManager.COMPONENT_ENABLED_STATE_ENABLED))
    assertFalse(DisplayLaunch.enabled(false,PackageManager.COMPONENT_ENABLED_STATE_DEFAULT))
    assertTrue(DisplayLaunch.enabled(true,PackageManager.COMPONENT_ENABLED_STATE_DEFAULT))
    for(state in listOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,99)){
      assertFalse(DisplayLaunch.enabled(true,state))
    }
  }

  @Test fun androidWarningsForWarmTasksAreNotFailuresButKeepingAnotherActivityIs(){
    val start="Starting: Intent { cmp=mock.chat/.SecurityExceptionAlias }\n"
    assertEquals(DisplayTasks.OK,DisplayLaunch.response(0,start))
    for(warning in listOf("intent has been delivered to currently running top-most instance.",
        "its current task has been brought to the front")){
      assertEquals(DisplayTasks.OK,DisplayLaunch.response(0,start+"Warning: Activity not started, "+warning))
    }
    assertEquals(DisplayTasks.BLOCKED,DisplayLaunch.response(0,start+
      "Warning: Activity not started because the current activity is being kept for the user."))
  }

  @Test fun aDeniedOrBrokenCommandNeverConsultsAnExistingTask(){
    for((line,status) in listOf(
      "Error type 3\nError: Activity class {mock/.Disabled} does not exist." to DisplayTasks.NO_ENTRY,
      "Error: Activity not started, unable to resolve Intent" to DisplayTasks.NO_ENTRY,
      "Error: Activity not started, you do not have permission to access it." to DisplayTasks.DENIED,
      "Exception occurred while executing 'start-activity':\njava.lang.SecurityException: denied" to DisplayTasks.DENIED,
      "Error: Activity not started, unknown error code 100" to DisplayTasks.BLOCKED,
      "Error: Unknown option: --display" to DisplayTasks.COMMAND_ERROR
    )){
      for(exit in listOf(0,1)){
        val result=DisplayLaunch.response(exit,line)
        assertEquals(status,result)
        assertEquals(status,DisplayLaunch.confirm(result,true,{error("do not observe")},{fail()}))
      }
    }
    assertEquals(DisplayTasks.COMMAND_ERROR,DisplayLaunch.response(1,"unrecognized failure"))
    assertEquals(DisplayTasks.COMMAND_TIMEOUT,DisplayLaunch.confirm(DisplayTasks.COMMAND_TIMEOUT,true,{error("late")},{fail()}))
  }

  @Test fun onlyAStableNewTaskCanExplainAnUnacknowledgedLaunch(){
    val result=DisplayLaunch.response(1,"Starting: Intent { cmp=mock/.Launcher }")
    assertEquals(DisplayTasks.NO_ACK,result)
    assertEquals(result,DisplayLaunch.confirm(result,false,{error("not fresh")},{fail()}))
    fun confirm(vararg observations:Int):Int{
      val ids=observations.iterator()
      return DisplayLaunch.confirm(result,true,{ids.nextInt()},{})
    }
    assertEquals(DisplayTasks.CONFIRMED,confirm(0,0,101,101))
    assertEquals(result,confirm(101,102))
    assertEquals(result,confirm(101,0))
    assertEquals(result,confirm(0,-1))
    assertEquals(result,confirm(0,0,0,0,0,0,0,0))
  }

  /** Simulate a command that needs the reader to drain its pipe before it
   * can finish. No Android shell, application or real-time sleeps. */
  private class Command(output:String,val elapsed:Long):Process(){
    private val drained=CountDownLatch(1)
    private val pipe=object:ByteArrayInputStream(output.toByteArray()){
      override fun read(bytes:ByteArray,offset:Int,length:Int):Int=
        super.read(bytes,offset,length).also{if(it<0)drained.countDown()}
    }
    var destroyed=false
    override fun getInputStream()=pipe
    override fun getErrorStream()=ByteArrayInputStream(byteArrayOf())
    override fun getOutputStream()=ByteArrayOutputStream()
    override fun waitFor()=error("unbounded wait")
    override fun waitFor(timeout:Long,unit:TimeUnit)=unit.toMillis(timeout)>=elapsed && drained.await(1,TimeUnit.SECONDS)
    override fun exitValue()=0
    override fun destroy(){destroyed=true}
  }

  @Test fun commandDrainsOutputBeforeExitAndFailureIsBounded(){
    val slow=Command("Starting: Intent { cmp=mock/.Launcher }\n"+" ".repeat(10000),4400)
    assertEquals(DisplayTasks.OK,DisplayLaunch.await(slow))
    assertTrue(slow.destroyed)
    val stuck=Command("",6100)
    assertEquals(DisplayTasks.COMMAND_TIMEOUT,DisplayLaunch.await(stuck))
    assertTrue(stuck.destroyed)
    val overflow=Command(" ".repeat(20000)+"Security exception: denied",100)
    assertEquals(DisplayTasks.COMMAND_ERROR,DisplayLaunch.await(overflow))
    assertTrue(overflow.destroyed)
  }

  @Test fun reportNamesTheBackendAndSeparatesEachFailureStage(){
    val failures=listOf(DisplayTasks.STALE,DisplayTasks.NO_ENTRY,DisplayTasks.DENIED,DisplayTasks.BLOCKED,
      DisplayTasks.NO_COMMAND,DisplayTasks.COMMAND_ERROR,DisplayTasks.COMMAND_TIMEOUT,DisplayTasks.NO_ACK,
      DisplayTasks.TRANSPORT,DisplayTasks.TASK_QUERY,DisplayTasks.HOST_ERROR)
    for(english in listOf(true,false)){
      for((mode,backend) in listOf("shizuku" to "Shizuku","lsposed" to "LSPosed","root" to "Root")){
        val reports=failures.map{DisplayArrival().launchFailure("MockChat",mode,it,english)}
        assertEquals(failures.size,reports.distinct().size)
        assertTrue(reports.all{backend in it && "MockChat" in it})
      }
    }
  }
}
