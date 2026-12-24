package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** New wording, synthetic subjects, no real accounts or network calls. */
class ResearchRelevanceTest {
  @Test fun askingForUpdatesWithoutAVersionStillNeedsPublicationContext(){
    for(goal in listOf("上网搜和用X搜 Mira 的更新","在 X 和网上查 Mira 浏览器更新，只用英文回答",
      "Look up Mira updates on X and the web. Reply in English only.","Find updates for Mira browser.")){
      val brief=ResearchBrief.forRequest(goal)
      assertFalse(goal,brief.version)
      assertTrue(goal,brief.changes)
      val q=PublicSearch.query(GoalStep("search","网页","Mira 更新"),goal,false)
      assertTrue(goal,q.latest)
      assertEquals(PublicLookup.Catalog.EXCLUDED,q.catalog)
      val hit=PublicHit("Mira project","https://github.com/mira-browser/mira","Mira browser repository")
      assertEquals("mira-browser/mira",PublicDocument.targets(q.text,listOf(hit),q.latest).single().repository)
    }
    for(goal in listOf("上个月 Mira 的更新","Mira updates last year","我安装的 Mira 有更新吗"))
      assertFalse(goal,PublicWeb.requiresCurrent(goal))
    assertFalse(ReleaseEvidence.wantsChanges("帮我查一下 Mira 更新到什么版本了"))
    assertFalse(ReleaseEvidence.wantsChanges("Please update my calendar"))
  }

  @Test fun aVersionAndTheChangesAreSeparateRequirements(){
    for(prompt in listOf("请查水滴浏览器最新版本和更新内容","这个软件最新版本及其改动",
        "查清楚最新版，并告诉我更新了什么","Find the latest version of River. Include what's changed.",
        "Search the web and X for the current version and release notes.")){
      val brief=ResearchBrief.forRequest(prompt)
      assertTrue(prompt,brief.version)
      assertTrue(prompt,brief.changes)
    }
    for(prompt in listOf("最新版本更新了什么","不用版本号，只看更新日志",
      "What changed in the latest version?","Check the latest version release notes"))
      assertFalse(prompt,ReleaseEvidence.needsVersion(prompt))
  }

  @Test fun anExplicitWebSearchAndAnAppStillNeedBothIfTheFirstPlanDropsOne(){
    for(request in listOf("帮我用网页搜索和 X 分别查一下 River 浏览器最新版本和更新内容。",
        "请用网络搜索和微博查 River 最新版本","在互联网和 X 上搜 River 的更新信息",
        "Use web search and X to check River updates")){
      val scope=PublicSearch.parallel(request)
      assertNotNull(request,scope)
      val app=GoalStep("phone",if(request.contains("微博"))"微博" else "X","inspect","River updates")
      val web=GoalStep("search","网页","River browser latest version")
      val result=GoalPlan.decide("a","a",{false},{false},scope){_,repair->
        if(repair==null)app.json().toString() else web.json().toString()
      }
      assertEquals(listOf(web,app),result.steps)
      val query=TaskResearch.queries(result,request).single()
      if(!request.contains("微博"))assertTrue(request,query.allowBackup)
      assertEquals(PublicLookup.PostAccess.DENIED,query.posts)
      assertNull(PublicSearch.missing(result,request,false))
    }
    for(request in listOf("不要在互联网和 X 上查","网页搜索或 X 任选","用 X 查网页搜索有什么变化",
      "用网页搜索查 X 的新功能","在网页搜索里找一下 X 型号","Look up X in a web search"))
      assertNull(request,PublicSearch.parallel(request))
  }

  @Test fun contractionsDoNotTurnOffAuthorizedPublicFollowUps(){
    val prompt="Search the web and X for the latest version of River browser. Include what's changed."
    val term="River browser latest version release notes what's changed"
    val q=PublicSearch.query(GoalStep("search","网页",term),prompt,false)
    assertTrue(q.allowBackup)
    assertTrue(q.copy(text="River browser changelog").allowBackup)
    assertFalse(q.copy(text="River browser changelog What's SomebodyElse").allowBackup)
    assertFalse(q.copy(text="River 'internal'").allowBackup)
    assertFalse(q.copy(text="River browser what's my email").allowBackup)
  }

  @Test fun aCommonPrefixCannotTurnAnUnrelatedResultIntoTheBestAnswer(){
    val term="南方自然博物馆 开馆时间 官方"
    val wrong=PublicHit("南方风景","https://travel.org/park","南方地区的自然风光。")
    val right=PublicHit("自然博物馆参观","https://museum.org/hours","本馆开馆时间是上午九点。")
    assertEquals(listOf(right),PublicDocument.targets(term,listOf(wrong,right)).map{it.hit})
    val page=PublicPage("网页",term,listOf(wrong))
    val reported=TaskSources.collect(GoalEvidence().apply{add(page)})
    assertFalse(reported.verified)
    assertFalse(reported.report("",false).contains(wrong.snippet))
    val text=TaskSources.collect(GoalEvidence().apply{add(page.copy(hits=listOf(wrong,right)))}).report("",false)
    assertTrue(text,text.contains(right.snippet))
    assertFalse(text.contains(wrong.url))
  }

