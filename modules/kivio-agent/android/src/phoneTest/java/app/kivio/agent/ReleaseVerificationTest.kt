package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReleaseVerificationTest {
  private val goal="请只查 Python 3.13.0 的发布日期"
  private val query="Python 3.13.0 release date"
  private val date="2024-10-07"
  private fun page(term:String,text:String,url:String="https://example.org/release")=
    PublicPage("网页",term,listOf(PublicHit(term,url,body=text)),selectedByModel=true)
  private fun check(text:String,request:String=goal)=
    GoalCoverage.public(request,listOf(page(query,text))).checks.single()
  private val notice="Python 3.13.0 Note: Python 3.13.0 has been superseded by "+
    "[Python 3.13.18](https://example.org/31318/) . **Release date:** Oct. 7, 2024 "+
    "This is the stable release of Python 3.13.0 compared to Python 3.12."
  private fun cited(p:PublicPage,claim:String):Boolean{
    val verifier=ClaimSources(listOf(p),false)
    val url=p.hits.first().url
    val text=SourceCitations.resolve("$claim [[S1]]",listOf(url),false,verifier)
    assertEquals(!verifier.rejected,url in text)
    return !verifier.rejected
  }

  @Test fun replacementAndComparisonVersionsDoNotOwnTheReleaseDate(){
    for(body in listOf(notice,notice.replace("[Python 3.13.18](https://example.org/31318/) .","Python 3.13.18."),
      "Python 3.13.0 superseded by 3.13.18. Release date: 2024-10-07",
      "Python 3.13.0 发布于 2024年10月7日。Python 3.13.18 发布于 2026年10月7日。")){
      val result=check(body)
      assertEquals(body,GoalCoverage.Level.BODY,result.level)
      assertEquals(date,result.value)
    }
    val p=page(query,notice)
    val ready=GoalCoverage.public(goal,listOf(p))
    for(answer in listOf("Python 3.13.0 发布于 2024年10月7日。","Python 3.13.0 released on Oct. 7, 2024.")){
      assertTrue(answer,ready.delivered(listOf(p),answer).complete)
      assertTrue(answer,cited(p,answer))
    }
    for(answer in listOf("Python 3.13.18 发布于 $date","Python 3.13.0 released on Oct. 8, 2024",
        "Python 3.13.0 发布于 2024-02-31","Python 3.13.0 未于 $date 发布")){
      assertFalse(answer,ready.delivered(listOf(p),answer).complete)
      assertFalse(answer,cited(p,answer))
    }
    assertNotEquals(GoalCoverage.Level.BODY,check(notice,"请查 Python 3.13.18 的发布日期").level)
  }

  @Test fun twoExplicitReleasesShareAProductButNotTheirDates(){
    val goal="请核实 Orbit 4.2.0 和 4.3.0 两个正式版的发布日期，各给版本和日期"
    fun release(v:String,day:String)=page("site:orbit.dev Orbit $v release date",
      "Orbit $v has been superseded by Orbit 4.4.0. Release date: $day. This is the stable release of Orbit $v. Orbit 4.1.0 was released on 2025-01-01.",
      "https://orbit.dev/$v")
    val latest=release("4.3.0","May 11, 2025")
    val previous=release("4.2.0","Apr. 10, 2025")
    val pages=listOf(latest,previous)
    val coverage=GoalCoverage.public(goal,pages)
    assertEquals(4,coverage.confirmed)
    assertTrue(coverage.delivered(pages,"Orbit 4.2.0：2025 年 4 月 10 日\nOrbit 4.3.0：2025 年 5 月 11 日").complete)
    assertTrue(coverage.delivered(pages,"4.2.0 2025-04-10\n4.3.0 2025-05-11").complete)
    val dates="Orbit 4.2.0 2025-04-10\nOrbit 4.3.0 2025-05-11"
    assertTrue(coverage.delivered(pages,dates+"\n来源说明包含 4.2.0 和 4.3.0。").complete)
    assertTrue(coverage.delivered(pages,dates+"\n该版本现已由 4.4.0 取代。").complete)
    assertFalse(coverage.delivered(pages,dates+"\n4.3.0 2025-05-13").complete)
    assertFalse(coverage.delivered(pages,"4.2.0 2025-04-10\n4.3.0\n4.4.0\n2025-05-11").complete)
    val incomplete=listOf(latest,previous.copy(hits=emptyList()))
    val partial=GoalCoverage.public(goal,incomplete).delivered(incomplete,
      "Orbit 4.2.0 尚未核实\nOrbit 4.3.0 2025-05-11\n其中 4.2.0 和 4.3.0 来自不同来源。")
    assertTrue(partial.forPage(0).complete)
    assertFalse(partial.forPage(1).complete)
    assertFalse(coverage.delivered(pages,"Orbit 4.2.0 2025-05-11\nOrbit 4.3.0 2025-04-10").complete)
    assertFalse(coverage.delivered(pages,"Orbit 4.2.0 2025-04-10").complete)
    val bad=latest.copy(hits=latest.hits+release("4.3.0","May 12, 2025").hits.single().copy(url="https://orbit.dev/other"))
    val conflict=GoalCoverage.public(goal,listOf(bad,previous))
    assertTrue(conflict.forPage(1).complete)
    assertEquals(GoalCoverage.Level.CONFLICT,conflict.missing.single().level)
    val other=latest.copy(hits=previous.hits)
    assertFalse(GoalCoverage.public(goal,listOf(other,previous)).complete)
    assertFalse(GoalCoverage.public(goal,listOf(previous,previous)).complete)
  }

  @Test fun aFootnoteAboutAnotherKeyCannotInvalidateACompletedRowOrCompleteTheMissingOne(){
    val goal="核对 Orbit 5.1.0 和 6.0.0 两个正式版的发布日期"
    val found=page("Orbit 5.1.0","Orbit 5.1.0 was released on April 1, 2024. This is the stable release of Orbit 5.1.0.")
    val missing=found.copy(term="Orbit 6.0.0",hits=emptyList())
    val table="| Orbit 5.1.0 | 2024-04-01 |\n| Orbit 6.0.0 | 未核实 |"
    for(pages in listOf(listOf(found,missing),listOf(missing,found))){
      val coverage=GoalCoverage.public(goal,pages)
      val known=pages.indexOf(found)
      val other=pages.indexOf(missing)
      assertTrue(coverage.forPage(known).complete)
      val note="已读原文 Orbit v5.1.0 发布于 2024-04-01；另一份没有 6.0.0 的对应记录。"
      val checked=coverage.delivered(pages,table+"\n"+note)
      assertTrue(checked.forPage(known).complete)
      assertFalse(checked.forPage(other).complete)
      assertFalse(checked.gaps(pages,false).contains("5.1.0"))
      assertFalse(coverage.delivered(pages,table+"\nOrbit 5.1.0 2024-04-02").forPage(known).complete)
      assertFalse(coverage.delivered(pages,"Orbit 5.1.0\n未核对到 6.0.0\n2024-04-01").forPage(known).complete)
    }
  }

  @Test fun strictCalendarUsesOnlyActualReleaseLabels(){
    for(day in listOf("2024/10/7","2024.10.07","2024-10-7","October 7, 2024","Oct 7, 2024","7 Oct. 2024"))
      assertEquals(day,date,check("Python 3.13.0 Release date: $day").value)
    assertEquals("2024-02-29",check("Python 3.13.0 Release date: Feb. 29, 2024").value)
    for(day in listOf("2024-02-31","2024-00-03","2023-02-29","Feb. 29, 2023","2024-01-123","2024-13-01"))
      assertEquals(day,GoalCoverage.Level.MISSING,check("Python 3.13.0 Release date: $day").level)
    for(text in listOf("Last updated: $date","Planned release date: $date","NOT released on $date",
      "estimated release date: $date","预计发布于 $date","暂未发布于 $date","Python 3.13.18 Release date: $date"))
      assertNotEquals(text,GoalCoverage.Level.BODY,check("Python 3.13.0 $text").level)
    for(body in listOf("Python 3.13.18 Release date: $date","Example 3.13.0 Release date: $date",
        "Python 3.13.0rc3 Release date: $date","Python 3.13.0 superseded by Python 3.13.18 released on $date",
        "Python 3.13.0 Other 1.5 Release date: $date"))
      assertNotEquals(body,GoalCoverage.Level.BODY,check(body).level)
    assertEquals(GoalCoverage.Level.CONFLICT,check("Python 3.13.0 Release date: $date Release date: 2024-10-20").level)
    val en=page(query,"Python 3.13.0 Release date: October 7, 2024")
    val iso=PublicHit(query,"https://example.org/2",body="Python 3.13.0 发布于 2024-10-7")
    assertTrue(GoalCoverage.public(goal,listOf(en.copy(hits=en.hits+iso))).complete)
    assertEquals(GoalCoverage.Level.CONFLICT,GoalCoverage.public(goal,listOf(en.copy(
      hits=en.hits+iso.copy(body="Python 3.13.0 发布于 2024-10-8")))).checks.single().level)
    assertFalse(cited(page(query,"Python 3.13.0 Last updated: $date"),"Python 3.13.0 发布于 $date"))
    assertFalse(cited(page(query,"Example 3.13.0 Release date: $date"),"Python 3.13.0 发布于 $date"))
    assertFalse(GoalCoverage.public(goal,listOf(en)).delivered(listOf(en),"Python 3.13.0 更新于 $date").complete)
    assertEquals(GoalCoverage.Level.SNIPPET,GoalCoverage.public(goal,listOf(en.copy(hits=listOf(
      en.hits.first().copy(body="",snippet=notice))))).checks.single().level)
  }

  private val both="请查 Alpha 和 Beta 的版本号、发布日期和更新内容"
  private val a=page("Alpha","Alpha 1.0 发布于 2026-12-20。新增夜间模式。当前版本不支持离线导出。")
  private val b=page("Beta","Beta 2.0 发布于 2026-12-21。修复菜单闪退。","https://example.org/b")
  @Test fun missingProductsSurviveRetrievalAndDoNotInventExtraFields(){
    val ev=GoalEvidence(both).apply{add(a)}
    assertEquals(6,ev.coverage().checks.size)
    assertEquals(3,ev.coverage().confirmed)
    assertTrue("Beta" in ev.coverage().gaps(ev.pages(),false))
    assertFalse(TaskSources.collect(ev).verified)
    assertEquals(1,ev.pages().size)
    assertFalse(ev.render(5000).contains("Beta"))
    val asymmetric="查 Alpha 的版本号和发布日期，Beta 只要版本号"
    for(order in listOf(listOf(a,b),listOf(b,a))){
      val result=GoalCoverage.public(asymmetric,order)
      assertTrue(result.complete)
      assertEquals(3,result.confirmed)
      assertEquals(1,result.forPage(order.indexOf(b)).confirmed)
    }
    val only=page("Beta","Beta 2.0 已上线。")
    assertTrue(GoalCoverage.public(asymmetric,listOf(a,only)).complete)
    val swapped=a.copy(hits=listOf(a.hits.single().copy(body=b.hits.single().body)))
    assertEquals(0,GoalCoverage.public(both,listOf(swapped,b)).forPage(0).confirmed)
    assertEquals(5,GoalCoverage.public(both,listOf(a,b.copy(hits=listOf(b.hits.first().copy(
      body="Beta 2.0 发布于 2026-12-21。"))))).confirmed)
  }

  @Test fun citationsAndDeliveryMustPreserveTheFeatureAndItsPolarity(){
    for(claim in listOf("Alpha 1.0 新增夜间模式","Alpha 1.0 当前版本不支持离线导出"))assertTrue(claim,cited(a,claim))
    for(claim in listOf("Alpha 1.0 支持离线导出","Alpha 1.0 新增多人协同编辑","Alpha 1.0 不支持夜间模式"))
      assertFalse(claim,cited(a,claim))
    val restricted=page("Alpha","Alpha 1.0 仅企业版支持离线导出。计划新增语音输入。")
    assertTrue(cited(restricted,"Alpha 1.0 仅企业版支持离线导出"))
    assertFalse(cited(restricted,"Alpha 1.0 支持离线导出"))
    assertFalse(cited(restricted,"Alpha 1.0 新增语音输入"))
    assertFalse(cited(page("Alpha","Alpha 1.0 does not support offline export."),"Alpha 1.0 supports offline export"))
    assertFalse(cited(page("Alpha","当前版本不支持离线导出。"),"支持离线导出"))
    val pages=listOf(a,b)
    val ready=GoalCoverage.public(both,pages)
    val answer="Alpha 1.0 发布于 2026-12-20。新增夜间模式。\n"+b.hits.first().body
    assertTrue(ready.delivered(pages,answer).complete)
    for(fake in listOf("新增多人协同编辑","支持离线导出","新增夜间模式。新增多人协同编辑"))
      assertEquals(fake,5,ready.delivered(pages,answer.replace("新增夜间模式",fake)).confirmed)
  }

  @Test fun multiVersionSingleClauseRequiresEachVersionToMatchTheStatedDate(){
    val multi=page("Foo","Foo 1.0 released on 2025-01-01. Foo 2.0 released on 2026-02-02.")
    assertFalse(cited(multi,"Foo 1.0 and 2.0 were both released on 2026-02-02"))
    val scoped=page("Foo 2.0","Foo 1.0 released on 2025-01-01. Foo 2.0 released on 2026-02-02.")
    assertFalse(cited(scoped,"Foo 1.0 and 2.0 were both released on 2026-02-02"))
    val sameDay=page("Foo","Foo 1.0 released on 2026-02-02. Foo 2.0 released on 2026-02-02.")
    assertTrue(cited(sameDay,"Foo 1.0 and 2.0 were both released on 2026-02-02"))
  }
}
