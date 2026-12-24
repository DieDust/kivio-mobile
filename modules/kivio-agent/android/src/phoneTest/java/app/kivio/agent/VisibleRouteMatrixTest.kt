package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** Exercise the same public pair on every phone route. Device state here
 * is data, never permission to start a service or act on another display. */
class VisibleRouteMatrixTest {
  private val app=TargetApp("com.twitter.android","X")
  private val request="上网和在 X 上查 Ardia 最新版本"
  private val web=GoalStep("search","网页","Ardia release")
  private val post=GoalStep("phone","X","inspect","核对 Ardia 更新的版本")
  private fun result(setup:TaskSetup,surface:String,mode:String="text",preference:String="auto")=
    DeviceRoute.direct(request,GoalPlan(listOf(web,post.copy(surface=surface))),listOf(app),
      setup.step,setup.visibleStep,ScreenSharing("provider",mode),preference)

  @Test fun visibleReadUsesOnlyTheLiveAccessibilityAndItsOwnConsent(){
    val flags=listOf(false,true)
    var rows=0
    for(supported in flags)for(rooted in flags)for(available in flags)for(framework in flags)
      for(shizuku in listOf("absent","stopped","ready","authorized"))for(notifications in flags)
        for(controls in listOf(SetupStep.CONTROLS,SetupStep.RECONNECT,SetupStep.READY)){
          val setup=TaskSetup(supported,rooted,available,shizuku,controls==SetupStep.READY,notifications,
            controlsEnabled=controls!=SetupStep.CONTROLS,systemDisplay=framework)
          assertEquals(controls,setup.visibleStep)
          val ready=controls==SetupStep.READY
          val privileged=rooted || framework || shizuku=="authorized"
          assertEquals(supported && privileged && notifications && ready,setup.step==SetupStep.READY)
          val selected=result(setup,"visible",preference="background")!!
          assertEquals(controls.name,selected.getString("setupStep"))
          assertEquals(app.packageId,selected.getJSONArray("visibleApps").getString(0))
          assertEquals(1,selected.getJSONArray("visibleApps").length())
          val action=selected.getJSONObject("action")
          assertEquals(if(ready)"onScreen" else "prepareTask",action.getString("kind"))
          assertEquals(!ready,action.getBoolean("manual"))
          assertEquals("text",selected.getString("sharing"))
          val once=result(setup,"visible","once")!!
          assertTrue(once.getJSONObject("action").getBoolean("manual"))
          assertTrue(once.getString("text").contains("provider"))
          val automatic=result(setup,"auto")
          if(setup.step==SetupStep.READY)assertNull(automatic)
          else assertTrue(automatic!!.getJSONObject("action").getBoolean("manual"))
          val isolated=result(setup,"background",preference="visible")
          if(setup.step==SetupStep.READY)assertNull(isolated)
          else assertFalse(isolated!!.has("visibleApps"))
          rows++
        }
    assertEquals(384,rows)
  }

  @Test fun losingAnIsolatedRouteNeverChangesForegroundConsentOrInventsAProvider(){
    val isolated=TaskSetup(true,false,false,"authorized",true,true)
    val live=listOf(isolated,isolated.copy(systemDisplay=true,service="absent"),isolated.copy(rootConfigured=true))
    for((setup,backend) in live.zip(listOf("shizuku","lsposed","root"))){
      assertEquals(backend,setup.availableMode)
      assertEquals(SetupStep.READY,setup.step)
      assertNull(result(setup,"auto"))
      val revoked=setup.copy(rootConfigured=false,systemDisplay=false,service="absent")
      assertEquals("",revoked.availableMode)
      assertNull(DisplayAuthority.beforeLease(backend,false,false,false))
      val offer=result(revoked,"auto","once")!!
      assertEquals("once",offer.getString("sharing"))
      assertTrue(offer.getJSONObject("action").getBoolean("manual"))
      assertFalse(result(revoked,"background")!!.has("visibleApps"))
      val disabled=setup.copy(controls=false,controlsEnabled=true)
      assertEquals(SetupStep.RECONNECT,disabled.step)
      assertEquals("RECONNECT",result(disabled,"visible")!!.getString("setupStep"))
      assertEquals(SetupStep.NOTIFICATIONS,setup.copy(notifications=false).step)
      assertEquals("READY",result(setup.copy(notifications=false),"visible")!!.getString("setupStep"))
    }
  }
}
