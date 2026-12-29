package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PublicSearchTest {
  @Test fun namedSiteKeepsTheModelQuerySeparateFromDeviceAndResponseInstructions(){
    val device=GoalStep("phone","Calculator","inspect","读取菜单前两项")
    val lookup=GoalStep("search","网页","Python 86.42.0 release date","核对正式版发布日期",requiredSite="python.org")
    val prompt="请打开系统计算器，只读查看右上角更多菜单中前两项的英文原文，不做计算或修改。"+
      "同时只查 python.org 是否已公布 Python 86.42.0 正式版的发布日期。没有就留空，不用追问。"
    val query=TaskResearch.queries(GoalPlan(listOf(device,lookup)),prompt,true).single()
    assertTrue(query.siteAllowed() && query.canSwitchIndex && query.requireBody)
    assertFalse(query.allowService)
    assertEquals("site:python.org ${lookup.value}",query.text)
    assertEquals(lookup.value,query.publicWords)
    assertEquals(lookup.objective,query.objective)
    val good=PublicHit("Release","https://www.python.org/downloads/")
    val other=PublicHit("Release","https://python.org.outside.dev/downloads/")
    assertEquals(listOf(good),query.scoped(PublicPage(query.source,query.text,listOf(other,good))).hits)
  }

  @Test fun namedSiteCannotBeDroppedOrTransferredByAPlan(){
    val lookup=GoalStep("search","网页","Beacon museum hours","开馆时间",requiredSite="beacon.org")
    val prompt="只查BEACON.ORG的开放时间。无需补充说明，不用问我。"
    val query=PublicSearch.planned(lookup,prompt)
    assertTrue(query.siteAllowed() && query.canSwitchIndex)
    assertEquals(query,PublicSearch.planned(lookup.copy(requiredSite="",value="site:beacon.org Beacon museum hours"),prompt))
    for(site in listOf("","other.org","notbeacon.org","beacon.org.outside.dev")){
      assertFalse(site,PublicSearch.planned(lookup.copy(requiredSite=site),prompt).siteAllowed())
    }
    for(veto in listOf("不要联网。","禁止搜索。","不用这个网站。","排除 beacon.org。","只在应用内查。",
        "还有我的密码。","Do not search online.","Avoid this website.")){
      val denied=PublicSearch.planned(lookup,prompt+veto)
      assertFalse(veto,denied.siteAllowed() || denied.canSwitchIndex || denied.allowService)
    }
    assertFalse(PublicSearch.planned(lookup.copy(value="Beacon private messages"),prompt).siteAllowed())
    assertFalse(PublicSearch.planned(lookup,"查 https://beacon.org/news 的开放时间，不用追问。").canSwitchIndex)
    assertTrue(PublicSearch.planned(lookup.copy(requiredSite="nodejs.org",value="Nodejs release"),"查 Node.js 正式版").siteAllowed())
  }

  @Test fun publisherOfANamedProductDoesNotSelectAnIndex(){
    for(name in listOf("Google Cloud","Bing Maps")){
      val prompt="请查 $name 的更新公告"
      val step=GoalStep("search","网页","$name releases",prompt)
      assertTrue(PublicSearch.planned(step,prompt).canSwitchIndex)
      assertFalse(PublicSearch.planned(step,"请用 "+name.substringBefore(" ")+" 搜索").canSwitchIndex)
    }
  }

  @Test fun aRequestToReadTheOfficialSiteSurvivesAShortenedProposal(){
    val step=GoalStep("search","网页","Verdant Hall","介绍")
    assertTrue(PublicSearch.planned(step,"请读官网介绍，告诉我这个场馆有什么用途。").requireBody)
    assertFalse(PublicSearch.planned(step,"不用读官网，只看摘要").requireBody)
  }

  private val x=TargetApp("com.twitter.android","X")
  private val reddit=TargetApp("com.reddit.frontpage","Reddit")
  private val web=GoalPlan(listOf(GoalStep("search","网页","site:x.com Acme 最新更新")))
  private fun resolved(plan:GoalPlan,prompt:String,vararg apps:TargetApp):GoalPlan {
    val candidates=PublicSearch.candidates(plan,prompt)
    if(candidates.isEmpty())return plan
    return PublicSearch.route(plan,prompt,TaskRouter.options(candidates,apps.toList()))
  }

  @Test fun explicitlyNamedPlatformBindsLocallyEvenIfPlannerChoseWeb(){
    for(prompt in listOf("在 X 上查 Acme 浏览器更新了什么","上推特里找 Acme 的新功能","check Acme browser updates on Twitter",
                         "search x for Acme releases","XでAcmeの更新を調べて")){
      val fixed=resolved(web,prompt,x,reddit)
      val step=fixed.steps.single()
      assertEquals(prompt,"phone",step.tool)
      assertEquals("inspect",step.value)
      assertEquals(prompt,step.objective)
      assertNull(step.lookup)
      assertEquals(x,TaskRouter.resolve(fixed.steps,listOf(x,reddit),prompt).single().app)
    }
    assertTrue(GoalPlan.rule.contains(PublicSearch.RULE))
  }

  @Test fun siteOrUserAloneCannotSelectAnApp(){
    for(prompt in listOf("搜索 Acme 的更新","在 Xbox 上查 Acme","不要在 X 上搜","别在 X 上查 Acme","去 X 网页版查 Acme",
      "check Acme on X using a browser","look on X and Reddit for news","在 Excel 上查数字","在 X.com 上找帖子")){
      assertSame(prompt,web,resolved(web,prompt,x,reddit))
    }
    val prompt="在 X 上找 Acme 更新"
    for(apps in listOf(listOf(reddit),listOf(TargetApp("other","X")),listOf(x,x),listOf(x,TargetApp("other","X"))))
      assertSame(web,resolved(web,prompt,*apps.toTypedArray()))
    for(query in listOf("site:reddit.com X","site:x.com.evil.invalid Acme","Nexus Acme","site:x.com site:other.com Acme")){
      val unrelated=GoalPlan(listOf(GoalStep("search","网页",query)))
      assertSame(unrelated,resolved(unrelated,prompt,x))
    }
    val parallel=web.copy(steps=web.steps+GoalStep("search","GitHub","Acme"))
    assertSame(parallel,resolved(parallel,prompt,x))
  }

  @Test fun namedSitesAreInterchangeableOnlyWithinTheChosenPlatform(){
    val prompt="在 x 上搜 Acme 帖子"
    for(query in listOf("Acme Twitter","site:twitter.com Acme","Acme 推特")){
      val plan=GoalPlan(listOf(GoalStep("search","网页",query)))
      val chosen=resolved(plan,prompt,x.copy(title="Twitter"))
      assertEquals("x",chosen.steps.single().target)
    }
    val forum=GoalPlan(listOf(GoalStep("search","网页","site:reddit.com Acme")))
    assertEquals("Reddit",resolved(forum,"read Acme news on Reddit",reddit,x).steps.single().target)
    assertFalse(PublicLookup.valid("网页","@Acme"))
  }

  @Test fun currentVersionRequestSurvivesAnAbbreviatedSearchTerm(){
    val step=GoalStep("search","网页","Aurora release notes")
    for(prompt in listOf("帮我看看Aurora更新到什么版本了，网上搜一下，还有x上找一下",
        "Aurora 升级到第几版了","What version is Aurora on?", "查 Aurora 版本号")){
      val query=PublicSearch.query(step,prompt,false)
      assertTrue(prompt,query.latest)
      assertEquals(step.value,query.text)
    }
    for(prompt in listOf("Aurora 2020 年更新到什么版本了","上个月 Aurora 更新到什么版本了",
        "What version of Aurora was released last year?","查 Aurora 更新日志","我安装的 Aurora 是什么版本")){
      assertFalse(prompt,PublicSearch.query(step,prompt).latest)
    }
  }

  @Test fun devicePlanKeepsItsSurfaceAndObjectiveWhenProviderUsedAnAlias(){
    val step=GoalStep("phone","Twitter","inspect","Read the Acme changes","visible")
    val plan=GoalPlan(listOf(step))
    val prompt="Read Acme changes on X"
    assertEquals(step.copy(target="X"),resolved(plan,prompt,x).steps.single())
    val generic=plan.copy(steps=listOf(step.copy(target="social")))
    assertEquals(step.copy(target="X"),resolved(generic,prompt,x,reddit).steps.single())
    assertNull(TaskRouter.bind(resolved(generic,prompt,reddit).steps.single().target,listOf(reddit),prompt))
  }

  @Test fun omittedPlatformCanUseTheInstalledAppOnlyForTheOriginalTopic(){
    val prompt="在 X 上帮我查 Aside 浏览器的更新内容"
    val terms=GoalStep("search","网页","Aside browser updates")
    val plan=GoalPlan(listOf(terms))
    val fixed=resolved(plan,prompt,x,reddit)
    assertEquals(GoalStep("phone","X","inspect",prompt),fixed.steps.single())
    assertSame(plan,resolved(plan,prompt,reddit))
    assertSame(plan,resolved(plan,"在 X 网页版查 Aside 浏览器",x))
    assertSame(plan,resolved(plan,"去 X 查 Edge 浏览器",x))
    for(query in listOf("site:reddit.com Aside","Acme Aside","browser updates","Aside Reddit")){
      val other=GoalPlan(listOf(terms.copy(value=query)))
      assertSame(query,other,resolved(other,prompt,x))
    }
    assertEquals(PublicLookup.PostAccess.REQUIRED_X,PublicSearch.query(terms,prompt).posts)
    assertEquals(PublicLookup.PostAccess.EMBEDDED,PublicSearch.query(terms,prompt,false).posts)
    assertEquals(PublicLookup.PostAccess.EMBEDDED,PublicSearch.query(terms,"查全网包括在 X 上的 Aside 资讯").posts)
    assertEquals(PublicLookup.PostAccess.DENIED,PublicSearch.query(terms,"不要在 X 上查 Aside").posts)
  }
}
