package app.kivio.agent

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PublicBackupTest {
  private val term="Mira accessibility"
  private val prompt="请上网查 Mira accessibility，顺便介绍要点"
  private fun plan(value:String=term,request:String=prompt)=PublicSearch.query(GoalStep("search","网页",value),request)
  private val link="https://docs.mira.dev/accessibility"
  private val original="<main><h1>Mira accessibility</h1><p>Large text is available in all applications.</p></main>"
  private val empty="<ol id=b_results><li class=b_no>No matches</li></ol>"
  private val result="""<ol id=b_results><li class=b_algo><h2><a href="$link">Mira accessibility</a></h2></li></ol>"""
  private fun rpc(value:String)=JSONObject().put("jsonrpc","2.0").put("id",1)
    .put("result",JSONObject().put("content",JSONArray().put(JSONObject().put("type","text").put("text",value)))).toString()
  private fun record(url:String=link)="Title: Mira accessibility\nURL: $url\nPublished: N/A\nAuthor: N/A\nHighlights:\nSearch snippet only."
  private val packet="event: message\ndata: "+rpc(record())+"\n\n"
  private fun run(primary:String=empty,status:Int=200,query:PublicLookup.Query=plan(),raw:String=packet,
                  doc:()->String={original}):Pair<PublicPage,List<Request>>{
    val calls=CopyOnWriteArrayList<Request>()
    val client=OkHttpClient.Builder().addInterceptor{chain->
      val request=chain.request()
      calls.add(request)
      val host=request.url.host
      val value=when(host){
        BingSearch.HOST->primary
        "mcp.exa.ai"->raw
        "docs.mira.dev"->doc()
        "raw.githubusercontent.com"->"""cask "mira" do
  version "2.3.4"
  name "Mira"
  desc "AI web browser"
  homepage "https://mira.dev/"
end
"""
        else->error("Unexpected host $host")
      }
      Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(if(host==BingSearch.HOST)status else 200).message("fixture")
        .body(value.toResponseBody((if(host=="mcp.exa.ai")"text/event-stream" else "text/html").toMediaType())).build()
    }.build()
    try{return PublicLookup(client).collect(listOf(query)).single() to calls.toList()}
    finally{client.dispatcher.executorService.shutdownNow();client.connectionPool.evictAll()}
  }

  @Test fun onlyPublicIndependentTermsCanBeShared(){
    assertTrue(plan().allowBackup)
    assertTrue(plan().copy(text="Mira accessibility details").allowBackup)
    assertTrue(PublicLookup.Query::class.java.methods.any{it.name=="copy" && it.parameterTypes.size==4})
    assertTrue(plan("Mira 最新版本 官方发布","请在网上和 X 上查 Mira 最新版本，给我官方发布").allowBackup)
    assertFalse(PublicLookup.Query("网页",term).allowBackup)
    for(request in listOf(term,"上网查 Mira 的联系人","上网查我家附近的 Mira","只在网上查 Mira accessibility",
             "查网上 site:mira.dev Mira accessibility","查网上 https://mira.dev 的 Mira accessibility",
             "查网上的内部 Mira accessibility","在 X 上查 Mira accessibility","上网查别的产品")){
      assertFalse(request,plan(request=request).allowBackup)
    }
    for(value in listOf("Mira https://other.dev","Mira @some","Mira inurl:docs","site:mira.dev Mira",
        "Mira 12345678","Mira my mail","Mira private notes","Mira 聊天","Mira 账号","Mira token","Mira X",
        "Mira 邮箱","Mira 家庭地址","Mira 附近","Mira_email","Mira 电子邮件","Mira 定位"))
      assertFalse(value,PublicWeb.backupTerm(value))
  }

  @Test fun everyNameAndNumberMustBePresentEvenAcrossScriptsAndLongLists(){
    for((request,value) in listOf(
        prompt to "$term 合成地名",prompt to "Mira合成地名",prompt to "$term 503",
        prompt to "MiraBeta accessibility",prompt to "Mira 合成地名最新版本",
        "请上网查 远行者 故事" to "远行者 合成地名",
        "请上网查 远行者 故事" to "远行者 AnotherBrand",
        "请上网查 远行者 故事" to "最新版本",
        "请上网查 aa bb cc dd ee ff gg hh" to "aa bb cc dd ee ff gg hh AnotherBrand")){
      val q=plan(value,request)
      assertFalse(value,q.allowBackup)
      assertTrue(value,run(query=q).second.none{it.url.host=="mcp.exa.ai"})
    }
  }

  @Test fun refinementCannotAuthorizeNewNamesEvenWhenItRetainsTheOriginalTopic(){
    fun refined(q:PublicLookup.Query,next:String):PublicLookup.Query?{
      val reply=JSONObject().put("retry",true).put("query",next).toString()
      return ResearchReview.refine(q,PublicPage(q.source,q.text),reply)
    }
    val initial=plan()
    for(added in listOf("合成地名","邮箱","305","合成地名更新日志")){
      val next="$term $added"
      assertFalse(initial.copy(text=next).allowBackup)
      val retry=refined(initial,next)?:continue
      assertFalse(next,retry.allowBackup)
      assertTrue(next,run(query=retry).second.none{it.url.host=="mcp.exa.ai"})
      assertFalse(retry.copy(text="Mira $added").allowBackup)
    }
    val retry=checkNotNull(refined(initial,"Mira accessibility details"))
    assertTrue(retry.allowBackup)
    assertTrue(run(query=retry).second.any{it.url.host=="mcp.exa.ai"})
    assertFalse(PublicLookup.Query("网页",term).copy(text=retry.text).allowBackup)
  }

  @Test fun ordinaryChineseSearchAndMixedReleaseQueriesStillHaveAnIndependentWebPath(){
    val chinese=plan("极光 形成 原因","请上网查一下极光形成的原因")
    assertTrue(chinese.allowBackup)
    val (page,calls)=run(status=202,query=chinese){
      "<main><h1>极光形成的原因</h1><p>太阳带电粒子进入高层大气，与气体分子碰撞后发光。</p></main>"
    }
    assertTrue(page.verified)
    assertTrue(page.hits.single().body.contains("气体分子"))
    val outbound=Buffer().also{calls.single{it.url.host=="mcp.exa.ai"}.body!!.writeTo(it)}.readUtf8()
    assertEquals(chinese.text,JSONObject(outbound).getJSONObject("params").getJSONObject("arguments").getString("query"))
    assertTrue(chinese.copy(text="形成 极光 原因").allowBackup)
    val prompt="请在网上和 X 查 Mira 浏览器最新版本"
    for(term in listOf("Mira浏览器最新版本","Mira browser latest version","Mira 官方更新日志")){
      val q=plan(term,prompt)
      assertEquals(PublicLookup.PostAccess.DENIED,q.posts)
      assertTrue(term,q.allowBackup)
      assertTrue(q.copy(text="Mira release notes").allowBackup)
    }
    assertTrue(plan("远行者浏览器更新日志","请上网查远行者浏览器的更新日志").allowBackup)
  }

  @Test fun backupUsesOnlyCheckedTermsAndDocumentsRemainIndependent(){
    for(code in listOf(202,200)){
      val (page,calls)=run(status=code)
      assertEquals(listOf(BingSearch.HOST,"mcp.exa.ai","docs.mira.dev"),calls.map{it.url.host})
      val request=calls[1]
      assertEquals("https://mcp.exa.ai/mcp",request.url.toString())
      assertEquals("POST",request.method)
      for(header in listOf("Authorization","Cookie","Proxy-Authorization","Referer"))assertNull(request.header(header))
      val body=Buffer().also{request.body!!.writeTo(it)}.readUtf8()
      assertFalse(body.contains(prompt))
      val params=JSONObject(body).getJSONObject("params")
      assertEquals("web_search_exa",params.getString("name"))
      assertEquals(term,params.getJSONObject("arguments").getString("query"))
      assertTrue(page.verified)
      assertTrue("Large text" in page.hits.single().body)
      assertFalse("Search snippet" in page.hits.single().body)
    }
  }

  @Test fun noFallbackAcrossAccessRefusalOrWhenPrimaryFoundAUsableSource(){
    for(code in listOf(401,403,429))assertEquals(1,run(status=code).second.size)
    assertEquals(1,run("<form id='challenge-form'></form>").second.size)
    assertEquals(listOf(BingSearch.HOST),run(query=plan(request="查阅 Mira accessibility")).second.map{it.url.host})
    assertEquals(2,run(result).second.size)
  }

  @Test fun restrictedBodiesAndNonPublicDnsHaveSeparateLocalOutcomes(){
    for((name,read) in listOf<Pair<String,()->String>>(
      "DOCUMENT_DNS_BLOCKED" to {throw PublicDocument.NonPublicAddress()},
      "DOCUMENT_DNS_FAILED" to {throw UnknownHostException("internal.invalid")},
      "DOCUMENT_TIMEOUT" to {throw SocketTimeoutException("private data")},
      "DOCUMENT_RESTRICTED" to {"<main><form id='challenge-form'></form>Mira</main>"},
      "DOCUMENT_UNVERIFIED" to {"<main>Unrelated material here</main>"})){
      val (page,calls)=run(doc=read)
      assertEquals(3,calls.size)
      assertFalse(page.verified)
      assertTrue(page.hits.single().body.isBlank())
      assertTrue("Exa 摘要" in page.hits.single().snippet)
      assertEquals(name,ResearchReview.outcome(page,false))
      val input=JSONObject(ResearchReview.input(plan(),page,false))
      assertEquals(name,input.getString("outcome"))
      assertFalse(input.getBoolean("canVerify"))
      assertFalse("internal.invalid" in input.toString() || "private data" in input.toString())
    }
  }

  @Test fun machineVerificationAndPersonSpecificUrlsCannotBePromoted(){
    val urls=listOf(link,"http://mira.dev/page","https://localhost/page","https://x.com/team/status/112",
      "https://mira.dev/login","https://mira.dev/page?token=123","https://mcp.exa.ai/mcp")
    val hits=PublicWeb.backupResults(rpc(urls.joinToString("\n\n---\n\n"){record(it)}))
    assertEquals(listOf(link),hits.map{it.url})
    assertTrue(hits.single().body.isEmpty())
    assertTrue(run(raw=rpc("Unstructured answer $link")).first.hits.isEmpty())
    assertTrue(run(raw=packet+packet).first.hits.isEmpty())
  }

  @Test fun aDistributionIndexDoesNotVerifyAnOfficialAnnouncement(){
    val query=plan("Mira 最新版本 官方发布","请在网上和 X 上查 Mira 最新版本，给我官方发布")
    val page=run(query=query){throw PublicDocument.NonPublicAddress()}.first
    assertFalse(page.verified)
    assertTrue("macOS" in page.reason)
    assertEquals("2.3.4",page.hits.first().currentVersion)
    assertEquals(link,page.hits.last().url)
  }

  @Test fun aSearchQualifierIsNotANewUserRequirementAndAnIndexWinsOverTheCatalog(){
    val request="查一下 Mira 最新的版本，也可以用 X 一起查一查"
    val q=plan("Mira 最新版本 官方发布",request)
    val preview="https://docs.mira.dev/changelog/native"
    val extra=rpc(record(preview))
    val (catalog,attempts)=run(result,query=q,raw=extra){throw PublicDocument.NonPublicAddress()}
    assertTrue(catalog.verified)
    assertEquals("2.3.4",catalog.hits.first().currentVersion)
    assertEquals(1,attempts.count{it.url.host=="mcp.exa.ai"})
    assertTrue(attempts.any{it.url.toString()==preview})
    val (actual,reads)=run(result,query=q,raw=extra){
      "<main><h1>Mira Browser changelog</h1><h2>v3.2.1</h2><p>New release improves navigation.</p>"+
        "<h2>v3.2.0</h2><p>Old build.</p><h2>v3.1.9</h2><p>Older build.</p></main>"
    }
    assertTrue(actual.verified)
    assertEquals(preview,actual.hits.single().url)
    assertTrue("3.2.1" in actual.hits.single().body)
    assertFalse(reads.any{it.url.host=="raw.githubusercontent.com"})
  }

  @Test fun additionalPlatformPermissionKeepsThePublicReleaseQuestionIndependent(){
    for((request,name) in listOf(
        "帮我去查一下Aside最新的版本，也可以用X一起查一查" to "Aside",
        "查 Mira 最新版本，还可以在 X 上搜一下" to "Mira",
        "帮我查一下Mira最新的版本 X上也可以看看" to "Mira",
        "帮我查一下 Mira 更新到什么版本了，也可以通过 X 核实一下" to "Mira",
        "查一下远行者浏览器最新的版本，也可以用 X 一起查一查" to "远行者",
        "Check the latest version of Mira. You can also check X." to "Mira")){
      val web=GoalStep("search","网页","$name 最新的版本")
      val app=GoalStep("phone","X","inspect","核实 $name 最新版本")
      val pair=GoalPlan(listOf(web,app))
      val source=checkNotNull(PublicSearch.parallel(request)){request}
      assertTrue(request,source.optional)
      assertTrue(request,ReleaseEvidence.needsVersion(request))
      val single=GoalPlan(listOf(web))
      assertSame(request,single,PublicSearch.route(single,request,listOf("X")))
      assertNull(request,source.missing(single,false))
      assertNotNull(request,source.missing(GoalPlan(listOf(app)),false))
      val checked=GoalPlan.decide("cloud","cloud",{false},{false},source){_,issue->
        if(issue==null)GoalPlan(listOf(app)).encode() else single.encode()
      }
      assertEquals(request,pair,checked)
      val query=TaskResearch.queries(checked,request).single()
      assertEquals(request,PublicLookup.PostAccess.DENIED,query.posts)
      assertTrue(request,query.allowBackup)
      assertTrue(request,query.latest)
      assertEquals(request,query,PublicSearch.query(web,request))
      val extra=checkNotNull(source.postFallback(checked)){request}
      assertEquals(request,web.value,extra.text)
      assertTrue(request,extra.latest)
      assertFalse(request,extra.allowBackup)
      assertEquals(request,PublicLookup.PostAccess.REQUIRED_X,extra.posts)
    }
  }

  @Test fun aSinglePlatformOrPrivateQuestionCannotGrantAnIndependentRead(){
    for(request in listOf("在 X 上查一下 Mira 最新的版本","只在 X 上查 Mira 最新版本",
        "查 Mira 最新版本，别上网，也可以用 X 一起查一查",
        "查 Mira 最新版本，如果找不到也可以用 X 一起查一查",
        "查 Mira 最新版本，或者也可以用 X 一起查一查",
        "查我安装的 Mira 最新版本，也可以用 X 一起查一查",
        "查我的 Mira 最新版本，也可以用 X 一起查一查",
        "查 Mira 通讯录，也可以用 X 一起查一查",
        "查 Mira 最新版本，也可以用 X 查另一个产品的消息",
        "查 Mira 最新版本，X 上也有人讨论",
        "Check only X for the latest version of Mira.")){
      assertNull(request,PublicSearch.parallel(request))
      assertFalse(request,plan("Mira latest version",request).allowBackup)
    }
    val x=plan("Mira latest version","在 X 上查一下 Mira 最新的版本")
    assertEquals(PublicLookup.PostAccess.REQUIRED_X,x.posts)
  }

  @Test fun releaseInformationIsADescriptorButNeverAnAdditionalCompany(){
    val request="帮我去查一下 Mira 最新的版本，也可以用 X 一起查"
    for(term in listOf("Mira 最新版本 正式版 发布信息","Mira 更新信息","Mira 发行说明")){
      val q=plan(term,request)
      assertTrue(term,q.allowBackup)
      assertEquals(PublicLookup.Catalog.VERSION,q.catalog)
      val (page,calls)=run(query=q){throw PublicDocument.NonPublicAddress()}
      assertTrue(term,page.verified)
      assertTrue(term,calls.any{it.url.host=="raw.githubusercontent.com"})
    }
    for(term in listOf("Mira 最新版本 正式版 公司名发布信息","Mira 发行说明 某用户","Mira 更新信息112")){
      val q=plan(term,request)
      assertFalse(term,q.allowBackup)
      assertEquals(PublicLookup.Catalog.EXCLUDED,q.catalog)
    }
  }

  @Test fun anUnrelatedProductIsNotAnAlternativeCitationAfterAWebRefinement(){
    val other="""<ol id=b_results><li class=b_algo><h2><a href="https://other.dev/prices">Other Office pricing</a></h2>
      <div class=b_caption><p>Compare our subscription plans.</p></div></li></ol>"""
    val query=PublicLookup.Query("网页","Mira browser latest version updates",true,
      PublicLookup.PostAccess.DENIED,catalog=PublicLookup.Catalog.EXCLUDED)
    val (page,calls)=run(primary=other,query=query)
    assertEquals(1,calls.size)
    assertFalse(page.verified)
    assertFalse(page.render(600).contains("other.dev"))
    assertTrue(page.hits.isEmpty())
  }

  @Test fun aShortSearchTermCannotEraseOriginalVersionConstraints(){
    val all="请查 Mira 最新的版本，也可以用 X 一起查一查"
    for(text in listOf("Mira 最新的版本","Mira","Mira release notes")){
      val q=plan(text,all)
      val (page,calls)=run(query=q){throw PublicDocument.NonPublicAddress()}
      assertTrue(text,page.verified)
      assertEquals("2.3.4",page.hits.first().currentVersion)
      assertTrue("macOS" in page.hits.first().body)
      assertTrue(calls.none{it.url.host.endsWith("x.com")})
    }
    for(goal in listOf("Mira 浏览器 Android 最新版本","Mira 浏览器最新版本和更新日志",
        "Mira 浏览器 Windows 最新版本","我的 Mira 浏览器最新版本")){
      val q=plan("Mira browser latest version","请上网查 $goal")
      val (page,calls)=run(query=q){throw PublicDocument.NonPublicAddress()}
      assertFalse(goal,page.verified)
      assertFalse(goal,calls.any{it.url.host=="raw.githubusercontent.com"})
    }
    val q=plan("Mira browser latest version","请上网查 Mira 浏览器的官方最新版本")
    val page=run(query=q){throw PublicDocument.NonPublicAddress()}.first
    assertFalse(page.verified)
    assertTrue("macOS" in page.reason)
  }
}
