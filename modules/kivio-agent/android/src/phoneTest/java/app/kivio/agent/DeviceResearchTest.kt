package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real branch scheduling with a local engine and an explicitly drained
 * handler. No model, app, account or remote request is involved. */
class DeviceResearchTest {
  private val goal=OnScreenGoal(TargetApp("com.twitter.android","X"),"inspect","查阅",objective="核对 Ardia 版本")
  private class Branch(private val readable:Boolean=true) : TaskResearch.Engine {
    private val queries=listOf(PublicLookup.Query("网页","Ardia"))
    private val queue=LinkedBlockingQueue<()->Unit>()
    val run=TaskResearch(queries,false,this,{queue.add(it)})
    val initial=TaskSources.waiting(queries).bind(run)
    var cancels=0
    override fun search(queries:List<PublicLookup.Query>)=queries.map{
      PublicPage(it.source,it.text,listOf(PublicHit("Ardia","https://example.org/release",
        snippet="search teaser",body=if(readable)"Ardia 2.3.10" else "")))
    }
    override fun review(input:String)="{}"
    override fun cancel(){cancels++}
    fun next()=checkNotNull(queue.poll(5,TimeUnit.SECONDS)){"Missing handler delivery"}
    fun finish(){
      run.start()
      while(run.pending)next().invoke()
    }
  }

  @Test fun aDeviceFailureReleasesItsObserverAndHostStillCollectsTheWebResult(){
    for(reason in listOf("display unavailable","app failed to launch","window disappeared")){
      val branch=Branch()
      val values=VisibleResults(listOf(goal),branch.initial)
      var displays=0
      values.research.observe{displays++}
      branch.run.start()
      val first=branch.next()
      val child=values.research.detach()!!
      assertSame(branch.run,child)
      assertTrue(child.pending)
      assertEquals(0,branch.cancels)
      assertNull(values.research.detach(cancel=true))
      assertFalse(child.cancelled)
      assertFalse(values.deviceComplete)
      assertEquals(reason,values.deviceText(reason))
      assertEquals("pending",values.deviceSteps().getJSONObject(0).getString("state"))
      val receipts=mutableListOf<String>()
      assertTrue(child.detach{receipts.add(it.report(values.deviceText(reason),false))})
      assertFalse(child.detach{receipts.add("duplicate")})
      first()
      branch.finish()
      assertEquals(0,displays)
      assertEquals(1,receipts.size)
      assertTrue(receipts.single().contains("Ardia 2.3.10"))
      assertTrue(receipts.single().contains(reason))
      assertEquals(1,branch.cancels)
    }
  }

  @Test fun deviceSuccessIsIndependentOfTheStillPendingWebSource(){
    for(readable in listOf(true,false)){
      val branch=Branch(readable)
      val values=VisibleResults(listOf(goal),branch.initial)
      values.add("X 已核实 2.3.10")
      val child=values.research.detach()!!
      assertTrue(values.deviceComplete)
      assertFalse(values.complete)
      assertTrue(child.pending)
      assertEquals("X 已核实 2.3.10",values.deviceText(null))
      val steps=values.deviceSteps()
      assertEquals(1,steps.length())
      assertEquals("done",steps.getJSONObject(0).getString("state"))
      var joined:TaskSources?=null
      child.detach{joined=it}
      assertNull(joined)
      branch.finish()
      val web=checkNotNull(joined)
      assertEquals(readable,web.verified)
      val rows=web.steps(steps,false)
      assertEquals(2,rows.length())
      assertEquals(if(readable)"done" else "pending",rows.getJSONObject(0).getString("state"))
      assertEquals("done",rows.getJSONObject(1).getString("state"))
      assertFalse(web.report(values.deviceText(null),false).contains("search teaser"))
    }
  }

  @Test fun webMayFinishBeforeTheLaunchOrWhileTheReaderIsRunning(){
    for(early in listOf(true,false)){
      val branch=Branch()
      if(early)branch.finish()
      val results=VisibleResults(listOf(goal),branch.initial)
      assertEquals("0/2",results.progress)
      var updates=0
      results.research.observe{updates++}
      if(!early)branch.finish()
      assertEquals(1,updates)
      assertEquals("1/2",results.progress)
      assertFalse(results.research.interrupted)
      assertFalse(results.complete)
      results.add("X 已核实 2.3.10")
      assertTrue(results.complete)
      assertEquals("2/2",results.progress)
      val child=results.research.detach()!!
      assertSame(branch.run,child)
      assertEquals("X 已核实 2.3.10",results.deviceText(null))
      assertEquals(1,results.deviceSteps().length())
      var commits=0
      child.detach{web->
        commits++
        assertEquals(2,web.steps(results.deviceSteps(),false).length())
        assertTrue(web.report(results.deviceText(null),false).contains("Ardia 2.3.10"))
      }
      assertEquals(1,commits)
      assertNull(results.research.detach())
    }
  }

  @Test fun aLaunchFailureStillIncludesUnstartedAppGoalsAndCompletedReadsStayVerified(){
    val previous=GoalStep("phone","X","inspect","Read release number")
    val next=GoalStep("phone","Reader","inspect","Read date")
    val pending=DeviceResearch.pendingSteps(listOf(previous,GoalStep("search","网页","Ardia"),next))
    assertEquals(2,pending.length())
    assertEquals(listOf("X","Reader"),List(2){pending.getJSONObject(it).getString("app")})
    assertTrue((0..1).all{pending.getJSONObject(it).getString("state")=="pending"})
    val branch=Branch()
    branch.finish()
    val values=VisibleResults(listOf(goal,goal.copy(objective="Read date")),branch.initial)
    values.research.observe{}
    values.add("X release 2.3.10")
    val device=values.deviceSteps()
    assertFalse(values.deviceComplete)
    assertEquals(listOf("done","pending"),List(2){device.getJSONObject(it).getString("state")})
    assertEquals("X release 2.3.10\nWindow lost",values.deviceText("Window lost"))
    assertEquals(3,values.research.detach()!!.current.steps(device,false).length())
  }

  @Test fun explicitCancellationRetainsEarlierEvidenceAndDropsQueuedUiCallbacks(){
    val branch=Branch()
    val read=DeviceResearch(branch.initial)
    var deliveries=0
    read.observe{deliveries++}
    branch.run.start()
    branch.next().invoke()
    val late=branch.next()
    val child=read.detach(cancel=true)!!
    assertFalse(child.pending)
    assertTrue(child.cancelled)
    assertTrue(read.sources.report("stopped",false).contains("Ardia 2.3.10"))
    var receipts=0
    child.detach{receipts++}
    late()
    assertEquals(1,receipts)
    assertEquals(0,deliveries)
    assertNull(read.detach())
    assertEquals(1,branch.cancels)
  }

  @Test fun hostStopIsDistinctFromACompletedWebRead(){
    val branch=Branch()
    val read=DeviceResearch(branch.initial)
    var deliveries=0
    read.observe{deliveries++}
    branch.run.cancel()
    assertTrue(read.interrupted)
    assertSame(branch.run,read.detach(cancel=true))
    assertFalse(read.sources.verified)
    assertEquals(1,branch.cancels)
    assertEquals(0,deliveries)
  }

  @Test fun noResearchBranchNeverRegistersAnObserverOrMovesTheReceipt(){
    for(sources in listOf(TaskSources.NONE,TaskSources.resolve(true,null))){
      val pure=DeviceResearch(sources)
      var observers=0
      pure.observe{observers++}
      assertFalse(pure.parallel)
      assertNull(pure.detach())
      assertEquals(sources,pure.sources)
      assertEquals(0,observers)
    }
  }
}