  @Test fun aShorterFollowUpMustHaveMoreThanAnIsolatedCharacterInCommon(){
    val term="山馆 开放时间 暑期 延长 闭馆"
    val wrong=PublicHit("山（汉字）","https://lexicon.org/word","山字的来源和含义。")
    val valid=PublicHit("山馆参观指南","https://museum.org/summer","山馆的暑期开放时间延长至下午六点。")
    assertEquals(listOf(valid),PublicDocument.targets(term,listOf(wrong,valid)).map{it.hit})
    val reported=TaskSources.collect(GoalEvidence().apply{add(PublicPage("网页",term,listOf(wrong)))})
    assertFalse(reported.report("",false).contains(wrong.snippet))
    assertTrue(PublicDocument.matchesSubject("夏天 清凉活动","清凉活动报名须知"))
  }

  @Test fun commonReleaseModifiersMayRefineAQueryWithoutAddingAnUnrelatedProduct(){
    val query=PublicLookup.Query("网页","River browser latest version release notes",true)
    val page=PublicPage("网页",query.text,unavailable=PublicLookup.Failure.DOCUMENT_DNS_BLOCKED.description)
    val retry="""{"retry":true,"query":"River browser changelog latest update improvements"}"""
    assertNotNull(ResearchReview.refine(query,page,retry))
    assertNull(ResearchReview.refine(query,page,retry.replace("improvements","SomebodyElse")))
    assertNull(ResearchReview.refine(query,page,retry.replace("River","Other")))
    assertNull(ResearchReview.refine(query,page.copy(unavailable=PublicLookup.Failure.CHALLENGE.description),retry))
  }

  @Test fun aReleaseHistoryQueryCanRefineTheSourceWithoutChangingTheProduct(){
    val prompt="Find the latest version of Mira browser with changes. Search the web and X."
    val original=PublicSearch.query(GoalStep("search","网页","Mira browser latest version changes"),prompt,false)
    val q=original.copy(text="Mira browser changelog version")
    val page=PublicPage("网页",q.text,unavailable=PublicLookup.Failure.DOCUMENT_DNS_BLOCKED.description)
    fun retry(term:String)=ResearchReview.refine(q,page,"""{"retry":true,"query":"$term"}""")
    val term="Mira Browser release history latest update features"
    for(phrase in listOf("release history","VERSION HISTORY","update history")){
      val text=term.replace("release history",phrase)
      val next=checkNotNull(retry(text))
      assertTrue(next.latest && next.allowBackup)
      assertEquals(text,next.text)
    }
    assertNull(PublicWeb.Topic("Mira browser release history").catalogToken())
    for(text in listOf("Mira browser history","Mira release history AnotherVendor","Mira my version history")){
      assertNull(text,retry(text))
      assertFalse(text,q.copy(text=text).allowBackup)
    }
  }

  @Test fun displayExcerptsEndAtASentenceWithoutAlteringVersionNumbers(){
    val raw="# River ## v3.2.1 Copy Anchor Link ### Improvements - Restoring tabs is now much faster. - "+
      "Opening a page preserves the previous selection. ".repeat(5)
    val shown=ResearchReview.excerpt(raw,100)
    assertTrue(shown,shown.contains("3.2.1") && shown.endsWith("faster."))
    assertFalse("#" in shown || "Anchor" in shown)
    assertTrue(ResearchReview.excerpt("## Features - "+("界".repeat(99)),42).endsWith("…"))
    assertEquals("",ResearchReview.excerpt("Private token abc",120))
  }

  @Test fun doNotPresentAReleasePreviewAsTheConfirmedCurrentVersion(){
    val url="https://docs.river.dev/changelog/native"
    val term="River browser latest version and release notes"
    val sample=PublicHit("River Browser release notes",url,"River browser v3.2.1 now opens pages faster and supports tab groups.")
    val page=PublicPage("网页",term,listOf(sample),PublicLookup.Failure.DOCUMENT_DNS_BLOCKED.description)
    val sources=TaskSources.collect(GoalEvidence().apply{add(page)})
    assertFalse(sources.verified)
    val english=sources.report("",true)
    val zh=sources.report("",false)
    assertTrue(english,english.contains("snippet",true) && english.contains("tab groups") && english.contains(url))
    assertFalse(english.contains("非公网"))
    assertTrue(zh,zh.contains("摘要") && zh.contains("tab groups") && zh.contains(url))
    assertNull(CatalogEvidence.from(page))
    assertTrue(ResearchReview.versions(page).isEmpty())
    assertFalse(zh.contains("当前版本 3.2.1"))
    assertFalse(english.contains("Current version 3.2.1"))
  }
}
