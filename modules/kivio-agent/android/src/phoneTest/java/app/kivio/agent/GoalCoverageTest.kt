package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoalCoverageTest {
  private val goal="请查 Alpha 和 Beta 的版本号、发布日期和更新内容"
  private val a=PublicHit("Alpha","https://alpha.dev/release",body="Alpha 1.0 发布于 2026-12-20。修复启动闪退。")
  private val b=PublicHit("Beta","https://beta.dev/release","Beta 2.0")
  private fun page(hit:PublicHit)=PublicPage("网页",hit.label,listOf(hit),selectedByModel=true)
  private val pages=listOf(page(a),page(b))

  @Test fun aScopedVersionQueryRequiresTheUsersProductAndTheCorrectBodySection(){
    val goal="从 Atlas 官网核实 4.5.6 正式版的发布日期"
    val term="site:atlas.dev 4.5.6 正式版发布日期"
    val hit=PublicHit("Atlas","https://atlas.dev/release",body="Atlas 4.5.6 Release date: May 4, 2025. This is the final release.")
    val page=PublicPage("网页",term,listOf(hit),selectedByModel=true,requiredSite="atlas.dev")
    assertEquals("atlas 4.5.6",ReleaseTargets.evidenceTerm(term,"atlas.dev",goal))
    assertTrue(GoalCoverage.public(goal,listOf(page)).complete)
    assertEquals(0,GoalCoverage.public(goal,listOf(page.copy(hits=listOf(hit.copy(body=hit.body.replace("Atlas","Beta")))))).confirmed)
    assertEquals(0,GoalCoverage.public(goal,listOf(page.copy(hits=listOf(hit.copy(body=hit.body.replace("final","preview")))))).confirmed)
    assertEquals(0,GoalCoverage.public(goal,listOf(page.copy(hits=listOf(hit.copy(body=hit.body.replace("the final","not a final")))))).confirmed)
    assertEquals(term,ReleaseTargets.evidenceTerm(term,"atlas.dev",goal.replace("Atlas","Beta")))
    assertEquals(term,ReleaseTargets.evidenceTerm(term,"atlas.dev",goal.replace("4.5.6","5.0.0")))
  }

  @Test fun sharedClaimsNeedMatchingIndependentBodiesAndDoNotShareReleaseNotes(){
    val full=b.copy(body="Beta 1.0 发布于 2026-12-20。新增离线模式。")
    val notes="\nAlpha 修复启动闪退。\nBeta 新增离线模式。"
    fun score(line:String,second:PublicHit=full,tail:String=notes):Int{
      val list=listOf(page(a),page(second))
      return GoalCoverage.public(goal,list).delivered(list,line+tail).confirmed
    }
    val joint="Alpha 与 Beta 均为 1.0，均发布于 2026-12-20。"
    assertEquals(6,score(joint))
    assertEquals(6,score("Both Alpha and Beta released version 1.0 on 2026-12-20."))
    assertEquals(4,score(joint,tail="修复启动闪退。新增离线模式。"))
    assertEquals(2,score("Alpha 和 Beta 并非均为 1.0，发布日期未核实。"))
    assertEquals(2,score("Alpha 是 1.0，Beta 尚未确认。"))
    assertEquals(2,score("Alpha 与 Beta 均为 1.0 或 2.0。"))
    assertEquals(2,score(joint,full.copy(body=full.body.replace("1.0","2.0"))))
    assertEquals(1,score(joint,b))
  }

  @Test fun originalFieldsAreIndependentOfRetrievalAndBoundToTheirObjects(){
    val evidence=GoalEvidence(goal).also{it.add(page(a));it.add(page(b))}
    val checks=evidence.coverage()
    assertEquals(6,checks.checks.size)
    assertEquals(3,checks.confirmed)
    assertFalse(checks.complete)
    assertEquals(listOf(1,1,1),checks.missing.map{it.index})
    assertEquals(listOf(GoalCoverage.Level.SNIPPET,GoalCoverage.Level.MISSING,GoalCoverage.Level.MISSING),checks.missing.map{it.level})
    assertTrue(checks.checks.take(3).all{it.urls==setOf(a.url)})
    val text=evidence.answer("Alpha 1.0, Beta 2.0",false)
    assertEquals("Alpha 1.0, Beta 2.0（仅据搜索摘要）",text)
    assertEquals(text,evidence.answer(text,false))
    assertTrue("Beta" in evidence.missing())
    assertTrue(GoalEvidence.snippetAnswer("摘要格式：Beta 2.0",false).startsWith("依据搜索摘要"))
    assertEquals("据搜索摘要，Beta 2.0",GoalEvidence.snippetAnswer("据搜索摘要，Beta 2.0",false))
    val receipt=TaskSources.collect(evidence)
    assertFalse(receipt.verified)
    assertEquals(1,receipt.count)
    val replay=TaskSources.restore(receipt.attach(JSONObject()))
    assertTrue("发布日期" in replay.report("设备已核对",false))
    assertTrue("changes" in replay.report("Device checked",true))
    assertEquals(listOf(1),GoalCoverage.device(2,setOf(0)).missing.map{it.index})
  }

  @Test fun twoGoodBodiesRequireTwoDatesAndCannotBorrowAField(){
    val full=b.copy(body="Beta 2.0 发布于 2026-12-21。新增离线模式。")
    assertTrue(GoalCoverage.public(goal,listOf(page(a),page(full))).complete)
    val both=listOf(page(a),page(full))
    val ready=GoalCoverage.public(goal,both)
    assertTrue(ready.delivered(both,a.body+"\n"+full.body).complete)
    assertEquals(3,ready.delivered(both,a.body).confirmed)
    assertFalse(ready.delivered(both,a.body+"\nBeta 2.0").complete)
    assertEquals(5,ready.delivered(both,a.body+"\n"+full.body.replace("2.0","3.0")).confirmed)
    val noDate=full.copy(body="Beta 2.0 更新于 2026-12-21。新增离线模式。")
    val gap=GoalCoverage.public(goal,listOf(page(a),page(noDate)))
    assertEquals(5,gap.confirmed)
    assertEquals(GoalCoverage.Field.DATE,gap.missing.single().field)
    assertFalse(GoalCoverage.public(goal,listOf(page(a).copy(hits=listOf(full)))).complete)
    assertEquals(0,GoalCoverage.public(goal,listOf(page(a).copy(requestBlocked=true))).confirmed)
    assertEquals(0,GoalCoverage.public("只准官网。"+goal,listOf(page(a))).confirmed)
    assertEquals(0,GoalCoverage.public("Windows 稳定版。"+goal,listOf(page(a))).confirmed)
    val other=a.copy(body="Alpha 1.1 发布于 2026-12-21。修复加载错误。",url=a.url+"s")
    assertTrue(GoalCoverage.public(goal,listOf(page(a).copy(hits=listOf(a,other)))).missing.any{it.level==GoalCoverage.Level.CONFLICT})
  }

  @Test fun aProviderTagCannotBeQuotedAsAPublishedName(){
    val link="https://publisher.dev/source"
    fun cite(title:String,quote:String):String{
      val page=PublicPage("网页","Atlas",listOf(PublicHit(title,link,"Exa 摘要 · Atlas profile")))
      val line="原文“$quote”"
      return ClaimSources(listOf(page),false).citation(line,line.length,link)
    }
    assertFalse(link in cite("Parallel · Atlas","Parallel"))
    assertFalse(link in cite("Exa · Atlas","Exa 摘要"))
    assertTrue(link in cite("Exa · Parallel · Atlas","Parallel"))
  }

  @Test fun answersUseOnlyTheCorrectLiveReceiptAndLeaveExampleCodeAlone(){
    val trace=RunTrace().apply{pages.forEach{page(it)}}
    val req=JSONObject().put("context",JSONObject().put("observations",true)
      .put("document",pages.joinToString("\n"){it.render(3000)}))
    val table=SourceCitations.prepare(req,trace.snapshot(),pages)
    assertEquals(listOf(a.url,b.url),table)
    fun render(raw:String):String{
      val claims=ClaimSources(pages,false)
      return SourceCitations.resolve(raw,table,false,claims)
    }
    assertEquals("Beta 2.0 （引用未核实）",render("Beta 2.0 [[S1]]"))
    assertEquals("Beta 2.0 （引用未核实）",render("Beta 2.0 [[S1]][[S1]]"))
    assertEquals("Beta 2.0 （引用未核实）。Beta 2.0 （引用未核实）",
      render("Beta 2.0 [[S1]]。Beta 2.0 [[S1]]"))
    assertEquals("Beta 2.0 （引用未核实）<${b.url}>",render("Beta 2.0 [[S1]][[S2]]"))
    assertFalse(a.url in render("Beta 1.0 [[S1]]"))
    assertFalse(a.url in render("Alpha 2.0 [[S1]]"))
    assertFalse(a.url in render("Alpha 2026-12-21 [[S1]]"))
    assertFalse(a.url in render("Alpha 原文“修复蓝牙连接”[[S1]]"))
    val merged=ClaimSources(listOf(PublicPage("网页","Alpha Beta",listOf(a,b))),false)
    assertFalse(a.url in SourceCitations.resolve("Beta 1.0 [[S1]]",table,false,merged))
    val unknown=ClaimSources(pages,false)
    assertEquals("",SourceCitations.resolve("[[S99]]",table,false,unknown))
    assertTrue(unknown.rejected)
    assertTrue(a.url in render("Alpha 1.0 [[S1]]"))
    assertTrue(b.url in render("Beta 2.0 [[S2]]"))
    assertEquals("Alpha 1.0<${a.url}>, Beta 2.0<${b.url}>",render("Alpha 1.0[[S1]], Beta 2.0[[S2]]"))
    assertEquals("Beta 2.0 ",SourceCitations.resolve("Beta 2.0 [[S1]]",table))
    assertEquals("Beta  \u0060[[S2]]\u0060",render("Beta [[S20]] \u0060[[S2]]\u0060"))
    assertEquals("Beta ",SourceCitations.resolve("Beta [[S1]]",emptyList()))
    val cut=page(a.copy(sourceTruncated=true))
    assertTrue("已截断" in cut.render(3000))
    val turn=JSONObject().put("activity",RunTrace().apply{page(cut)}.snapshot())
    SourceCitations.attach(turn)
    assertTrue(turn.getJSONArray("citations").getJSONObject(0).getBoolean("truncated"))
  }

  @Test fun aDisclosedGapIsStillIncompleteButDoesNotNeedASecondDisclaimer(){
    val e=GoalEvidence(goal).also{it.add(page(a));it.add(page(b))}
    val raw="Alpha：版本 1.0；发布日期 2026-12-20；更新内容：修复启动闪退。\n\n"+
      "Beta：版本 2.0<${b.url}>（仅搜索摘要）；发布日期：未核实；更新内容：未核实。"
    val text=e.answer(raw,false)
    assertEquals(raw,text)
    val missing=e.coverage().delivered(pages,text)
    assertEquals(3,missing.confirmed)
    assertFalse(missing.complete)
    assertEquals(3,missing.missing.size)
    assertEquals("",missing.gaps(pages,false))
  }
}
