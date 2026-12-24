package app.kivio.agent

import app.kivio.agent.RouteNotes.Way
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RouteNotesTest {
  private val files=TargetApp("com.android.documentsui","Files")
  private val clock=TargetApp("com.android.deskclock","Clock")
  private val goal=OnScreenGoal(files,"images","图片")
  private val page=OnScreenGoal(clock,"timers","计时器")
  @Test fun clockTabsUseInstalledAppTranslationsOnlyWithinTheirOwnTabBar(){
    val labels=mapOf("计时器" to "Temporizador","秒表" to "Cronómetro","闹钟" to "Alarma","时钟" to "Reloj")
    val meter=PageFacts.Clock(clock.packageId){labels}
    assertNull(meter.tabTitle("text1",listOf("Temporizador"),true,false))
    assertNull(meter.tabTitle("tab_menu_timer",listOf("Cronómetro"),true,true))
    assertNull(meter.tabTitle("text1",listOf("Temporizador","Añadir"),true,true))
    assertTrue(meter.selectedTabs.isEmpty())
    assertNull(PageFacts.Clock("other"){labels}.tabTitle("text1",listOf("Temporizador"),true,true))
    val duplicate=PageFacts.Clock(clock.packageId){labels+("秒表" to "Temporizador")}
    assertNull(duplicate.tabTitle("text1",listOf("Temporizador"),true,true))
    assertTrue(duplicate.selectedTabs.isEmpty())
    assertEquals("计时器",duplicate.tabTitle("tab_menu_timer",listOf("Temporizador"),true,false))
    assertEquals(setOf("计时器"),duplicate.selectedTabs)
    assertNull(duplicate.tabTitle("tab_menu_alarm",listOf("Temporizador"),true,false))
    assertNull(duplicate.tabTitle("tab_menu_timer",listOf("Alarma"),true,true))
    assertNull(duplicate.tabTitle("tab_menu_clock",emptyList(),true,true))
    assertEquals(setOf("计时器"),duplicate.selectedTabs)
    val name=meter.tabTitle("text1",listOf("TEMPORIZADOR"),false,true)
    assertEquals("计时器",name)
    val target=tap(8,"TEMPORIZADOR","").copy(clockTab=true,clockTitle=name!!,inCollection=true)
    val before=ObservedPage(clock.packageId,3,listOf(target),emptyList(),selectedTabs=setOf("闹钟"))
    assertEquals(8,page.options(before).single().decision.id)
    assertNull(page.verified(before,false,false))
    assertEquals("计时器",meter.tabTitle("tab_menu_timer",listOf("Temporizador"),true,false))
    assertNotNull(page.verified(before.copy(nodes=emptyList(),selectedTabs=meter.selectedTabs),true,false))
  }
  private val key=RouteNotes.Key.of(files.packageId,goal.destination,67)!!
  private val codes=listOf(key.code)
  private val epoch=1_800_000_000_000L
  private fun empty()=MobileSkills.empty().put("remember",true).put("auto",true)
  private fun tap(id:Int,label:String,zone:String,selected:Boolean=false)=
    Control(id,label,if(zone=="drawer")"ImageButton" else "Button","",selected,"20 80 400 164","tap",fileZone=zone)
  private val filter=tap(2,"Images","filter")
  private val drawer=tap(3,"Show roots","drawer")
  private val root=tap(9,"Images","roots")
  private val home=ObservedPage(files.packageId,4,listOf(filter,drawer),listOf("private.jpg","Images"))
  private val roots=home.copy(nodes=listOf(drawer,root),text=listOf("Images","Phone"))
  private val arrived=home.copy(nodes=listOf(drawer),headings=setOf("Images"))
  private val filtered=home.copy(nodes=listOf(filter.copy(selected=true),drawer))
  private fun act(stage:OnScreenStage,screen:ObservedPage,at:Long):Int {
    assertEquals(OnScreenStage.Outcome.Wait,stage.observe(screen,at))
    return (stage.observe(screen,at+180) as OnScreenStage.Outcome.Act).decision.id
  }
  private fun stall(stage:OnScreenStage,screen:ObservedPage,at:Long):Int {
    for(delay in listOf(180,450,890,1099))assertEquals(OnScreenStage.Outcome.Wait,stage.observe(screen,at+delay))
    return (stage.observe(screen,at+1100) as OnScreenStage.Outcome.Act).decision.id
  }
  private fun learn():JSONObject {
    val old=empty()
    val notes=RouteNotes()
    val trial=notes.begin(old,codes,key,epoch)!!
    val first=OnScreenStage(goal,trial)
    assertEquals(2,act(first,home,0))
    assertEquals(3,stall(first,home,180))
    assertEquals(1,first.replans)
    assertEquals(9,act(first,roots,1500))
    assertNull(trial.result)
    assertTrue(first.observe(arrived,1920) is OnScreenStage.Outcome.Done)
    assertEquals(Way.DRAWER,trial.result)
    assertFalse(notes.record(old,false,epoch))
    val saved=MobileSkills.learn(old,codes)!!
    assertTrue(notes.record(saved,true,epoch))
    assertFalse(old.has("routes"))
    return saved
  }
  @Test fun initialFailureThenVerifiedDetourThenFasterReuseAndLayoutChange(){
    val saved=learn()
    for(value in listOf("private.jpg","20 80 400 164","Show roots","com.android.documentsui"))
      assertFalse(saved.toString().contains(value))
    val notes=RouteNotes()
    val trial=notes.begin(saved,codes,key,epoch+1000)!!
    assertEquals(Way.DRAWER,trial.preferred)
    val repeat=OnScreenStage(goal,trial)
    assertEquals(3,act(repeat,home,0))
    assertEquals(9,act(repeat,roots,400))
    assertTrue(repeat.observe(arrived,820) is OnScreenStage.Outcome.Done)
    assertEquals(0,repeat.replans)
    val changed=OnScreenStage(goal,RouteNotes().begin(saved,codes,key,epoch))
    assertEquals(28,act(changed,home.copy(nodes=listOf(filter.copy(id=28))),0))
    val again=MobileSkills.learn(saved,codes)!!
    assertTrue(notes.record(again,true,epoch))
    assertEquals(1,again.getJSONArray("patterns").length())
    assertEquals(0,again.getJSONArray("custom").length())
  }
  @Test fun invalidateFailedHintsEvenWhenNoResultAndReplaceOnlyOnCompletion(){
    val saved=learn()
    for(completed in listOf(false,true)){
      val notes=RouteNotes()
      val trial=notes.begin(saved,codes,key,epoch)!!
      val stage=OnScreenStage(goal,trial)
      assertEquals(3,act(stage,home,0))
      assertEquals(2,stall(stage,home,180))
      assertTrue(trial.missed)
      assertTrue(stage.observe(filtered,1550) is OnScreenStage.Outcome.Done)
      val next=if(completed)MobileSkills.learn(saved,codes)!! else JSONObject(saved.toString())
      assertTrue(notes.record(next,completed,epoch))
      assertEquals(if(completed)Way.FILTER else null,RouteNotes().begin(next,codes,key,epoch)!!.preferred)
      assertEquals(Way.DRAWER,RouteNotes().begin(saved,codes,key,epoch)!!.preferred)
    }
  }
  @Test fun delayedReceiptAndAmbiguityDoNotCauseRepeatedTaps(){
    val slow=OnScreenStage(goal)
    act(slow,home,0)
    repeat(6){assertEquals(OnScreenStage.Outcome.Wait,slow.observe(home,290+it*152L))}
    assertTrue(slow.observe(filtered,1280) is OnScreenStage.Outcome.Done)
    assertEquals(0,slow.replans)
    val noChange=OnScreenStage(goal)
    act(noChange,home,0)
    stall(noChange,home,180)
    repeat(20){assertEquals(OnScreenStage.Outcome.Wait,noChange.observe(home,1500+it*190L))}
    val duplicate=home.copy(nodes=listOf(filter,filter.copy(id=12),drawer))
    assertTrue(goal.options(duplicate).isEmpty())
    assertTrue(goal.options(home.copy(nodes=listOf(filter.copy(label="Images · Delete"),drawer.copy(label="Delete")))).isEmpty())
    assertTrue(goal.options(home.copy(nodes=listOf(filter.copy(fileZone="",inCollection=true)))).isEmpty())
  }
  @Test fun requireSameWindowAndNoEditsOrPartialEvidence(){
    for(after in listOf(home.copy(hasDraft=true),home.copy(hasEditor=true),home.copy(window=88),
      home.copy(app=clock.packageId),home.copy(blocked=true),home.copy(nodes=home.nodes+filter.copy(id=99,kind="search")))){
      val stage=OnScreenStage(goal)
      act(stage,home,0)
      repeat(5){assertFalse(stage.observe(after,1400+it*250L) is OnScreenStage.Outcome.Act)}
      assertFalse(after.safeRoute(home,Decision("tap",2,reason="page")))
    }
    val stage=OnScreenStage(goal)
    act(stage,home,0)
    repeat(5){assertEquals(OnScreenStage.Outcome.Wait,stage.observe(home.copy(text=listOf("changed")),1600+it*250L))}
    assertFalse(arrived.copy(app=clock.packageId).safeRoute(home,Decision("tap",2,reason="page")))
  }
  @Test fun learnedRouteDoesNotSurviveWrongAppVersionPageOptOutDeletionOrExpiry(){
    val saved=learn()
    assertNull(RouteNotes().begin(saved,listOf("clock.timers"),key,epoch))
    for(other in listOf(RouteNotes.Key.of(files.packageId,"images",68)!!,RouteNotes.Key.of("com.google.android.documentsui","images",67)!!))
      assertNull(RouteNotes().begin(saved,codes,other,epoch)!!.preferred)
    assertNull(RouteNotes().begin(saved,codes,key,epoch+14*86400000L)!!.preferred)
    assertNull(RouteNotes().begin(saved,codes,key,epoch-86400000L)!!.preferred)
    assertNull(RouteNotes.Key.of("untrusted","images",2))
    assertNull(RouteNotes.Key.of(files.packageId,"private",2))
    val owner=JSONObject(saved.toString()).put("remember",false)
    val disabled=MobileSkills.reconcile(owner,saved)
    assertNull(RouteNotes().begin(disabled,codes,key,epoch))
    assertFalse(disabled.toString().contains("routes"))
    val deleted=MobileSkills.reconcile(JSONObject(saved.toString()).put("patterns",JSONArray()),saved)
    assertNull(RouteNotes().begin(deleted,codes,key,epoch)!!.preferred)
    val edited=JSONObject(saved.toString())
    edited.getJSONArray("patterns").getJSONObject(0).getJSONObject("routes").getJSONObject(key.id).put("way","FILTER")
    assertEquals(Way.DRAWER,RouteNotes().begin(MobileSkills.reconcile(edited,saved),codes,key,epoch)!!.preferred)
  }
  @Test fun onlyExplicitDisplayTargetsAreAcceptedNeverTimerWritesOrBackgroundRequests(){
    val open=GoalStep("phone","clock","timers",surface="visible")
    assertEquals(clock.packageId to "timers",ClockPage.parse(ClockPage.handoff(open,clock)!!))
    assertNull(ClockPage.parse("clock-page/other/timers"))
    assertNull(ClockPage.parse("clock-page/com.android.deskclock/alarms/extra"))
    for(other in listOf(open.copy(tool="timer"),open.copy(surface="background"),open.copy(surface=""),
      open.copy(target="files"),open.copy(value="set_timer"),open.copy(objective="check remaining time")))
      assertNull(ClockPage.handoff(other,clock))
    assertNull(ClockPage.handoff(open,files))
    val automatic=open.copy(surface="")
    assertTrue(ClockPage.offer(automatic,clock,DeviceRoute.Entry.OFFER)!!.manual)
    assertFalse(ClockPage.offer(automatic,clock,DeviceRoute.Entry.VISIBLE)!!.manual)
    assertNull(ClockPage.offer(automatic,clock,DeviceRoute.Entry.BACKGROUND))
    assertNull(ClockPage.offer(automatic.copy(surface="background"),clock,DeviceRoute.Entry.VISIBLE))
    assertNull(ClockPage.offer(automatic.copy(tool="timer"),clock,DeviceRoute.Entry.VISIBLE))
    assertNull(ClockPage.offer(automatic.copy(value="stopwatch"),clock,DeviceRoute.Entry.OFFER))
    val timerKey=RouteNotes.Key.of(clock.packageId,"timers",10)!!
    val first=RouteNotes()
    val book=empty()
    val method=listOf("clock.timers")
    val trial=first.begin(book,method,timerKey,epoch)!!
    val stage=OnScreenStage(page,trial)
    stage.dispatchedShow(20)
    val tab=tap(3,"Timer","")
    val screen=ObservedPage(clock.packageId,3,listOf(tap(1,"Clock","",true),tab),emptyList())
    for(n in listOf(150L,560L,900L))assertEquals(OnScreenStage.Outcome.Wait,stage.observe(screen,n))
    assertNull(trial.result)
    val action=stage.observe(screen,1100) as OnScreenStage.Outcome.Act
    assertEquals(3,action.decision.id)
    assertEquals(1,stage.replans)
    val done=screen.copy(nodes=listOf(tab.copy(selected=true),tap(8,"Start",""),tap(9,"Reset","")))
    assertTrue(stage.observe(done,1250) is OnScreenStage.Outcome.Done)
    assertEquals(Way.TAB,trial.result)
    val saved=MobileSkills.learn(book,method)!!
    assertTrue(first.record(saved,true,epoch))
    val repeat=OnScreenStage(page,RouteNotes().begin(saved,method,timerKey,epoch))
    assertTrue(repeat.preferTab)
    assertEquals(3,act(repeat,screen,0))
    assertTrue(repeat.observe(done,510) is OnScreenStage.Outcome.Done)
  }
  @Test fun primaryReceiptMustBeVerifiedAndNeverPressStart(){
    val trial=RouteNotes().begin(empty(),listOf("clock.timers"),RouteNotes.Key.of(clock.packageId,"timers",10)!!)!!
    val stage=OnScreenStage(page,trial)
    stage.dispatchedShow(0)
    val screen=ObservedPage(clock.packageId,3,listOf(tap(8,"Start",""),tap(9,"Reset","")),listOf("Timer"))
    repeat(4){assertEquals(OnScreenStage.Outcome.Wait,stage.observe(screen,it*400L))}
    assertNull(trial.result)
    assertTrue(stage.observe(screen.copy(headings=setOf("Timer")),1690) is OnScreenStage.Outcome.Done)
    assertEquals(Way.SHOW,trial.result)
  }
  private val clockKey=RouteNotes.Key.of(clock.packageId,"timers",10)!!
  private val clockTab=tap(3,"Timer","").copy(inCollection=true,clockTab=true)
  private val alarms=ObservedPage(clock.packageId,3,listOf(clockTab,tap(4,"Add alarm","")),listOf("Alarm"),
    selectedTabs=setOf("闹钟"))
  private fun learnedTab():JSONObject {
    val methods=listOf(clockKey.code)
    val record=RouteNotes()
    record.begin(empty(),methods,clockKey,epoch)!!.verified(Way.TAB)
    val saved=MobileSkills.learn(empty(),methods)!!
    assertTrue(record.record(saved,true,epoch))
    return saved
  }
  @Test fun staleTabFallsBackToReadOnlyShowOnceAndMustBeProvedAgain(){
    for(missing in listOf(false,true)){
      val book=learnedTab()
      val record=RouteNotes()
      val methods=listOf(clockKey.code)
      val trial=record.begin(book,methods,clockKey,epoch)!!
      val stage=OnScreenStage(page,trial,foregroundClock=true)
      val start=if(!missing)alarms else alarms.copy(nodes=alarms.nodes.drop(1))
      if(missing)assertEquals(OnScreenStage.Outcome.Wait,stage.observe(start,180))
      else assertEquals(3,act(stage,start,0))
      for(time in listOf(360L,650L,1070L,1279L))
        assertEquals(OnScreenStage.Outcome.Wait,stage.observe(start,time))
      assertNull(trial.result)
      assertEquals(OnScreenStage.Outcome.ShowPage,stage.observe(start,1280))
      assertTrue(trial.missed)
      assertEquals(1,stage.replans)
      assertNull(stage.pending)
      stage.dispatchedShow(1300)
      repeat(12){assertEquals(OnScreenStage.Outcome.Wait,stage.observe(alarms,1530+it*200L))}
      assertNull(trial.result)
      val end=start.copy(nodes=listOf(tap(5,"Start","")),selectedTabs=setOf("计时器"))
      assertTrue(stage.observe(end,4320) is OnScreenStage.Outcome.Done)
      assertEquals(Way.SHOW,trial.result)
      val next=MobileSkills.learn(book,methods)!!
      assertTrue(record.record(next,true,epoch))
      assertEquals(Way.SHOW,RouteNotes().begin(next,methods,clockKey,epoch+10)!!.preferred)
    }
  }
  @Test fun aDelayedPageOrUncertainClockNeverAuthorizesARelaunch(){
    val book=learnedTab()
    fun phase(front:Boolean)=OnScreenStage(page,RouteNotes().begin(book,listOf(clockKey.code),clockKey,epoch),front)
    val delayed=phase(true)
    act(delayed,alarms,0)
    repeat(6){assertEquals(OnScreenStage.Outcome.Wait,delayed.observe(alarms,390+it*150L))}
    val arrived=alarms.copy(nodes=emptyList(),selectedTabs=setOf("计时器"))
    assertTrue(delayed.observe(arrived,1281) is OnScreenStage.Outcome.Done)
    assertEquals(0,delayed.replans)
    for(after in listOf(alarms.copy(text=listOf("New")),alarms.copy(hasDraft=true),
      alarms.copy(hasEditor=true),alarms.copy(window=42),alarms.copy(blocked=true),
      alarms.copy(selectedTabs=emptySet()),alarms.copy(selectedTabs=setOf("时钟","闹钟")),
      alarms.copy(nodes=listOf(clockTab.copy(bounds="different"))),alarms.copy(viewport=listOf(20,90)))){
      val stage=phase(true)
      act(stage,alarms,0)
      repeat(9){assertNotEquals(OnScreenStage.Outcome.ShowPage,stage.observe(after,400+it*200L))}
    }
    val isolated=phase(false)
    act(isolated,alarms,0)
    repeat(9){assertEquals(OnScreenStage.Outcome.Wait,isolated.observe(alarms,400+it*200L))}
  }
  @Test fun fileDetourUsesOnlyFreshIdsAndRequiresTheSameViewportAndContent(){
    val stage=OnScreenStage(goal)
    assertEquals(2,act(stage,home,0))
    val renumbered=home.copy(nodes=listOf(filter.copy(id=7),drawer.copy(id=2)))
    assertFalse(renumbered.safeRoute(home,Decision("tap",2,reason="page")))
    assertEquals(2,stall(stage,renumbered,180))
    assertEquals("drawer",stage.pending!!.reason)
    for(after in listOf(renumbered.copy(viewport=listOf(1,2)),renumbered.copy(rows=listOf(listOf("other"))),
      renumbered.copy(nodes=listOf(filter.copy(id=2),drawer.copy(id=2))))){
      val changed=OnScreenStage(goal)
      act(changed,home,0)
      repeat(8){assertEquals(OnScreenStage.Outcome.Wait,changed.observe(after,400+it*200L))}
    }
  }
  @Test fun androidClockSelectedCollectionTabIsEvidenceEvenWhenNotClickable(){
    // API 36 DeskClock exposes LinearLayout[Alarm] selected + not
    // clickable and LinearLayout[Timer] not selected + clickable.
    val facts=PageFacts.Clock(clock.packageId)
    assertTrue(facts.tabBar("tabs","HorizontalScrollView"))
    assertFalse(facts.tabBar("list","HorizontalScrollView"))
    assertFalse(facts.tab("text1",listOf("TIMER"),true,false))
    assertTrue(facts.tab("",listOf("Alarm"),true,true))
    assertTrue(facts.tab("text1",listOf("ALARM"),true,true))
    assertTrue(facts.tab("",listOf("Timer"),false,true))
    assertFalse(facts.tab("",listOf("Timer","Add"),false,true))
    val tab=tap(11,"Timer","").copy(inCollection=true,clockTab=true)
    val start=ObservedPage(clock.packageId,22,listOf(tab),listOf("Timer","00h 00m 00s"),
      headings=setOf("Timer"),selectedTabs=facts.selectedTabs)
    assertFalse(start.contains("计时器"))
    assertTrue(start.contains("闹钟"))
    assertNull(page.verified(start,false,false))
    assertNull(page.next(start.copy(nodes=listOf(tab.copy(clockTab=false))),false,false))
    val stage=OnScreenStage(page)
    assertEquals(11,act(stage,start,0))
    val end=start.copy(nodes=listOf(tap(10,"Alarm","")),selectedTabs=setOf("计时器"))
    assertTrue(stage.observe(end,480) is OnScreenStage.Outcome.Done)
    assertNull(page.verified(end.copy(selectedTabs=setOf("计时器","闹钟")),false,false))
    assertFalse(PageFacts.Clock("other").tab("",listOf("Timer"),true,true))
    assertFalse(end.safeRoute(start,Decision("tap",11,reason="page")))
  }
  @Test fun openingAnUnloadedStopwatchDoesNotCertifyItsValue(){
    val stage=OnScreenStage(OnScreenGoal(clock,"stopwatch","秒表"))
    val unloaded=ObservedPage(clock.packageId,1,emptyList(),listOf("Stopwatch"),selectedTabs=setOf("秒表"))
    repeat(8){assertEquals(OnScreenStage.Outcome.Wait,stage.observe(unloaded))}
    assertFalse((stage.observe(unloaded) as OnScreenStage.Outcome.Done).verified)
  }
}
