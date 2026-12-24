package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real decision parser and observation history. Only the
 * model response is a fixture. A missing reason is not a search grant. */
class PostReplanningTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="在网上和 X 上查 Mira 更新到什么版本了"
  private val field=Control(1,"Search X","EditText","search_src_text",false,"0 0 90 25","search")
  private val explore=Control(2,"Explore","Tab","explore",false,"0 60 80 90","tap")
  private val down=Control(3,"Posts","RecyclerView","timeline",false,"0 90 240 500","down")
  private val empty=ObservedPage(app.packageId,12,emptyList(),listOf("Mira","@Mira"))
  private val entry=empty.copy(nodes=listOf(field))
  private val submit=empty.copy(nodes=listOf(field.copy(kind="tap",label="Search",imeSearch="Search")))
  private val gap="""{"type":"ask","reason":"not_found","value":"No matching post"}"""
  private val missing="""{"type":"ask","value":"Untrusted question"}"""

  @Test fun focusedNativeInputNeedsSearchMetadataAndWriteAccess(){
    fun field(hint:String?=null,ime:String?=null,parent:String?=null,focus:Boolean=true,
              write:Boolean=true,row:Boolean=false,key:String="")=
      VisibleNavigation.focusedSearch("EditText",key,focus,write,row,hint,ime,parent)
    assertTrue(field(hint="搜索"))
    assertTrue(field(ime="Search"))
    assertTrue(field(parent="SearchView"))
    assertFalse(field())
    assertFalse(field(hint="搜索",focus=false))
    assertFalse(field(hint="Search",write=false))
    assertFalse(field(hint="Search",row=true))
    assertFalse(field(hint="Search",ime="Send"))
    assertFalse(field(hint="Search",key="message_input"))
    assertFalse(field(hint="Write a reply",parent="SearchView"))
    val search=explore.copy(label="Search X")
    assertTrue(VisibleNavigation.searchEntry(app.packageId,search))
    assertFalse(VisibleNavigation.searchEntry(app.packageId,search.copy(inCollection=true)))
  }

  @Test fun unsupportedProposalCanRecoverWithARealEditorWithoutRequestingAnotherImage(){
    for(raw in listOf("""{"type":"click"}""","""{"type":"type","id":99}""")){
      val trail=PageProgress()
      val error=runCatching{decide(entry,trail,raw)}.exceptionOrNull()
      assertTrue(trail.repair(error))
      assertFalse(trail.repair(error))
      assertEquals("type",decide(entry,trail,"""{"type":"type","id":1,"value":"Mira release"}""").type)
    }
  }

  @Test fun vanishedHintRequiresTheExactFocusedEditorAndTaskQuery(){
    val page=entry.copy(nodes=listOf(field.copy(key="",label="Search")))
    val edits=SearchEdit<String>()
    val step=Decision("type",1,"Mira release")
    assertTrue(edits.dispatch(page,step,goal,"editor"){true})
    val receipt=checkNotNull(edits.focus())
    assertTrue(receipt.matches("editor",page.app,page.window,"EditText","",step.value))
    assertFalse(receipt.matches("other",page.app,page.window,"EditText","",step.value))
    assertFalse(receipt.matches("editor",page.app,page.window+1,"EditText","",step.value))
    assertFalse(receipt.matches("editor",page.app,page.window,"EditText","","Mira"))
    assertFalse(receipt.matches("editor",page.app,page.window,"EditText","message",step.value))
    edits.clear()
    assertNull(edits.focus())
  }

  @Test fun localizedPlaceholderCanDisappearWithoutLosingTheSameNativeEditor(){
    for(label in listOf("搜索","搜索 X","Search X","Find","查找")){
      val editor=field.copy(key="",label=label)
      val page=entry.copy(nodes=listOf(editor))
      val first=Decision("type",editor.id,"Mira release")
      val edits=SearchEdit<String>()
      assertTrue(edits.dispatch(page,first,goal,"owned"){true})
      val focus=checkNotNull(edits.focus())
      val restored=focus.matchingLabel("owned",page.app,page.window,editor.role,"",first.value)
      assertEquals(label,restored)
      assertNull(focus.matchingLabel("foreign",page.app,page.window,editor.role,"",first.value))
      assertNull(focus.matchingLabel("owned",page.app,page.window,editor.role,"","other search"))
      assertNull(focus.matchingLabel("owned",page.app,page.window,"View","",first.value))
      assertNull(focus.matchingLabel("owned","other.app",page.window,editor.role,"",first.value))
      val filled=page.copy(nodes=listOf(editor.copy(label=checkNotNull(restored),context=first.value,imeSearch="Search")))
      assertTrue(edits.confirmed(filled,editor.id,"owned"))
      assertEquals("tap",edits.offer(filled,goal).nodes.single().kind)
      assertTrue(edits.dispatch(filled,Decision("tap",editor.id),goal,"owned"){true})
      assertTrue(edits.canRefine(filled,goal))
      assertTrue(edits.dispatch(filled,first.copy(value="Mira changelog"),goal,"owned"){true})
      assertFalse(edits.dispatch(filled,first,goal,"owned"){error("stale value")})
    }
    for(label in listOf("Search or send","Write a reply","Recent searches","Mira","")){
      val page=entry.copy(nodes=listOf(field.copy(key="",label=label)))
      val receipt=VisibleQuery(page,Decision("type",field.id,"Mira"))
      assertNull(receipt.focusedLabel(page.app,page.window,field.role,"","Mira"))
    }
  }

  private fun decide(page:ObservedPage,trail:PageProgress?,answer:String,foreground:Boolean=false,
                     canLook:Boolean=false,check:(String,JSONObject)->Unit={_,_->}):Decision{
    val target=if(page.app==app.packageId)app else TargetApp(page.app,"Other")
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(target,goal)))}
    val planner=AgentPlanner(exchange={payload->
      val messages=payload.getJSONArray("messages")
      check(messages.getJSONObject(0).getString("content"),JSONObject(messages.getJSONObject(1).getString("content")))
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",answer))))
    })
    return planner.decide(JSONObject().put("model","fixture"),goal,listOf(target),target,page,emptyList(),canLook,null,
      objectives=mapOf(target to "查找官方帖文的版本号和发布时间"),requirements=proof.requirements(listOf(target)),
      foreground=foreground,trail=trail)
  }

  @Test fun anEmptyReasonGetsOneNewObservationWithOrWithoutAnEditor(){
    val omissions=listOf(missing,"""{"type":"ask","reason":null}""","""{"type":"ask","reason":""}""",
      """{"type":"ask","reason":"  "}""")
    for(main in listOf(true,false))for(page in listOf(empty,entry,submit))for(answer in omissions){
      val trail=PageProgress()
      val first=decide(page,trail,answer,main){policy,state->
        assertTrue(PostNavigation.GUIDE in policy)
        assertFalse("不带 reason" in policy)
        assertFalse("""{"type":"ask","value":""" in policy)
        val item=state.getJSONArray("requirements").getJSONObject(0)
        assertTrue(item.getBoolean("postVersion"))
        assertFalse(item.has("postDate"))
        if(page!=empty)assertFalse(state.has("recovery"))
      }
      assertEquals(PostNavigation.UNCLEAR,first.reason)
      assertTrue(trail.reconsider(first))
      val again=decide(page,trail,answer,main){_,state->
        val previous=state.getJSONArray("pastPages").getJSONObject(0)
        assertTrue(previous.getBoolean("unresolved"))
        assertTrue("ask.reason" in previous.getString("step"))
        assertFalse("Untrusted question" in state.toString())
      }
      assertNotEquals(PostNavigation.GAP,again.reason)
      assertFalse(trail.reconsider(again))
    }
  }

  @Test fun aPublicTagIsAKeywordHintOnlyAndNeverAddsPostEvidence(){
    val q=PublicLookup.Query("网页","Mira 最新版本",true,PublicLookup.PostAccess.REQUIRED_X)
    val hit=PublicHit("Other data","https://github.com/Shop/Mira/releases/tag/v4.8.12",
      body="Mira 4.8.12 private note",currentVersion="4.8.12",release=PublicHit.Release("Mira","2026-02-04"))
    val hint=checkNotNull(PostSupplement.Hint.from(q,listOf(PublicPage(q.source,q.text,listOf(hit)))))
    for(main in listOf(false,true)){
      val trail=PageProgress()
      trail.versionHint=hint
      decide(entry,trail,gap,main){rule,state->
        assertTrue("webVersionHint" in rule)
        assertEquals("4.8.12",state.getString("webVersionHint"))
        assertFalse(state.has("evidence"))
        assertFalse("private note" in state.toString() || "github.com" in state.toString() || "Shop" in state.toString())
      }
      for(other in listOf(entry.copy(text=listOf("Log in")),entry.copy(hasDraft=true),entry.copy(app="org.other"))){
        decide(other,trail,gap,main){_,state->assertFalse(state.has("webVersionHint"))}
      }
      trail.clear()
      decide(entry,trail,gap,main){_,state->assertFalse("4.8.12" in state.toString())}
    }
  }

  @Test fun refreshedChoicesIncludeExploreScrollAndAnAuthorizedImageWithoutAnEditor(){
    for(main in listOf(true,false))for((node,action) in listOf(
        explore to Decision("tap",2),down to Decision("scroll",3),null to Decision("look"))){
      val trail=PageProgress()
      assertTrue(trail.reconsider(decide(empty,trail,missing,main)))
      val page=empty.copy(nodes=listOfNotNull(node))
      val response=JSONObject().put("type",action.type).apply{if(node!=null)put("id",node.id)}
      val step=decide(page,trail,response.toString(),main,node==null){_,state->
        assertEquals(node==null,state.getBoolean("allowImage"))
        if(node!=null)assertEquals(node.id,state.getJSONArray("controls").getJSONObject(0).getInt("id"))
      }
      assertEquals(action,step)
      if(node!=null)assertTrue(VisibleNavigation.allowed(page,step,goal))
    }
  }

  @Test fun onlyTheExplicitGapSurvivesCorrectionAsAPublicEvidenceGap(){
    for(main in listOf(true,false))for(page in listOf(empty,entry,submit)){
      assertEquals(PostNavigation.GAP,decide(page,null,gap,main).reason)
      for(reason in listOf("user","auth","restricted","confirm","not_found")){
        val trail=PageProgress()
        assertTrue(trail.reconsider(decide(page,trail,missing,main)))
        val decision=decide(page,trail,"""{"type":"ask","reason":"$reason","value":"help"}""",main)
        assertEquals(reason=="not_found",decision.reason==PostNavigation.GAP)
        assertFalse(trail.reconsider(decision))
      }
    }
  }

  @Test fun aSearchControlAndImagePermissionCannotTurnALoginIntoAMissingPost(){
    for(page in listOf(entry.copy(text=listOf("Sign in")),entry.copy(text=listOf("请登录后查看")),
        entry.copy(hasDraft=true),entry.copy(hasEditor=true)))for(answer in listOf(missing,gap)){
      val trail=PageProgress()
      val ask=decide(page,trail,answer,canLook=true){policy,_->assertFalse(PostNavigation.GUIDE in policy)}
      assertFalse(trail.reconsider(ask))
      assertNotEquals(PostNavigation.GAP,ask.reason)
    }
    val other=entry.copy(app="com.reddit.frontpage")
    val trail=PageProgress()
    assertFalse(trail.reconsider(decide(other,trail,missing)))
    assertEquals(PageProgress.NOT_FOUND,decide(other,trail,gap).reason)
  }

  private val title=Control(4,"Mira","TextView","search_query",false,"0 0 260 64","tap")
  private val top=Control(5,"Top","Tab","top",true,"0 68 120 110","tap")
  private val latest=Control(6,"Latest","Tab","latest",false,"120 68 240 110","tap")
  private val results=empty.copy(nodes=listOf(title,top,latest),text=listOf("Mira","Top","Latest"),
    searchFeedback=SearchFeedback.EMPTY)

  @Test fun aFreshImageAfterAMissCanLeadToAReopenedEditorAndNewSubmittedQuery(){
    for(main in listOf(true,false)){
      val trail=PageProgress()
      val lease=SearchEdit<Any>()
      val source=Any()
      val offered=lease.offer(results,goal)
      val first=decide(offered,trail,gap,main,canLook=true){_,state->
        val search=state.getJSONObject("searchProgress")
        assertEquals(4,search.getInt("editSearch"))
        assertEquals("EMPTY",search.getString("feedback"))
        assertFalse(search.has("typeQuery"))
        assertFalse(search.has("submittedTerms"))
      }
      trail.searches.observe(results,goal,false,results)
      assertTrue(trail.reconsider(first))
      val look=decide(offered,trail,"""{"type":"look"}""",main,true){_,state->
        val search=state.getJSONObject("searchProgress")
        assertTrue(search.getBoolean("replan"))
        assertEquals("Mira",search.getJSONArray("observedTerms").getString(0))
        assertFalse(search.has("submittedTerms"))
      }
      assertEquals("look",look.type)
      // The Android client records the image hash only after a model reply.
      val second=decide(offered,trail,gap,main)
      trail.answeredImage(trail.fingerprint(byteArrayOf(17,32,6)))
      assertTrue(trail.reconsider(second))
      assertFalse(trail.reconsider(second))
      val open=decide(offered,trail,"""{"type":"tap","id":4}""",main,true){_,state->
        assertFalse(state.getBoolean("allowImage"))
        assertEquals(title.id,state.getJSONObject("searchProgress").getInt("editSearch"))
      }
      assertTrue(VisibleNavigation.allowed(results,open,goal))
      assertFalse(VisibleNavigation.allowed(results.copy(text=listOf("Log in")),open,goal))
      val editor=entry.copy(window=20,nodes=listOf(field.copy(context="Mira",imeSearch="Search")))
      lease.leavingResults(results,open,goal)
      lease.observed(results,open,editor,goal,trail.posts){source}
      trail.progressed(open)
      val current=lease.offer(editor,goal)
      val repeat=runCatching{decide(current,trail,"""{"type":"type","id":1,"value":"mira"}""",main)}
      assertEquals(PageProgress.Issue.QUERY,(repeat.exceptionOrNull() as PageProgress.Rejected).issue)
      val change=decide(current,trail,"""{"type":"type","id":1,"value":"Mira (release OR 更新) lang:zh"}""",main){_,state->
        val search=state.getJSONObject("searchProgress")
        assertEquals(field.id,search.getInt("typeQuery"))
        assertEquals("Mira",search.getJSONArray("observedTerms").getString(0))
        assertFalse(search.has("submitSearch"))
        assertFalse(search.has("editSearch"))
      }
      assertTrue(lease.dispatch(editor,change,goal,source){true})
      assertEquals(change.value,trail.searches.sent(editor,change,goal))
      val edited=editor.copy(nodes=listOf(editor.nodes.single().copy(context=change.value)))
      assertTrue(edited.changedSince(editor,change))
      trail.progressed(change)
      val pressed=decide(lease.offer(edited,goal),trail,"""{"type":"tap","id":1}""",main){_,state->
        val search=state.getJSONObject("searchProgress")
        assertEquals(change.value,search.getString("enteredOnly"))
        assertEquals(field.id,search.getInt("submitSearch"))
        assertFalse(search.has("submittedTerms"))
        assertFalse(search.has("typeQuery"))
      }
      assertTrue(lease.dispatch(edited,pressed,goal,source){true})
      assertEquals(change.value,trail.searches.sent(edited,pressed,goal))
      val fresh=results.copy(window=21,nodes=listOf(title.copy(label=change.value),top,latest))
      lease.observed(edited,pressed,fresh,goal,trail.posts)
      trail.progressed(pressed)
      trail.searches.observe(fresh,goal,false,fresh)
      decide(lease.offer(fresh,goal),trail,gap,main){_,state->
        val search=state.getJSONObject("searchProgress")
        assertFalse(search.has("enteredOnly"))
        assertEquals(change.value,search.getJSONArray("submittedTerms").getString(0))
        assertEquals(change.value,search.getJSONArray("observedTerms").getString(1))
      }
      assertFalse(lease.dispatch(edited,pressed,goal,source){error("duplicate submission")})
    }
  }

  @Test fun onlyAFreshPublicSearchObservationCanReopenTheGap(){
    val trail=PageProgress()
    val loading=results.copy(searchFeedback=SearchFeedback.LOADING)
    val initial=decide(loading,trail,gap){_,state->
      assertEquals("LOADING",state.getJSONObject("searchProgress").getString("feedback"))
    }
    assertTrue(trail.reconsider(initial))
    assertFalse(trail.reconsider(initial))
    val settled=SearchEdit<Any>().offer(results,goal)
    val ready=decide(settled,trail,gap)
    assertTrue(trail.reconsider(ready))
    assertFalse(trail.reconsider(ready))
    for(reason in listOf("auth","restricted","user")){
      val next=decide(settled,trail,"""{"type":"ask","reason":"$reason"}""")
      assertFalse(trail.reconsider(next))
    }
    for(page in listOf(results.copy(text=listOf("Log in")),results.copy(hasEditor=true),
        results.copy(hasDraft=true),results.copy(app="com.reddit.frontpage"))){
      decide(page,trail,gap){_,state->assertFalse(state.has("searchProgress"))}
    }
    trail.clear()
    decide(entry,trail,gap){_,state->
      val search=state.getJSONObject("searchProgress")
      assertFalse(search.has("replan"))
      assertFalse(search.has("observedTerms"))
    }
  }
}
