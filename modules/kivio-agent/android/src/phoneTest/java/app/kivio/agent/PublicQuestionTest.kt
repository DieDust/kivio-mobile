package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PublicQuestionTest {
  private val site="clearbay.dev"
  private val url="https://$site/about/history"
  private val prompt="请读 Clear.bay 官网的版本总表 $url ，列出 3.2.0 和 4.0.0 的首次发布日期。各一行，只列版本和日期。"
  private val short="从 Clear.bay 官网查 3.2.0 和 4.0.0 的发布日期，只列版本和日期。"
  private val term="Clearbay release history"
  private fun query(goal:String=prompt,words:String=term)=PublicSearch.planned(
    GoalStep("search","网页",words,"查 Clearbay 正文的发布日期",requiredSite=site,requireBody=true),goal)
  private fun turn(goal:String)=JSONObject().put("prompt",goal).put("completed",false)
    .put("text","unverified text").put("activity",JSONArray().put(
      JSONObject().put("kind","search").put("state","empty").put("target","网页")))

  @Test fun oneFailedQueryPreservesEveryUserObjectiveButNoAddressOrInventedFact(){
    for(goal in listOf(prompt,short,short.replace("Clear.bay","Clearbay"))){
      val turn=turn(goal)
      val handoff=checkNotNull(ResearchFollowUp.remember(turn,"scope","model",5,query(goal),SearchRoute.global())){goal}
      val read=checkNotNull(handoff.next(turn,"scope","model",7,"这两次相隔多久？"))
      val ref=read.reference()
      assertTrue(read.unresolved && read.ownerOnly && !read.hasFacts)
      assertEquals(listOf("3.2.0","4.0.0"),(0..1).map{
        val row=ref.getJSONArray("targets").getJSONObject(it)
        assertEquals(0,row.getJSONObject("checked").length())
        assertTrue("发布日期" in row.getJSONArray("missing").toString())
        row.getString("target")
      })
      for(text in listOf(ref.toString(),read.answerReference(),read.checkedContext())){
        assertTrue(text,"3.2.0" in text && "4.0.0" in text && "Clearbay" in text)
        assertFalse(text,"unverified text" in text || "://" in text || site in text || term in text)
      }
      assertNull(handoff.next(turn,"scope","other",7,"继续"))
      assertNull(handoff.next(turn,"other","model",7,"继续"))
      assertNull(handoff.next(turn,"scope","model",SetupTicket.TTL+6,"继续"))
    }
  }

  @Test fun selectedRowsAndOnlyThoseRowsBecomeCheckedAfterAnInterruptedRead(){
    val goal=prompt
    val turn=turn(goal)
    val result=PublicPage("网页",query().text,listOf(
      PublicHit("Clearbay",url,"4.0.0 release date: 2026-03-01","Clearbay 3.2.0 release date: 2023-05-06.")),
      selectedByModel=true,requiredSite=site)
    val evidence=GoalEvidence(goal).apply{add(result)}
    val pages=evidence.publicProgress()
    assertEquals(2,pages.size)
    val h=checkNotNull(ResearchFollowUp.batch(turn,"scope","model",5,pages,evidence.coverage()))
    val read=checkNotNull(h.next(turn,"scope","model",7,"请比较日期"))
    val ref=read.reference()
    assertTrue(read.hasFacts)
    assertTrue("2023-05-06" in ref.toString() && "2026-03-01" !in ref.toString())
    assertTrue("://" !in ref.toString() && site !in ref.toString())
    assertEquals(0,ref.getJSONArray("targets").getJSONObject(1).getJSONObject("checked").length())
  }

  @Test fun noOldGrantsAndNoRelaxationOfTheTranscriptOrMemoryFilters(){
    val q=query()
    assertNull(RecentDialogue.safeQuestion(prompt))
    for(bad in listOf("https://elsewhere.dev/x","https://user@$site/path","https://$site:443/list",
        "https://$site/admin","https://$site/path?ref=123","https://$site/b#secret","https://$site/%61",
        "https://$site/foo/../list","https://127.0.0.1/path","http://$site/list","$url $url")){
      val changed=prompt.replace(url,bad)
      assertNull(bad,PublicSearch.question(changed,site))
      assertNull(bad,PublicSearch.requestedSource(changed,q))
    }
    for(bad in listOf("不要记住，","不要联网，","我的家庭地址，","验证码 123456，")){
      assertNull(bad,ResearchFollowUp.remember(turn(bad+prompt),"scope","model",5,q,SearchRoute.global()))
    }
    assertNull(SearchRoute.global().originals(prompt,listOf(q.copy(siteDenied=true))))
    assertNull(SearchRoute.global().originals("不要读原文，$prompt",listOf(q)))
    assertNull(SearchRoute.global().originals("这段链接有多少字符 $url",listOf(q)))
    assertNull(SearchRoute.global().originals(prompt,listOf(q,q.copy(requiredSite="elsewhere.dev"))))
  }

  @Test fun theExactUserDocumentCanBeReadWithoutAnIndexOrExternalExtraction(){
    val route=SearchRoute.global()
    val q=query()
    val raw=GoalStep("search","网页",term,"查 Clearbay 正文的发布日期",requireBody=true)
    assertEquals(q,PublicSearch.planned(raw,prompt))
    assertFalse(q.canSwitchIndex || q.allowService)
    assertEquals("",PublicSearch.planned(raw,short).requiredSite)
    assertEquals("elsewhere.dev",PublicSearch.planned(raw.copy(requiredSite="elsewhere.dev"),prompt).requiredSite)
    assertNull(route.originals(prompt,listOf(PublicSearch.planned(raw.copy(requiredSite="elsewhere.dev"),prompt))))
    val initial=checkNotNull(route.originals(prompt,listOf(q))).single()
    assertEquals(PublicHit("",url),initial.hits.single())
    assertNull(route.discovered(url))
    assertNull(route.readable("other query",url))
    assertFalse(route.canExtract(url))
    val reader=object:TaskResearch.Engine{
      var reads=0
      override fun cancel(){}
      override fun search(queries:List<PublicLookup.Query>):List<PublicPage> = error("no discovery")
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        reads++
        assertEquals(q,query)
        assertEquals(route.readable(q.text,url),hits.single())
        return PublicPage(q.source,q.text,hits.map{it.copy(body=
          "Clearbay 3.2.0 release date: 2023-05-06. Clearbay 4.0.0 release date: 2024-12-31.")})
      }
      override fun review(input:String):String{
        assertEquals(1,reads)
        return if(JSONObject(input).has("objectives"))"""{"supported":[1,2]}""" else """{"use":[1]}"""
      }
    }
    val result=ModelResearch(q,reader,ModelResearch.Budget(listOf(q),prompt),{true},route){_,_->}.run(initial)
    assertEquals(1,reader.reads)
    assertTrue(result.toString(),result.verified && result.selectedByModel)
    assertTrue(GoalEvidence(prompt).apply{add(result)}.coverage().complete)
  }

  @Test fun directDocumentRetainsUserKeysEvenIfTheLookupOnlyNamesTheTable(){
    val q=query(words="previous releases list")
    val hit=PublicHit("History",url,body="Clearbay 3.2.0 released on 2023-05-06. Clearbay 4.0.0 released on 2024-12-31.")
    val page=PublicPage("网页",q.text,listOf(hit),selectedByModel=true,requiredSite=site)
    assertNotNull(SharedReadReview.create(listOf(q),prompt))
    assertTrue(GoalEvidence(prompt).apply{add(page)}.coverage().complete)
    assertEquals(listOf("clearbay 3.2.0","clearbay 4.0.0"),ReleaseTargets.objectives(prompt,page))
    assertNull(ReleaseTargets.objectives(prompt,page.copy(hits=listOf(hit.copy(url=url+"/next")))))
    assertNull(ReleaseTargets.objectives(prompt,page.copy(term="site:$site 9.1.0")))
    assertNull(ReleaseTargets.objectives(short,page))
    assertNull(ReleaseTargets.objectives(prompt.replace("和","和 Windfall "),page))
    assertNull(ReleaseTargets.objectives(prompt.replace("Clear.bay ",""),page))
    val failed=turn(prompt)
    val ref=checkNotNull(ResearchFollowUp.remember(failed,"r","owner",1,q,SearchRoute.global()))
    val next=checkNotNull(ref.next(failed,"r","owner",2,"相差多久？")).reference()
    assertEquals(2,next.getJSONArray("targets").length())
    assertFalse(next.toString().contains("/about/history"))
  }

  @Test fun anAddressActsAsADocumentReferenceNotAsWordsFromTheUser(){
    val step=GoalStep("search","网页",term,term)
    for(goal in listOf("读一下这份说明 $url ，解释其中两个要点。","Read $url and describe the policy.")){
      val packet=checkNotNull(WebTools.planning(JSONObject().put("goal",goal)))
      val selected=JSONObject(packet.getString("input"))
      assertEquals(site,selected.getString("providedDocumentSite"))
      assertFalse("/about/history" in packet.toString())
      val q=PublicSearch.planned(step,goal)
      assertTrue(q.siteAllowed() && q.requireBody && !q.canSwitchIndex)
      assertEquals(url,PublicSearch.requestedSource(goal,q)?.url)
    }
    for(goal in listOf("不要读 $url","解释链接的字符数 $url","How long is https://$site/read/article ?",
        "Read $url and https://$site/new", "Read $url?account=1")){
      assertNull(goal,PublicSearch.requestedHost(goal))
      assertNull(goal,PublicSearch.requestedSource(goal,query(goal)))
    }
  }

  @Test fun listPunctuationIsInterchangeableButFiltersAndVetoesStillApply(){
    val expected=query(short,"Clearbay 3.2.0,4.0.0")
    assertTrue(expected.siteAllowed())
    for(mark in listOf('、','，')){
      val term="Clearbay 3.2.0"+mark+"4.0.0"
      assertEquals(expected,query(short,term))
      assertFalse(query("不要联网，$short",term).siteAllowed())
      assertFalse(query(short,"$term site:foreign.dev").siteAllowed())
      assertFalse(query(short,"$term private messages").siteAllowed())
    }
  }

  @Test fun aMalformedSiteQueryCanSpendOneRepairButCannotTransferAuthority(){
    val broken="""{"tool":"search_web","query":"site:clearbay.dev/archive/releases Clearbay 3.2.0 4.0.0"}"""
    val fixed="""{"tool":"search_web","site":"clearbay.dev","query":"Clearbay release dates"}"""
    fun decide(goal:String,second:String,count:Int):GoalPlan{
      val calls=mutableListOf<PlanRepair?>()
      val plan=GoalPlan.decide("aux","chat",{false},{false},null,null,null,goal){_,repair,_->
        calls+=repair
        if(repair==null)broken else second
      }
      assertEquals(count,calls.size)
      if(count>1)assertEquals(PlanRepair.WEB_QUERY,calls[1])
      return plan
    }
    val corrected=PublicSearch.planned(decide(short,fixed,2).steps.single(),short)
    assertEquals("site:clearbay.dev Clearbay release dates",corrected.text)
    assertTrue(corrected.siteAllowed())
    for(replacement in listOf(fixed.replace(site,"another.dev"),"""{"tool":"chat"}""",
        """{"tool":"search_web","query":"Clearbay"}""","bad",broken)){
      val q=PublicSearch.planned(decide(short,replacement,2).steps.single(),short)
      assertFalse(q.siteAllowed())
    }
    val denied="不要联网，$short"
    assertFalse(PublicSearch.planned(decide(denied,fixed,1).steps.single(),denied).siteAllowed())
  }

  private fun repairTerms(reply:String,continued:ResearchFollowUp.Read?=null):PublicLookup.Query{
    val goal=if(continued==null)short else "这两次相隔多久？"
    val broken="""{"tool":"search_web","query":"site:clearbay.dev/archive/releases Clearbay 3.2.0 4.0.0","requireBody":true,"continues":${continued!=null}}"""
    var calls=0
    val result=GoalPlan.decideWithEdits("aux","chat",{false},{false},null,continued,null,goal){_,repair,_,edit->
      calls++
      if(repair==null){
        assertNull(edit)
        broken
      }else{
        assertEquals(PlanRepair.WEB_QUERY,repair)
        val task=JSONObject().put("goal",goal).put("researchReference",continued?.reference())
        val packet=checkNotNull(WebTools.planning(task))
        checkNotNull(edit).prepare(packet)
        assertFalse(packet.toString(),site in packet.toString() || "/archive/" in packet.toString())
        assertTrue(WebTools.SEARCH in packet.getString("system"))
        edit.proposal(reply)
      }
    }
    assertEquals(2,calls)
    assertEquals(continued!=null,result.continues)
    return PublicSearch.planned(result.steps.single(),continued?.request(result)?:goal)
  }

  @Test fun keywordRepairRetainsOnlyTheFixedSiteAndReadScope(){
    val q=repairTerms("""{"tool":"search_web","query":"Clearbay release history"}""")
    assertEquals("site:clearbay.dev Clearbay release history",q.text)
    assertTrue(q.siteAllowed() && q.requireBody)
    val previous=turn(short)
    val pending=checkNotNull(ResearchFollowUp.remember(previous,"p","model",4,query(short),SearchRoute.global()))
    val read=checkNotNull(pending.next(previous,"p","model",6,"这两次相隔多久？"))
    val next=repairTerms("""{"tool":"search_web","query":"Clearbay 4.0.0 release"}""",read)
    assertEquals("site:clearbay.dev Clearbay 4.0.0 release",next.text)
    assertTrue(next.siteAllowed() && next.requireBody)
  }

  @Test fun editingANewTopicDropsTheUnfinishedSubjectAndCannotConvertADirectRead(){
    val previous=turn(short)
    val saved=checkNotNull(ResearchFollowUp.remember(previous,"s","m",4,query(short),SearchRoute.global()))
    val topic="Read the official guide to Windfall Arts"
    val ref=checkNotNull(saved.next(previous,"s","m",8,topic)).reference()
    val edit=WebTools.KeywordEdit("windfall.dev",true,false)
    val packet=checkNotNull(WebTools.planning(JSONObject().put("goal",topic).put("researchReference",ref)))
    edit.prepare(packet)
    val input=JSONObject(packet.getString("input"))
    assertEquals(topic,input.getString("goal"))
    assertFalse(input.has("update") || input.has("researchReference") || "Clearbay" in input.toString())
    val doc=checkNotNull(WebTools.planning(JSONObject().put("goal",prompt)))
    assertTrue(runCatching{edit.prepare(doc)}.exceptionOrNull() is PlanRepair.Invalid)
  }

  @Test fun editCannotChooseAnotherSiteDropTheReadOrRequestMoreTools(){
    for(reply in listOf("{}", "invalid", """{"tool":"search_web","query":false}""","""{"tool":"search_web","query":"  "}""",
        """{"tool":"search_web","query":"Clearbay","requireBody":false}""",
        """{"tool":"search_web","query":"Clearbay","site":"other.dev"}""",
        """{"tool":"open","target":"Browser"}""","""{"tool":"search_web","query":"site:other.dev Clearbay"}""",
        """{"tool":"search_web","query":"https://other.dev/"}""","""{"tool":"search_web","query":"my private messages"}""")){
      assertFalse(reply,repairTerms(reply).siteAllowed())
    }
  }

  @Test fun resumingUsesFreshSameSiteTermsForAnyOfTheOriginalKeys(){
    val t=turn(short)
    val pending=checkNotNull(ResearchFollowUp.remember(t,"scope","model",5,query(short),SearchRoute.global()))
    val follow=checkNotNull(pending.next(t,"scope","model",7,"这两次相隔多久？"))
    for(keys in listOf("3.2.0","4.0.0","3.2.0 4.0.0","4.0.0、3.2.0")){
      val proposal="""{"continues":true,"steps":[{"tool":"search_web","query":"Clear.bay $keys","site":"$site"}]}"""
      var calls=0
      val plan=GoalPlan.decide("chat","chat",{false},{false},null,follow){_,_->calls++;proposal}
      assertEquals(1,calls)
      assertTrue(plan.continues)
      val q=PublicSearch.planned(plan.steps.single(),checkNotNull(follow.request(plan)))
      assertTrue(q.text,q.siteAllowed() && q.canSwitchIndex && "Clearbay" in q.text)
      assertEquals(ReleaseEvidence.versions(keys),ReleaseEvidence.versions(q.text))
    }
  }

  @Test fun aSuppliedSourceCanBeSelectedByItsLocalIdAndNeverByAnInventedAddress(){
    val menu=checkNotNull(WebTools.planning(JSONObject().put("goal",prompt)))
    val input=JSONObject(menu.getString("input"))
    assertEquals(1,input.getInt("source_id"))
    assertFalse(menu.toString().contains("/about/history"))
    val read="""{"tool":"read_source","source_id":1}"""
    val proposal=WebTools.proposal(read,false,false,prompt)
    assertEquals(proposal,WebTools.proposal("""{"steps":[$read]}""",false,false,prompt))
    val plan=GoalPlan.decode(proposal)
    val q=PublicSearch.planned(plan.steps.single(),prompt)
    assertTrue(q.siteAllowed() && q.requireBody && !q.canSwitchIndex && !q.allowService)
    assertEquals(site,q.requiredSite)
    val route=SearchRoute.global()
    assertEquals(url,route.originals(prompt,listOf(q))?.single()?.hits?.single()?.url)
    assertTrue(route.publicPublisher(q.text,url))
    assertFalse(route.publicPublisher(q.text,url+"/other") || route.publicPublisher("other",url))
    assertFalse(route.canExtract(url))
    assertNotNull(SharedReadReview.create(listOf(q),prompt))
    for(raw in listOf(read.replace("1","2"),read.replace("1","\"1\""),read.replace("1","1,\"url\":\"$url\""),
        """{"tool":"read_source"}""", """{"tool":"search_web","query":"different source"}""",
        """{"tool":"unsupported"}""", """{"steps":[$read,$read]}""", """{"steps":[$read],"continues":true}""",
        """{"steps":[{"tool":"read_source","source_id":1,"url":"$url"}]}""")){
      val failure=runCatching{WebTools.proposal(raw,false,false,prompt)}.exceptionOrNull()
      assertEquals(PlanRepair.WEB_FORMAT,(failure as PlanRepair.Invalid).issue)
    }
    assertEquals(WebTools.HANDOFF,WebTools.proposal(WebTools.HANDOFF,false,false,prompt))
    assertEquals(WebTools.HANDOFF,WebTools.proposal("""{"tool":"open","target":"browser"}""",false,false,prompt))
    for(goal in listOf(null,short,"不要读 $url","请读清单 $url",prompt.replace(site,"tenant.$site")))
      assertEquals(WebTools.HANDOFF,WebTools.proposal(read,false,false,goal))
    assertEquals(WebTools.HANDOFF,WebTools.proposal(read,true,false,prompt))
  }

  @Test fun onlyTheSelectedCompleteOriginalMayBeReviewedAndCitedInTheAnsweringPass(){
    val question="请读 Clearbay 官网的说明 $url ，用一句话介绍用途。"
    val raw=WebTools.proposal("""{"tool":"read_source","source_id":1}""",false,false,question)
    val q=PublicSearch.planned(GoalPlan.decode(raw).steps.single(),question)
    val full=PublicHit("",url,body="Clearbay is a collection of public maps.")
    fun run(hit:PublicHit,selected:Boolean=true,block:Boolean=false):Pair<PublicPage,Int>{
      val route=SearchRoute.global()
      val initial=checkNotNull(route.originals(question,listOf(q),q.takeIf{selected})).single()
      assertFalse(route.reviewWithAnswer(initial))
      var reviews=0
      val engine=object:TaskResearch.Engine{
        override fun cancel(){}
        override fun search(queries:List<PublicLookup.Query>):List<PublicPage> = error("no index")
        override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
          route.reading(url)
          if(block)route.stop(site,PublicLookup.Failure.DOCUMENT_RESTRICTED)
          return PublicPage(query.source,query.text,listOf(hit))
        }
        override fun review(input:String):String{reviews++;return "{}"}
      }
      val page=ModelResearch(q,engine,ModelResearch.Budget(listOf(q),question),{true},route){_,_->}.run(initial)
      return page to reviews
    }
    val (page,reviews)=run(full)
    assertEquals(0,reviews)
    assertTrue(page.verified && page.selectedByModel)
    assertEquals(full,page.hits.single())
    for((other,count) in listOf(run(full,false),run(full.copy(sourceTruncated=true)),run(full.copy(extracted=true)),
        run(full.copy(remainingText=" additional text".repeat(1000))),run(full.copy(url=url+"/redirect")),
        run(full,block=true)))assertTrue(count>0 || !other.selectedByModel)
    fun answer(cited:Boolean)=HostedSearchReply(page,false,question,reviewWithAnswer=true)
      .resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
        assertTrue(req.getJSONObject("context").getString("document").contains(full.body))
        JSONObject().put("text","Clearbay 是公开地图集。").put("snapshot","next").put("calls",JSONArray())
          .put("publicEvidenceRead",true).put("citationAccepted",cited)
      }
    assertFalse(answer(false).getBoolean("completed"))
    assertFalse(answer(false).has("snapshot"))
    assertEquals("next",answer(true).getString("snapshot"))
  }

  @Test fun unrelatedOrPrivateSubdomainsNeverInheritPublicNameResolution(){
    for(g in listOf(prompt.replace("Clear.bay","另一家公司"),prompt.replace(site,"docs.$site"))){
      val original=checkNotNull(PublicSearch.requestedHost(g)){g}
      val q=PublicSearch.planned(GoalStep("search","网页",term,"read",requiredSite=original,requireBody=true),g)
      val route=SearchRoute.global()
      val doc=checkNotNull(route.originals(g,listOf(q))).single().hits.single()
      assertFalse(route.publicPublisher(q.text,doc.url))
      assertFalse(q.canSwitchIndex || route.canExtract(doc.url))
    }
  }

  private fun blocked(host:String="blocked.dev")=GoalEvidence().apply{
    add(PublicPage("网页","unusable private proposal",requestBlocked=true,requiredSite=host))
  }

  @Test fun rejectionBeforeDispatchCanKeepTheUserQuestionWithoutTheFailedTool(){
    for(goal in listOf(short,prompt,"Please read the Windfall Arts official website and describe its purpose.")){
      val source=turn(goal)
      val saved=checkNotNull(ResearchFollowUp.unsent(source,"s","m",4,blocked(if(goal==short)site else "blocked.dev"))){goal}
      val read=checkNotNull(saved.next(source,"s","m",5,"不要联网了，改成一句话"))
      assertTrue(read.unresolved && read.ownerOnly && read.declinesLookup && !read.unrestricted)
      assertFalse(read.hasFacts)
      val ref=read.reference()
      assertEquals(setOf("request","unresolved"),ref.keys().asSequence().toSet())
      assertTrue(ref.getString("request").contains(if("Windfall" in goal)"Windfall" else "Clearbay"))
      assertFalse("blocked" in ref.toString() || "://" in ref.toString() || "unverified" in ref.toString() ||
        site in ref.toString() || "proposal" in ref.toString())
      assertNull(saved.next(source,"s","other",6,"请继续"))
      assertNull(saved.next(source,"other","m",6,"请继续"))
      assertNull(saved.next(source,"s","m",SetupTicket.TTL+6,"请继续"))
    }
  }

  @Test fun interruptedFollowupRetainsTheOriginalGoalAndSeparateUpdate(){
    val previous=turn(prompt)
    val saved=checkNotNull(ResearchFollowUp.remember(previous,"s","m",4,query(),SearchRoute.global()))
    val follow="这两次相隔多久？"
    val first=checkNotNull(saved.next(previous,"s","m",5,follow))
    val next=turn(follow)
    assertNull(first.interrupted(next,"s","m",6))
    assertNull(ResearchFollowUp.unsent(turn("换个主题"),"s","m",6,blocked(),first))
    val second=checkNotNull(ResearchFollowUp.unsent(next,"s","m",6,blocked(),first))
    val ref=checkNotNull(second.next(next,"s","m",7,"再试试")).reference()
    assertEquals(follow,ref.getString("unanswered"))
    assertEquals(first.subject,ref.getString("request"))
    assertEquals(2,ref.getJSONArray("targets").length())
    assertFalse("blocked" in ref.toString() || ref.has("query"))
  }

  @Test fun rejectionIsNotAPathAroundThePublicScopeOrMixedTurnChecks(){
    assertNull(ResearchFollowUp.unsent(turn(short),"s","m",6,blocked()))
    assertNull(ResearchFollowUp.unsent(turn(short.replace("Clear.bay","Clear.com")),"s","m",6,blocked("clearcom.dev")))
    for(bad in listOf("不要联网，","不要记住，","我的密码是 1223，","登录账户，"))
      assertNull(bad,ResearchFollowUp.unsent(turn(bad+prompt),"s","m",6,blocked()))
    for(item in listOf(turn(short).put("error","error"),turn(short).put("completed",true),
        turn(short).put("contextRestricted",true),turn(short).put("privateResult",true),
        turn(short).put("activity",JSONArray()),turn(short).put("activity",JSONArray()
          .put(JSONObject().put("kind","phone")))))
      assertNull(ResearchFollowUp.unsent(item,"s","m",6,blocked()))
    for(evidence in listOf(GoalEvidence(),blocked().apply{add("other")},
        blocked().apply{add(PublicPage("网页","Unrelated"))})){
      assertNull(ResearchFollowUp.unsent(turn(short),"s","m",6,evidence))
    }
  }

  @Test fun evenAFailedPublicProposalCanRetainJustTheQuestionForAnOfflineFollowup(){
    val error=JSONObject().put("prompt",prompt).put("error","previous provider details").put("activity",JSONArray())
    val saved=checkNotNull(ResearchFollowUp.unstarted(error,"project","model",7))
    assertNull(saved.next(error,"other","model",8,"继续"))
    assertNull(saved.next(error,"project","other",8,"继续"))
    val follow="不要再联网了，给我一个可以用在教程里的例子"
    val read=checkNotNull(saved.next(error,"project","model",8,follow))
    assertTrue(read.declinesLookup && read.unresolved && read.ownerOnly)
    assertTrue(DialogueTurn.webFollowUp(JSONObject().put("prompt",follow),null,read))
    val context=read.checkedContext()
    assertTrue("Clearbay" in context && "3.2.0" in context && "4.0.0" in context)
    assertFalse("://" in context || "provider details" in context || site in context)
    assertFalse(read.reference().has("query") || read.reference().has("checkedDates"))
    var calls=0
    val plan=GoalPlan.decide("model","model",{false},{false},null,read){_,_->calls++;"""{"tool":"chat"}"""}
    assertEquals(1,calls)
    assertNull(read.request(plan))
    for(bad in listOf("不要联网，","不要记住，","我的密码是 1223，","登录账户，"))
      assertNull(bad,ResearchFollowUp.unstarted(JSONObject(error.toString()).put("prompt",bad+prompt),"project","model",7))
    assertNull(ResearchFollowUp.unstarted(JSONObject(error.toString()).put("activity",JSONArray().put(JSONObject())),"p","m",3))
    error.put("contextRestricted",true)
    assertNull(saved.next(error,"project","model",8,"继续"))
  }
}
