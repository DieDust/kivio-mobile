package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Offline, using the production observation, action and evidence interfaces.
 * No network, Android device, credentials, screenshot or live account. */
class PostSearchTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="在 X 上帮我查 Acme 浏览器最近更新了什么"
  private val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 80 25","search")
  private val type=Decision("type",1,"Acme")
  private val press=Decision("tap",1)
  private val start=ObservedPage(app.packageId,3,listOf(box),emptyList())
  private val filled=box.copy(context="Acme",imeSearch="Search")
  private val suggestions=start.copy(nodes=listOf(filled),text=listOf("Acme","@Acme","Search for Acme"))
  private val body="Acme 新版增加了侧边栏搜索和分组标签页。"
  private val results=start.copy(nodes=listOf(box.copy(kind="tap",label="Latest",selected=true)),
    text=listOf("Latest","@Acme","2h",body),rows=listOf(listOf("@Acme","2h",body)))
  private fun proof()=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(app,goal)))
    observe(app,this@PostSearchTest.start)
  }

  @Test fun plannerReceivesOnlyTheConfirmedSearchThenMustReadTheResult(){
    val proof=proof()
    val edits=SearchEdit<Any>()
    val native=Any()
    var sent=0
    fun step(state:ObservedPage,reply:String,expectedKind:String):Decision {
      val planner=AgentPlanner(exchange={payload->
        val messages=payload.getJSONArray("messages")
        assertTrue(messages.getJSONObject(0).getString("content").contains(PostEvidence.GUIDE))
        val page=JSONObject(messages.getJSONObject(1).getString("content"))
        assertEquals(expectedKind,page.getJSONArray("controls").getJSONObject(0).getString("kind"))
        assertTrue(page.getJSONArray("requirements").getJSONObject(0).getBoolean("postBody"))
        if(state==suggestions){
          val key=page.getJSONArray("controls").getJSONObject(0)
          assertEquals("Search",key.getString("name"))
          assertEquals("Button",key.getString("role"))
          assertEquals("submitSearch",key.getString("action"))
          assertFalse(key.has("resource"))
          assertTrue(messages.getJSONObject(0).getString("content").contains("submitSearch"))
          assertFalse(page.has("evidence"))
        }else{
          assertFalse(page.getJSONArray("controls").getJSONObject(0).has("action"))
          assertFalse(messages.getJSONObject(0).getString("content").contains("submitSearch"))
        }
        if(state==results){
          val evidence=page.getJSONArray("evidence").getJSONObject(0)
          assertEquals(body,evidence.getString("text"))
          assertEquals("2h",evidence.getString("posted"))
          assertTrue(page.getJSONArray("requirements").getJSONObject(0).getBoolean("postDate"))
        }
        JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply))))
      })
      return planner.decide(JSONObject().put("model","fixture"),goal,listOf(app),app,
        edits.offer(state,goal),emptyList(),false,null,requirements=proof.requirements(listOf(app)),
        references=proof.references(app,state,emptyList()))
    }
    val edit=step(start,"""{"type":"type","id":1,"value":"Acme"}""","search")
    assertTrue(edits.dispatch(start,edit,goal,native){sent++;true})
    assertTrue(suggestions.changedSince(start,edit))
    val early=step(suggestions,"""{"type":"done","value":"只有账号","checks":[{"step":1,"quote":"Acme"}]}""","tap")
    proof.accept(app,suggestions,suggestions,early.checks)
    assertTrue(proof.review(early.value).retry)
    val submit=step(suggestions,"""{"type":"tap","id":1}""","tap")
    assertTrue(edits.dispatch(suggestions,submit,goal,native){sent++;true})
    assertFalse(edits.dispatch(suggestions,submit,goal,native){sent++;true})
    assertTrue(results.changedSince(suggestions,submit))
    val done=step(results,"""{"type":"done","value":"新增分组标签页","checks":[{"step":1,"ref":1}]}""","tap")
    proof.accept(app,results,results,done.checks)
    assertTrue(proof.review(done.value).missing.isEmpty())
    assertEquals(1,proof.count)
    assertEquals(2,sent)
  }

  @Test fun onlyOwnLiveUnchangedSearchEditorCanSubmitExactlyOnce(){
    val native=Any()
    fun lease()=SearchEdit<Any>().also{assertTrue(it.dispatch(start,type,goal,native){true})}
    fun never():Boolean=throw AssertionError("unexpected action")
    for(changed in listOf(suggestions.copy(app="elsewhere"),suggestions.copy(window=4),
      suggestions.copy(blocked=true),suggestions.copy(hasEditor=true),suggestions.copy(hasDraft=true),
      suggestions.copy(nodes=listOf(filled,filled.copy(id=3))))+
      listOf(filled.copy(imeSearch="Send"),filled.copy(imeSearch="Enter"),filled.copy(imeSearch="Done"),
        filled.copy(imeSearch=""),filled.copy(inCollection=true),filled.copy(context="Other"),
        filled.copy(label="Composer"),filled.copy(key="another")).map{suggestions.copy(nodes=listOf(it))}){
      val lease=lease()
      assertTrue(lease.offer(changed,goal).nodes.isEmpty())
      assertFalse(lease.dispatch(changed,press,goal,native,::never))
    }
    val replaced=lease()
    assertFalse(replaced.dispatch(suggestions,press,goal,Any(),::never))
    assertFalse(replaced.dispatch(suggestions,press,goal,native,::never))
    val held=lease().also{it.clear()}
    assertFalse(held.dispatch(suggestions,press,goal,native,::never))
    val failed=lease()
    assertFalse(failed.dispatch(suggestions,press,goal,native){false})
    assertFalse(failed.dispatch(suggestions,press,goal,native,::never))
    assertFalse(lease().dispatch(start,type.copy(value="not in request"),goal,native,::never))
    assertFalse(lease().dispatch(suggestions,type,goal,native,::never))
    assertTrue(lease().dispatch(suggestions,press,goal,native){true})
  }

  @Test fun exactPlatformSearchTabIsNotAnImeActionOrATapOnAFeedRow(){
    val tab=box.copy(kind="tap",key="search",role="Button")
    fun permits(node:Control,packageId:String=app.packageId)=
      VisibleNavigation.allowed(start.copy(nodes=listOf(node),app=packageId),press,goal)
    assertTrue(permits(tab))
    assertTrue(permits(tab.copy(label="搜索 X")))
    assertFalse(permits(tab.copy(label="Search X · Follow")))
    assertFalse(permits(tab.copy(inCollection=true)))
    assertFalse(permits(tab,"other"))
    assertFalse(VisibleNavigation.searchAction("Search X"))
  }

  @Test fun headingsQueriesProfilesLoginWallsAndUnrelatedTextAreNotPostEvidence(){
    val falseHits=listOf("Latest","Acme","@Acme","2h","Acme 浏览器","Acme Team · 200 followers",
      "Search for Acme updates","https://x.com/Acme/status/123456789","Acme 请登录后查看原始内容",
      "OtherCompany released significant new features","未找到与 Acme 相关的帖子")
    val first=results.copy(text=falseHits+body,headings=setOf(body))
    val proof=proof()
    val memory=listOf(TaskMemory.Source(app,PageFacts.text(first)))
    assertTrue(proof.references(app,first,emptyList()).isEmpty())
    proof.record(app,first)
    assertTrue(proof.references(app,suggestions,memory).isEmpty())
    proof.accept(app,first,first,(falseHits+body).map{TaskEvidence.Claim(1,it)})
    proof.accept(app,suggestions,suggestions,listOf(TaskEvidence.Claim(1,body,1)),memory)
    assertEquals(0,proof.count)
    val real=TaskEvidence.Claim(1,body)
    proof.accept(app,results,results.copy(text=falseHits),listOf(real))
    proof.accept(app,results,results,listOf(TaskEvidence.Claim(1,"Acme")))
    assertEquals(0,proof.count)
    proof.accept(app,results,results,listOf(real))
    assertEquals(1,proof.count)
    assertTrue(proof.review("只找到链接，无法读取正文").retry)
    assertEquals(0,proof.count)
    proof.accept(app,results,results,listOf(real))
    assertTrue(proof.review("增加了侧边栏搜索和分组标签页").missing.isEmpty())
  }

  @Test fun attributionAndPreviouslySeenResultsStayBoundToTheActualRow(){
    val prose="新增导入书签和朗读功能"
    val author="@Acme"
    val tap=box.copy(kind="tap",role="View",label="$author · 2h · $prose",inCollection=true)
    val card=results.copy(nodes=listOf(tap),text=listOf(author,"2h",prose),rows=emptyList())
    val proof=proof()
    assertTrue(proof.references(app,card.copy(nodes=emptyList()),emptyList()).isEmpty())
    assertEquals(prose,proof.references(app,card,emptyList()).single().quote)
    proof.record(app,card)
    val memory=listOf(TaskMemory.Source(app,PageFacts.text(card)))
    val claim=proof.references(app,results,memory).single{it.page!=null}
    assertEquals(prose,claim.quote)
    proof.accept(app,results,results,listOf(claim),memory)
    assertEquals(1,proof.count)
    assertFalse(TaskEvidence.Item(app,"查 Acme 账号有多少条帖子").postBody)
    assertFalse(TaskEvidence.Item(app,"打开搜索页面").postBody)
    assertFalse(TaskEvidence.Item(TargetApp("other","X"),goal).postBody)
  }

  @Test fun adReplyStaleOrOtherRowDatesCannotProveTheLatestPost(){
    fun page(vararg rows:List<String>)=results.copy(text=rows.toList().flatten(),rows=rows.toList())
    val proof=proof()
    for(marker in listOf("广告","推广","Promoted","Sponsored","Replying to @Acme","回复 @Acme")){
      val card=page(listOf(marker,"@Acme","2h",body))
      assertTrue(marker,proof.references(app,card,emptyList()).isEmpty())
      proof.accept(app,card,card,listOf(TaskEvidence.Claim(1,body)))
      assertEquals(0,proof.count)
    }
    val other="OtherCorp 推出了新款移动浏览器。"
    for(card in listOf(page(listOf("@Acme","2020-03-01",body)),
        page(listOf("@Acme",body),listOf("@Other","2h",other)),
        page(listOf("@Other","2h",other)),
        page(listOf("@Acme","2h","Acme Browser Official")),page(listOf("广告 · @Acme · 2h · $body")))){
      assertTrue(card.text.toString(),proof.references(app,card,emptyList()).isEmpty())
    }
    val invalidated=page(listOf("@Acme","3h",body))
    proof.accept(app,results,invalidated,listOf(TaskEvidence.Claim(1,body)))
    assertEquals(0,proof.count)
    val dated=page(listOf("@Acme",java.time.LocalDate.now().toString(),body))
    assertEquals(java.time.LocalDate.now().toString(),proof.references(app,dated,emptyList()).single().posted)
    val mixed=page(listOf("广告","@Acme","3h",other),listOf("@Acme","昨天",body))
    assertEquals("昨天",proof.references(app,mixed,emptyList()).single().posted)
    assertEquals(goal,PostEvidence.objective(app,"搜索相关信息",goal))
  }

  @Test fun aCommonProductNameMustBeUsedAsTheProduct(){
    val request="在 X 上查 Aside 浏览器最近更新了什么"
    val unrelated="AnotherUser · 2h · I have a life aside from the internet."
    val article="@AsideAI · 2h · We shipped a big performance update for our browser this week."
    val page=results.copy(text=listOf(unrelated,article),rows=emptyList())
    assertEquals(listOf(article),PostEvidence.passages(page,request))
  }

  @Test fun searchFailureIsNotAPostEvenWithTheTopicAndARecentTimestamp(){
    for(miss in listOf(
      "未搜索到 Acme 浏览器今天的更新内容",
      "没有关于 Acme 浏览器今天更新的搜索结果",
      "No matching posts about Acme browser updates 2h",
      "Your search for Acme browser updates 2h returned no results"
    )){
      val page=results.copy(text=listOf(miss),rows=emptyList())
      assertTrue(miss,PostEvidence.passages(page,goal).isEmpty())
      val withHeader=page.copy(text=listOf("@Acme","2h",miss),rows=listOf(listOf("@Acme","2h",miss)))
      assertTrue(miss,PostEvidence.passages(withHeader,goal).isEmpty())
    }
    for(state in listOf(SearchFeedback.EMPTY,SearchFeedback.LOADING)){
      val pending=results.copy(searchFeedback=state)
      assertTrue(proof().references(app,pending,emptyList()).isEmpty())
      val tracker=proof()
      tracker.accept(app,results,pending,listOf(TaskEvidence.Claim(1,body)))
      assertTrue(tracker.review("新增分组标签页").retry)
    }
  }

  @Test fun aModelReportingFailureCannotFinishEvenWithAValidEarlierReference(){
    for(miss in listOf(
      "没查到相关的更新内容。","未找到匹配的帖子。","没有搜到。","暂时没有结果。",
      "I couldn't find any relevant posts.", "No matching updates found."
    )){
      val tracker=proof()
      val cited=tracker.references(app,results,emptyList()).single()
      tracker.accept(app,results,results,listOf(cited))
      assertEquals(1,tracker.count)
      val retry=tracker.review(miss)
      assertTrue(miss,retry.retry)
      assertEquals(listOf(1),retry.missing)
      assertEquals(0,tracker.count)
      val live=tracker.references(app,results,emptyList()).single()
      tracker.accept(app,results,results,listOf(live))
      assertTrue(tracker.review("新增分组标签页和侧边栏搜索。").missing.isEmpty())
    }
    for(answer in listOf("新版修复了搜索时找不到结果的问题。","没有新增插件，改进了标签页。",
        "Fixed a bug where no search results were shown.")){
      assertFalse(answer,PostEvidence.incomplete(answer))
    }
  }

  @Test fun aVersionQuestionNeedsThisProductsVersionInBothCitationAndReply(){
    val request="帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下"
    val objective=PostEvidence.objective(app,"查找相关帖子",request)
    assertEquals(request,objective)
    val item=TaskEvidence.Item(app,objective)
    assertTrue(item.postVersion)
    fun tracker()=TaskEvidence().apply{start(listOf(item));observe(app,results)}
    fun post(text:String)=results.copy(text=listOf(text),rows=listOf(listOf(text)))
    val missing="所查帖子未注明版本号，无法从 X 核实最新版本及其发布时间"
    val plain="Ardia 新版优化侧边栏搜索和标签分组。"
    val version="Ardia 已更新到 v2.3.10。"
    val card=post(version)
    val t=tracker()
    assertTrue(t.requirements(listOf(app)).getJSONObject(0).getBoolean("postVersion"))
    for(text in listOf(plain,"Ardia 在 2026.12.23 发布新版。","Ardia 这次升级提速 1.5 倍。",
        "另一款软件已更新到 v2.3.10。","Ardia 最新版本号不详，旧版为 1.2.3。")){
      assertTrue(text,t.references(app,post(text),emptyList()).isEmpty())
    }
    val unrelated="另一款软件已更新到 v2.3.10。"
    val split=results.copy(text=listOf(plain,unrelated),rows=listOf(listOf(plain),listOf(unrelated)))
    assertTrue(t.references(app,split,emptyList()).isEmpty())
    t.accept(app,post(plain),post(plain),listOf(TaskEvidence.Claim(1,plain)))
    assertEquals(0,t.count)
    assertTrue(t.review(missing).retry)
    t.accept(app,card,card,listOf(TaskEvidence.Claim(1,"Ardia 已更新到 v2.3.1")))
    assertEquals(0,t.count)
    for(reply in listOf(missing,"只有更新介绍。","新版是 v2.3.1。","v2.3.10 之后更新到了 v7.0.0。")){
      val proof=tracker()
      proof.accept(app,card,card,proof.references(app,card,emptyList()))
      assertEquals(1,proof.count)
      assertTrue(reply,proof.review(reply).retry)
      assertEquals(0,proof.count)
      proof.accept(app,card,card,proof.references(app,card,emptyList()))
      assertTrue(proof.review("X 帖文显示，Ardia 已更新至 2.3.10。").missing.isEmpty())
    }
    val done=Decision("done",value=missing,reason="vision",checks=listOf(TaskEvidence.Claim(1,version)))
    assertNull(t.provisionalImage(done,true,false))
  }

  @Test fun versionReviewPreservesSeparateGoalsAndSupportsShortReleasePosts(){
    val request="在 X 上查 Ardia 是什么版本"
    val authored=results.copy(text=listOf("@Ardia","v4.1.0"),rows=listOf(listOf("@Ardia","v4.1.0")))
    val proof=TaskEvidence()
    proof.start(listOf(TaskEvidence.Item(app,goal),TaskEvidence.Item(app,request)))
    proof.observe(app,results)
    proof.accept(app,results,results,proof.references(app,results,emptyList()))
    assertEquals(listOf(1),proof.remaining)
    proof.accept(app,authored,authored,proof.references(app,authored,emptyList()))
    assertEquals(2,proof.count)
    assertEquals(listOf(2),proof.review("Acme 新增分组标签页，Ardia 为 v4.0.0").missing)
    assertEquals(1,proof.count)
    proof.accept(app,authored,authored,proof.references(app,authored,emptyList()))
    assertTrue(proof.review("Acme 新增分组标签页，Ardia 为 v4.1.0").missing.isEmpty())
    proof.forgetPages()
    assertEquals(0,proof.count)
    assertFalse(TaskEvidence.Item(app,"查最近更新了什么").postVersion)
  }

  @Test fun anImplicitCurrentVersionQuestionRejectsOldPostsButPreservesUndatedQuotes(){
    val request="网上搜一下 Ardia 更新到什么版本了，X 上也找一下"
    assertTrue(PublicWeb.requiresCurrent(request))
    assertFalse(PublicWeb.latest(request))
    val release="Ardia 已更新到 v0.2.52。"
    val today=java.time.LocalDate.now()
    fun post(time:String?):ObservedPage {
      val row=listOfNotNull("@Ardia",time,release)
      return results.copy(text=row,rows=listOf(row))
    }
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,request)));observe(app,results)}
    for(old in listOf("2022-01-01","2021 年 12 月 31 日","Jan 1, 2022","January 1, 2022","31天前","90天前","31d",
        "6 weeks ago","2个月前","1y",today.minusDays(31).toString(),today.plusDays(2).toString())){
      val card=post(old)
      assertTrue(old,proof.references(app,card,emptyList()).isEmpty())
      proof.accept(app,card,card,listOf(TaskEvidence.Claim(1,release)))
      assertEquals(old,0,proof.count)
    }
    assertTrue(proof.review("Ardia v0.2.52").retry)
    for(recent in listOf("2h","昨天","30天前","30d","2 weeks ago",today.minusDays(2).toString())){
      assertEquals(recent,proof.references(app,post(recent),emptyList()).single().posted)
    }
    val undated=post(null)
    val quote=proof.references(app,undated,emptyList()).single()
    assertEquals(release,quote.quote)
    assertEquals("",quote.posted)
    assertTrue(PostEvidence.evidence(undated,"在 X 上查 Ardia 最新版本").isEmpty())
    proof.accept(app,undated,post("2022-01-01"),listOf(quote))
    assertEquals(0,proof.count)
    proof.accept(app,undated,undated,listOf(quote))
    assertTrue(proof.review("X 帖文提到了 Ardia v0.2.52。").missing.isEmpty())
  }

  @Test fun oldPostCannotBorrowAnotherCardsDateOrARecencyWordInItsBody(){
    val request="在 X 上查 Ardia 更新到什么版本了"
    val past="Ardia 今天更新到 v1.2.3。"
    val fresh="Ardia 更新到 v2.0.1。"
    val rows=listOf(listOf("@Ardia","2020-03-01",past),listOf("@Ardia","3h",fresh))
    val cards=results.copy(text=rows.flatten(),rows=rows)
    assertEquals(mapOf(fresh to "3h"),PostEvidence.evidence(cards,request))
    val flat="@Ardia · 2020-03-01 · $past"
    assertTrue(PostEvidence.evidence(results.copy(text=listOf(flat),rows=emptyList()),request).isEmpty())
    assertTrue(PostEvidence.evidence(results.copy(text=emptyList(),rows=emptyList()),request,flat).isEmpty())
  }

  @Test fun historicalQuestionsDoNotRequireARecentTimestamp(){
    val release="Ardia 更新到 v0.1.0。"
    val row=listOf("@Ardia","2022-01-01",release)
    val card=results.copy(text=row,rows=listOf(row))
    for(request in listOf("在 X 上查 2022 年 Ardia 更新到什么版本了",
        "在 X 上查 Ardia 去年更新到什么版本了","What version of Ardia was released last year on X?")){
      assertTrue(request,ReleaseEvidence.needsVersion(request))
      assertFalse(request,PublicWeb.requiresCurrent(request))
      assertEquals(request,listOf(release),PostEvidence.passages(card,request))
    }
  }

  private val versionGoal="在 X 上查 Mira 更新到什么版本了"
  private val versionPost="Mira 已发布 v3.2.4。"
  private val qualified="X 帖文提到 Mira v3.2.4，但无法核实最新版本。"
  private fun citedVersion(request:String=versionGoal,target:TargetApp=app,quote:String=versionPost,
      texts:List<String> = listOf(quote),extraGoal:Boolean=false,extraText:List<String> = emptyList()):TaskEvidence {
    val tracker=TaskEvidence()
    val row=listOf("@Mira")+texts
    val page=results.copy(app=target.packageId,text=row+extraText,rows=listOf(row))
    val item=TaskEvidence.Item(target,request)
    assertTrue(item.postVersion)
    tracker.start(if(extraGoal)listOf(item,TaskEvidence.Item(target,"",opening=true)) else listOf(item))
    tracker.observe(target,page)
    tracker.accept(target,page,page,listOf(TaskEvidence.Claim(1,quote)))
    return tracker
  }
  @Test fun anAttributedVersionCanExplicitlyQualifyItsFreshness(){
    for(answer in listOf(qualified,"X 上的帖子显示，Mira 已更新至 v3.2.4。尚无法确认是否为最新版本。",
        "The X post mentions Mira v3.2.4, but I can't verify whether it is the latest version.")){
      val request=if(answer.startsWith("The"))"What version of Mira is mentioned on X?" else versionGoal
      assertTrue(answer,ReleaseEvidence.incomplete(answer,request))
      val tracker=citedVersion(request)
      assertEquals(1,tracker.count)
      assertTrue(answer,tracker.review(answer).missing.isEmpty())
    }
  }
  @Test fun qualificationCannotReplaceVersionEvidenceOrWidenItsScope(){
    for(answer in listOf("X 帖文没有注明版本号，Mira v3.2.4，但无法核实最新版本。",
        "未读到正文，Mira v3.2.4，但无法核实最新版本。","没有登录，只看到了 Mira v3.2.4，但无法核实最新版本。",
        "X 帖文提到了其他产品 v3.2.4，但无法核实最新版本。","X 帖文提到 Mira v3.2.4，但无法核实版本号。",
        "X 帖文提到 Mira v3.2.4，现为 v3.2.5，但无法核实最新版本。","X 帖文提到 Mira v3.2，但无法核实最新版本。",
        "X 帖文提到 Mira v3.2.4-beta，但无法核实最新版本。","X 帖文提到 https://example.org/v3.2.4，但无法核实最新版本。",
        "The X post mentions Mira v3.2.4 but I can't verify the version number.")){
      assertTrue(answer,citedVersion().review(answer).retry)
    }
    for(tracker in listOf(citedVersion(target=TargetApp("com.reddit.frontpage","Reddit")),
        citedVersion(request="在 X 上查 Mira 最新版本号",texts=listOf("2h",versionPost)),
        citedVersion(request="在 X 上查 Mira 版本号和发布时间",texts=listOf("2h",versionPost)),
        citedVersion(extraGoal=true),citedVersion(extraText=listOf("Sign in")),
        citedVersion(texts=listOf(versionPost+"此前为 v3.2.3。")),
        citedVersion(texts=listOf(versionPost,"Mira 更新到 v3.2.5。")),
        citedVersion(quote="https://example.org/v3.2.4"),citedVersion(quote="Mira v3.2.4 和 v3.2.5 已上线。"))){
      assertTrue(tracker.review(qualified).retry)
    }
  }
}
