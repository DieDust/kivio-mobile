package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The agent visited a profile and no longer sees a search box. The
 * previously submitted search is not a live editor on that page. */
class PostNavigationTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="上网和在 X 上核对 Acme 浏览器目前更新到什么版本"
  private val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 90 25","search")
  private val row=Control(2,"@Acme","View","profile",false,"0 60 240 95","tap",inCollection=true)
  private val up=Control(7,"Navigate up","ImageButton","back",false,"0 0 26 24","tap")
  private val start=ObservedPage(app.packageId,8,listOf(box),listOf("Search X"))
  private val results=start.copy(nodes=listOf(box.copy(context="Acme",imeSearch="Search"),row),text=listOf("Acme","@Acme"))
  private val profile=ObservedPage(app.packageId,17,emptyList(),listOf("Acme Browser","@Acme","800 followers"))
  private val open=Decision("tap",2)
  private val typed=Decision("type",1,"Acme")
  private val native=Any()
  private val publicGap="""{"type":"ask","reason":"not_found","value":"no post"}"""
  private val back="""{"type":"back"}"""
  private fun decide(trail:PageProgress,page:ObservedPage,raw:String,visible:Boolean=false,
                     check:(JSONObject)->Unit={}):Decision{
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)));observe(app,page)}
    val plan=AgentPlanner(exchange={payload->
      val messages=payload.getJSONArray("messages")
      check(JSONObject(messages.getJSONObject(1).getString("content")))
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",raw))))
    })
    return plan.decide(JSONObject().put("model","fixture"),goal,listOf(app),app,page,emptyList(),false,null,
      requirements=proof.requirements(listOf(app)),references=proof.references(app,page,emptyList()),
      foreground=visible,trail=trail)
  }
  private fun arrive(trail:PageProgress,page:ObservedPage=profile):SearchEdit<Any>{
    val lease=SearchEdit<Any>()
    assertTrue(lease.dispatch(start,typed,goal,native){true})
    assertTrue(lease.dispatch(results,Decision("tap",1),goal,native){true})
    lease.leavingResults(results,open,goal)
    assertTrue(page.changedSince(results,open))
    lease.observed(results,open,page,goal,trail.posts)
    assertEquals(page,lease.offer(page,goal))
    assertFalse(lease.canRefine(results,goal))
    return lease
  }

  @Test fun missingBoxDoesNotImmediatelyHandoffAndBackIsBoundToTheObservedChild(){
    val trail=PageProgress()
    val lease=arrive(trail)
    val early=decide(trail,profile,"""{"type":"ask","value":"No visible search control. Please take over."}"""){
      assertTrue(it.getJSONObject("recovery").getBoolean("returnToSearch"))
      assertFalse(it.has("evidence"))
    }
    assertEquals(PostNavigation.UNCLEAR,early.reason)
    assertTrue(trail.reconsider(early))
    val next=decide(trail,profile,back){
      assertTrue(it.getJSONArray("pastPages").getJSONObject(0).getBoolean("unresolved"))
      assertFalse("Please take over" in it.toString())
    }
    assertEquals(Decision("back"),next)
    assertFalse(trail.posts.consume(profile.copy(window=99)))
    assertTrue(trail.posts.consume(profile))
    assertFalse(trail.posts.consume(profile))
    lease.observed(profile,next,results,goal,trail.posts)
    trail.progressed(next)
    val returned=lease.offer(results,goal)
    assertEquals("search",returned.nodes.first().kind)
    val change=decide(trail,returned,"""{"type":"type","id":1,"value":"from:Acme release OR 更新"}""")
    assertTrue(lease.dispatch(results,change,goal,native){true})
    assertFalse(trail.posts.canReturn(profile))
  }

  @Test fun inAppBackUsesOnlyACurrentNamedButtonAndMayNotEditAReplacedField(){
    for(visible in listOf(false,true)){
      val page=profile.copy(nodes=listOf(up))
      val trail=PageProgress()
      val lease=arrive(trail,page)
      val step=decide(trail,page,back,visible){
        val route=it.getJSONObject("recovery")
        assertEquals(7,route.getInt("backControl"))
        assertFalse(route.has("returnToSearch"))
      }
      assertEquals(Decision("tap",7),step)
      assertFalse(trail.posts.consume(page))
      lease.leavingResults(page,step,goal)
      lease.observed(page,step,results,goal,trail.posts)
      assertFalse(lease.dispatch(results,typed.copy(value="Acme release"),goal,Any()){error("wrong editor")})
    }
  }

  @Test fun noGlobalBackAndNoPermissionFromASuggestionOrAUserField(){
    fun denied(trail:PageProgress,page:ObservedPage,visible:Boolean=false,raw:String=back){
      val e=runCatching{decide(trail,page,raw,visible)}.exceptionOrNull()
      assertTrue(e is PageProgress.Rejected)
    }
    denied(PageProgress(),profile)
    val trail=PageProgress()
    arrive(trail)
    denied(trail,profile,true)
    denied(trail,profile,raw="""{"type":"back","id":1}""")
    denied(trail,profile.copy(window=99))
    denied(trail,profile.copy(nodes=listOf(up.copy(inCollection=true))))
    denied(trail,profile.copy(hasDraft=true))
    denied(trail,profile.copy(hasEditor=true))
    denied(trail,profile.copy(text=listOf("Log in")))
    denied(trail,profile.copy(text=listOf("验证码")))
    denied(trail,profile.copy(text=listOf("请登录后查看")))
    trail.clear()
    trail.posts.observed(results,open,profile,false)
    assertFalse(trail.posts.consume(profile))
    trail.posts.observed(results,Decision("tap",1),profile,true)
    assertFalse(trail.posts.consume(profile))
    trail.posts.observed(results,open,profile.copy(window=results.window),true)
    assertFalse(trail.posts.consume(profile.copy(window=results.window)))
  }

  @Test fun evidenceGapSurvivesNoControlsButPermissionRequestsAreNeverReinterpreted(){
    for(foreground in listOf(false,true)){
      val trail=PageProgress()
      val gap=decide(trail,profile,publicGap,foreground)
      assertEquals(PostNavigation.GAP,gap.reason)
      assertTrue(trail.reconsider(gap))
      assertFalse(trail.reconsider(gap))
      for(kind in listOf("user","auth","restricted","confirm")){
        val other=PageProgress()
        val reason=decide(other,profile,"""{"type":"ask","reason":"$kind","value":"help"}""",foreground)
        assertFalse(other.reconsider(reason))
        assertNotEquals(PostNavigation.GAP,reason.reason)
      }
      for(page in listOf(profile.copy(hasEditor=true),profile.copy(hasDraft=true),
        profile.copy(text=listOf("Sign in")),profile.copy(text=listOf("登录后查看")))){
        val other=PageProgress()
        assertNotEquals(PostNavigation.GAP,decide(other,page,publicGap,foreground).reason)
      }
    }
  }

  @Test fun readOnlyPostSearchGoesThroughTheSameFinalCheckAsAnOrdinaryNavigationButton(){
    val search=up.copy(label="Search posts",key="search_posts_button")
    val page=profile.copy(nodes=listOf(search))
    val step=decide(PageProgress(),page,"""{"type":"tap","id":7}""")
    assertTrue(search.navigationSafe(page.app))
    assertTrue(VisibleNavigation.allowed(page,step,goal))
    assertFalse(search.copy(label="Post").navigationSafe(page.app))
    assertFalse(search.copy(inCollection=true).navigationSafe(page.app))
  }

  private val replyLines=listOf("@Acme","3h","Replying to @another","Thanks for the report.")
  private val reply=profile.copy(nodes=listOf(up,row),text=replyLines,hasEditor=true,idleReply=true,
    positions=replyLines.mapIndexed{i,line->ScreenLine(line,0,i*35,300,i*35+30)})

  @Test fun onlyANamedBackCanLeaveAPublicDetailNextToAnIdleReplyField(){
    for(label in listOf("发布回复","写下你的回复","Post your reply","Reply…"))
      assertTrue(PostNavigation.idleReply("EditText","reply_box",false,true,listOf(label)))
    for(label in listOf("Write a message","Private reply","私信","回复 @someone","Search"))
      assertFalse(PostNavigation.idleReply("EditText","reply_box",false,true,listOf(label)))
    assertFalse(PostNavigation.idleReply("EditText","reply_box",true,true,listOf("Reply")))
    assertFalse(PostNavigation.idleReply("EditText","reply_box",false,false,listOf("Reply")))
    assertFalse(PostNavigation.idleReply("EditText","chat_input",false,true,listOf("Reply")))
    for(main in listOf(true,false)){
      val trail=PageProgress()
      assertFalse(PostNavigation.safe(reply))
      assertTrue(trail.reconsider(decide(trail,reply,publicGap,main)))
      val step=decide(trail,reply,back,main){state->
        assertFalse(state.has("publicSearch") || state.has("searchProgress") || state.has("evidence"))
        assertEquals(1,state.getJSONArray("controls").length())
        assertEquals(up.id,state.getJSONObject("recovery").getInt("backControl"))
        assertFalse(state.getJSONObject("recovery").has("returnToSearch"))
        assertTrue("offered back" in state.getJSONArray("pastPages").toString())
      }
      assertEquals(Decision("tap",up.id),step)
      assertTrue(PostNavigation.editorRoute(reply,reply,step,goal))
      assertFalse(PostNavigation.editorRoute(reply,reply,open,goal))
      assertFalse(PostNavigation.editorRoute(reply,reply,typed,goal))
      assertFalse(trail.posts.consume(reply))
      for(raw in listOf("""{"type":"search","value":"Acme"}""","""{"type":"tap","id":2}""",
          """{"type":"type","id":7,"value":"Acme"}""","""{"type":"scroll","id":2}"""))
        assertTrue(runCatching{decide(trail,reply,raw,main)}.isFailure)
    }
  }

  @Test fun missingDateDoesNotExhaustAnAvailableRouteOrBecomeAReceipt(){
    val lines=listOf("@Acme","The new browser can render full pages inside a tab.")
    val page=reply.copy(text=lines,positions=lines.mapIndexed{i,text->ScreenLine(text,0,i*35,300,i*35+30)})
    val request="Find the latest public post about Acme browser updates on X."
    assertTrue(PostEvidence.sources(page,request).isEmpty())
    val failed=TaskEvidence.Review(listOf(1),null,false)
    for(main in listOf(true,false)){
      val trail=PageProgress()
      repeat(AgentContext.MAX_REPLANS-2){assertTrue(trail.retry())}
      repeat(2){
        decide(trail,page,"""{"type":"done","value":"unsupported"}""",main){state->
          assertEquals(up.id,state.getJSONObject("recovery").getInt("backControl"))
          assertFalse(state.has("publicSearch"))
          assertTrue(state.has("stillNeeded"))
        }
        assertTrue(trail.inconclusive(failed))
      }
      assertFalse(trail.inconclusive(failed))
      assertTrue(PostNavigation.editorRoute(page,page,Decision("tap",up.id),goal))
      for(p in listOf(page.copy(hasDraft=true),page.copy(idleReply=false),page.copy(text=lines+"Private messages"))){
        val other=PageProgress()
        decide(other,p,publicGap,main)
        assertFalse(other.inconclusive(failed))
        assertNull(PostNavigation.detailBack(p,goal))
      }
    }
  }

  @Test fun aFreshImageWithoutButtonsCanTriggerANewReadButDoesNotGrantAnyAction(){
    val trail=PageProgress()
    val bare=reply.copy(nodes=emptyList(),positions=emptyList(),text=emptyList())
    val failed=TaskEvidence.Review(listOf(1),null,false)
    val gap=decide(trail,bare,publicGap){state->
      assertTrue(state.has("stillNeeded"))
      assertFalse(state.has("recovery") || state.has("publicSearch") || state.has("evidence"))
      assertEquals(0,state.getJSONArray("controls").length())
    }
    assertTrue(trail.reconsider(gap))
    assertFalse(trail.inconclusive(failed))
    val fingerprint=byteArrayOf(4,2)
    val again=decide(trail,bare,publicGap)
    trail.answeredImage(fingerprint)
    assertTrue(trail.reconsider(again))
    assertFalse(trail.reconsider(again))
    assertTrue(trail.inconclusive(failed))
    decide(trail,bare,publicGap)
    assertFalse(trail.inconclusive(failed))
    assertTrue(runCatching{decide(trail,bare,back)}.isFailure)
  }

  @Test fun aRepeatedGapCanUseAnUntriedReturnOnceWithoutConvertingAnExplicitHandoff(){
    val down=Control(8,"Posts","RecyclerView","timeline",false,"0 100 240 500","down")
    val page=profile.copy(nodes=listOf(up,down))
    val trail=PageProgress()
    val first=decide(trail,page,publicGap)
    assertTrue(trail.reconsider(first))
    assertFalse(trail.reconsider(first))
    val second=decide(trail,page,publicGap)
    assertTrue(trail.reconsider(second))
    assertFalse(trail.reconsider(decide(trail,page,publicGap)))
    for(reason in listOf("auth","restricted","user"))
      assertFalse(trail.reconsider(decide(trail,page,publicGap.replace("not_found",reason))))
    assertEquals(Decision("tap",up.id),decide(trail,page,back){state->
      assertEquals(AgentContext.MAX_REPLANS-2,state.getInt("replansLeft"))
      assertTrue("offered back" in state.getJSONArray("pastPages").toString())
    })
  }

  @Test fun noReturnOnDraftFocusedPrivateAmbiguousOrReplacedDetail(){
    val step=Decision("tap",up.id)
    for(page in listOf(reply.copy(hasDraft=true),reply.copy(idleReply=false),reply.copy(hasEditor=false),
        reply.copy(blocked=true),reply.copy(text=replyLines+"Private messages"),
        reply.copy(headings=setOf("私信")),reply.copy(selectedTabs=setOf("Messages")),
        reply.copy(text=replyLines+"请登录后查看"),reply.copy(positions=emptyList()),
        reply.copy(nodes=listOf(up.copy(inCollection=true))),reply.copy(nodes=listOf(up,box)),
        reply.copy(nodes=listOf(up,up.copy(id=9))),reply.copy(nodes=listOf(row)),reply.copy(app="other"))){
      assertNull(page.toString(),PostNavigation.detailBack(page,goal))
      assertFalse(PostNavigation.editorRoute(reply,page,step,goal))
    }
    assertFalse(PostNavigation.editorRoute(reply,reply.copy(window=28),step,goal))
    assertFalse(PostNavigation.editorRoute(reply,reply,step,"在 X 上看 Acme 私信"))
  }

  @Test fun onlyAnExplicitPublicAuthorInTheRequestMayQualifyAPublicSearch(){
    val request="在 X 上查 Acme 官方账号最新的公开发言"
    assertTrue(PostExcerpt.publicRequest(request))
    assertTrue(PostSearchLink.valid(start,request,"Acme"))
    for(other in listOf("在 X 查看 Acme 的账号","在 X 上查我的官方账号最新的公开发言",
        "在 X 上登录 Acme 官方账号查看发言","在 X 上查 Acme 官方账号最新的公开发言和私信",
        "不要在 X 查 Acme 官方账号最新的公开发言","在 X 上管理 Acme 官方账号的帖子"))
      assertFalse(other,PostExcerpt.publicRequest(other))
    for(page in listOf(start.copy(headings=setOf("官方账号")),start.copy(selectedTabs=setOf("私信")),
        start.copy(hasDraft=true),start.copy(hasEditor=true)))
      assertFalse(PostSearchLink.eligible(page,request))
  }

  @Test fun originalEditorMustStillBelongToThisTaskAfterReturning(){
    for(changed in listOf(results.copy(window=44),results.copy(hasDraft=true),results.copy(app="other"),
      results.copy(nodes=listOf(box.copy(context="Acme something else"))),results.copy(nodes=listOf(box.copy(key="other",context="Acme"))))){
      val trail=PageProgress()
      val lease=arrive(trail)
      lease.observed(profile,Decision("back"),changed,goal,trail.posts)
      assertFalse(lease.canRefine(changed,goal))
      assertFalse(lease.dispatch(changed,typed.copy(value="Acme release"),goal,native){error("wrong field")})
    }
  }
}
