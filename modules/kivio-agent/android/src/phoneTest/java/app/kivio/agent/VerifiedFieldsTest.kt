package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VerifiedFieldsTest {
  private val goal="核实 Orbit 4.1.0 和 4.2.0 正式版的发布日期，只列版本和日期。"
  private fun page(v:String,day:String,url:String="https://orbit.dev/changelog/$v")=
    PublicPage("网页","site:orbit.dev Orbit $v release date",
      listOf(PublicHit("Orbit $v",url,body="Orbit $v Release Date: $day. This is the final release.")),
      selectedByModel=true,requiredSite="orbit.dev")
  private val a=page("4.1.0","July 1, 2023")
  private val b=page("4.2.0","May 6, 2024")
  private val u=a.hits.single().url
  private val v=b.hits.single().url
  private fun rows(pages:List<PublicPage>,prompt:String=goal,urls:List<String> = listOf(v,u))=
    VerifiedFields.render(prompt,pages,GoalCoverage.public(prompt,pages),urls)

  @Test fun localRowsRequireACompleteExactLiveJoinInUserOrder(){
    val pages=listOf(b,a)
    assertEquals("4.1.0  2023-07-01 <$u>\n4.2.0  2024-05-06 <$v>",rows(pages))
    assertNull(rows(pages,urls=listOf(u)))
    assertNull(rows(pages,goal+"解释原因。"))
    assertNull(rows(pages,goal.replace("Orbit","Other")))
    assertNull(rows(listOf(a,b.copy(selectedByModel=false))))
    assertNull(rows(listOf(a,b.copy(hits=listOf(b.hits.single().copy(body="",snippet="4.2.0 release date: 2024-05-06"))))))
    assertNull(rows(listOf(a,b.copy(hits=b.hits+page("4.2.0","2024-05-07","https://orbit.dev/b").hits))))
    val hints=VerifiedFields.hints(GoalCoverage.public(goal,pages),listOf(v,u))
    assertTrue(hints,"4.1.0 发布日期 2023-07-01 [[S2]]" in hints)
    assertTrue(VerifiedFields.hints(GoalCoverage.public(goal,pages),emptyList()).isBlank())
  }

  @Test fun sameLinkDoesNotDiscardIndependentEvidenceOrCombineIncompatiblePassages(){
    val second=page("4.2.0","May 6, 2024",u)
    for(pages in listOf(listOf(a,second),listOf(second,a))){
      fun resolve(line:String)=SourceCitations.resolve("$line [[S1]]",listOf(u),false,ClaimSources(pages,true,goal))
      assertTrue(resolve("4.1.0 2023-07-01").endsWith("<$u>"))
      assertTrue(resolve("4.2.0 2024-05-06").endsWith("<$u>"))
      assertFalse(u in resolve("4.2.0 2023-07-01"))
      assertFalse(u in resolve("4.1.0 2024-05-06"))
    }
    val preview=second.copy(hits=listOf(second.hits.single().copy(body="",snippet=second.hits.single().body)))
    assertTrue(ClaimSources(listOf(a,preview),true,goal).citation("4.2.0",5,u).contains("not verified"))
  }

  @Test fun severalDatedStatementsCanCiteOneUrlOnlyWhenEachPairIsIndependentlySupported(){
    val second=page("4.2.0","May 6, 2024",u)
    val claim="4.1.0 发布于 2023-07-01，4.2.0 发布于 2024-05-06"
    fun cite(pages:List<PublicPage>,line:String)=ClaimSources(pages,false,goal).citation(line,line.length,u)
    val together=listOf(second,a)
    val en="4.2.0 released May 6, 2024, 4.1.0 released July 1, 2023"
    for(text in listOf(claim,en)){
      assertEquals("<$u>",cite(together,text))
      assertTrue(GoalCoverage.public(goal,together).delivered(together,text).complete)
      assertFalse(u in cite(listOf(a,b),text))
      assertFalse(u in cite(listOf(a),text))
      assertFalse(u in cite(listOf(a,second.copy(selectedByModel=false)),text))
    }
    for(bad in listOf("4.1.0 发布于 2024-05-06，4.2.0 发布于 2023-07-01",
        "4.1.0、4.2.0 分别在 2023-07-01，2024-05-06 发布",
        claim.replace("2024-05-06","2023-07-01"),"“$claim”")){
      assertFalse(bad,u in cite(together,bad))
    }
  }

  @Test fun anAdjacentPreviewCannotChangeTheChannelOfAnExplicitStableRelease(){
    fun add(s:String)=b.copy(hits=listOf(b.hits.single().copy(body=b.hits.single().body+s)))
    assertNotNull(rows(listOf(a,add(" Orbit 4.3.0-beta1 preview release date: 2025-10-12."))))
    val wrong=b.copy(hits=listOf(b.hits.single().copy(body="Orbit 4.2.0 release date: 2024-05-06. Orbit 4.1.0 stable release.")))
    assertNull(rows(listOf(a,wrong)))
  }

  @Test fun translatedMeasurementsStillNeedBothTheValueAndTheUnit(){
    val data=a.copy(term="Instrument",hits=listOf(PublicHit("Instrument",u,body="Lens with 8.2-metre aperture. Weight 2.5 kg.")))
    fun cite(s:String)=ClaimSources(listOf(data),false).citation(s,s.length,u)
    assertEquals("<$u>",cite("口径 8.2 米，质量 2.5 千克"))
    assertEquals("<$u>",cite("Diameter 8.20 meters"))
    for(value in listOf("口径 8.2 厘米","口径 8.3 米","版本号 8.2","重量 8.2 kg"))
      assertFalse(value,u in cite(value))
  }

  @Test fun dottedLabelNeedsAUserSuppliedProductAnIndependentMatchingSiteAndAVersion(){
    val name="Orbit.xyzq"
    val ask="从 $name 官网核对 1.2.3 的发布日期"
    val step=GoalStep("search","网页","$name v1.2.3","$name 1.2.3 发布日期",requiredSite="orbitxyzq.dev")
    val approved=PublicSearch.planned(step,ask)
    assertFalse(approved.siteDenied)
    assertTrue(approved.requireBody)
    assertEquals("site:orbitxyzq.dev Orbitxyzq v1.2.3",approved.text)
    assertTrue(PublicSearch.planned(step.copy(requiredSite="other.dev"),ask).siteDenied)
    assertTrue(PublicSearch.planned(step,"查询 1.2.3 发布日期").siteDenied)
    for(label in listOf("orbit.com","orbit.local","orbit.internal","orbit.xyzq/path","a@orbit.xyzq","https://orbit.xyzq")){
      val site=label.replace(".","")+".dev"
      assertEquals(label,ReleaseTargets.publicLabel(label,site,"$label 1.2.3 发布日期"))
    }
    assertTrue(PublicSearch.planned(step,"不要联网，$ask").siteDenied)
  }

  @Test fun versionOnlySiteQueriesUseTheSamePublicLabelAsDeliveredRows(){
    val ask="从 Orbit.xyzq 官网查 4.1.0 和 4.2.0 的发布日期，只列版本和日期。"
    val site="orbitxyzq.dev"
    val pages=listOf(a,b).map{page->
      val hit=page.hits.single()
      val number=ReleaseEvidence.versions(page.term).single()
      page.copy(requiredSite=site,term="site:$site $number",hits=listOf(
        hit.copy(url=hit.url.replace("orbit.dev",site),body=hit.body.replace("Orbit","Orbit.xyzq"))))
    }
    val delivery="Orbit.xyzq 4.1.0  2023-07-01\nOrbit.xyzq 4.2.0  2024-05-06"
    val coverage=GoalCoverage.public(ask,pages)
    assertTrue(coverage.checks.toString(),coverage.complete)
    assertTrue(coverage.delivered(pages,delivery).complete)
    assertFalse(coverage.delivered(pages,delivery.replace("2023-07-01","2024-05-06")).complete)
    assertFalse(GoalCoverage.public(ask.replace("Orbit.xyzq","Other"),pages).complete)
  }

  private fun turn()=JSONObject().put("prompt",goal).put("text","private error https://untrusted.example")
    .put("calls",JSONArray()).put("completed",false).put("activity",JSONArray()
      .put(JSONObject().put("kind","search").put("state","done").put("target","网页"))
      .put(JSONObject().put("kind","search").put("state","partial").put("target","网页")))

  @Test fun partialBatchRetainsTheApprovedSpellingForOnePublisherButDoesNotGrantAccess(){
    val site="orbitxyzq.dev"
    val raw="从 Orbit.xyzq 官网查 4.1.0 和 4.2.0 的发布日期"
    val row=turn().put("prompt",raw)
    val pages=listOf(a,b.copy(hits=emptyList())).map{it.copy(requiredSite=site)}
    val handle=checkNotNull(ResearchFollowUp.batch(row,"scope","model",29,pages,GoalCoverage.public(raw,pages)))
    fun next(message:String)=checkNotNull(handle.next(row,"scope","model",30,message))
    val read=next("两者相隔多久？")
    val step=GoalStep("search","网页","Orbit.xyzq 4.2.0","核对 Orbit.xyzq 4.2.0 发布日期",requiredSite=site)
    val proposal=GoalPlan(listOf(step),continues=true)
    val prompt=checkNotNull(read.request(proposal))
    assertFalse("Orbit.xyzq" in prompt || "orbitxyzq.dev" in read.reference().toString())
    assertTrue(PublicSearch.planned(step,prompt).siteDenied)
    val bound=read.bind(proposal).steps.single()
    val allowed=PublicSearch.planned(bound,prompt)
    assertTrue(!allowed.siteDenied && allowed.requireBody && allowed.canSwitchIndex)
    assertEquals("site:orbitxyzq.dev Orbitxyzq 4.2.0",allowed.text)
    val inline=step.copy(requiredSite="",value="site:$site "+step.value)
    fun permitted(s:GoalStep)=PublicSearch.planned(read.bind(GoalPlan(listOf(s),continues=true)).steps.single(),prompt)
    val scoped=permitted(inline)
    assertTrue(scoped.siteAllowed() && scoped.canSwitchIndex && scoped.requireBody)
    assertEquals(allowed.text,scoped.text)
    assertTrue(permitted(inline.copy(value="site:outside.dev "+step.value)).siteDenied)
    assertTrue(permitted(inline.copy(value="site:$site "+inline.value)).siteDenied)
    assertTrue(permitted(inline.copy(value="site:$site/download "+step.value)).siteDenied)
    val together=step.copy(value="Orbit.xyzq v4.2.0 4.1.0",objective="Orbit.xyzq 4.1.0 和 4.2.0 发布日期")
    val combined=read.bind(proposal.copy(steps=listOf(together))).steps.single()
    val query=PublicSearch.planned(combined,prompt)
    assertEquals("site:orbitxyzq.dev Orbitxyzq v4.2.0 4.1.0",query.text)
    assertTrue(query.siteAllowed() && query.canSwitchIndex && query.requireBody)
    for(changed in listOf(together.copy(value=together.value+" 2.0.1"),
        together.copy(objective=together.objective+"，另查版本 2.0.1"),together.copy(requiredSite="another.dev"),
        together.copy(value="Orbit.xyzq releases"))){
      assertEquals(changed,read.bind(proposal.copy(steps=listOf(changed))).steps.single())
      assertTrue(PublicSearch.planned(changed,prompt).siteDenied)
    }
    assertEquals(step,read.bind(proposal.copy(continues=false)).steps.single())
    for(other in listOf(step.copy(value="Orbit.xyzq 7.0.0"),step.copy(requiredSite=""),
        step.copy(requiredSite="other.dev"),step.copy(value="Other.xyzq 4.2.0",objective="Other"))){
      assertEquals(other,read.bind(proposal.copy(steps=listOf(other))).steps.single())
    }
    val veto=next("不要联网，只算间隔")
    assertTrue(PublicSearch.planned(veto.bind(proposal).steps.single(),checkNotNull(veto.request(proposal))).siteDenied)
    assertNull(handle.next(row,"other","model",30,"相隔多久？"))
  }

  @Test fun partialFollowUpOnlyReusesCheckedScalarsFromTheSameLiveConversation(){
    val t=turn()
    val pages=listOf(a,b.copy(hits=emptyList()))
    fun bind()=ResearchFollowUp.batch(t,"scope","model",29,pages,GoalCoverage.public(goal,pages))
    val handle=checkNotNull(bind())
    fun next(row:JSONObject=t,scope:String="scope",planner:String="model",now:Long=30L)=
      handle.next(row,scope,planner,now,"两者相隔多久？")
    val read=checkNotNull(next())
    assertTrue(read.unresolved && read.ownerOnly)
    val packet=read.reference()
    assertEquals(goal,packet.getString("request"))
    assertEquals(1,packet.getJSONArray("checkedDates").length())
    assertTrue("2023-07-01" in read.checkedContext())
    val question=JSONObject(read.answerReference())
    assertEquals(goal,question.getString("previousQuestion"))
    assertEquals(1,question.getJSONArray("previouslyChecked").length())
    assertEquals("",ResearchFollowUp.Read(goal,"","new topic").answerReference())
    assertFalse("private error" in question.toString())
    for(s in listOf("private error","https://","2024-05-06","final release"))assertFalse(s in packet.toString())
    assertNull(next(row=turn()))
    assertNull(next(scope="other"))
    assertNull(next(planner="new"))
    assertNull(next(now=29+SetupTicket.TTL))
    t.put("privateResult",true)
    assertNull(bind())
    assertNull(next())
  }

  @Test fun partialContinuationGivesTheReaderTheQuestionButNeverThePreviousAnswer(){
    val context=ResearchFollowUp.Read(goal,"hidden query","How far apart?",true,true,
      listOf("4.1.0" to "2023-07-01"))
    val result=HostedSearchReply(b,true,"How far apart?",continuation=context)
      .resolvePublic(JSONObject().put("provider",JSONObject()),{true}){request->
        val doc=request.getJSONObject("context").getString("document")
        assertTrue(goal in doc && "2023-07-01" in doc && b.hits.single().body in doc)
        assertFalse("hidden query" in doc)
        JSONObject().put("text","Both dates.").put("snapshot","current")
          .put("publicEvidenceRead",true).put("calls",JSONArray())
      }
    assertEquals("current",result.getString("snapshot"))
  }

  @Test fun anAcceptedSummaryCanBeRewordedButNeverCountsAsARead(){
    val t=turn().put("completed",true).put("text","据搜索摘要，该地有两处古迹。")
    t.getJSONArray("activity").getJSONObject(1).put("answerSupported",true)
    val input=JSONObject().put("provider",JSONObject().put("id","owner")).put("prompt","把上面的内容译成英文")
    val prior=RecentDialogue.project(input,JSONArray().put(t),false)!!
    assertTrue(prior.excerptWeb)
    assertFalse(prior.answeredWeb)
    assertTrue(DialogueTurn.webFollowUp(input,prior,null))
    for(q in listOf("它们哪一个更早？","查一下上文再翻译","把上面的内容发给小李"))
      assertFalse(q,DialogueTurn.webFollowUp(input.put("prompt",q),prior,null))
    t.put("completed",false)
    assertFalse(RecentDialogue.capture(JSONArray().put(t),"owner")?.excerptWeb==true)
  }

  @Test fun aCompletedNativeProjectionCanAnswerWithoutOpeningANewTool(){
    val t=turn().put("completed",true).put("publicAnswer",true).put("receipt",true).put("text",rows(listOf(a,b)))
    t.getJSONArray("activity").getJSONObject(1).put("state","done")
    val input=JSONObject().put("provider",JSONObject().put("id","owner")).put("prompt","这两次相隔多少天？")
    val prior=RecentDialogue.project(input,JSONArray().put(t),false)!!
    assertTrue(prior.answeredWeb)
    assertTrue(DialogueTurn.webFollowUp(input,prior,null))
    assertFalse(DialogueTurn.webFollowUp(input.put("prompt","联网重新查一下这两个版本"),prior,null))
    assertFalse(DialogueTurn.webFollowUp(input.put("prompt","把它发送给他"),prior,null))
    t.remove("publicAnswer")
    assertFalse(RecentDialogue.capture(JSONArray().put(t),"owner")?.answeredWeb==true)
  }

  @Test fun comparisonsKeepEachReferenceAndAllTiesInItsOwnGroup(){
    val days=listOf("2020-11-19","2019-12-20")
    val frames=RecentDialogue.intervals(days,"离 2020 年更近的是哪个？").trim().split("\n\n")
    assertEquals(2,frames.size)
    assertTrue("年初边界 2020-01-01，最近日期 2019-12-20（12 天）" in frames[0])
    assertTrue("年末边界 2020-12-31，最近日期 2020-11-19（42 天）" in frames[1])
    assertFalse("2020-12-31" in frames[0] || "2020-01-01" in frames[1])
    val tied=RecentDialogue.intervals(listOf("2020-02-28","2020-03-01"),"Closest to 2020-02-29?")
    assertTrue(tied,"最近日期 2020-02-28、2020-03-01（1 天）" in tied)
    assertFalse("边界" in tied)
  }

  @Test fun dayDifferencesUseCalendarDatesWithoutTrustingLinksOrUnverifiedTurns(){
    val t=turn().put("completed",true).put("text","Feb. 28, 2020 <https://source.dev/2021-09-09>\n2020 年 3 月 1 日")
    t.getJSONArray("activity").getJSONObject(1).put("state","done")
    fun prompt(question:String,id:String="owner")=
      RecentDialogue.capture(JSONArray().put(t),"owner")?.calendarContext(id,question).orEmpty()
    val delta=prompt("两者相隔几天？")
    assertTrue(delta,"2020-02-28 ↔ 2020-03-01 = 2 天" in delta)
    assertFalse("2021" in delta || "source.dev" in delta)
    assertTrue("2020-03-01 ↔ 2021-01-01 = 306 天" in prompt("哪个距离 2021 年年初更近？"))
    assertTrue("2020-02-28 ↔ 2020-02-29 = 1 天" in prompt("Which is closer to Feb 29, 2020?"))
    assertEquals("",prompt("相隔几天？","someone else"))
    assertEquals("",prompt("请译成中文"))
    assertEquals("",prompt("离 2021-02-29 哪个更近？"))
    t.put("completed",false)
    assertEquals("",prompt("两者相隔几天？"))
  }
}
