package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Foreground X replay. Only the Android tree and model replies are synthetic.
 * Use the real control projection, planner, feedback ledger and proof checks. */
class VisiblePostReplayTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="在网上和 X 上查 Ardia 更新了什么"
  private val field=Control(1,"Search X","EditText","search_src_text",false,"0 0 240 55","search")
  private val entry=ObservedPage(app.packageId,14,listOf(field),listOf("Search X"))
  private val gap="""{"type":"ask","reason":"not_found","value":"No matching post"}"""
  private val tap="""{"type":"tap","id":1}"""
  private val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)))}
  private val owner=Any()
  private var trail=PageProgress(owner)
  private fun decide(page:ObservedPage,query:VisibleQuery?,reply:String,check:(JSONObject)->Unit={}):Decision{
    proof.observe(app,page)
    val controls=trail.options(page).mapNotNull{VisibleNavigation.offered(page,it,goal,query)}
    val planner=AgentPlanner(exchange={request->
      val state=JSONObject(request.getJSONArray("messages").getJSONObject(1).getString("content"))
      assertFalse(state.getBoolean("allowImage"))
      assertFalse(state.optJSONObject("searchProgress")?.has("appSearch")==true)
      check(state)
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply))))
    })
    return planner.decide(JSONObject().put("model","fixture"),goal,listOf(app),app,page.copy(nodes=controls),
      emptyList(),false,null,requirements=proof.requirements(listOf(app)),
      references=proof.references(app,page,emptyList()),foreground=true,trail=trail)
  }

  private fun refine(page:ObservedPage,query:VisibleQuery?,words:String,check:(JSONObject)->Unit={}):Decision{
    val proposal=decide(page,query,gap,check)
    assertEquals("ask",proposal.type)
    assertTrue(trail.reconsider(proposal))
    return decide(page,query,JSONObject().put("type","type").put("id",1).put("value",words).toString())
  }

  @Test fun emptySearchThenPreviewThenRefinementThenEvidence(){
    trail.postQuery="Ardia release"
    val focus=VisibleReadFocus()
    assertFalse(focus.settling(false))
    val initial=decide(entry,null,"""{"type":"type","id":1,"value":"Ardia"}""")
    assertTrue(VisibleNavigation.allowed(entry,initial,goal))
    val edited=entry.copy(nodes=listOf(field.copy(context=initial.value,imeSearch="Search")))
    val query=VisibleQuery(entry,initial)
    assertTrue(query.confirmed(edited,1))
    assertEquals("Ardia",trail.searches.sent(entry,initial,goal))
    trail.progressed(initial)
    val submit=decide(edited,query,tap)
    assertTrue(VisibleNavigation.allowed(edited,submit,goal,query))
    assertEquals("Ardia",trail.searches.sent(edited,submit,goal))
    val spent=query.submitted()
    val empty=edited.copy(searchFeedback=SearchFeedback.EMPTY,text=listOf("No results"))
    trail.progressed(submit)
    focus.cover()
    assertTrue(focus.settling(pending=true))
    assertTrue(focus.takeRecheck())
    assertFalse(VisibleNavigation.allowed(empty,submit,goal,spent))

    // The model tries to stop. A current, untried public query is still safe
    // on this exact submitted editor. A new editor or a draft cannot inherit it.
    val next=refine(empty,spent,"Ardia release"){state->
      val search=state.getJSONObject("searchProgress")
      assertEquals("EMPTY",search.getString("feedback"))
      assertEquals("Ardia",search.getJSONArray("submittedTerms").getString(0))
      assertTrue(search.has("stillNeeded"))
      assertFalse(state.has("evidence"))
    }
    assertEquals(Decision("type",1,"Ardia release"),next)
    assertTrue(VisibleNavigation.allowed(empty,next,goal,spent))
    for(other in listOf(empty.copy(window=99),empty.copy(hasDraft=true),empty.copy(hasEditor=true),
      empty.copy(nodes=listOf(field.copy(context="Someone else"))),empty.copy(app="another.app"))){
      assertFalse(VisibleNavigation.allowed(other,next,goal,spent))
    }
    val changed=empty.copy(nodes=listOf(field.copy(context=next.value,imeSearch="Search")))
    val second=VisibleQuery(empty,next,spent)
    assertTrue(second.confirmed(changed,1))
    assertEquals(next.value,trail.searches.sent(empty,next,goal))
    trail.progressed(next)
    val again=decide(changed,second,tap)
    assertTrue(VisibleNavigation.allowed(changed,again,goal,second))
    assertEquals(next.value,trail.searches.sent(changed,again,goal))
    assertEquals(2,trail.searches.submittedCount)
    assertFalse(VisibleNavigation.allowed(changed,again,goal,second.submitted()))
    assertTrue(proof.awaitingPost(app))

    val body="Ardia 新版增加了侧边栏搜索和分组标签页。"
    val card=listOf("@Ardia","2h",body)
    val result=entry.copy(nodes=emptyList(),text=card,rows=listOf(card))
    val done=decide(result,null,"""{"type":"done","value":"新增侧边栏搜索","checks":[{"step":1,"ref":1}]}"""){
      assertEquals(body,it.getJSONArray("evidence").getJSONObject(0).getString("text"))
    }
    proof.accept(app,result,result,done.checks)
    assertTrue(proof.review(done.value).missing.isEmpty())
  }

  @Test fun aPausedForegroundSearchKeepsTermsButNoEditorAndCannotUseAnAppLink(){
    val initial=Decision("type",1,"Ardia release")
    val edited=entry.copy(nodes=listOf(field.copy(context=initial.value,imeSearch="Search")))
    assertEquals(initial.value,trail.searches.sent(entry,initial,goal))
    assertEquals(initial.value,trail.searches.sent(edited,Decision("tap",1),goal))
    trail=trail.afterPause(owner)
    trail.postQuery=initial.value
    trail.appSearch.prepare(entry,goal){true}
    val next=refine(entry,null,"Ardia history"){state->
      val search=state.getJSONObject("searchProgress")
      assertEquals(initial.value,search.getJSONArray("submittedTerms").getString(0))
      assertFalse(search.has("enteredOnly"))
      assertFalse(search.has("observedTerms"))
    }
    assertEquals("type",next.type)
    assertEquals("Ardia history",next.value)
    assertFalse(VisibleNavigation.allowed(edited,next,goal,null))
    assertTrue(VisibleNavigation.allowed(entry,next,goal,null))
    for(reason in listOf("auth","restricted","user","confirm")){
      assertEquals("ask",decide(entry,null,gap.replace("not_found",reason)).type)
    }
    assertEquals("ask",decide(entry.copy(searchFeedback=SearchFeedback.LOADING),null,gap).type)
    assertTrue(proof.awaitingPost(app))
  }

  @Test fun missingImeCallbackRetiresTheKeyAndOnlyOffersDifferentQueries(){
    val edit=decide(entry,null,"""{"type":"type","id":1,"value":"Ardia"}""")
    val current=entry.copy(nodes=listOf(field.copy(context=edit.value,imeSearch="Search")))
    val query=VisibleQuery(entry,edit)
    assertEquals(edit.value,trail.searches.sent(entry,edit,goal))
    trail.progressed(edit)
    val key=decide(current,query,tap){state->
      assertEquals(edit.value,state.getJSONObject("searchProgress").getString("enteredOnly"))
    }
    trail.searches.unconfirmed(current,key,goal)
    trail.searchMiss(uncertain=true)
    assertEquals(0,trail.searches.submittedCount)
    assertTrue(trail.searches.tried("ardia"))
    assertNull(trail.searches.sent(current,key,goal))
    assertTrue(trail.searches.report(false).contains("未确认提交"))
    val spent=query.submitted()
    assertFalse(VisibleNavigation.allowed(current,key,goal,spent))
    val again=refine(current,spent,"Ardia history"){state->
      val progress=state.getJSONObject("searchProgress")
      assertEquals("Ardia",progress.getString("unconfirmedSearch"))
      for(field in listOf("enteredOnly","submittedTerms","observedTerms","submitSearch"))assertFalse(progress.has(field))
      assertFalse(state.has("evidence"))
    }
    assertEquals("type",again.type)
    assertEquals("Ardia history",again.value)
    assertTrue(VisibleNavigation.allowed(current,again,goal,spent))
    assertFalse(VisibleNavigation.allowed(current,again,goal,null))
    val recovered=current.copy(headings=setOf("Search results for Ardia"))
    trail.searches.observe(recovered,goal,false,recovered)
    val receipt=trail.searches.feedback(recovered,goal)!!
    assertFalse(receipt.has("unconfirmedSearch"))
    assertEquals("Ardia",receipt.getJSONArray("observedTerms").getString(0))
    assertFalse(receipt.has("submittedTerms"))
    assertTrue(proof.awaitingPost(app))
  }

  @Test fun disappearingSearchCanRevealANewEntranceWithoutGrantingASecondSubmit(){
    val edit=decide(entry,null,"""{"type":"type","id":1,"value":"Ardia"}""")
    val filled=entry.copy(nodes=listOf(field.copy(context=edit.value,imeSearch="Search")))
    val query=VisibleQuery(entry,edit)
    assertEquals(edit.value,trail.searches.sent(entry,edit,goal))
    trail.progressed(edit)
    val key=decide(filled,query,tap)
    val control=Control(8,"Search","Button","search_button",false,"40 550 110 600","tap")
    val feed=entry.copy(nodes=listOf(control))
    fun lost(page:ObservedPage)=VisiblePostSettle.lostField(filled,page,key,goal,query,trail.searches)
    assertFalse(lost(feed))
    trail.searches.unconfirmed(filled,key,goal)
    assertTrue(lost(feed))
    assertTrue(lost(entry))
    for(other in listOf(filled,feed.copy(window=2),feed.copy(app="other"),feed.copy(text=listOf("Sign in")),
      feed.copy(hasEditor=true),feed.copy(hasDraft=true),feed.copy(blocked=true),feed.copy(headings=setOf("Messages")),
      entry.copy(nodes=listOf(field.copy(key="other"))),entry.copy(nodes=listOf(field.copy(context="Someone else"))),
      entry.copy(nodes=listOf(field,field.copy(id=2))))){
      assertFalse(other.toString(),lost(other))
    }
    assertFalse(VisiblePostSettle.lostField(filled,feed,key,goal,null,trail.searches))
    assertFalse(VisiblePostSettle.lostField(filled,feed,key,goal,query.submitted(),trail.searches))
    assertFalse(VisibleNavigation.allowed(feed,key,goal))
    for(label in listOf("Messages","Chats","Messages, 2 unread messages","消息 · 3","聊天")){
      val inbox=control.copy(label=label)
      assertFalse(label,VisibleNavigation.allowed(feed.copy(nodes=listOf(inbox)),Decision("tap",8),goal))
      assertFalse(label,lost(feed.copy(selectedTabs=setOf(label))))
    }
    val next=decide(feed,null,"""{"type":"tap","id":8}"""){state->
      val route=state.getJSONObject("searchProgress")
      assertEquals(8,route.getInt("searchEntry"))
      assertFalse(route.has("typeQuery"))
      assertFalse(route.has("submitSearch"))
    }
    assertTrue(VisibleNavigation.allowed(feed,next,goal))
    trail.progressed(next)
    trail.postQuery="Ardia update"
    assertEquals(Decision("type",1,"Ardia update"),refine(entry,null,"Ardia update"))
    assertTrue(proof.awaitingPost(app))
  }

  @Test fun aNewEntranceReopensOnlyTheMissingPostQuestion(){
    val blank=entry.copy(nodes=emptyList())
    val control=Control(8,"Search","Button","search_button",false,"40 550 110 600","tap")
    val feed=entry.copy(nodes=listOf(control))
    assertTrue(trail.reconsider(decide(blank,null,gap)))
    val second=decide(feed,null,gap){state->
      val route=state.getJSONObject("searchProgress")
      assertEquals(8,route.getInt("searchEntry"))
      assertTrue(route.getBoolean("replan"))
    }
    assertTrue(trail.reconsider(second))
    assertFalse(trail.reconsider(second))
    for(reason in listOf("user","auth","restricted")){
      assertFalse(trail.reconsider(decide(feed,null,gap.replace("not_found",reason))))
    }
    for(other in listOf(feed.copy(searchFeedback=SearchFeedback.LOADING),feed.copy(hasDraft=true),
      feed.copy(nodes=listOf(control.copy(inCollection=true))),feed.copy(text=listOf("Log in")),
      feed.copy(nodes=listOf(control,control.copy(id=4))))){
      decide(other,null,gap){state->
        assertFalse(state.optJSONObject("searchProgress")?.has("searchEntry")==true)
      }
    }
  }
}
