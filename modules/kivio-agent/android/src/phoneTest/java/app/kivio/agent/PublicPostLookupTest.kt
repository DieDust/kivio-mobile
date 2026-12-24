package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Replay both entry points with the real planner, action leases and
 * evidence checker. The platform resolver and model responses are local. */
class PublicPostLookupTest {
  private val app=TargetApp("com.twitter.android","X")
  private val home=ObservedPage(app.packageId,17,emptyList(),listOf("Explore"))
  private val goal="去 X 上找一下 Typeless 最新的额度重置发言"
  private val query="Typeless quota reset"
  private val field=Control(1,"Search X","EditText","search_src_text",false,"0 0 300 58","search")
  private val input=home.copy(nodes=listOf(field))
  private val row=Control(2,"typeless","View","typeahead_query",false,"0 60 320 115","tap",inCollection=true)
  private val edit=Decision("type",1,"Typeless")
  private val press=Decision("tap",2)
  private val echo=field.copy(context=edit.value)
  private val hints=home.copy(nodes=listOf(echo,row),text=listOf("typeless","typeless app"))

  private fun propose(task:String,objective:String,term:String):PageProgress {
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,PostEvidence.objective(app,objective,task))))}
    val trail=PageProgress()
    trail.appSearch.prepare(home,task){true}
    val planner=AgentPlanner(exchange={request->
      val messages=request.getJSONArray("messages")
      val state=JSONObject(messages.getJSONObject(1).getString("content"))
      val item=state.getJSONArray("requirements").getJSONObject(0)
      assertTrue(item.getBoolean("postBody"))
      assertTrue(item.getBoolean("postDate"))
      assertFalse(item.has("postVersion"))
      assertTrue(state.getJSONObject("searchProgress").getBoolean("appSearch"))
      assertFalse(state.has("evidence"))
      val message=JSONObject().put("content",JSONObject().put("type","search").put("value",term).toString())
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",message)))
    })
    val decision=planner.decide(JSONObject().put("model","fixture"),task,listOf(app),app,home,emptyList(),false,null,
      requirements=proof.requirements(listOf(app)),trail=trail)
    assertEquals(Decision("search",value=term),decision)
    assertNotNull(trail.appSearch.take(home,task,decision.value))
    trail.appSearch.started()
    assertTrue(trail.searches.observedTerms.isEmpty())
    return trail
  }

  @Test fun theModelCanSearchWithoutAReleaseKeywordOrASpecificPreposition(){
    propose("Use the virtual display to check X for the newest public post about Ardia browser updates. "+
      "Summarize changes and date in Chinese. Read only.","Read public posts","Ardia browser")
    propose("查 X 上最新的 Arcadia 参展安排","查找相关公开帖子","Arcadia exhibition")
    val trail=propose(goal,"查阅公开帖子",query)
    val result=home.copy(headings=setOf("Search results for $query"))
    assertNull(trail.searches.observeLink(trail.appSearch,result,goal))
    assertEquals(query,trail.searches.observeLink(trail.appSearch,result,goal))
    assertEquals(listOf(query),trail.searches.observedTerms)
    assertTrue(PostEvidence.passages(result,goal).isEmpty())
  }

  @Test fun anActionWordInVisiblePostTextIsReadableButDoesNotAuthorizeAButton(){
    val body="Typeless 每周一重置可用额度。"
    val text=listOf("@Typeless","2h",body)
    val button=row.copy(role="Button",key="reset",label="重置")
    val page=home.copy(nodes=listOf(button),text=text,rows=listOf(text))
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)));observe(app,page)}
    assertTrue(proof.awaitingPost(app))
    val ref=proof.references(app,page,emptyList()).single()
    assertEquals(body,ref.quote)
    assertEquals("2h",ref.posted)
    assertEquals(body,PostExcerpt.cards(page,goal).single().lead.text)
    assertFalse(VisibleNavigation.permits(page,button,goal))
    assertFalse(button.navigationSafe(app.packageId))
    proof.accept(app,page,page,listOf(ref))
    assertTrue(proof.review(body).missing.isEmpty())
  }

  @Test fun aModelGoalCannotNameThePlatformOrAuthorizeDisclosure(){
    for(task in listOf("查看 Typeless 最新的公告","打开 Xbox 查看 Typeless 最新发言",
        "不要去 X 搜 Typeless 发言","去 X 查看 Typeless 私信","在 X 搜联系人 Typeless 的公开发言",
        "Check X for Typeless private posts","在 X 看我的聊天记录里 Typeless 的发言")){
      assertFalse(task,PostSearchLink.eligible(home,task))
    }
    for(page in listOf(home.copy(app="other"),home.copy(blocked=true),home.copy(hasDraft=true),
        home.copy(selectedTabs=setOf("收件箱")),home.copy(headings=setOf("Direct messages")),
        home.copy(nodes=listOf(echo))))assertFalse(PostSearchLink.eligible(page,goal))
    assertFalse(PostSearchLink.valid(home,goal,"Unrelated quota"))
    assertFalse(PostSearchLink.valid(home,goal,"Typeless secret"))
    val inbox=row.copy(key="inbox",label="Direct messages",role="Tab",inCollection=false)
    assertFalse(VisibleNavigation.permits(home.copy(nodes=listOf(inbox)),inbox,goal))
  }

  @Test fun nativeQuerySuggestionNeedsTheOwnedEditorAndAnActualResultsPage(){
    val native=Any()
    val lease=SearchEdit<Any>()
    val trail=PostAttempts()
    assertFalse(VisibleNavigation.allowed(hints,press,goal))
    assertFalse(lease.offer(hints,goal).nodes.any{it.id==row.id})
    assertTrue(lease.dispatch(input,edit,goal,native){true})
    assertEquals(edit.value,trail.sent(input,edit,goal))
    assertEquals("Submit search",lease.offer(hints,goal).nodes.single{it.id==row.id}.title)
    lease.leavingResults(hints,press,goal)
    assertTrue(lease.confirmButton(hints,press,goal,native))
    assertFalse(lease.confirmButton(hints,press,goal,native))
    assertNull(trail.sent(hints,press,goal))
    assertTrue(trail.feedback(hints,goal)!!.has("unconfirmedSearch"))
    assertEquals(0,trail.submittedCount)
    assertTrue(trail.observedTerms.isEmpty())
    val results=home.copy(headings=setOf("Search results for typeless"))
    trail.observe(results,goal,true,hints)
    assertTrue(trail.observedTerms.isEmpty())
    trail.observe(results,goal,true,results)
    assertEquals(listOf(edit.value),trail.observedTerms)
    assertTrue(trail.feedback(results,goal)!!.has("observedTerms"))
  }

  @Test fun anOwnedEditWithoutASearchKeyAllowsAFreshDirectLookupButCannotReplayAnEdit(){
    val native=Any()
    val lease=SearchEdit<Any>()
    val page=hints.copy(nodes=listOf(echo))
    val link=PostSearchLink()
    link.prepare(page,goal,lease.pendingSearch()){error("unowned edit")}
    assertFalse(link.available(page,goal))
    assertTrue(lease.dispatch(input,edit,goal,native){true})
    assertTrue(lease.confirmed(page,echo.id,native))
    val shown=lease.offer(page,goal)
    assertTrue(shown.nodes.isEmpty())
    val owned=checkNotNull(lease.pendingSearch())
    for(other in listOf(hints,page.copy(window=91),page.copy(hasDraft=true),page.copy(hasEditor=true),
        page.copy(nodes=listOf(echo.copy(context="Someone else"))),
        page.copy(nodes=listOf(echo.copy(imeSearch="Search"))),
        page.copy(nodes=listOf(echo.copy(key="other"))))){
      link.prepare(other,goal,owned){error("invalid editor or already has a search action")}
      assertFalse(link.available(other,goal))
    }
    link.prepare(page,goal,owned){true}
    assertTrue(link.available(shown,goal))
    assertTrue(link.permits(shown,goal,query))
    assertNull(link.take(shown,goal,query))
    assertNull(link.take(page.copy(nodes=listOf(echo.copy(context="Changed"))),goal,query))
    assertNull(link.take(page,goal,"Unrelated topic"))
    assertNotNull(link.take(page,goal,query))
    assertNull(link.take(page,goal,query))
    assertFalse(lease.dispatch(page,press.copy(id=echo.id),goal,native){error("generic enter")})
  }

  @Test fun onlyAnUnsentEditCanMoveToTheDirectRouteWithTheSameWords(){
    val lease=SearchEdit<Any>()
    val native=Any()
    val page=hints.copy(nodes=listOf(echo))
    assertTrue(lease.dispatch(input,edit,goal,native){true})
    assertTrue(lease.confirmed(page,echo.id,native))
    val shown=lease.offer(page,goal)
    for(status in listOf("entered","attempted","sent")){
      val trail=PageProgress()
      trail.add(JSONObject().put("publicSearch",true),"planned type")
      trail.searches.sent(input,edit,goal)
      trail.progressed(edit)
      assertTrue(trail.tried(edit.value))
      val keyed=page.copy(nodes=listOf(echo.copy(imeSearch="Search")))
      val key=Decision("tap",echo.id)
      if(status=="attempted")trail.searches.unconfirmed(keyed,key,goal)
      if(status=="sent")trail.searches.sent(keyed,key,goal)
      trail.appSearch.prepare(page,goal,lease.pendingSearch()){true}
      assertEquals(status=="entered",trail.canSearch(shown,goal,edit.value))
      assertEquals(status=="entered",trail.canSearch(page,goal,edit.value))
      assertTrue(trail.canSearch(shown,goal,query))
      if(status=="entered"){
        assertNotNull(trail.appSearch.take(page,goal,edit.value))
        trail.appSearch.started()
        trail.appSearchMiss()
        trail.appSearch.prepare(page,goal,lease.pendingSearch()){true}
        assertFalse(trail.canSearch(page,goal,edit.value))
      }
    }
  }

  @Test fun namesHistoryAndUnrelatedControlsCannotMasqueradeAsQuerySuggestions(){
    for(candidate in listOf(row.copy(key=""),row.copy(key="recent_search"),row.copy(key="profile"),
      row.copy(role="Button"),row.copy(key="send"),row.copy(label="Typeless · Follow"),row.copy(selected=true),
      row.copy(inCollection=false),row.copy(label="@Typeless"),row.copy(bounds="0 0 60 40"))){
      assertFalse(candidate.toString(),VisibleNavigation.submitButton(hints.copy(nodes=listOf(echo,candidate)),press))
    }
    for(page in listOf(hints.copy(nodes=hints.nodes+row.copy(id=3)),hints.copy(app="other"),
        hints.copy(hasEditor=true),hints.copy(hasDraft=true),hints.copy(blocked=true),
        hints.copy(nodes=listOf(echo.copy(context="other"),row))))
      assertFalse(VisibleNavigation.submitButton(page,press))
    val lease=SearchEdit<Any>()
    assertTrue(lease.dispatch(input,edit,goal,Any()){true})
    lease.leavingResults(hints,press,goal)
    assertFalse(lease.confirmButton(hints,press,goal,Any()))
  }
}
