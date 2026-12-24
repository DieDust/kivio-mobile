package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class VisibleNavigationTest {
  private val app=TargetApp("com.android.documentsui","文件")
  private val prompt="请在前台查阅我最近的文件并搜索报告"
  private val step=GoalStep("phone","files","inspect",objective="读取最近列表",surface="visible")
  private val plan=GoalPlan(listOf(step))
  private val link=Control(1,"Downloads","TextView","name",false,"0 100 240 256","tap")
  private fun page(item:Control)=ObservedPage(app.packageId,1,listOf(item),listOf(item.label))
  private val tap=Decision("tap",1)

  @Test fun inspectNeedsSeparateDisclosureAndCannotHijackBackground(){
    assertNull(OnScreenGoal.resolve(plan,listOf(app),prompt))
    assertNull(OnScreenGoal.resolve(GoalPlan(listOf(step.copy(objective=""))),listOf(app),prompt,true))
    assertNull(OnScreenGoal.resolve(GoalPlan(listOf(step.copy(surface="background"))),listOf(app),prompt,true))
    assertEquals(true,OnScreenGoal.resolve(plan,listOf(app),prompt,true)?.single()?.inspect)
    for(grant in listOf("once","text","image","device")){
      val result=DeviceRoute.direct(prompt,plan,listOf(app),SetupStep.ROOT,SetupStep.READY,ScreenSharing("provider",grant))!!
      assertEquals(grant,result.getString("sharing"))
      assertEquals(grant=="once",result.getJSONObject("action").getBoolean("manual"))
      assertEquals(grant=="once",result.getString("text").contains("provider"))
    }
  }
  @Test fun aFileNamedDownloadsIsNotANavigationTarget(){
    assertFalse(VisibleNavigation.allowed(page(link),tap,prompt))
    assertTrue(VisibleNavigation.allowed(page(link.copy(fileZone="roots")),tap,prompt))
    assertFalse(VisibleNavigation.allowed(page(link.copy(fileZone="roots",selected=true)),tap,prompt))
    assertFalse(VisibleNavigation.allowed(page(link.copy(fileZone="roots",label="Downloads · Delete")),tap,prompt))
    assertFalse(VisibleNavigation.allowed(page(link.copy(fileZone="roots")).copy(blocked=true),tap,prompt))
    assertFalse(VisibleNavigation.allowed(page(link.copy(fileZone="roots")),Decision("scroll",1),prompt))
    assertTrue(VisibleNavigation.allowed(page(link.copy(fileZone="drawer",label="Show roots")),tap,prompt))
  }
  @Test fun aModelCanChooseAFeedSectionButCannotClickAnActionOrARowThatLooksLikeOne(){
    val nav=link.copy(label="Recent updates",role="Button")
    val page=page(nav).copy(app="app.example.feed")
    for(label in listOf("Recent updates","最近动态","Inbox","消息中心","Latest","Notifications")){
      val item=nav.copy(label=label)
      assertTrue(VisibleNavigation.permits(page,item,prompt))
      assertFalse(VisibleNavigation.permits(page,item.copy(selected=true),prompt))
      assertFalse(VisibleNavigation.permits(page,item.copy(inCollection=true),prompt))
      assertFalse(VisibleNavigation.permits(page,item.copy(key="btn_send"),prompt))
      assertFalse(VisibleNavigation.permits(page,item.copy(label=label+" · Transfer"),prompt))
      assertFalse(VisibleNavigation.permits(page(nav),item,prompt))
    }
    assertFalse(VisibleNavigation.permits(page,nav.copy(label="New message"),prompt))
    assertFalse(VisibleNavigation.permits(page,nav.copy(label="Delete messages"),prompt))
  }
  @Test fun noArbitraryTextOrOverwritingAQuery(){
    val search=link.copy(kind="search",key="search",label="搜索")
    val input=Decision("type",1,"报告")
    assertTrue(VisibleNavigation.allowed(page(search),input,prompt))
    assertFalse(VisibleNavigation.allowed(page(search.copy(context="draft")),input,prompt))
    assertFalse(VisibleNavigation.allowed(page(search),input.copy(value="secret"),prompt))
    assertFalse(VisibleNavigation.allowed(page(search),input.copy(value="报\n告"),"报\n告"))
    assertFalse(VisibleNavigation.allowed(page(link),input,prompt))
    assertFalse(VisibleNavigation.allowed(page(search),tap,prompt))
  }

  @Test fun badgesArePartOfTheTabNotPartOfTheTask(){
    val tab=link.copy(label="Messages",role="Button")
    fun shows(label:String):Boolean{
      val control=tab.copy(label=label)
      return VisibleNavigation.allowed(page(control).copy(app="lab.reader"),tap,"帮我看一下")
    }
    for(title in listOf("通知，2 条未读","消息 · 99+","Inbox (2)","Messages, 3 unread messages",
      "Direct messages • 1 unread","私信（2条新消息）","Notifications 8","For you","推荐","Chats"))
      assertTrue(title,shows(title))
    for(title in listOf("Messages · Archive","Messages · 3 minutes ago","消息·新建","消息·3·详情",
      "Messages · 2 unread · Reply","最近 · 开始","Search · Write","Search 3","通知1","Notifications(2) help"))
      assertFalse(title,shows(title))
    val other=tab.copy(id=2,label="Messages · 5")
    assertFalse(VisibleNavigation.allowed(page(tab).copy(app="lab.reader",nodes=listOf(tab,other)),tap,prompt))
    assertTrue(VisibleNavigation.allowed(page(tab).copy(app="lab.reader",nodes=listOf(tab,other.copy(inCollection=true))),tap,prompt))
    assertFalse(VisibleNavigation.allowed(page(link.copy(label="Downloads · Archive",fileZone="roots")),tap,prompt))
  }

  @Test fun aSearchHintDoesNotMakeTheSendKeyAnAcceptableAction(){
    for(action in listOf(null,"Enter","回车","Return")){
      assertTrue(VisibleNavigation.canEditSearch(action))
      assertFalse(VisibleNavigation.searchAction(action))
    }
    for(action in listOf("Send","发送","search then submit","Delete","确认","Done")){
      assertFalse(VisibleNavigation.canEditSearch(action))
      assertFalse(VisibleNavigation.searchAction(action))
    }
    for(action in listOf("Search","搜索","Find","查找")){
      assertTrue(VisibleNavigation.canEditSearch(action))
      assertTrue(VisibleNavigation.searchAction(action))
    }
  }
  @Test fun offerOneFocusedSearchKeyOnlyAfterOurVerifiedEdit(){
    val field=link.copy(role="EditText",kind="search",label="搜索",key="search_text")
    val prior=page(field).copy(app="lab.reader")
    val edit=Decision("type",1,"报告")
    val proof=VisibleQuery(prior,edit)
    val filled=field.copy(context=edit.value,imeSearch="Search")
    val now=prior.copy(nodes=listOf(filled))
    assertTrue(VisibleNavigation.allowed(prior,edit,prompt))
    assertFalse(VisibleNavigation.allowed(now,tap,prompt))
    assertEquals("tap",VisibleNavigation.offered(now,filled,prompt,proof)?.kind)
    assertTrue(VisibleNavigation.allowed(now,tap,prompt,proof))
    assertFalse(VisibleNavigation.allowed(now,edit,prompt,proof))
    assertFalse(VisibleNavigation.allowed(now.copy(window=445),tap,prompt,proof))
    assertFalse(VisibleNavigation.allowed(now.copy(app="other.reader"),tap,prompt,proof))
    for(replaced in listOf(filled.copy(key="new"),filled.copy(context="other"),filled.copy(role="Other"),
        filled.copy(imeSearch=""),filled.copy(imeSearch="Send"),filled.copy(imeSearch="Search and post"),
        filled.copy(inCollection=true), filled.copy(label="New message"),filled.copy(imeSearch="Done"))){
      assertFalse(VisibleNavigation.allowed(now.copy(nodes=listOf(replaced)),tap,prompt,proof))
    }
    val hint=field.copy(key="",bounds="35 184 1309 320")
    val changed=filled.copy(key="",bounds="35 184 1309 326")
    assertTrue(VisibleNavigation.allowed(now.copy(nodes=listOf(changed)),tap,prompt,
      VisibleQuery(prior.copy(nodes=listOf(hint)),edit)))
    val next=now.copy(nodes=listOf(filled,filled.copy(id=44)))
    assertFalse(VisibleNavigation.allowed(next,tap,prompt,proof))
    val click=link.copy(id=2,role="Button",label="搜索",key="btn_go")
    val action=Decision("tap",2)
    val button=now.copy(nodes=listOf(filled.copy(imeSearch=""),click))
    assertTrue(VisibleNavigation.allowed(button,action,prompt,proof))
    assertFalse(VisibleNavigation.allowed(button,action,prompt))
    assertTrue(VisibleNavigation.allowed(prior.copy(nodes=listOf(click)),action,prompt))
  }

  @Test fun aSearchEditNeedsTheSameLiveEditorInTheSameWindow(){
    val editor=link.copy(role="EditText",kind="search",label="搜索",key="search_text")
    val before=page(editor)
    val edit=Decision("type",1,"报告")
    val query=VisibleQuery(before,edit)
    val filled=editor.copy(id=3,context=edit.value)
    assertTrue(query.confirmed(page(filled),3))
    assertFalse(query.confirmed(page(filled),null))
    assertFalse(query.confirmed(page(filled),1))
    assertFalse(query.confirmed(page(filled).copy(window=9),3))
    assertFalse(query.confirmed(page(filled.copy(context="其他")),3))
    assertFalse(query.confirmed(page(filled.copy(key="new_search")),3))
    val several=before.copy(nodes=listOf(editor,filled))
    assertFalse(query.confirmed(several,3))
    assertFalse(VisibleNavigation.allowed(several,edit,prompt))
  }

  @Test fun chooseOneSupportedVerticalActionAndRespectBoundaries(){
    val scroll=VisibleScroll.DOWN
    val pageDown=VisibleScroll.PAGE_DOWN
    val generic=VisibleScroll.FORWARD
    fun down(vararg actions:VisibleScroll)=VisibleScroll.choose("down","RecyclerView","items",actions.toSet())
    assertEquals(scroll,down(generic,pageDown,scroll))
    assertEquals(pageDown,down(generic,pageDown))
    assertEquals(generic,down(generic))
    assertEquals(VisibleScroll.UP,VisibleScroll.choose("up","View","feed",setOf(VisibleScroll.UP)))
    assertEquals(VisibleScroll.PAGE_UP,VisibleScroll.choose("up","View","feed",setOf(VisibleScroll.PAGE_UP)))
    assertNull(down(VisibleScroll.UP,generic))
    assertNull(down(VisibleScroll.RIGHT,generic))
    assertNull(down(VisibleScroll.PAGE_LEFT,generic))
    assertNull(down(VisibleScroll.BACKWARD))
    assertNull(down())
    for(role in listOf("SeekBar","NumberPicker","Spinner","Slider","RatingBar")){
      assertNull(VisibleScroll.choose("down",role,"value",setOf(scroll,generic)))
    }
    for(role in listOf("ViewPager","HorizontalScrollView","View")){
      assertNull(VisibleScroll.choose("down",role,"carousel",setOf(generic)))
    }
    assertNull(VisibleScroll.choose("down","ListView","send",setOf(scroll)))
  }

  private val x="com.twitter.android"
  private val searchGoal="在 X 上查 Ardia 更新到了什么版本"
  private val profileSearch=link.copy(label="Search posts",role="ImageButton",key="profile_search")
  private val feed=link.copy(label="Posts",role="RecyclerView",key="posts_timeline",kind="down",inCollection=true)
  private fun xPage(vararg controls:Control)=ObservedPage(x,11,controls.toList(),listOf("@Ardia","Posts"))

  @Test fun profileSearchIsDistinctFromPublishingAndFromTheGlobalSearchTab(){
    val global=profileSearch.copy(id=2,label="Search X",key="search")
    assertFalse(NavigationGoal.safe("Search posts"))
    for(name in listOf("Search posts","搜索帖子","Search tweets","Search posts from this account")){
      val item=profileSearch.copy(label=name)
      val page=xPage(item,global)
      assertTrue(VisibleNavigation.allowed(page,tap,searchGoal))
      assertTrue(VisibleNavigation.allowed(page,Decision("tap",2),searchGoal))
      assertFalse(VisibleNavigation.searchAction(name))
      assertFalse(VisibleNavigation.allowed(page.copy(app="other"),tap,searchGoal))
      assertFalse(VisibleNavigation.allowed(xPage(item,item.copy(id=3)),tap,searchGoal))
    }
    for(node in listOf(profileSearch.copy(label="Post"),profileSearch.copy(label="Post now"),
      profileSearch.copy(label="Search posts · Send"),profileSearch.copy(label="Search posts · Follow"),
      profileSearch.copy(label="发布帖子"),profileSearch.copy(key="new_post"),profileSearch.copy(key="send"),
      profileSearch.copy(key="post_button"),profileSearch.copy(inCollection=true),profileSearch.copy(role="Switch"))){
      assertFalse(node.toString(),VisibleNavigation.allowed(xPage(node),tap,searchGoal))
    }
    assertFalse(VisibleNavigation.profileSearch(x,"tap","Button","search",listOf("Search posts","Post"),false))
    val icon=profileSearch.copy(role="ImageView",label="",key="action_search")
    assertTrue(VisibleNavigation.allowed(xPage(icon),tap,searchGoal))
    assertFalse(VisibleNavigation.allowed(xPage(icon.copy(key="other")),tap,searchGoal))
    assertFalse(VisibleNavigation.allowed(xPage(icon.copy(inCollection=true)),tap,searchGoal))
  }

  @Test fun postSearchEditorStillRequiresAConfirmedEditAndOneSearchKey(){
    val field=profileSearch.copy(kind="search",role="EditText",key="search_posts")
    val native=Any()
    val lease=SearchEdit<Any>()
    val typed=Decision("type",1,"Ardia version")
    val filled=field.copy(context=typed.value,imeSearch="Search")
    assertTrue(lease.offer(xPage(filled),searchGoal).nodes.isEmpty())
    assertTrue(lease.dispatch(xPage(field),typed,searchGoal,native){true})
    val button=lease.offer(xPage(filled),searchGoal).nodes.single()
    assertTrue(button.navigationSafe(x))
    assertEquals("tap",button.kind)
    assertTrue(lease.dispatch(xPage(filled),tap,searchGoal,native){true})
    assertFalse(lease.dispatch(xPage(filled),tap,searchGoal,native){error("submitted twice")})
    assertFalse(VisibleNavigation.allowed(xPage(field.copy(inCollection=true)),typed,searchGoal))
    assertFalse(VisibleNavigation.allowed(xPage(field).copy(hasDraft=true),typed,searchGoal))
  }

  @Test fun aProfileListOffersOnlyNativeVerticalActionsOnBothDisplays(){
    fun choose(node:Control,vararg actions:VisibleScroll)=VisibleScroll.choose(
      node.kind,node.role,node.key,actions.toSet(),x,node.label)
    assertEquals(VisibleScroll.DOWN,choose(feed,VisibleScroll.DOWN))
    assertEquals(VisibleScroll.PAGE_DOWN,choose(feed,VisibleScroll.PAGE_DOWN))
    assertEquals(VisibleScroll.FORWARD,choose(feed,VisibleScroll.FORWARD))
    assertEquals(VisibleScroll.BACKWARD,choose(feed.copy(kind="up"),VisibleScroll.BACKWARD))
    assertEquals(VisibleScroll.FORWARD,VisibleScroll.choose("down","View","",setOf(VisibleScroll.FORWARD),
      x,"",verticalCollection=true))
    assertNull(VisibleScroll.choose("down","RecyclerView","timeline",setOf(VisibleScroll.FORWARD),
      x,"",horizontalCollection=true))
    assertNull(choose(feed,VisibleScroll.UP,VisibleScroll.FORWARD))
    assertNull(choose(feed,VisibleScroll.RIGHT,VisibleScroll.FORWARD))
    assertNull(choose(feed.copy(role="SeekBar"),VisibleScroll.DOWN))
    assertNull(choose(feed.copy(key="post_button"),VisibleScroll.DOWN))
    assertNull(choose(feed.copy(label="Post now"),VisibleScroll.DOWN))
    assertTrue(VisibleNavigation.allowed(xPage(feed),Decision("scroll",1),searchGoal))
    assertFalse(VisibleNavigation.allowed(xPage(feed),tap,searchGoal))
    assertFalse(feed.copy(kind="tap").navigationSafe(x))
    assertFalse(feed.navigationSafe("other"))
  }

  @Test fun fullTimelineRetainsNativeTargetsForTheContainerAndLateToolbar(){
    val tree=ControlTargets<String>(x)
    repeat(100){tree.add(link.copy(label="row $it",inCollection=true),"row $it")}
    tree.add(feed,"feed")
    tree.add(profileSearch,"search")
    tree.add(link.copy(label="more"),"more")
    val page=xPage(*tree.nodes.toTypedArray())
    val ordered=SearchEdit<Any>().offer(page,searchGoal).nodes
    assertEquals(100,tree.targets.size)
    assertEquals(100,ordered.map{it.id}.distinct().size)
    assertEquals(listOf("search","feed"),ordered.take(2).map{tree.targets[it.id]})
    for(node in ordered.drop(2))assertEquals(node.label,tree.targets[node.id])
    val late=page.copy(nodes=page.nodes.reversed())
    val offered=SearchEdit<Any>().offer(late,searchGoal).nodes.take(22)
    assertEquals(listOf("search","feed"),offered.take(2).map{tree.targets[it.id]})
    assertFalse(page.stillApplies(xPage(link),tap))
  }

  @Test fun newBodiesUnderTheSameRecyclerAreProgressButCountsAndRowOrderAreNot(){
    val scroll=Decision("scroll",1)
    val watch=LoopWatch()
    fun state(vararg lines:String)=VisibleNavigation.routeState(xPage(feed).copy(text=lines.toList()),scroll,searchGoal,null)
    val one=state("Ardia announced version 0.2.52","123 views","2h")
    val same=state("3h","145 views","Ardia announced version 0.2.52")
    assertEquals(one,same)
    assertTrue(watch.accept(one,scroll))
    assertTrue(watch.accept(state("Ardia announced version 0.2.53"),scroll))
    assertTrue(watch.accept(state("Ardia changed tab grouping"),scroll))
    assertTrue(watch.accept(same,scroll))
    assertFalse(watch.accept(one,scroll))
  }
}
