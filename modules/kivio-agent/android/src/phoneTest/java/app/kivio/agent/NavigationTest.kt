package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
  private val clock=TargetApp("com.android.deskclock","Clock")
  private val files=TargetApp("com.android.documentsui","Files")
  private val apps=listOf(clock,files)
  private fun button(id:Int,label:String,selected:Boolean=false)=Control(
    id,label,"Button","",selected,"10 20 100 200","tap")
  private fun page(vararg controls:Control)=ObservedPage(clock.packageId,22,controls.toList(),controls.map{it.label})

  @Test fun crossingAppsPreservesLongRoutes(){
    val steps=List(21){GoalStep("phone","clock",objective=if(it%2==0)"计时器" else "秒表")}+
      listOf(GoalStep("phone","files",objective="下载"),GoalStep("phone","files",objective="图片"))
    val route=TaskRouter.resolve(steps,apps,"核对两个应用的内容")
    assertEquals(23,route.size)
    assertEquals(21,route.count{it.app==clock})
    assertEquals(NavigationGoal.Goal(files,"图片"),route.last())
    assertEquals(listOf(clock,files),route.map{it.app}.distinct())
  }

  @Test fun duplicateLabelsAndAppNamesAreNotGuessed(){
    val page=page(button(1,"Timer"),button(2,"Timer"))
    assertNull(ElementPlanner.next(page,"计时器",emptySet()))
    assertNull(TaskRouter.bind("文件",apps+TargetApp("other","文件"),"打开文件"))
    assertNull(TaskRouter.bind("找不到的应用",apps,"打开找不到的应用"))
  }

  @Test fun bindExplicitPlatformsAfterPlanningOnly(){
    val x=TargetApp("com.twitter.android","X")
    val reddit=TargetApp("com.reddit.frontpage","Reddit")
    val fake=TargetApp("other","X")
    val all=apps+reddit+x
    for(name in listOf("X","x","Twitter","推特")){
      assertEquals(x,TaskRouter.bind(name,all+fake,"去${name}上看看"))
      assertNull(TaskRouter.bind(name,apps+fake,"去${name}上看看"))
      assertNull(TaskRouter.bind(name,all,"查查日历"))
    }
    assertNull(TaskRouter.bind("X",all,"打开 Excel"))
    assertNull(TaskRouter.bind("social",all,"查看社交平台"))
    assertNull(TaskRouter.bind("X",all+x,"X 上有哪些消息"))
    assertEquals(x,TaskRouter.bind("social",apps+x,"查看社交平台"))
    assertEquals(listOf(x),TaskRouter.resolve(listOf(GoalStep("phone","X",value="inspect")),all,"查 X 上的公开消息").map{it.app})
  }

  @Test fun inPlaceResultsMustPersistAndDoNotScoreTheGoal(){
    val control=button(1,"Recent")
    val before=page(control).copy(text=listOf("Update 09:30","Recent","2 replies"))
    val action=Decision("tap",1)
    val new=before.copy(text=before.text+listOf("Lin","Design review moved to Tuesday."))
    val arrival=ContentArrival()
    assertFalse(new.changedSince(before,action))
    assertFalse(arrival.afterTap(before,action,new))
    assertTrue(arrival.afterTap(before,action,new.copy(text=new.text.reversed()+"Kay")))
    // Observing new text only resumes the decision loop. The planner still has
    // to cite matching evidence for the actual request.
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(clock,"read new posts")))}
    proof.observe(clock,new)
    assertEquals(0,proof.count)
    val zh=before.copy(text=listOf("会议在下周二","Recent"))
    assertFalse(arrival.afterTap(before,action,zh))
    assertTrue(arrival.afterTap(before,action,zh))
  }

  @Test fun transientOrProtectedChangesCannotAdvanceAnInPlaceRead(){
    val before=page(button(1,"Recent")).copy(text=listOf("Recent","09:30","4 replies"))
    val d=Decision("tap",1)
    val arrival=ContentArrival()
    val shown=before.copy(text=before.text+"Weekly digest")
    repeat(3){
      assertFalse(arrival.afterTap(before,d,before.copy(text=listOf("8 replies","Recent","10:54"))))
      assertFalse(arrival.afterTap(before,d,shown))
      assertFalse(arrival.afterTap(before,d,before))
      assertFalse(arrival.afterTap(before,d,shown))
      assertFalse(arrival.afterTap(before,d,shown.copy(blocked=true)))
      assertFalse(arrival.afterTap(before,d,shown.copy(app="another")))
      assertFalse(arrival.afterTap(before,d,shown.copy(window=3)))
      assertFalse(arrival.afterTap(before,d.copy(id=12),shown))
      assertFalse(arrival.afterTap(before,d.copy(type="type"),shown))
      assertFalse(arrival.afterTap(before,d,shown))
      arrival.clear()
    }
  }

  @Test fun visibleButtonDoesNotMeanSelected(){
    val tab=button(1,"Images")
    val before=page(tab)
    val decision=ElementPlanner.next(before,"图片",emptySet())!!
    assertEquals("tap",decision.type)
    assertFalse(before.contains("图片"))
    assertFalse(before.copy(text=listOf("Images","12:01")).changedSince(before,decision))
    assertFalse(page(tab,button(2,"Help")).changedSince(before,decision))
    val after=page(tab.copy(selected=true))
    assertTrue(after.changedSince(before,decision))
    assertEquals("arrived",ElementPlanner.next(after,"图片",emptySet())?.type)
    assertFalse(page().copy(text=listOf("Downloads")).contains("下载"))
    assertTrue(page().copy(headings=setOf("Downloads")).contains("下载"))
  }

  @Test fun replansAfterOpeningDrawerOrScrolling(){
    val drawer=button(7,"Show roots")
    val down=button(8,"").copy(kind="down")
    assertEquals(Decision("tap",7,reason="drawer"),ElementPlanner.next(page(drawer,down),"下载",emptySet()))
    assertEquals(Decision("scroll",8,reason="explore"),ElementPlanner.next(page(drawer,down),"下载",setOf("drawer")))
    assertEquals(Decision("tap",4),ElementPlanner.next(page(button(4,"Downloads")),"下载",setOf("drawer")))
    assertNull(ElementPlanner.next(page(drawer,down),"下载",setOf("drawer","scroll")))
  }

  @Test fun sensitivePagesAndActionsStop(){
    assertNull(ElementPlanner.next(page(button(1,"Timer")).copy(blocked=true),"计时器",emptySet()))
    for(name in listOf("付款","允许","删除","Send","Sign in","Password","Confirm","验证码")){
      assertFalse(NavigationGoal.safe(name))
      assertNull(ElementPlanner.next(page(button(1,name)),name,emptySet()))
    }
  }

  @Test fun renumberingTheSameControlsCannotRestartTheSameTapOrSearch(){
    val guard=LoopWatch()
    fun screen(id:Int)=page(button(id,"Search"),button(id+1,"Other"))
    for(n in listOf(3,17)){
      val p=screen(n)
      assertTrue(guard.accept(p.structure,Decision("tap",n),page=p))
      assertTrue(guard.accept(p.structure,Decision("type",n,value="first"),page=p))
    }
    val p=screen(41)
    assertFalse(guard.permits(p.structure,Decision("tap",41),page=p))
    assertFalse(guard.permits(p.structure,Decision("type",41,value="first"),page=p))
    assertTrue(guard.permits(p.structure,Decision("tap",42),page=p))
    assertTrue(guard.permits(p.structure,Decision("type",41,value="other"),page=p))
    val next=p.copy(window=25)
    assertTrue(guard.permits(next.structure,Decision("tap",41),page=next))
  }

  @Test fun stallGuardDetectsCyclesWithoutCountingUnrelatedSteps(){
    val guard=LoopWatch()
    val tap=Decision("tap",1)
    repeat(48){assertTrue(guard.accept(it,tap))}
    repeat(2){
      assertTrue(guard.accept(60,tap))
      assertTrue(guard.accept(61,tap))
    }
    assertFalse(guard.accept(60,tap))
    guard.clear()
    assertTrue(guard.accept(60,tap))
  }

  private fun ask(json:String,state:ObservedPage=page(button(1,"Timer")),vision:Boolean=false):Decision{
    val model=AgentPlanner { body->
      val sent=body.getJSONArray("messages").getJSONObject(1).getString("content")
      val tree=JSONObject(sent)
      assertEquals(vision,tree.getBoolean("allowImage"))
      assertEquals(2,tree.getJSONArray("apps").length())
      assertFalse(sent.contains("private-content"))
      assertFalse(sent.contains("image_url"))
      assertFalse(sent.contains("endpoint"))
      val controls=tree.getJSONArray("controls")
      assertEquals(state.nodes.size,controls.length())
      state.nodes.forEachIndexed{i,n->
        assertEquals(n.id,controls.getJSONObject(i).getInt("id"))
        assertEquals(n.bounds,controls.getJSONObject(i).getString("bounds"))
      }
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",json))))
    }
    return model.decide(JSONObject().put("model","test"),"先打开计时器，再打开文件搜索发票",apps,clock,state,emptyList(),vision,null)
  }

  @Test fun providerGetsOnlyCurrentElementsAndReturnsOneDecision(){
    assertEquals(Decision("tap",1),ask("""{"type":"tap","id":1}"""))
    assertEquals(Decision("open",2),ask("""{"type":"open","id":2}"""))
    assertEquals("look",ask("""{"type":"look"}""",vision=true).type)
    assertEquals("done",ask("""{"type":"done","value":"已进入文件"}""").type)
    val field=button(9,"Search").copy(kind="search",context="private-content")
    assertEquals("发票",ask("""{"type":"type","value":"发票","id":9}""",page(field)).value)
    assertThrows(IllegalArgumentException::class.java){ask("""{"type":"type","value":"other","id":9}""",page(field))}
  }

  @Test fun inventedTargetsImagesAndActionsAreRejected(){
    for(json in listOf("""{"type":"tap","id":4}""","""{"type":"tap","id":1.2}""",
        """{"type":"open","id":3}""","""{"type":"open","id":1}""","""{"type":"look"}""",
        """{"type":"shell"}""","""{"type":"scroll","id":1}""","""[{"type":"done"}]""")){
      assertTrue(json,runCatching{ask(json)}.isFailure)
    }
    assertThrows(IllegalArgumentException::class.java){ask("""{"type":"tap","id":1}""",page(button(1,"Delete")))}
    assertThrows(IllegalArgumentException::class.java){ask("""{"type":"done"}""",page().copy(blocked=true))}
  }

  @Test fun quotedAndNegativeWordsCannotDetermineOrVetoTheRoute(){
    val decisions=listOf(GoalStep("phone","clock",objective="秒表"),
      GoalStep("phone","files",objective="下载"),GoalStep("phone","files",objective="图片"))
    for(q in listOf("看看秒表，再查看下载目录里的图片","在后台帮我切到秒表，然后筛选下载里的图片",
        "在后台打开时钟，点击秒表，再打开文件，查看下载，查看图片",
        "不要打断我，看一下秒表和下载里的图片","不用打开日历，查一下秒表和下载的图片")){
      val goals=TaskRouter.resolve(decisions,apps,q)
      assertEquals(q,listOf(clock,files),goals.map{it.app}.distinct())
      assertEquals(q,listOf("秒表","下载","图片"),goals.map{it.query})
      assertTrue(TaskRouter.resolve(emptyList(),apps,q).isEmpty())
      assertTrue(TaskRouter.resolve(decisions,listOf(clock),q).isEmpty())
    }
    val inChat=listOf(GoalStep("phone","微信",objective="搜索会议"))
    val installed=apps+TargetApp("com.tencent.mm","WeChat")
    assertEquals("搜索会议",TaskRouter.resolve(inChat,installed,"帮我在微信里搜索会议").single().query)
    assertTrue(TaskRouter.resolve(inChat,installed,"只想查一下文件").isEmpty())
    assertTrue(TaskRouter.resolve(inChat,apps+TargetApp("com.tencent.mm.other","WeChat"),"打开微信").isEmpty())
    assertTrue(TaskRouter.resolve(listOf(GoalStep("chat")),apps,"不要在后台打开时钟").isEmpty())
    assertTrue(TaskRouter.resolve(listOf(GoalStep("open","files",surface="visible")),apps,"打开文件").isEmpty())
    assertTrue(TaskRouter.resolve(listOf(GoalStep("ask")),apps,"在后台帮我付款").isEmpty())
  }

  @Test fun observesReadableControlsBeforeConsideringAnImage(){
    val state=page(button(3,"Timer"))
    assertEquals(Decision("tap",3),ElementPlanner.next(state,"计时器",emptySet()))
    assertFalse(AutoStep.empty(state))
    assertTrue(AutoStep.empty(page()))
    assertFalse(AutoStep.empty(page().copy(blocked=true)))
    assertFalse(AutoStep.empty(page().copy(text=listOf("今天有两场会议"))))
    assertNull(ElementPlanner.next(state.copy(blocked=true),"计时器",emptySet()))
  }

  @Test fun modelRouteUsesOnlyAvailableCapabilitiesAndUserGoal(){
    val ids=TaskRouter.capabilities(apps)
    assertEquals(listOf("clock","files"),ids)
    fun route(response:String):List<String>{
      val planner=AgentPlanner{body->
        val request=body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertFalse(request.contains("com.android"))
        assertFalse(request.contains("visibleText"))
        assertFalse(request.contains("image_url"))
        val output=JSONObject().put("content",response)
        JSONObject().put("choices",JSONArray().put(JSONObject().put("message",output)))
      }
      return planner.route(JSONObject().put("model","test"),"查看刚才下载的内容",ids)
    }
    val scopes=route("""{"use":["files","clock"]}""")
    assertEquals(listOf(files,clock),TaskRouter.fromCapabilities(scopes,apps).map{it.app})
    assertTrue(TaskRouter.fromCapabilities(scopes,listOf(files)).isEmpty())
    for(reply in listOf("""{"use":["browser"]}""","""{"use":["files","files"]}""","""{"use":["com.android.settings"]}"""))
      assertTrue(runCatching{route(reply)}.isFailure)
  }

  @Test fun completionOnlyReportsVerifiedFilterAndEmptyState(){
    val goal=NavigationGoal.Goal(files,"图片")
    val filtered=page(button(1,"Images",true)).copy(app=files.packageId)
    assertEquals("已切换到图片列表。",AutoStep.filterResult(filtered,goal))
    val filename=filtered.copy(text=listOf("No matches in Downloads"))
    assertEquals("已切换到图片列表。",AutoStep.filterResult(filename,goal))
    val empty=filtered.copy(fileMessage="No matches in Downloads")
    assertEquals("当前文件夹里没有找到图片。",AutoStep.filterResult(empty,goal))
    assertEquals("",AutoStep.filterResult(empty.copy(blocked=true),goal))
    assertEquals("",AutoStep.filterResult(empty.copy(nodes=listOf(button(1,"Images"))),goal))
    assertEquals("",AutoStep.filterResult(empty.copy(app=clock.packageId),goal))
  }

  @Test fun longAutomaticRouteRemainsOrdered(){
    val clockSteps=List(16){GoalStep("phone","clock",objective=if(it%2==0)"计时器" else "秒表")}
    val steps=clockSteps+listOf(GoalStep("phone","files",objective="下载"),GoalStep("phone","files",objective="图片"))
    val goals=TaskRouter.resolve(steps,apps,"查看计时和下载的图片")
    assertEquals(18,goals.size)
    assertEquals(16,goals.count{it.app==clock})
    assertEquals(NavigationGoal.Goal(files,"图片"),goals.last())
  }

  @Test fun aSingleKeywordDoesNotLimitAComplexGoalToOneApp(){
    val goal="帮我核对下载的文件名和今天的安排是否一致"
    assertEquals(listOf(files,clock),TaskRouter.resolve(listOf(
      GoalStep("phone","files"),GoalStep("phone","clock")),apps,goal).map{it.app})
    val planner=AgentPlanner{body->
      val messages=body.getJSONArray("messages")
      assertFalse(messages.getJSONObject(0).getString("content").contains("clock"))
      assertFalse(messages.getJSONObject(0).getString("content").contains("files"))
      val input=JSONObject(messages.getJSONObject(1).getString("content"))
      assertEquals(goal,input.getString("goal"))
      assertTrue(input.getJSONObject("available").has("clock"))
      val reply="""{"use":["files","clock"],"objectives":["查看资料","核对时间"]}"""
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply))))
    }
    val plan=planner.plan(JSONObject().put("model","test"),goal,TaskRouter.capabilities(apps))
    assertEquals(listOf("files","clock"),plan.use)
    assertEquals(listOf("查看资料","核对时间"),plan.objectives)
  }

  @Test fun plannerCanTakeAnotherPathAfterAReadOnlyActionHasNoEffect(){
    val trail=PageProgress()
    val current=page(button(8,"作品"),button(41,"全部分类"))
    val first=Decision("tap",8)
    assertFalse(trail.unchanged(current,Decision("type",8,"草稿"),current))
    assertFalse(trail.unchanged(current,first,current.copy(window=74)))
    assertFalse(trail.unchanged(current,first,current.copy(blocked=true)))
    assertTrue(trail.unchanged(current,first,current))
    assertFalse(trail.unchanged(current,first,current))
    assertEquals(current.nodes,trail.options(current.copy(window=74)))
    val planner=AgentPlanner{body->
      val input=JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
      val past=input.getJSONArray("pastPages").getJSONObject(0)
      assertEquals("作品",past.getString("target"))
      assertTrue(past.getString("step").contains("no visible change"))
      val controls=input.getJSONArray("controls")
      assertEquals(1,controls.length())
      assertEquals(41,controls.getJSONObject(0).getInt("id"))
      val reply="""{"type":"tap","id":41}"""
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply))))
    }
    val answer=planner.decide(JSONObject().put("model","test"),"查一下展览的时间",apps,clock,current,
      emptyList(),false,null,trail=trail)
    assertEquals(41,answer.id)
    trail.clear()
    assertEquals(current.nodes,trail.options(current))
  }
  @Test fun noChangeCanSurviveRenumberingButCanNeverAuthorizeAnOldTap(){
    val a=button(2,"展品")
    val b=button(3,"目录")
    val first=page(a,b)
    val changed=page(a.copy(id=3),b.copy(id=2))
    val d=Decision("tap",2)
    assertFalse(changed.stillApplies(first,d))
    val trail=PageProgress()
    for(uncertain in listOf(
      page(a.copy(id=3,bounds="11 20 100 200"),b.copy(id=2)),
      page(a.copy(id=3),b.copy(id=3)),page(a.copy(id=3),b.copy(id=2,context="草稿")),
      changed.copy(entries=setOf("刚收到的条目")),changed.copy(viewport=listOf(0,0,900,500)),
      changed.copy(selectedTabs=setOf("alarms")),changed.copy(headings=setOf("大厅")))){
      assertFalse(trail.unchanged(first,d,uncertain))
    }
    assertTrue(trail.unchanged(first,d,changed))
    assertEquals(listOf(b.copy(id=2)),trail.options(changed))
    assertEquals(changed.nodes,trail.options(changed.copy(headings=setOf("别的展厅"))))
    val twins=page(a,a.copy(id=4,bounds="30 80 120 100"))
    assertFalse(PageProgress().unchanged(twins,d,twins))
  }
  @Test fun compactControlsKeepSemanticsAndOmitOnlyDefaults(){
    val first=button(2,"选项").copy(role="")
    val selected=button(5,"选中",true).copy(key="tab",title="项目",section="收藏")
    val nodes=ScreenReading.controls(listOf(first,selected))
    val a=nodes.getJSONObject(0)
    assertFalse(a.has("selected") || a.has("resource") || a.has("role"))
    assertEquals(first.bounds,a.getString("bounds"))
    val b=nodes.getJSONObject(1)
    assertTrue(b.getBoolean("selected"))
    assertEquals("tab",b.getString("resource"))
    assertEquals("Button",b.getString("role"))
    assertEquals("项目",b.getString("title"))
    assertEquals("收藏",b.getString("section"))
  }
  @Test fun compactFailureDropsRedundantTreeAndTracksRenumberedControls(){
    val trail=PageProgress()
    val current=page(button(8,"作品"),button(41,"全部分类"))
    val step=Decision("tap",8)
    val heavy=JSONObject().put("current","Clock").put("visibleText","item ".repeat(900))
      .put("controls",JSONArray().put(JSONObject().put("id",8).put("label","作品")))
    trail.add(heavy,"planned tap","作品")
    val proposed=JSONObject().also{trail.include(it)}
    assertTrue(proposed.toString().length<1120)
    assertFalse(proposed.toString().contains("controls"))
    assertFalse(trail.unchanged(current,step,current.copy(hasDraft=true)))
    assertFalse(trail.unchanged(current,step,current.copy(hasEditor=true)))
    assertFalse(trail.unchanged(current,step,current.copy(text=listOf("新内容"))))
    assertTrue(trail.unchanged(current,step,current))
    val now=JSONObject().also{trail.include(it)}
    assertEquals(1,now.getJSONArray("pastPages").length())
    assertTrue(now.toString().length<180)
    val changed=page(button(8,"全部分类"),button(41,"作品"))
    assertEquals(listOf("全部分类"),trail.options(changed).map{it.label})
    assertEquals(8,trail.options(changed).single().id)
    assertEquals(2,trail.options(changed.copy(window=87)).size)
    assertEquals(2,trail.options(changed.copy(app=files.packageId)).size)
  }

  @Test fun anUnexecutedPlanIsNotAnIneffectiveTapAndSurvivesWaitsUntilProgress(){
    val trail=PageProgress()
    val view=page(button(3,"更多"),button(8,"日期"))
    val stale=Decision("type",3,"never copy this")
    trail.add(JSONObject().put("visibleText","stale text"),"planned type","old field")
    trail.discarded(stale)
    assertEquals(view.nodes,trail.options(view))
    repeat(5){trail.add(JSONObject().put("current","page $it"),"planned wait")}
    fun past()=JSONObject().also{trail.include(it)}.getJSONArray("pastPages")
    assertEquals(3,past().length())
    assertTrue(past().getJSONObject(0).getBoolean("unresolved"))
    assertTrue("not executed" in past().toString())
    assertFalse(listOf("never copy","stale text","old field").any{it in past().toString()})
    val tap=Decision("tap",3)
    assertTrue(trail.unchanged(view,tap,view))
    assertEquals(2,past().getJSONObject(2).getInt("failures"))
    assertEquals(listOf(8),trail.options(view).map{it.id})
    trail.add(JSONObject(),"planned tap","日期")
    assertTrue("unresolved" in past().toString())
    trail.progressed(Decision("tap",8))
    assertFalse("unresolved" in past().toString())
    assertTrue("observed change" in past().toString())
    trail.discarded(stale)
    assertFalse(past().getJSONObject(2).has("failures"))
    trail.clear()
    assertFalse(JSONObject().also{trail.include(it)}.has("pastPages"))
  }
  @Test fun onlyRelevantPriorObservationsReachTheNextDecision(){
    val memory=TaskMemory()
    val previous=page(button(1,"Alarm")).copy(text=listOf("Weekdays","08:30"))
    val current=page(button(2,"Downloads")).copy(app=files.packageId)
    memory.remember(clock,previous)
    memory.remember(clock,previous.copy(blocked=true,text=listOf("sensitive")))
    memory.remember(clock,current)
    assertTrue(memory.read(listOf(files),current).isEmpty())
    assertTrue(memory.read(apps,previous).isEmpty())
    val planner=AgentPlanner{body->
      val input=JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
      val pages=input.getJSONArray("previousPages")
      assertEquals(1,pages.length())
      assertEquals("Weekdays\n08:30",pages.getJSONObject(0).getString("text"))
      assertFalse(pages.getJSONObject(0).has("controls"))
      assertFalse(input.toString().contains("sensitive"))
      val answer="""{"type":"done","value":"ok"}"""
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",answer))))
    }
    planner.decide(JSONObject().put("model","test"),"核对时间",apps,files,current,emptyList(),false,null,memory.read(apps,current))
    memory.clear()
    assertTrue(memory.read(apps,current).isEmpty())
  }

  @Test fun imagesOnlyDisambiguateActionsOnKnownButtons(){
    val node=button(1,"")
    val menu=Decision("tap",1,"菜单","vision")
    assertTrue(AutoStep.namedByVision(node,menu,"切换到秒表"))
    assertTrue(AutoStep.namedByVision(node,menu.copy(value="Stopwatch"),"切换到秒表"))
    assertFalse(AutoStep.namedByVision(node,menu.copy(reason=""),"切换到秒表"))
    assertFalse(AutoStep.namedByVision(node,menu.copy(value="允许"),"切换到秒表"))
    assertFalse(AutoStep.namedByVision(node,menu.copy(value="新建"),"切换到秒表"))
    assertFalse(AutoStep.namedByVision(node.copy(role="WebView"),menu,"切换到秒表"))
  }
}
