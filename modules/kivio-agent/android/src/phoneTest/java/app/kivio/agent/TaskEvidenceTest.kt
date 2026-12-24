package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskEvidenceTest {
  private val clock=TargetApp("org.example.clock","Clock")
  private val files=TargetApp("org.example.files","Files")
  private val clockGoal=TaskEvidence.Item(clock,"读取闹钟")
  private val fileGoal=TaskEvidence.Item(files,"查看下载")
  private fun page(app:TargetApp,vararg text:String)=ObservedPage(app.packageId,11,emptyList(),text.toList())
  private fun claim(i:Int,text:String)=TaskEvidence.Claim(i,text)
  private fun checklist(vararg goals:TaskEvidence.Item)=TaskEvidence().apply{start(goals.toList())}

  @Test fun previewHighlightsEvidenceRatherThanCountingTapsOrElapsedTime() {
    val app=TargetApp("org.fossify.math","Calculator")
    val math=checkNotNull(CalculatorGoal.formula("9×9"))
    val run=CalculatorProgress(math)
    val task=checklist(TaskEvidence.Item(app,math.formula,calculation=math),fileGoal)
    fun states():List<String> = task.displaySteps(app,run,false).let { steps ->
      (0 until steps.length()).map { steps.getJSONObject(it).getString("state") }
    }
    assertEquals(listOf("active","pending","pending","pending"),states())
    task.observe(app,page(app))
    assertEquals(listOf("done","active","pending","pending"),states())
    run.pressed(page(app).copy(mathResult=math.formula),Decision("tap",1,reason="equals"))
    assertEquals(listOf("done","done","active","pending"),states())
    assertEquals(0,task.count)
    assertFalse(task.verifyCalculation(app,page(app).copy(mathInput=math.formula,mathResult="8"),true))
    assertEquals("active",states()[2])
    assertTrue(task.verifyCalculation(app,page(app).copy(mathInput=math.formula,mathResult="81"),true))
    assertEquals(listOf("done","done","done","pending"),states())
    assertEquals(1,task.count)
    assertEquals(2,task.checklist().length())
    assertEquals("Verified "+math.summary,task.displaySteps(files,null,true).getJSONObject(2).getString("goal"))
  }

  @Test fun consecutiveCalculationsAvoidPhantomLaunchSteps() {
    val app=TargetApp("org.fossify.math","Calculator")
    fun item(s:String)=TaskEvidence.Item(app,s,calculation=checkNotNull(CalculatorGoal.formula(s)))
    val task=checklist(item("8*8"),item("7*7"),fileGoal,item("6*6"))
    val steps=task.displaySteps(app,null,true)
    val opened=(0 until steps.length()).filter{steps.getJSONObject(it).getString("goal")=="Open Calculator"}
    assertEquals(listOf(0,6),opened)
    assertEquals(4,task.checklist().length())
    assertEquals(0,task.count)
  }

  @Test fun anOptionalReaderCannotFabricateProofOrTriggerMoreImageChecks(){
    val snapshot=page(files)
    val reader=checklist(fileGoal)
    val answer=Decision("done",value="11 items",reason="vision",checks=listOf(claim(1,"11 items")))
    assertNull(reader.provisionalImage(answer,true,false))
    reader.observe(files,snapshot)
    assertNull(reader.provisionalImage(answer,false,false))
    assertNull(reader.provisionalImage(answer.copy(type="tap"),true,false))
    assertNull(reader.provisionalImage(answer.copy(checks=emptyList()),true,false))
    assertNull(reader.provisionalImage(answer.copy(reason=""),true,false))
    assertTrue(reader.provisionalImage(answer,true,false)!!.contains("未能核实"))
    assertTrue(reader.provisionalImage(answer,true,true)!!.contains("not verified"))
    assertEquals(0,reader.count)
    assertEquals(listOf(1),reader.review().missing)
    reader.accept(files,snapshot,snapshot,answer.checks,verifiedImageText="11 items")
    assertEquals(1,reader.count)
    assertNull(reader.provisionalImage(answer,true,false))
    val batch=checklist(fileGoal,clockGoal)
    batch.observe(files,snapshot)
    assertNull(batch.provisionalImage(answer,true,false))
  }

  @Test fun aGuideKeepsVerifiedWorkAndDoesNotApproveAnyNewApp(){
    val proof=checklist(TaskEvidence.Item(files,"打开文件",true),clockGoal)
    proof.observe(files,page(files,"Files"))
    assertEquals(1,proof.count)
    assertFalse(proof.guide(files,"再发出去"))
    assertTrue(proof.guide(clock,"只查明天"))
    assertEquals(1,proof.count)
    assertTrue(proof.checklist(clock).getJSONObject(1).getString("goal").contains("只查明天"))
    assertNull(proof.directResult())
  }

  @Test fun displayChecklistIsOrderedNonOptimisticAndIndependentOfTheActivity(){
    val proof=checklist(fileGoal,clockGoal,TaskEvidence.Item(clock,"只打开",true))
    val before=proof.checklist(files)
    assertEquals("active",before.getJSONObject(0).getString("state"))
    assertEquals("pending",before.getJSONObject(1).getString("state"))
    proof.observe(clock,page(clock,"Clock"))
    val after=proof.checklist(clock)
    assertEquals("pending",after.getJSONObject(0).getString("state"))
    assertEquals("active",after.getJSONObject(1).getString("state"))
    assertEquals("done",after.getJSONObject(2).getString("state"))
    assertEquals("pending",before.getJSONObject(2).getString("state"))
    assertEquals("pending",proof.checklist().getJSONObject(1).getString("state"))
    proof.clear()
    assertEquals(0,proof.checklist().length())
  }

  @Test fun aReferenceIsBoundToThisRequestStepAndRow(){
    val tracker=checklist(fileGoal,clockGoal)
    val p=page(files,"One.txt","35 B","Two.txt","53 B").copy(
      entries=setOf("One.txt","35 B","Two.txt","53 B"),
      rows=listOf(listOf("One.txt","35 B"),listOf("Two.txt","53 B")))
    val moved=p.copy(rows=listOf(listOf("One.txt","53 B"),listOf("Two.txt","35 B")))
    tracker.observe(files,p)
    val refs=tracker.references(files,p,emptyList())
    assertEquals(listOf("One.txt · 35 B","Two.txt · 53 B"),refs.map{it.quote})
    val raw=JSONObject("""{"checks":[{"step":1,"ref":1}]}""")
    val claim=TaskEvidence.claims(raw,refs)
    assertEquals(listOf(TaskEvidence.Claim(1,"One.txt · 35 B")),claim)
    for(other in listOf("""{"step":2,"ref":1}""","""{"step":1,"ref":0}""",
      """{"step":1,"ref":"1"}""","""{"step":1,"ref":2,"quote":"One.txt"}""",
      """{"step":1,"ref":2,"page":3}""")){
      val data=JSONObject("""{"checks":[$other]}""")
      assertTrue(TaskEvidence.claims(data,refs).isEmpty())
    }
    tracker.accept(files,p,moved,claim)
    assertEquals(0,tracker.count)
    val memory=TaskMemory()
    memory.remember(files,p)
    tracker.record(files,p)
    val later=page(clock,"Time 12:34")
    tracker.observe(clock,later)
    val prior=memory.read(listOf(files,clock),later)
    val saved=tracker.references(clock,later,prior)
    assertEquals(1,saved.first().page)
    tracker.accept(clock,later,later,TaskEvidence.claims(raw,saved),prior)
    assertEquals(1,tracker.count)
    tracker.forgetPages()
    // The live page still contains one standalone label. Only this label
    // can be offered after clearing prior observations, never a Files row.
    assertEquals(listOf(TaskEvidence.Claim(2,"Time 12:34")),tracker.references(clock,later,prior))
    tracker.accept(clock,later,later,TaskEvidence.claims(raw,saved),prior)
    assertEquals(0,tracker.count)
    assertTrue(TaskEvidence.claims(raw).isEmpty())
  }

  @Test fun enteringAnAppOnlyProvesAnOpeningRequest(){
    val tracker=checklist(TaskEvidence.Item(clock,"打开",true),clockGoal,fileGoal)
    val first=page(clock,"Alarm 08:12")
    tracker.observe(clock,first)
    assertEquals(1,tracker.count)
    assertEquals(listOf(2,3),tracker.review().missing)
    assertEquals(files,tracker.review().pending)
    tracker.observe(clock,first.copy(blocked=true))
    tracker.observe(files,first)
    assertEquals(1,tracker.count)
    assertFalse(tracker.review().retry)
    tracker.accept(clock,first,first,listOf(claim(2,"Alarm 08:12")))
    assertTrue(tracker.review().retry)
    assertEquals(listOf(3),tracker.review().missing)
    tracker.observe(files,page(files,"Downloads"))
    assertEquals(listOf(3),tracker.review().missing)
    assertNull(tracker.review().pending)
    assertFalse(tracker.requirements(listOf(clock,files)).toString().contains("08:12"))
  }
  @Test fun priorObservationsAreScopedAndDoNotSurviveRevocationOrARevision(){
    val tracker=checklist(clockGoal,fileGoal)
    val first=page(clock,"Weekdays","08:12")
    val second=page(files,"Report.pdf")
    tracker.observe(clock,first)
    tracker.record(clock,first)
    tracker.observe(files,second)
    tracker.accept(files,second,second,listOf(claim(2,"08:12"),claim(1,"Report.pdf")))
    assertEquals(0,tracker.count)
    tracker.accept(files,second,second,listOf(claim(1,"08:12"),claim(2,"Report.pdf")))
    assertTrue(tracker.review().missing.isEmpty())
    tracker.forgetPages()
    tracker.accept(files,second,second,listOf(claim(1,"08:12")))
    assertEquals(0,tracker.count)
    tracker.start(listOf(fileGoal))
    assertEquals(files,tracker.review().pending)
    tracker.clear()
    assertTrue(tracker.milestones.isEmpty())
  }
  @Test fun noEvidenceFromUnselectedControlsChangedWindowsOrPrivateText(){
    val tracker=checklist(clockGoal)
    val first=page(clock,"Timer","1000000000000893","Verified result").copy(
      nodes=listOf(Control(1,"Timer","Button","timer",false,"0,0","tap")))
    tracker.observe(clock,first)
    for(now in listOf(first.copy(blocked=true),first.copy(window=12),page(clock,"loading"),page(files,"Verified result"))){
      tracker.accept(clock,first,now,listOf(claim(1,"Verified result")))
    }
    for(value in listOf("Timer","未选择的内容","1000000000000893","[号码已隐藏]"," ", "0","..")){
      tracker.accept(clock,first,first,listOf(claim(1,value)))
    }
    assertEquals(0,tracker.count)
    val chosen=first.copy(nodes=listOf(first.nodes.first().copy(selected=true)))
    tracker.accept(clock,chosen,chosen,listOf(claim(1,"Timer")))
    assertEquals(1,tracker.count)
  }
  @Test fun eachGoalHasASeparateReceiptEvenInTheSameApp(){
    val tracker=checklist(clockGoal,TaskEvidence.Item(clock,"查看秒表"))
    val p=page(clock,"Weekdays 07:30","00:15")
    tracker.observe(clock,p)
    val one=claim(1,"07:30")
    tracker.accept(clock,p,p,listOf(one,one.copy(step=2),claim(0,"00:15")))
    tracker.accept(clock,p,p,listOf(one.copy(step=2)))
    assertEquals(listOf(2),tracker.review().missing)
    tracker.accept(clock,p,p,listOf(claim(2,"00:15")))
    assertEquals(2,tracker.count)
    assertFalse(tracker.review().retry)
  }
  @Test fun aSeparatePageInTheSameAppCanBeCitedButOnlyIfItWasSeenAndStayedStable(){
    val tracker=checklist(clockGoal,TaskEvidence.Item(clock,"秒表状态"))
    val old=page(clock,"Weekdays 07:30","Alarm")
    val now=page(clock,"Elapsed 00:15")
    val previous=listOf(TaskMemory.Source(clock,old.text.joinToString("\n")))
    tracker.observe(clock,old)
    val citation=TaskEvidence.Claim(1,"07:30",1)
    tracker.record(clock,old,old.copy(text=listOf("Alarm")))
    tracker.accept(clock,now,now,listOf(citation),previous)
    assertEquals(0,tracker.count)
    tracker.record(clock,old)
    tracker.accept(clock,now,now,listOf(citation.copy(page=2)),previous)
    tracker.accept(clock,now,now,listOf(citation),listOf(previous[0].copy(app=files)))
    tracker.accept(clock,now,now,listOf(citation),listOf(previous[0].copy(text="Guess 07:30")))
    tracker.accept(clock,now,now,listOf(citation.copy(page=null)),previous)
    assertEquals(0,tracker.count)
    tracker.accept(clock,now,now,listOf(citation,claim(2,"00:15")),previous)
    assertEquals(2,tracker.count)
  }
  @Test fun verifiedImageTextIsLimitedToTheSameAppAndCannotBeAnActionOrQuery(){
    val tracker=checklist(clockGoal)
    val blank=page(clock).copy(nodes=listOf(Control(2,"07:00","Button","open",false,"0","tap"),
      Control(3,"06:40","Text","search",false,"0","search")))
    tracker.observe(clock,blank)
    val check=claim(1,"08:50")
    tracker.accept(clock,blank,blank,listOf(check))
    tracker.accept(clock,blank,blank.copy(window=13),listOf(check),verifiedImageText="08:50")
    tracker.accept(clock,blank,blank,listOf(claim(1,"07:00"),claim(1,"06:40")),verifiedImageText="07:00\n06:40")
    tracker.accept(clock,blank,blank.copy(text=listOf("1000000000000893")),listOf(check),verifiedImageText="08:50")
    assertEquals(0,tracker.count)
    tracker.accept(clock,blank,blank,listOf(check),verifiedImageText="Weekdays 08:50")
    assertEquals(1,tracker.count)
    assertFalse(tracker.requirements(listOf(clock)).toString().contains("08:50"))
  }
  @Test fun invalidPageIdsNeverBecomeCurrentCitations(){
    val data=JSONObject("""{"checks":[{"step":1,"quote":"ok","page":3},{"step":2,"quote":"no","page":-1},
      {"step":3,"quote":"no","page":1.5},{"step":4,"quote":"no","page":"1"}]}""")
    assertEquals(listOf(TaskEvidence.Claim(1,"ok",3)),TaskEvidence.claims(data))
  }
  @Test fun aMultilineResultCanBeCitedAfterSwitchingAppsOrReenteringTheSameLauncher(){
    val tracker=checklist(fileGoal,clockGoal)
    val card="林晓  14:32\n会议改到周三下午三点"
    val a=page(files,"消息",card,"周末骑行集合地点改为东门").copy(
      nodes=listOf(Control(1,"消息","Button","inbox",false,"0,0","tap")))
    val b=page(clock,"时间 15:23")
    val home=page(files,"消息","首页").copy(nodes=a.nodes)
    val memory=TaskMemory()
    tracker.observe(files,a)
    assertEquals(listOf(card,"周末骑行集合地点改为东门"),
      tracker.references(files,a,emptyList()).map{it.quote})
    memory.remember(files,a)
    tracker.record(files,a)
    assertFalse(tracker.needsLaunch(files))
    assertTrue(tracker.needsLaunch(clock))
    tracker.observe(clock,b)
    val prior=memory.read(listOf(files,clock),b)
    val refs=tracker.references(clock,b,prior)
    assertTrue(refs.any{it.step==1 && it.page==1 && it.quote==card})
    assertFalse(refs.any{it.quote=="消息"})
    tracker.observe(files,home)
    val again=tracker.references(files,home,prior)
    val old=again.first{it.quote==card && it.page==1}
    tracker.accept(files,home,home,listOf(old.copy(page=null)),prior)
    tracker.accept(files,home,home,listOf(old.copy(quote="下午三点 周末骑行")),prior)
    tracker.accept(files,home,home,listOf(old),listOf(prior.first().copy(app=clock)))
    assertEquals(0,tracker.count)
    tracker.accept(files,home,home,listOf(old),prior)
    assertEquals(1,tracker.count)
    tracker.forgetPages()
    assertTrue(tracker.needsLaunch(files))
  }

  @Test fun switchingBeforeTextSettledDoesNotCreateAResultAndExplicitResumeRechecks(){
    val tracker=checklist(fileGoal)
    val source=page(files,"可能变化的动态值")
    tracker.observe(files,source)
    tracker.record(files,source,source.copy(text=listOf("其他记录")))
    assertTrue(tracker.needsLaunch(files))
    assertTrue(tracker.review().retry)
    assertTrue(tracker.review().retry)
    assertFalse(tracker.review().retry)
    tracker.resumeReview()
    assertTrue(tracker.review().retry)
    assertEquals(0,tracker.count)
  }

  @Test fun malformedReceiptsCannotCount(){
    val raw=JSONObject("""{"checks":[{"step":1,"quote":"visible text"},{"step":2.2,"quote":"no"},
      {"step":2,"quote":1234},{"step":-5,"quote":"no"},{"step":3,"quote":"."},null,{}]}""")
    assertEquals(listOf(claim(1,"visible text")),TaskEvidence.claims(raw))
  }
}
