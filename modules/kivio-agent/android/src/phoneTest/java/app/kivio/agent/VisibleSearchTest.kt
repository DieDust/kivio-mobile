package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VisibleSearchTest {
  private val prompt="帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下"
  private val x=TargetApp("com.twitter.android","X")
  private val web=GoalStep("search","网页","ardia")
  private val read=GoalStep("phone","X","inspect","在 X 核对 Ardia 版本号")
  private val plan=GoalPlan(listOf(web,read))
  private val url="https://example.org/releases"
  private fun resolve(vararg steps:GoalStep)=OnScreenGoal.resolve(GoalPlan(steps.toList()),listOf(x),prompt,true)
  private fun source(verified:Boolean):TaskSources{
    val hit=PublicHit("Ardia",url,"unverified excerpt ".repeat(90),if(verified)"Ardia 2.3.10" else "")
    val evidence=GoalEvidence().apply{add(PublicPage("网页",web.value,listOf(hit)))}
    val transfer=TaskSources.collect(evidence).attach(JSONObject())
    return TaskSources.resolve(true,TaskSources.restore(JSONObject(transfer.toString())))
  }

  @Test fun webThenXStillRequiresTheVisibleReaderAndOnlyLaunchesX(){
    val restored=GoalPlan.decode(plan.encode())
    assertNull(OnScreenGoal.resolve(restored,listOf(x),prompt))
    assertEquals(x,OnScreenGoal.resolve(restored,listOf(x),prompt,true)!!.single().app)
    assertNull(OnScreenGoal.resolve(restored,listOf(x.copy(packageId="other.app")),prompt,true))
    assertNull(OnScreenGoal.resolve(restored,listOf(x),"网上查查 ardia",true))
    val reader=ScreenSharing("paid","once")
    val offer=DeviceRoute.direct(prompt,restored,listOf(x),SetupStep.GET_SERVICE,SetupStep.READY,reader)!!
    assertEquals("onScreen",offer.getJSONObject("action").getString("kind"))
    assertTrue(offer.getJSONObject("action").getBoolean("manual"))
    assertEquals("once",offer.getString("sharing"))
    assertTrue(offer.getString("text").contains("paid"))
    val apps=offer.getJSONArray("visibleApps")
    assertEquals(1,apps.length())
    assertEquals(x.packageId,apps.getString(0))
    assertNull(DeviceRoute.direct(prompt,restored,listOf(x),SetupStep.READY,SetupStep.READY,reader))
    val setup=DeviceRoute.direct(prompt,restored,listOf(x),SetupStep.ROOT,SetupStep.CONTROLS,reader)!!
    assertEquals("CONTROLS",setup.getString("setupStep"))
    assertTrue(setup.getJSONObject("action").getBoolean("manual"))
  }

  @Test fun independentSearchOrderDoesNotChangeTheAppsOrTheirConsent(){
    val second=web.copy(value="ardia release")
    for(steps in listOf(listOf(read,web),listOf(web,read,second),listOf(web,second,read))){
      val decoded=GoalPlan.decode(GoalPlan(steps).encode())
      assertEquals(x,OnScreenGoal.resolve(decoded,listOf(x),prompt,true)!!.single().app)
      assertNull(OnScreenGoal.resolve(decoded,listOf(x),prompt,false))
      val offered=DeviceRoute.direct(prompt,decoded,listOf(x),SetupStep.GET_SERVICE,SetupStep.READY,ScreenSharing("paid","once"))!!
      assertEquals(x.packageId,offered.getJSONArray("visibleApps").getString(0))
    }
    val other=TargetApp("app.example.reader","Reader")
    val text=prompt+"，接着去 Reader 核对"
    val ordered=GoalPlan(listOf(read,web,read.copy(target=other.title,objective="核对发布日期"),second))
    assertEquals(listOf(x,other),OnScreenGoal.resolve(ordered,listOf(other,x),text,true)!!.map{it.app})
    assertNull(OnScreenGoal.resolve(ordered,listOf(other,x),prompt,true))
  }

  @Test fun publicSearchCannotHideUnsupportedActionsOrOverrideExplicitBackground(){
    assertNull(resolve(web))
    assertNull(resolve(read,web.copy(surface="visible")))
    assertNull(resolve(read.copy(surface="background"),web))
    assertNull(resolve(read.copy(lookup=LookupTarget("contact","ardia")),web))
    assertNull(resolve(GoalStep("open","X"),web))
    assertNull(resolve(web,GoalStep("status"),read))
    assertNull(resolve(web,read.copy(surface="background")))
    assertNull(resolve(web,read.copy(objective="")))
    assertNull(resolve(web,read.copy(lookup=LookupTarget("contact","ardia"))))
    assertNull(resolve(web,read,GoalStep("open","X")))
    assertNull(resolve(web,read.copy(value="down",surface="visible")))
    assertEquals(1,resolve(web,web.copy(value="release"),read)!!.size)
    val visible=GoalPlan(listOf(web,read.copy(surface="visible")))
    val route=DeviceRoute.direct(prompt,visible,listOf(x),SetupStep.READY,SetupStep.READY,ScreenSharing("paid","image"))!!
    assertEquals("image",route.getString("sharing"))
    assertFalse(route.getJSONObject("action").getBoolean("manual"))
  }

  @Test fun eachSourceRequiresItsOwnReceiptAndEarlyStopRetainsTheWebAnswer(){
    for(webDone in listOf(true,false))for(xDone in listOf(true,false)){
      val results=VisibleResults(resolve(web,read)!!,source(webDone))
      val reason=if(xDone)null else "X 未找到可核对的版本"
      if(xDone)results.add("X 已核实 2.3.10")
      assertEquals(webDone && xDone,results.complete)
      val steps=results.steps(false)!!
      assertEquals(2,steps.length())
      assertEquals("网页",steps.getJSONObject(0).getString("app"))
      assertEquals("X",steps.getJSONObject(1).getString("app"))
      assertEquals(webDone,steps.getJSONObject(0).getString("state")=="done")
      assertEquals(xDone,steps.getJSONObject(1).getString("state")=="done")
      val text=results.report(reason,false)
      assertTrue(text.contains(url))
      assertEquals(webDone,text.contains("Ardia 2.3.10"))
      assertTrue(text.contains(reason?:"X 已核实"))
      assertFalse(text.contains("unverified excerpt"))
    }
  }

  @Test fun missingSourcesOrAnUnverifiedAppCannotBeClearedByAnotherSuccessfulRead(){
    val two=VisibleResults(resolve(web,read,read.copy(objective="核对发布日期"))!!,source(true))
    two.add("没有核实版本",verified=false)
    two.add("发布日期已核实")
    assertFalse(two.complete)
    val rows=two.steps(false)!!
    assertEquals(listOf("done","pending","done"),List(rows.length()){rows.getJSONObject(it).getString("state")})
    val gap=TaskSources.collect(GoalEvidence(),"未查网页")
    for(sources in listOf(TaskSources.resolve(true,null),TaskSources.resolve(false,gap))){
      val missing=VisibleResults(resolve(read)!!,sources)
      missing.add("X 已核实")
      assertFalse(missing.complete)
      assertEquals(2,missing.steps(false)!!.length())
      assertEquals("pending",missing.steps(false)!!.getJSONObject(1).getString("state"))
    }
  }

  @Test fun deviceOnlyReceiptsKeepExistingTextAndNoExtraChecklist(){
    val values=VisibleResults(resolve(read)!!)
    assertFalse(values.complete)
    assertEquals("停止",values.report("停止",false))
    values.add("任务结果")
    assertTrue(values.complete)
    assertNull(values.steps(false))
    assertEquals("任务结果",values.report(null,false))
  }
}
