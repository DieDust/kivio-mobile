package app.kivio.agent

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** No socket or model. The HTTP interceptor supplies both discovery and
 * oEmbed responses, and each test explicitly drains the host callback queue. */
class PostSupplementTest {
  private val prompt="查一下 Acme 更新到什么版本了，网上搜一下，还有 X 上找一下"
  private val web=GoalStep("search","网页","Acme latest version")
  private val phone=GoalStep("phone","X","inspect","核实 Acme 最新版本号")
  private val plan=GoalPlan(listOf(web,phone))
  private val app="com.twitter.android"
  private val url="https://x.com/Acme/status/123"
  private val date=LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("MMMM d, uuuu",Locale.ENGLISH))
  private val content="Acme released version 1.2.30 with improved navigation."
  private fun question(value:String=prompt,steps:GoalPlan=plan)=PublicSearch.parallel(value)?.postFallback(steps)
  private fun post(text:String=content,link:String=url,author:String="Acme")=JSONObject().put("url",link)
    .put("author_name",author).put("author_url","https://x.com/Acme")
    .put("html","""<blockquote class="twitter-tweet"><p>$text</p><a href="$link">$date</a></blockquote>""").toString()

  private inner class Run(val request:String=prompt,val original:GoalPlan=plan):AutoCloseable,TaskResearch.Engine{
    val queue=LinkedBlockingQueue<()->Unit>()
    val calls=CopyOnWriteArrayList<Request>()
    val primary=AtomicInteger()
    val gate=CountDownLatch(1)
    val entered=CountDownLatch(1)
    var holdWeb=false
    var holdPosts=false
    var webFailure=""
    var requireHint=false
    var valid=true
    var status=200
    var refinementStatus=200
    var leadingPosts=""
    var target=url
    var body=post()
    var commits=0
    var paints=0
    var received:TaskSources?=null
    val child=TaskResearch(TaskResearch.queries(original,request),ReleaseEvidence.needsVersion(request),this,{queue.add(it)})
    private val client=OkHttpClient.Builder().followRedirects(false).addInterceptor{chain->
      val call=chain.request()
      calls.add(call)
      entered.countDown()
      if(holdPosts)gate.await(4,TimeUnit.SECONDS)
      val raw=if(call.url.host=="publish.x.com")body
        else if(requireHint && !call.url.queryParameter("q").orEmpty().contains("1.2.30"))
          """<ol id=b_results><li class=b_no>No matching records</li></ol>"""
        else
        """<ol id=b_results>$leadingPosts<li class=b_algo><h2><a href="$target">Acme 9.9.9 release</a></h2>
          <div class=b_caption><p>Acme release v9.9.9</p></div></li></ol>"""
      val code=if(call.url.queryParameter("filters")!=null)refinementStatus else status
      Response.Builder().request(call).code(code).protocol(Protocol.HTTP_1_1).message("fixture")
        .body(raw.toResponseBody()).build()
    }.build()
    fun prepare(){
      child.preparePostFallback(original,request,{valid}){guard->PublicLookup(client,5000L,guard)}
      child.observe{paints++}
    }
    override fun search(queries:List<PublicLookup.Query>):List<PublicPage>{
      primary.incrementAndGet()
      if(holdWeb)gate.await(4,TimeUnit.SECONDS)
      if(webFailure.isNotEmpty())return queries.map{PublicPage(it.source,it.text,unavailable=webFailure)}
      return queries.map{q->PublicPage(q.source,q.text,listOf(
        PublicHit("release","https://github.com/Example/Acme/releases/tag/v1.2.30",body="Acme 1.2.30 improved navigation",
          currentVersion="1.2.30",release=PublicHit.Release("Example/Acme","2026-01-03"))))}
    }
    override fun review(input:String):String=error("A structured tag should not be reviewed")
    override fun cancel(){}
    fun finishWeb(){prepare();child.start();drain();assertEquals(1,paints)}
    fun next()=checkNotNull(queue.poll(5,TimeUnit.SECONDS)){"no host delivery"}
    fun drain(){while(child.pending)next().invoke()}
    fun detach(){
      assertTrue(child.detach{commits++;received=it})
      assertFalse(child.detach{commits++})
    }
    override fun close(){
      gate.countDown()
      child.cancel()
      client.dispatcher.executorService.shutdownNow()
      client.connectionPool.evictAll()
    }
  }

  @Test fun onlyTheExplicitIndependentPublicPairCanGrantThisRead(){
    val query=checkNotNull(question())
    assertEquals(PublicLookup.PostAccess.REQUIRED_X,query.posts)
    assertTrue(query.latest)
    assertEquals(PublicLookup.PostAccess.DENIED,PublicSearch.query(web,prompt,false).posts)
    assertEquals(web.value,query.text)
    val repo=web.copy(target="GitHub Release",value="UnexpectedOwner/Acme")
    assertEquals(query.copy(text="Acme release"),question(steps=GoalPlan(listOf(repo,phone))))
    assertNotNull(question("Check the latest version of Acme on the web and on X"))
    assertNotNull(question("帮我看看Acme更新到什么版本了，网上搜一下，还有x上找一下"))
    for(text in listOf("在 X 上找 Acme 最新版","网上查 Acme 最新版本","网上或 X 上查 Acme 最新版本",
      "查 Acme 的最新版本，网上搜一下，还有 X 上查我的私信","网上和 X 上查 Acme 的最新版本，不要用网页",
      "网上和 Reddit 上查 Acme 最新版本","网上和 X 上查 Acme 版本，要登录查看","网上和 X 上查 Acme 最新版本，必须应用内",
      "Check Acme updates on the web and in the X app only","网上和 X 上查 Acme 最新天气","网上和 X 上查 Acme 最新版本 @Someone",
      "网上和 X 上查 Acme 上周版本","网上和 X 上查我安装的 Acme 最新版本"))
      assertNull(text,question(text))
    for(term in listOf("Other updates","Acme @private","Acme secret","Acme 密码","site:other.dev Acme","Acme 123456789"))
      assertNull(term,question(steps=GoalPlan(listOf(web.copy(value=term),phone))))
    for(step in listOf(phone.copy(target="Reddit"),phone.copy(value="open"),phone.copy(objective="查 Other 版本"),
      phone.copy(objective="查看私信"),phone.copy(tool="message")))
      assertNull(question(steps=GoalPlan(listOf(web,step))))
    assertNull(question(steps=plan.copy(tail=GoalStep("timer",value="5"))))
  }

  @Test fun compoundReleaseTermsAreNotMistakenForAdditionalProducts(){
    val inspect=phone.copy(objective="在 X 上查找 Acme 最新版本的发布帖，优先查官方账号，核实帖子正文中的版本号。")
    for(text in listOf("网上搜一下 Acme 更新到什么版本了，X 上也找一下",
        "帮我看看Acme更新到什么版本了，网上搜一下，还有x上找一下"))
      for(term in listOf("Acme 最新版本 更新","Acme 最新版本 发布记录","Acme 最新版本 更新日志",
          "Acme 最新版本更新日志","Acme最新版本发布记录","Acme 最新 版本 发布 记录","Acme 最新 版本 更新 日志")){
        val request=GoalPlan(listOf(web.copy(value=term),inspect))
        val sources=checkNotNull(PublicSearch.parallel(text))
        val query=checkNotNull(sources.postFallback(checkNotNull(sources.review(request,null)))){term}
        assertEquals(term,query.text)
        assertEquals(PublicLookup.PostAccess.REQUIRED_X,query.posts)
        assertEquals(PublicLookup.PostAccess.DENIED,PublicSearch.query(request.steps.first(),text,false).posts)
      }
    val en="Find the latest version of Acme. Check on X and the web."
    val english=phone.copy(objective="Check the latest Acme release. Prioritize official accounts.")
    assertNotNull(question(en,GoalPlan(listOf(web.copy(value="Acme latest version release notes"),english))))
  }

  @Test fun releaseVocabularyCannotAuthorizeAnotherTopicOrPrivateScope(){
    val search=web.copy(value="Acme 最新版本 更新日志")
    val inspect=phone.copy(objective="优先查官方账号，核实 Acme 最新版本")
    val request=GoalPlan(listOf(search,inspect))
    for(term in listOf("最新版本 更新日志","Acme 最新版本附加","Acme 最新版本 发布记录乙","Acme 最新版本 Other",
        "Acme 最新版本 私信","Acme 最新版本 官方账号","Acme @someone","Acme 最新版本 更新日志 Other"))
      assertNull(term,question(steps=GoalPlan(listOf(search.copy(value=term),inspect))))
    assertNull(question("$prompt，另查 Other",GoalPlan(listOf(web.copy(value="Acme Other 最新版本"),inspect))))
    for(note in listOf("我的私信","优先查官方账号，登录查看","优先查官方账号 @someone","联系官方账号","必须应用内"))
      assertNull(note,question(steps=GoalPlan(listOf(search,phone.copy(objective="核实 Acme 最新版本，$note")))))
    for(note in listOf("只用 X App","仅App","只能用App内搜索","优先查官方账号","查我的私信","仅限应用内","请查 @someone"))
      assertNull(note,question("$prompt，$note",request))
  }

  @Test fun verifiedWebDoesNotPreventOneLateSupplementOrEmitTheSameReceiptTwice(){
    Run().use{r->
      assertFalse(r.child.requestPostFallback(app))
      assertNull(r.child.postQuery(app))
      r.finishWeb()
      assertEquals(web.value,r.child.postQuery(app))
      assertNull(r.child.postQuery("com.other.app"))
      r.valid=false
      assertNull(r.child.postQuery(app))
      r.valid=true
      assertTrue(r.calls.isEmpty())
      assertEquals(1,r.child.takeEvents().length())
      assertFalse(r.child.requestPostFallback("com.other.app"))
      assertTrue(r.child.requestPostFallback(app))
      assertTrue(r.child.postFallbackStarted)
      assertNull(r.child.postQuery(app))
      assertFalse(r.child.requestPostFallback(app))
      r.detach()
      assertNull(r.received)
      r.drain()
      assertTrue(r.child.hasVersionedPost)
      assertEquals(1,r.paints)
      assertEquals(1,r.commits)
      assertEquals(1,r.primary.get())
      assertEquals(1,r.child.takeEvents().length())
      assertEquals(0,r.child.takeEvents().length())
      val result=checkNotNull(r.received)
      val text=result.report("X 应用未核实",false)
      assertTrue(text,text.contains("github.com/Example/Acme") && text.contains("X (Web)") && text.contains(content))
      assertTrue(text,text.contains("无法确认是否最新") && text.contains(url) && !text.contains("9.9.9"))
      val rows=result.steps(JSONArray().put(JSONObject().put("app","X").put("state","pending")),false)
      assertEquals(3,rows.length())
      assertEquals("done",rows.getJSONObject(0).getString("state"))
      assertEquals("pending",rows.getJSONObject(2).getString("state"))
      assertFalse(result.verified)
      assertEquals(3,r.calls.size)
      for(call in r.calls){
        assertEquals("GET",call.method)
        assertTrue(call.url.isHttps)
        assertNull(call.header("Cookie"))
        assertNull(call.header("Authorization"))
        when(call.url.host){
          BingSearch.HOST->assertTrue(call.url.queryParameter("q") in
            setOf("site:x.com Acme latest version","site:x.com acme \"1.2.30\""))
          "publish.x.com"->{assertEquals("/oembed",call.url.encodedPath);assertEquals(url,call.url.queryParameter("url"))}
          else->fail("unexpected host")
        }
      }
    }
  }

  @Test fun aVersionHintWorksWhetherTheAppOrWebFinishesFirst(){
    for(first in listOf(true,false))Run().use{r->
      r.holdWeb=first
      r.holdPosts=!first
      r.requireHint=true
      r.prepare()
      r.child.start()
      if(!first)r.drain()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      if(first)assertTrue(r.calls.isEmpty())
      else assertTrue(r.entered.await(2,TimeUnit.SECONDS))
      assertNull(r.received)
      assertTrue(r.child.pending)
      assertEquals(0,r.child.takeEvents().length())
      r.gate.countDown()
      r.drain()
      assertEquals(1,r.primary.get())
      assertEquals(1,r.commits)
      assertEquals(2,r.child.takeEvents().length())
      assertTrue(r.child.hasVersionedPost)
      assertEquals(listOf("site:x.com Acme latest version","site:x.com acme \"1.2.30\""),
        r.calls.mapNotNull{it.url.queryParameter("q")})
      val text=checkNotNull(r.received).report("unverified",true)
      assertTrue(text,text.contains(url) && text.contains("github.com"))
    }
  }

  @Test fun cancellationOrRevocationBeforeWebCompletionSuppressesTheClaimedRead(){
    for(cancel in listOf(true,false))Run().use{r->
      r.holdWeb=true
      r.prepare()
      r.child.start()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      assertTrue(r.child.pending)
      if(cancel)r.child.cancel() else r.valid=false
      r.gate.countDown()
      r.drain()
      assertTrue(r.child.cancelled)
      assertEquals(1,r.commits)
      assertTrue(r.calls.isEmpty())
      assertFalse(r.child.hasVersionedPost)
    }
  }

  @Test fun blockedPrimaryDiscoveryIsNotRetriedByTheSupplement(){
    for(reason in listOf("访问受限","搜索网站要求人工验证","搜索服务未返回结果（HTTP 202）")){
      for(early in listOf(true,false))Run().use{r->
        r.webFailure=reason
        r.prepare()
        r.child.start()
        if(!early)r.drain()
        assertTrue(r.child.requestPostFallback(app))
        r.detach()
        r.drain()
        assertEquals(1,r.primary.get())
        assertEquals(1,r.commits)
        assertTrue(r.calls.isEmpty())
        assertFalse(r.child.hasVersionedPost)
        assertEquals(1,r.child.takeEvents().length())
        assertTrue(checkNotNull(r.received).report("",false).contains(reason))
      }
    }
  }

  @Test fun onlyAValidatedUnambiguousPublicReleaseCanSuggestANumericSearch(){
    val q=checkNotNull(question())
    val hit=PublicHit("Do not copy this title","https://github.com/Example/Acme/releases/tag/v1.2.30",
      body="Acme 1.2.30 · unrelated notes",currentVersion="1.2.30",release=PublicHit.Release("Acme","2026-01-03"))
    val page=PublicPage("网页",q.text,listOf(hit))
    fun clue(vararg pages:PublicPage)=PostSupplement.Hint.from(q,pages.toList())
    val hint=checkNotNull(clue(page))
    assertEquals("1.2.30",hint.version)
    assertEquals("site:x.com acme \"1.2.30\"",hint.search)
    assertFalse(hint.applies(q.copy(text="Other 更新")))
    for(other in listOf(hit.copy(release=null),hit.copy(body=""),hit.copy(currentVersion="1.2.3"),
      hit.copy(url="https://github.com/Other/Other/releases/tag/v1.2.30"),
      hit.copy(url=hit.url+"?query=extra"),hit.copy(url=hit.url.replace("github.com","example.org")))){
      assertNull(clue(page.copy(hits=listOf(other))))
    }
    assertNull(clue(page,page.copy(hits=listOf(hit.copy(currentVersion="3.4.5",body="Acme 3.4.5")))))
    assertNull(clue(page.copy(unavailable="conflict")))
    assertNull(PostSupplement.Hint.from(q.copy(posts=PublicLookup.PostAccess.DENIED),listOf(page)))
    assertNull(PostSupplement.Hint.from(q.copy(latest=false),listOf(page)))
    Run().use{r->
      assertNull(r.child.postHint(app))
      r.finishWeb()
      assertNull(r.child.postHint("another.app"))
      assertEquals("1.2.30",r.child.postHint(app)?.version)
      r.valid=false
      assertNull(r.child.postHint(app))
      r.valid=true
      r.detach()
      assertNull(r.child.postHint(app))
    }
  }

  @Test fun anUnrelatedButReadablePostIsReportedAsInspectedNotAsAnAnswer(){
    Run().use{r->
      r.body=post("Acme team lunch and a photo from the office.")
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      assertNull(r.child.postHint(app))
      r.detach()
      r.drain()
      val result=checkNotNull(r.received).report("",false)
      assertTrue(result,result.contains("已读 1 条公开原帖") && result.contains("未核实到所查产品的版本号"))
      assertFalse(result.contains("lunch"))
      assertFalse(r.child.hasVersionedPost)
      assertEquals("site:x.com acme \"1.2.30\"",r.calls[1].url.queryParameter("q"))
      assertEquals(3,r.calls.size)
    }
  }

  @Test fun noPostReadWithoutAnActiveAuthorizedPhoneFailure(){
    Run().use{r->
      r.prepare()
      assertFalse(r.child.requestPostFallback(app))
      r.child.start()
      r.drain()
      r.valid=false
      assertFalse(r.child.requestPostFallback(app))
      r.detach()
      r.valid=true
      assertFalse(r.child.requestPostFallback(app))
      assertTrue(r.calls.isEmpty())
    }
    Run().use{r->
      r.finishWeb()
      r.child.cancel()
      assertFalse(r.child.requestPostFallback(app))
      assertTrue(r.calls.isEmpty())
    }
  }

  @Test fun changesOnlyMayQuoteAPostWithoutClaimingAReleaseNumber(){
    Run("网上和 X 上查 Acme 更新内容",GoalPlan(listOf(web.copy(value="Acme 更新内容"),
      phone.copy(objective="核实 Acme 更新内容")))).use{r->
      r.body=post("Acme updated navigation and fixed the toolbar.")
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      assertFalse(r.child.hasVersionedPost)
      val text=checkNotNull(r.received).report("X app unverified",true)
      assertTrue(text,text.contains("Acme updated navigation") && text.contains("X app unverified"))
      assertEquals("site:x.com Acme 更新内容",r.calls.first().url.queryParameter("q"))
    }
  }

  @Test fun a202OnTheSecondSearchKeepsTheFirstPublicPostsAndShowsActualQueries(){
    Run().use{r->
      r.refinementStatus=202
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      assertTrue(r.child.hasVersionedPost)
      assertEquals(listOf(BingSearch.HOST,BingSearch.HOST,"publish.x.com"),r.calls.map{it.url.host})
      assertEquals(url,r.calls.last().url.queryParameter("url"))
      val trace=r.child.takeEvents()
      assertEquals("Acme latest version",trace.getJSONObject(0).getJSONArray("queries").getString(0))
      val terms=trace.getJSONObject(1).getJSONArray("queries")
      assertEquals(2,terms.length())
      assertEquals(r.calls.take(2).map{it.url.queryParameter("q")},List(2){terms.getString(it)})
      assertTrue(checkNotNull(r.received).report("",false).contains(content))
    }
    Run().use{r->
      r.refinementStatus=202
      r.body=post("Acme team lunch with friends")
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      val reply=checkNotNull(r.received).report("",false)
      assertTrue(reply,reply.contains("已读 1 条") && reply.contains("HTTP 202"))
      assertFalse(r.child.hasVersionedPost)
    }
  }

  @Test fun firstSearch202NeverReadsChallengeOrLaunchesAnotherSearch(){
    Run().use{r->
      r.status=202
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      assertEquals(1,r.calls.size)
      val reply=checkNotNull(r.received).report("",false)
      assertTrue(reply,reply.contains("HTTP 202") && !reply.contains("9.9.9"))
      assertFalse(r.child.hasVersionedPost)
    }
  }

  @Test fun whenMultipleLinksCompeteReadTheOneQuotingTheCheckedVersionFirst(){
    Run().use{r->
      r.leadingPosts=listOf(306,307,308).joinToString(""){id->
        """<li class=b_algo><h2><a href="https://x.com/Acme/status/$id">Acme ${if(id==306)"version 1.2.30" else "Release video"}</a></h2></li>"""
      }
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      val read=r.calls.filter{it.url.host=="publish.x.com"}.map{it.url.queryParameter("url")}
      assertEquals(listOf("https://x.com/Acme/status/306",url),read)
      // Only the original with a matching response URL can be retained.
      val result=checkNotNull(r.received).report("",false)
      assertTrue(result,result.contains(url) && !result.contains("status/306") && result.contains(content))
    }
  }

  @Test fun aBlockedRefinementDoesNotStartAnOEmbedRead(){
    Run().use{r->
      r.refinementStatus=403
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      assertFalse(r.child.hasVersionedPost)
      assertEquals(2,r.calls.size)
      assertTrue(r.calls.none{it.url.host=="publish.x.com"})
      assertTrue(checkNotNull(r.received).report("",false).contains("github.com"))
    }
  }

  @Test fun cancelInFlightAndDiscardLateResultsAfterRevocation(){
    for(early in listOf(true,false))Run().use{r->
      r.holdPosts=early
      r.finishWeb()
      val verified=r.child.current
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      if(early){
        assertTrue(r.entered.await(3,TimeUnit.SECONDS))
        r.child.cancel()
        r.gate.countDown()
        assertEquals(1,r.commits)
      }
      val late=r.next()
      r.valid=false
      late()
      r.child.cancel()
      assertFalse(r.child.hasVersionedPost)
      assertTrue(r.child.cancelled)
      assertFalse(r.child.pending)
      assertEquals(1,r.commits)
      assertSame(verified,r.received)
      assertEquals(1,r.child.takeEvents().length())
      if(early)assertEquals(1,r.calls.size)
    }
  }

  @Test fun snippetsTitlesAuthorNamesAndRestrictedPagesCannotBecomeVersionEvidence(){
    for(case in listOf("profile","title","author","link","scope","denied","restricted","unrelated","unversioned"))Run().use{r->
      when(case){
        "profile"->r.target="https://x.com/Acme"
        "title"->r.body=post("Acme has an update to improve navigation")
        "author"->r.body=post("Acme has a new search feature",author="Acme v1.2.30")
        "link"->r.body=post("Acme update https://example.org/releases/v1.2.30")
        "scope"->r.body=post(link="https://x.com/Acme/status/456")
        "denied"->r.status=403
        "restricted"->r.body=post("Log in to read this post about Acme v1.2.30")
        "unrelated"->r.target="https://x.com/Another/status/123"
        "unversioned"->r.body=post("Acme update supports Android 15.1 only")
      }
      r.finishWeb()
      assertTrue(r.child.requestPostFallback(app))
      r.detach()
      r.drain()
      assertFalse(case,r.child.hasVersionedPost)
      assertFalse(case,checkNotNull(r.received).verified)
      assertEquals(1,r.commits)
      if(case=="denied")assertEquals(1,r.calls.size)
    }
  }
}
