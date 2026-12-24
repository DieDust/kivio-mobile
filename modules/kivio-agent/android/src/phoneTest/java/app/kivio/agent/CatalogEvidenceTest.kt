package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogEvidenceTest {
  private val term="Aurora 最新版本 官方发布"
  private val source="https://docs.aurora.dev/changelog/native"
  private val manifest="""cask "aurora" do
  version "3.2.14.2"
  name "Aurora"
  desc "AI web browser"
  homepage "https://aurora.dev/"
end"""
  private val hit=checkNotNull(PublicDocument.cask("aurora",manifest))
  private val page=PublicPage("网页",term,listOf(hit,
    PublicHit("Changelog",source,"Aurora browser changelog 9.8.7")),
    "仅核实 macOS 分发渠道的版本，尚未核实官方发布")
  private val query=PublicLookup.Query("网页",term,true,PublicLookup.PostAccess.REQUIRED_X)

  @Test fun aPartialCatalogSurvivesTheEntireHandoffAndLinksTheFactBeforeAnyStatus(){
    val supplement=PostSupplement.missing(term,"已读 2 条公开原帖，未核实到所查产品的版本号").page
    val evidence=GoalEvidence().apply{add(page);add(supplement)}
    val task=TaskSources.collect(evidence,versionOnly=true)
    val restored=TaskSources.restore(JSONObject(task.attach(JSONObject()).toString()))
    val text=restored.report("应用内未确认提交。",false)
    assertTrue(text,text.startsWith("Aurora") && text.indexOf("3.2.14.2")<text.indexOf("未"))
    assertTrue(text,"Homebrew" in text && "macOS" in text && "官方" in text)
    assertTrue(text,"已读 2 条" in text && "9.8.7" !in text && "当前版本" !in text)
    assertFalse(restored.verified)
    assertEquals(0,restored.count)
    val trace=RunTrace().apply{page(page,listOf(term));page(supplement)}
    val turn=JSONObject().put("activity",trace.snapshot()).put("text",text)
    SourceCitations.attach(turn)
    val refs=turn.getJSONArray("citations")
    assertEquals(hit.url,refs.getJSONObject(0).getString("url"))
    assertEquals("body",refs.getJSONObject(0).getString("kind"))
    assertEquals("snippet",refs.getJSONObject(1).getString("kind"))
    assertTrue(SourceCitations.shortcuts(turn).getValue(hit.url).startsWith("[1]"))
    assertEquals("pending",restored.steps(JSONArray(),false).getJSONObject(0).getString("state"))
    assertTrue(restored.report("",true).startsWith("Homebrew lists Aurora"))
  }

  @Test fun aSingleSourceKeepsScopeWithoutAnotherRoundTripToTheModel(){
    for(record in listOf(page,page.copy(unavailable=""))){
      val response=HostedSearchReply(record,false).resolve({true}){error("No model summary necessary")}
      assertEquals(record.verified,response.getBoolean("completed"))
      val answer=response.getString("text")
      assertTrue(answer,"3.2.14.2" in answer && "9.8.7" !in answer && hit.url in answer)
      assertEquals(!record.verified,answer.contains("尚未"))
      assertFalse(answer.contains("未核实 · "))
    }
  }

  @Test fun searchHintsAreNumbersFromCorroboratedSameProductRecordsOnly(){
    val clue=checkNotNull(PostSupplement.Hint.from(query,listOf(page)))
    assertEquals("site:x.com aurora \"3.2.14.2\"",clue.search)
    for(fake in listOf(page.copy(term="Other latest version"),
        page.copy(hits=listOf(hit.copy(body="Aurora 3.2.14.2"))),
        page.copy(hits=listOf(hit.copy(currentVersion="0.1"))),
        page.copy(hits=listOf(hit.copy(url=source))),page.copy(hits=page.hits.drop(1)),
        page.copy(hits=page.hits+hit.copy(currentVersion="1.2.3",body="version 1.2.3")))){
      assertNull(CatalogEvidence.from(fake))
      assertNull(PostSupplement.Hint.from(query,listOf(fake)))
    }
    assertNull(PostSupplement.Hint.from(query.copy(text="Other latest version"),listOf(page)))
  }

  @Test fun checkedChangelogHeadingOutranksDependencyButDoesNotBecomeGlobalLatest(){
    val entry=PublicDocument.targets(term,listOf(PublicHit("Aurora",source)),true).single()
    val raw="""<main><h1>Aurora Browser</h1><p>Changelog for Aurora Browser</p>
      <h2>v3.1.233.4</h2><p>Reduced memory for Aurora. Updated engine to 120.0.456.</p>
      <h2>v3.1.230.2</h2><p>Earlier graphics fixes.</p><h2>v2.0.1.5</h2><p>Old build.</p></main>"""
    val checked=checkNotNull(PublicDocument.read(entry,raw,term,true)).hit
    val index=PublicPage("网页",term,listOf(checked))
    assertNull(checked.currentVersion)
    assertEquals(setOf("3.1.233.4"),ResearchReview.versions(index))
    val text=TaskSources.collect(GoalEvidence().apply{add(index)},versionOnly=true).report("",false)
    assertTrue(text,"更新日志" in text && "3.1.233.4" in text && source in text)
    assertTrue("当前版本" !in text && "120.0.456" !in text)
    assertEquals("3.1.233.4",PostSupplement.Hint.from(query,listOf(index))?.version)
    assertNull(CatalogEvidence.from(index.copy(hits=listOf(checked.copy(listedVersion="120.0.456")))))
  }

  @Test fun laterWeakReadsCannotDiscardARealChannelVersionWhenTheOfficialPageIsMissing(){
    val q=query.copy(posts=PublicLookup.PostAccess.DENIED,catalog=PublicLookup.Catalog.OFFICIAL)
    val calls=mutableListOf<JSONObject>()
    val engine=object:TaskResearch.Engine {
      override fun search(queries:List<PublicLookup.Query>)=queries.map{PublicPage(it.source,it.text,
        listOf(PublicHit("Aurora release",source,body="Aurora has a range of features.")),"原文未列明版本号")}
      override fun review(input:String):String {
        calls.add(JSONObject(input))
        return if(calls.size==1)"""{"retry":true,"query":"Aurora release notes"}""" else "{}"
      }
      override fun cancel()=Unit
    }
    val resolved=TaskResearch.recover(q,page,true,engine,4000)
    assertEquals(page,resolved)
    assertEquals(2,calls.size)
    assertTrue(calls.first().getBoolean("requiresPublisher"))
    assertEquals("MACOS",calls.first().getString("verifiedScope"))
    assertEquals("3.2.14.2",calls.first().getString("knownVersion"))
    assertTrue(calls.last().getString("lead").contains("3.2.14.2"))
  }
}
