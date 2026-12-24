package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PublicQueryTest {
  private val app="com.twitter.android"
  private val request="帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下"
  private val search=Control(5,"Search X","EditText","search_src_text",false,"0 0 300 50","search")
  private val initial=ObservedPage(app,123,listOf(search),emptyList())
  private fun entered(text:String)=initial.copy(nodes=listOf(search.copy(context=text,imeSearch="Search")))
  private val submit=Decision("tap",5)
  private val native=Any()

  @Test fun queryTermsAreNotActionNames(){
    for(q in listOf("Ardia update","Ardia 更新 版本","\"ardia\" (release OR update) lang:en",
        "from:ariaDev Ardia since:2026-12-01","Ardia filter:links -filter:replies","Ardia 新版本","Ardia version")){
      assertTrue(q,VisibleNavigation.allowed(initial,Decision("type",5,q),request))
    }
    assertFalse(VisibleNavigation.allowed(initial.copy(nodes=listOf(search.copy(kind="tap",label="更新"))),submit,request))
    for(q in listOf("some other project","Ardia\npost","Ardia https://example.org","Ardia 123456789","Ardia 密码","Ardia api_key")){
      assertFalse(q,PublicQuery.allowed(app,request,q))
    }
    assertFalse(PublicQuery.allowed("com.tencent.mobileqq",request,"Ardia update"))
    assertFalse(PublicQuery.allowed("com.tencent.mm",request,"Ardia 更新"))
    assertFalse(PublicQuery.allowed(app,"搜索 Ardia 的私信","Ardia update"))
  }

  @Test fun replyLanguageAloneCannotBecomeTheQuery(){
    val goal="Check Ardia updates on X and the web. Reply in English only."
    for(term in listOf("English","English updates","reply","only","English lang:en"))
      assertFalse(term,PublicQuery.allowed(app,goal,term))
    for(term in listOf("Ardia","Ardia release notes","Ardia (release OR update) lang:en"))
      assertTrue(term,PublicQuery.allowed(app,goal,term))
    val zh="在 X 和网上搜 Ardia 更新，只用英语回复"
    assertFalse(PublicQuery.allowed(app,zh,"英语更新"))
    assertTrue(PublicQuery.allowed(app,zh,"Ardia 发布"))
    assertFalse(PublicQuery.supports(app,"$zh，请参考私信"))
    val next=checkNotNull(PublicSearch.clarified(request,listOf("只用英语回复")))
    val continued=GoalPlan(listOf(GoalStep("phone","x","inspect","核对 Ardia 最新版本")),continues=true)
    val original=checkNotNull(next.continuedPrompt(continued))
    assertTrue(PublicQuery.supports(app,original))
    assertTrue(PublicQuery.allowed(app,original,"Ardia release notes"))
  }

  @Test fun noRefreshAllowsNewQueryOnlyOnTheEditorWeJustSubmitted(){
    val lease=SearchEdit<Any>()
    var state=initial
    val loop=LoopWatch()
    var inputs=0
    var submits=0
    val terms=listOf("ardia","Ardia 更新","\"Ardia\" (update OR release) lang:en","Ardia version",
      "Ardia 版本","Ardia release notes","Ardia changelog","Ardia lang:zh")
    val history=PageProgress()
    for(term in terms){
      val d=Decision("type",5,term)
      assertEquals("search",lease.offer(state,request).nodes.single().kind)
      assertTrue(loop.accept(state.routeState(d),d))
      history.add(JSONObject().put("publicSearch",true),"planned type")
      assertTrue(lease.dispatch(state,d,request,native){inputs++;true})
      state=entered(term)
      history.progressed(d)
      assertEquals("tap",lease.offer(state,request).nodes.single().kind)
      assertTrue(loop.accept(state.routeState(submit),submit))
      assertTrue(lease.dispatch(state,submit,request,native){submits++;true})
      assertTrue(lease.canRefine(state,request))
    }
    assertEquals("search",lease.offer(state,request).nodes.single().kind)
    assertEquals(terms.size,inputs)
    assertEquals(terms.size,submits)
    val sent=JSONObject().put("publicSearch",true).also{history.include(it)}.getJSONArray("triedQueries")
    assertTrue(sent.length()<terms.size)
    assertEquals(terms.last(),sent.getString(sent.length()-1))
    for(term in terms)assertTrue(history.tried(term.uppercase()))
    assertTrue(history.tried("  ARDIA\u00a0\u00a0更新 "))
    assertFalse(lease.dispatch(state,Decision("type",5,"ARDIA"),request,native){error("old term replay")})
    history.clear()
    assertFalse(history.tried(terms.first()))
  }

  private val latest=Control(6,"Latest","Tab","latest",false,"0 52 300 90","tap")
  private val feed=Control(7,"","RecyclerView","feed",false,"0 92 300 800","down")
  private val scroll=Decision("scroll",7)
  private val chooseLatest=Decision("tap",6)
  private fun results(text:String)=entered(text).let{it.copy(nodes=it.nodes+latest+feed,text=listOf("No results"))}
  private fun submitted()=SearchEdit<Any>().apply{
    assertTrue(dispatch(initial,Decision("type",5,"Ardia"),request,native){true})
    assertTrue(dispatch(entered("Ardia"),submit,request,native){true})
  }

  @Test fun resultNavigationKeepsOnlyTheSameSpentEditorAcrossBothDisplays(){
    val lease=submitted()
    val before=results("Ardia")
    val proof=checkNotNull(lease.retained(before,request))
    val after=before.copy(text=listOf("Other results"),nodes=before.nodes.map{
      if(it.kind=="search")it.copy(id=43,imeSearch="") else it
    })
    assertTrue(VisibleNavigation.keepsEditor(before,scroll,request,proof))
    lease.navigating(before,scroll,request)
    assertTrue(proof.confirmed(after,43))
    assertFalse(proof.confirmed(after,5))
    assertFalse(proof.confirmed(after,null))
    assertTrue(proof.canRefine(after,request))
    assertTrue(VisibleNavigation.keepsEditor(after,chooseLatest,request,proof))
    lease.navigating(after,chooseLatest,request)
    val tab=after.copy(nodes=after.nodes.map{if(it.id==6)it.copy(selected=true) else it})
    val d=Decision("type",43,"Ardia release")
    assertTrue(VisibleNavigation.allowed(tab,d,request,proof))
    assertFalse(VisibleNavigation.allowed(tab,Decision("tap",43),request,proof))
    assertEquals("search",lease.offer(tab,request).nodes.first().kind)
    assertTrue(lease.dispatch(tab,d,request,native){true})
    val echo=entered(d.value)
    assertTrue(lease.dispatch(echo,submit,request,native){true})
    assertFalse(lease.dispatch(echo,submit,request,native){error("already submitted")})
  }

  @Test fun aStalledScrollMayReplanButCannotTriggerASecondSubmission(){
    val lease=submitted()
    val history=PageProgress()
    val page=results("Ardia")
    lease.navigating(page,scroll,request)
    val current=lease.retained(page,request)
    assertFalse(history.unchanged(page,scroll,page))
    assertFalse(history.unchanged(page,submit,page,current))
    assertTrue(history.unchanged(page,scroll,page,current))
    assertFalse(history.unchanged(page,scroll,page,current))
    val offered=history.options(lease.offer(page,request))
    assertTrue(offered.any{it.kind=="search"})
    assertFalse(offered.any{it.id==scroll.id})
    val other=latest.copy(id=9,label="Search",key="submit_button")
    val changed=page.copy(nodes=page.nodes+other)
    assertFalse(lease.offer(changed,request).nodes.any{it.id==other.id})
    assertFalse(VisibleNavigation.allowed(changed,Decision("tap",9),request,current))
    assertFalse(lease.dispatch(page,submit,request,native){error("already submitted")})
  }

  @Test fun everyNewQueryCanInspectItsOwnResultsButTheSameLoopStillStops(){
    val lease=SearchEdit<Any>()
    val loop=LoopWatch()
    var state=initial
    for(term in listOf("Ardia","Ardia update","Ardia 版本","Ardia changes")){
      val d=Decision("type",5,term)
      assertTrue(lease.dispatch(state,d,request,native){true})
      state=results(term)
      assertTrue(lease.dispatch(state,submit,request,native){true})
      val owned=lease.retained(state,request)
      for(action in listOf(scroll,chooseLatest)){
        val route=VisibleNavigation.routeState(state,action,request,owned)
        assertTrue(loop.accept(route,action))
        assertTrue(loop.accept(route,action))
        assertFalse(loop.accept(route,action))
        lease.navigating(state,action,request)
      }
    }
  }

  @Test fun neitherAnUnrelatedTabNorAnotherPersonsTextCanInheritTheReceipt(){
    val untouched=results("Ardia")
    val replace=Decision("type",5,"Ardia release")
    for(invalid in listOf(untouched.copy(hasEditor=true),untouched.copy(hasDraft=true),
      untouched.copy(blocked=true),untouched.copy(app="other"),untouched.copy(window=8),results("someone else's text"),
      untouched.copy(nodes=untouched.nodes+search.copy(id=80)))){
      val lease=submitted()
      val proof=lease.retained(untouched,request)
      assertFalse(VisibleNavigation.keepsEditor(invalid,scroll,request,proof))
      assertFalse(VisibleNavigation.allowed(invalid,replace,request,proof))
      lease.navigating(untouched,scroll,request)
      assertFalse(lease.dispatch(invalid,replace,request,native){error("modified a changed form")})
    }
    val inbox=untouched.copy(nodes=untouched.nodes.map{if(it.id==6)it.copy(label="Inbox") else it})
    val lease=submitted()
    lease.navigating(inbox,chooseLatest,request)
    assertNull(lease.retained(untouched,request))
    assertFalse(lease.dispatch(untouched,replace,request,native){error("unrelated tab")})
    val swapped=submitted()
    swapped.navigating(untouched,scroll,request)
    assertFalse(swapped.dispatch(untouched,replace,request,Any()){error("replacement editor")})
  }

  @Test fun aChangedFormUserTextOrAlreadyTriedWordRetiresTheLease(){
    val first=Decision("type",5,"Ardia")
    val next=first.copy(value="Ardia release")
    val current=entered(first.value)
    fun owned()=SearchEdit<Any>().apply{
      assertTrue(dispatch(initial,first,request,native){true})
      assertTrue(dispatch(current,submit,request,native){true})
    }
    for(form in listOf(current.copy(window=2),current.copy(app="com.tencent.mm"),entered("user input"),
        current.copy(hasEditor=true),current.copy(hasDraft=true),current.copy(blocked=true),
        current.copy(nodes=listOf(search.copy(context=first.value,imeSearch="Send"))))){
      val lease=owned()
      assertFalse(lease.dispatch(form,next,request,native){error("changed form")})
      assertFalse(lease.dispatch(current,next,request,native){error("stale permission")})
    }
    assertFalse(owned().dispatch(current,next,request,Any()){error("different owner")})
    assertFalse(owned().dispatch(current,submit,request,native){error("duplicate submit")})
    assertFalse(owned().dispatch(current,first.copy(value="ARDIA"),request,native){error("same term")})
  }
}
