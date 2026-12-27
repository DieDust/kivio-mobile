package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class HostedSearchReplyTest {
  private val link="https://x.com/Acme/status/123456789"
  private val original="Acme · @Acme · May 5, 2026 · Added tab previews."
  private val hit=PublicHit("Browser",link,body=original)
  private val page=PublicPage("网页","site:x.com Acme browser",listOf(hit))
  private val model="unsupported model assertion"
  private fun answer()=JSONObject().put("text",model).put("calls",JSONArray().put("read_observations"))
    .put("snapshot","native transcript").put("draft",JSONObject().put("text","draft content"))
    .put("action",JSONObject().put("kind","timer"))

  private fun resolve(data:PublicPage=page,english:Boolean=false,summary:()->JSONObject):JSONObject {
    var requests=0
    val result=HostedSearchReply(data,english).resolve({true}){requests++;summary()}
    assertEquals(1,requests)
    return result
  }
  private fun assertPartial(reply:JSONObject){
    assertFalse(reply.getBoolean("completed"))
    assertTrue(reply.getBoolean("direct"))
    assertTrue(reply.getString("text").isNotBlank())
    for(key in listOf("action","draft","error","snapshot","procedure"))assertFalse(key,reply.has(key))
  }

  @Test fun longDocumentsKeepTheirSourceAndSelectedPassagesInEitherLanguage(){
    val doc=ArticleWindows(hit.copy(body=ExaDocument.PREFIX+"Opening "+"x".repeat(2850),
      remainingText="y".repeat(1100)+"Middle event occurred."+"z".repeat(4200)+"Closing statement.",extracted=true))
    doc.show(2)
    doc.keep("Middle event occurred.")
    doc.show(3)
    doc.show(4)
    val article=page.copy(hits=listOf(doc.receipt()))
    for(english in listOf(true,false)){
      val req=JSONObject().put("provider",JSONObject()).put("prompt","Read the report.")
        .put("instructions","Respond directly.").put("context",JSONObject().put("document","old device data"))
      val result=HostedSearchReply(article,english).resolvePublic(req,{true}){input->
        val policy=input.getString("instructions")
        assertTrue(policy.contains(if(english)"best supported match" else "最符合线索的候选"))
        assertTrue(policy.startsWith("Respond directly."))
        assertTrue((if(english)"selected passages" else "按需选段") in policy)
        assertFalse("old device data" in input.toString() || "Middle event" in policy)
        val text=input.getJSONObject("context").getString("document")
        assertTrue(text.length<=7000 && text.endsWith(link))
        assertTrue("Opening" in text && "Middle event occurred." in text && "Closing statement." in text)
        assertEquals(!english,ExaDocument.PREFIX in text)
        assertEquals(english,"possibly cached" in text)
        JSONObject().put("publicEvidenceRead",true).put("snapshot","next")
          .put("text","Read report.").put("calls",JSONArray())
      }
      assertEquals("next",result.getString("snapshot"))
    }
  }

  @Test fun skippedReadsDiscardUnsupportedTextAndKeepTheLocalPostAndDate(){
    for(calls in listOf(null,JSONArray(),JSONArray().put("read_document"),
        JSONArray().put("read_observations_extra"),JSONArray().put(JSONObject().put("name","read_observations")))){
      val result=resolve{answer().put("calls",calls)}
      assertPartial(result)
      assertEquals(0,result.getJSONArray("calls").length())
      val text=result.getString("text")
      assertTrue(text.contains("未读取检索结果"))
      assertTrue(text.contains(original))
      assertTrue(text.contains(link))
      assertFalse(result.toString().contains(model))
    }
  }

  @Test fun anActualReadAndVerifiedPageAreBothRequiredForSnapshotRetention(){
    val result=resolve{answer().put("text","New previews.").put("performance",JSONObject().put("ms",5))}
    assertEquals("native transcript",result.getString("snapshot"))
    assertTrue(result.optBoolean("completed",true))
    assertEquals("read_observations",result.getJSONArray("calls").getString(0))
    assertTrue(result.getString("text").endsWith(link))
    assertEquals(5,result.getJSONObject("performance").getInt("ms"))
    assertFalse(result.has("action"))
    assertFalse(result.has("draft"))
    val partial=resolve(page.copy(unavailable="未能确认最近的发布日期")){answer().put("text","New previews.")}
    assertPartial(partial)
    assertTrue(partial.getString("text").contains("未能确认最近的发布日期"))
    assertTrue(partial.getString("text").endsWith(link))
  }

  @Test fun titleOnlyAndEmptyResultsCannotStartASummary(){
    for(source in listOf(page.copy(hits=emptyList(),unavailable="访问受限"),
        page.copy(hits=emptyList()),page.copy(hits=listOf(hit.copy(body=""))))){
      var requests=0
      val result=HostedSearchReply(source,false).resolve({true}){requests++;answer()}
      assertEquals(0,requests)
      assertPartial(result)
      assertTrue(result.getString("text").contains("未读到可核实"))
      if(source.hits.isNotEmpty()){
        assertTrue(result.getString("text").contains("仅标题"))
        assertTrue(result.getString("text").contains(link))
      }
      if(source.unavailable.isNotEmpty())assertTrue(result.getString("text").contains(source.unavailable))
    }
  }

  @Test fun snippetsNeverCountAsFullPostsEvenWithAReadReceipt(){
    val snippet=page.copy(hits=listOf(hit.copy(snippet="Snapshot previews",body="")))
    val read=resolve(snippet){answer().put("text","可能新增了预览。")}
    assertPartial(read)
    assertTrue(read.getString("text").contains("只取到搜索摘要"))
    assertTrue(read.getString("text").contains(link))
    val skipped=resolve(snippet,true){answer().put("calls",JSONArray())}
    assertPartial(skipped)
    assertTrue(skipped.getString("text").contains("Search snippet only"))
    assertTrue(skipped.getString("text").contains("Snapshot previews"))
    assertFalse(skipped.getString("text").contains("Original"))
    assertTrue(skipped.getString("text").contains(link))
  }

  @Test fun failedOrMalformedSummaryReturnsPublicEvidenceOnceAndOmitsInternalErrors(){
    for(result in listOf(resolve{throw IllegalArgumentException("response internals")},
        resolve{answer().put("error","response internals").put("errorKind","timeout")},
        resolve{answer().put("text","  ")},resolve{answer().put("snapshot",JSONObject.NULL)},
        resolve{answer().put("text",JSONObject().put("value",model))})){
      assertPartial(result)
      val text=result.getString("text")
      assertTrue(text.contains(original))
      assertTrue(text.contains(link))
      assertFalse(result.toString().contains("response internals"))
      assertFalse(result.toString().contains(model))
    }
  }

  @Test fun modelLinksCannotHideACompleteCanonicalSourceOrDuplicateAnExactCitation(){
    val prefix=resolve{answer().put("text","See "+link+"987")}
    assertTrue(prefix.getString("text").endsWith("\n"+link))
    val markdown="See [release]($link)."
    assertEquals(markdown,resolve{answer().put("text",markdown)}.getString("text"))
    val repository="https://github.com/team/project/releases/tag/v3.5"
    val release=PublicPage("GitHub Release","team/project",listOf(PublicHit("Release 3.5",repository)))
    val fallback=resolve(release,true){answer().put("calls",JSONArray())}
    assertPartial(fallback)
    assertTrue(fallback.getString("text").contains("Release 3.5\n"+repository))
  }

  @Test fun cancellationAndOwnerLossWinOverBothModelAndLocalOutput(){
    val action=HostedSearchReply(page,false)
    var current=true
    var requests=0
    val lost=action.resolve({current}){requests++;current=false;answer()}
    val expired=action.resolve({current}){requests++;answer()}
    assertEquals(1,requests)
    for(result in listOf(lost,expired,resolve{throw CancellationException()},resolve{throw SecurityException()},
        resolve{answer().put("errorKind","revoked")},resolve{answer().put("status",403)})){
      assertTrue(result.has("error"))
      assertFalse(result.getBoolean("completed"))
      for(key in listOf("text","snapshot","action","draft","calls"))assertFalse(result.has(key))
      assertFalse(result.toString().contains(original))
    }
  }

  @Test fun interruptionDoesNotExposeRetrievedDataOrClearTheWorkersStopSignal(){
    try {
      val interrupted=resolve{throw InterruptedException()}
      assertTrue(Thread.currentThread().isInterrupted)
      assertTrue(interrupted.has("error"))
      assertFalse(interrupted.has("text"))
      val alreadyStopped=HostedSearchReply(page,true).resolve({true}){throw AssertionError("unexpected call")}
      assertTrue(alreadyStopped.has("error"))
      assertFalse(alreadyStopped.has("text"))
    }finally{Thread.interrupted()}
  }

  @Test fun toolFreeSummariesRequireARealLocalDeliveryReceiptAndNoDeviceMaterial(){
    val inChat=JSONObject().put("provider",JSONObject()).put("prompt","What's new?")
      .put("snapshot","older snapshot").put("context",JSONObject().put("status","local-device-data"))
    val host=HostedSearchReply(page,true)
    fun success()=JSONObject().put("publicEvidenceRead",true).put("snapshot","next")
      .put("text","New previews.").put("calls",JSONArray())
    var sent=0
    val result=host.resolvePublic(inChat,{true}){req->
      sent++
      assertTrue(req.getBoolean("public_evidence"))
      assertTrue(req.getBoolean("text_only"))
      assertFalse(req.getBoolean("chat_only"))
      assertEquals("older snapshot",req.getString("snapshot"))
      val context=req.getJSONObject("context")
      assertTrue(context.getBoolean("observations") && context.getBoolean("native_planned"))
      assertTrue(context.getString("status").isEmpty())
      assertTrue(original in context.getString("document") && link in context.getString("document"))
      assertTrue(context.getString("document").toByteArray().size<=32768)
      assertFalse(req.toString().contains("local-device-data"))
      success()
    }
    assertEquals(1,sent)
    assertEquals("next",result.getString("snapshot"))
    assertTrue(result.getString("text").endsWith(link))
    assertEquals(0,result.getJSONArray("calls").length())
    assertFalse(inChat.has("public_evidence"))
    for(invalid in listOf(success().put("publicEvidenceRead",false),success().put("publicEvidenceRead","true"),
      success().put("calls",JSONArray().put("read_observations")),success().put("action",JSONObject()),
      success().put("snapshot",""))){
      val output=host.resolvePublic(inChat,{true}){invalid}
      assertPartial(output)
      assertFalse(output.getString("text").contains("New previews."))
      assertTrue(output.getString("text").contains(link))
    }
    val stale=host.resolvePublic(inChat,{false}){throw AssertionError("expired caller")}
    assertTrue(stale.has("error"))
    assertPartial(host.resolvePublic(inChat.put("recalled",JSONArray().put("private")),{true}){throw AssertionError("sent notes")})
  }

  @Test fun snippetSummaryRetainsASourceAndScopeWithoutClaimingSuccess(){
    val url="https://museum.city.dev/hours"
    val source=PublicPage("网页","museum hours",listOf(PublicHit("Museum hours",url,"Open weekdays 9 to 5.")),
      PublicLookup.Failure.DOCUMENT_DNS_FAILED.description)
    val result=HostedSearchReply(source,false).resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
      assertTrue(req.getJSONObject("context").getString("document").contains("仅搜索摘要"))
      JSONObject().put("text","工作日开放。").put("snapshot","next").put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertPartial(result)
    assertTrue("依据搜索摘要" in result.getString("text") && result.getString("text").endsWith(url))
    assertFalse("解析失败" in result.getString("text"))
    val partial=TaskSources.collect(GoalEvidence().apply{add(source)})
    assertTrue("Open weekdays" in partial.report("",false))
    assertFalse(partial.verified)
    val different=TaskSources.collect(GoalEvidence().apply{add(source.copy(term="Mira latest version"))},versionOnly=true)
    assertFalse("Open weekdays" in different.report("",false))
  }

  @Test fun publicSummariesDoNotAppendTheEntireSourceCard(){
    val sources=(1..4).map{PublicHit("Museum","https://museum.dev/hours/$it","Open 10 to 5.")}
    val data=PublicPage("网页","Museum",sources)
    fun summarize(body:String)=HostedSearchReply(data,false)
      .resolvePublic(JSONObject().put("provider",JSONObject()),{true}){
        JSONObject().put("text",body).put("snapshot","next").put("calls",JSONArray()).put("publicEvidenceRead",true)
      }.getString("text")
    val cited="依据搜索摘要，[博物馆](${sources[2].url})今天 10 点开门。"
    assertEquals(cited,summarize(cited))
    for(reply in listOf("今天 10 点开门。","今天 10 点开门。${sources[0].url}23")){
      val result=summarize(reply)
      assertTrue(result.endsWith("\n"+sources.first().url))
      assertTrue(sources.drop(1).none{it.url in result})
    }
  }

  @Test fun differentUnconfirmedCandidatesDoNotAcquireTheFirstLinkByDefault(){
    val sources=listOf(PublicHit("North coast","https://museum.dev/n","Regional museum."),
      PublicHit("Northwind","https://studio.dev/n","Design studio."))
    val data=PublicPage("网页","North",sources)
    fun reply(text:String)=HostedSearchReply(data,true)
      .resolvePublic(JSONObject().put("provider",JSONObject()),{true}){request->
        assertTrue(request.getString("instructions").contains("unconfirmed leads"))
        JSONObject().put("text",text).put("snapshot","next").put("calls",JSONArray()).put("publicEvidenceRead",true)
      }.also(::assertPartial).getString("text")
    val guess=reply("Northwind is a possible spelling.")
    assertTrue(sources.none{it.url in guess})
    assertTrue(sources.last().url in reply("Possibly [Northwind](${sources.last().url})."))
  }

  @Test fun onlyReplayThePristineToolFreeSummaryAndNeverReopenItsSources(){
    var attempts=0
    var reconnects=0
    val result=HostedSearchReply(page,true).resolvePublic(JSONObject().put("provider",JSONObject()),{true},{reconnects++;true}){req->
      assertTrue(req.getBoolean("public_evidence") && req.getBoolean("text_only"))
      val doc=req.getJSONObject("context")
      assertTrue(original in doc.getString("document"))
      doc.put("document","mutated by citation marking")
      if(++attempts==1)JSONObject().put("error","service").put("errorKind","service").put("status",503)
      else JSONObject().put("text","Answer").put("snapshot","ok").put("publicEvidenceRead",true).put("calls",JSONArray())
    }
    assertEquals(2,attempts)
    assertEquals(1,reconnects)
    assertEquals("ok",result.getString("snapshot"))
  }

  @Test fun aLoneUnrelatedTitleCannotAnchorAnUnconfirmedAnswer(){
    val wrong=PublicHit("介绍银河剧场和周边","https://other.dev/one",body="Unrelated history")
    val data=PublicPage("网页","星河剧院",listOf(wrong),selectedByModel=true)
    val prompt="听说过星河剧院吗"
    val result=HostedSearchReply(data,false,"你$prompt").resolvePublic(JSONObject().put("provider",JSONObject()),{true}){request->
      val document=request.getJSONObject("context").getString("document")
      assertFalse("银河" in document || wrong.body in document)
      JSONObject().put("text","身份尚未核实。").put("snapshot","drop").put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertPartial(result)
    assertTrue(PublicName.closeTitle("morning","About Monring"))
    assertTrue(PublicName.closeTitle("morning","About Morningg"))
    assertTrue(PublicName.closeTitle("morning","Morniing"))
    assertTrue(PublicName.closeTitle("morning","ABOUT Mornng"))
    assertFalse(PublicName.closeTitle("morning","evening"))
    assertNull(PublicName.subject("What is the capital of France?"))
    assertNull(PublicName.subject("你知道怎么打开文件吗？"))
    assertFalse(data.unresolvedIdentity("What is entropy?"))
  }

  @Test fun titleHintsCanBridgeAnInformalNameAndAnOfficialTitleButNeverASharedCategoryAlone(){
    val leads=PublicName.titleHints("蓝宝石剧院","Sapphire Theater",
      sequenceOf("海湾剧院","Local Theater","Sapphire House of Arts","蓝宝石艺术中心","蓝宝石艺术中心"))
    assertEquals(listOf("Sapphire House of Arts","蓝宝石艺术中心"),leads)
    assertEquals(4,PublicName.titleHints("sapphire",null,(1..30).asSequence().map{"Sapphire no. $it"}).size)
    assertTrue(PublicName.titleHints("sapphire",null,sequenceOf("Sapphire @alice")).isEmpty())
  }

  @Test fun transportNamesAreNotPartOfAnArticleOrAHypothesis(){
    val hit=PublicHit("Parallel · Voyager · Archive","https://archive.dev/info","Article details")
    val second=PublicHit("Exa · Atlas","https://archive.dev/doc","Exa 摘要 · Archive details")
    assertFalse("Parallel" in hit.subjectText || "Exa" in second.subjectText)
    assertEquals("Parallel · Original",hit.copy(label="Exa · Parallel · Original").evidenceTitle)
    assertEquals("Voyager · Archive",SourceCitations.link("网页",hit)?.getString("label"))
    val page=PublicPage("网页","Voyagr",listOf(hit,second),candidateName="Voyager",reviewClosed=true)
    val rendered=page.render(2000)
    assertFalse("Parallel" in rendered || "Exa" in rendered)
    var seen=false
    HostedSearchReply(page,false,"What is Voyagr?").resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
      val text=req.getJSONObject("context").getString("document")
      assertTrue("Voyager · Archive" in text && "Parallel" !in text && "Atlas" !in text)
      seen=true
      JSONObject().put("error","test")
    }
    assertTrue(seen)
  }

  @Test fun conditionalFactsNeedSelectedEvidenceForTheNamedCandidateAndACurrentCitation(){
    val hit=PublicHit("Voyager | Project","https://archive.dev/profile",body="Voyager is a space probe.")
    val page=PublicPage("网页","Voyagr",listOf(hit),selectedByModel=true,candidateName="Voyager",reviewClosed=true)
    val goal="What is Voyagr?"
    assertTrue(page.unresolvedIdentity(goal))
    assertEquals("Voyager",page.supportedCandidate())
    assertNull(page.copy(selectedByModel=false).supportedCandidate())
    assertNull(page.copy(hits=listOf(hit.copy(body="Other spacecraft"))).supportedCandidate())
    assertNull(page.copy(hits=listOf(hit.copy(body="",snippet=hit.body))).supportedCandidate())
    assertNull(page.copy(requestBlocked=true).supportedCandidate())
    fun answer(name:String,ref:String):JSONObject{
      return HostedSearchReply(page,true,goal).resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
        val text=req.getJSONObject("context").getString("document")
        assertTrue(hit.body in text && "hypothesis" in text)
        val claims=ClaimSources(listOf(page),true,goal)
        val reply=SourceCitations.resolve("Possibly $name, a space probe $ref",listOf(hit.url),false,claims)
        JSONObject().put("text",reply).put("snapshot","discard").put("publicEvidenceRead",true)
          .put("citationAccepted",claims.cited && !claims.rejected).put("citationRejected",claims.rejected)
          .put("calls",JSONArray())
      }
    }
    val ok=answer("Voyager","[[S1]]")
    assertTrue(ok.getBoolean("completed") && !ok.has("snapshot") && hit.url in ok.getString("text"))
    assertFalse(answer("Voyager","[[S2]]").getBoolean("completed"))
    assertFalse(answer("Other","[[S1]]").getBoolean("completed"))
    assertFalse(answer("Voyager","").getBoolean("completed"))
  }

  @Test fun failedSynthesisCannotSubstituteTheBodyOfAnUnconfirmedCandidateForAnAnswer(){
    val hit=PublicHit("Voyager","https://archive.dev/profile",body="Navigation | Voyager | Unrelated details")
    val page=PublicPage("网页","Voyagr",listOf(hit),selectedByModel=true,candidateName="Voyager",reviewClosed=true)
    for(selected in listOf(true,false))for(english in listOf(true,false)){
      val request=JSONObject().put("provider",JSONObject())
      val host=HostedSearchReply(page.copy(selectedByModel=selected),english,"What is Voyagr?")
      val answer=host.resolvePublic(request,{true}){JSONObject().put("error","unavailable")}
      assertPartial(answer)
      val text=answer.getString("text")
      assertEquals(selected,"Voyager" in text)
      assertFalse("Navigation" in text || "Unrelated" in text || hit.url in text || answer.has("snapshot"))
    }
  }

  @Test fun aForeignAliasCanSurviveAnEmptyIndexWithoutBecomingEvidenceOrACitation(){
    val page=PublicPage("网页","罗浮官",candidateName="The Louvre",reviewClosed=true)
    val result=HostedSearchReply(page,false,"你听说过罗浮官吗？").resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
      val input=req.getJSONObject("context").getString("document")
      assertTrue("The Louvre" in input && "线索" in input && "https://" !in input)
      JSONObject().put("text","可能是 The Louvre。[[S1]]").put("snapshot","discard")
        .put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertFalse(result.getBoolean("completed") || result.has("snapshot"))
    assertTrue("The Louvre" in result.getString("text") && "[[S1]]" !in result.getString("text"))
  }

  @Test fun aReviewerCanSelectReadableDocumentsWithoutEstablishingWhoWasAskedAbout(){
    val prompt="你知道蓝岚剧团吗"
    val unrelated=PublicHit("白云剧团","https://origin.dev/page",body="Unrelated biographical material")
    val alternate=PublicHit("蓝兰剧团","https://archive.dev/page",body="Unverified history")
    val data=PublicPage("网页","蓝兰剧团",listOf(unrelated,alternate),selectedByModel=true)
    assertTrue(data.verified && data.unresolvedIdentity(prompt))
    assertFalse(data.unresolvedIdentity("介绍蓝兰剧团"))
    assertFalse(data.unresolvedIdentity("比较这两家剧团"))
    assertFalse(data.copy(requiredSite="origin.dev").unresolvedIdentity(prompt))
    val result=HostedSearchReply(data,false,prompt).resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
      val text=req.getJSONObject("context").getString("document")
      assertTrue("蓝兰剧团" in text && "白云剧团" !in text)
      assertTrue(data.hits.none{it.body in text || it.url in text})
      JSONObject().put("text","可能是蓝兰剧团。[[S2]]").put("snapshot","unrelated")
        .put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertPartial(result)
    assertEquals("可能是蓝兰剧团。",result.getString("text"))
    assertFalse(result.has("snapshot"))
  }

  @Test fun anUnselectedArticleAboutAnotherSubjectOnlyProvidesANameLead(){
    val first=PublicHit("Sunstone","https://one.dev/item",body="A long off-topic biography.")
    val other=PublicHit("Moonstone","https://two.dev/item",snippet="Other material.")
    val data=PublicPage("网页","Monstone",listOf(first,other),PublicLookup.Failure.DOCUMENT_UNVERIFIED.description)
    val question="What is Monstone?"
    assertTrue(data.unmatchedName(question))
    assertFalse(data.copy(term="Moonstone").unmatchedName("What is Moonstone?"))
    assertFalse(data.copy(selectedByModel=true).unmatchedName(question))
    assertFalse(data.copy(requiredSite="one.dev").unmatchedName(question))
    assertFalse(data.copy(needsSource=true).unmatchedName(question))
    assertFalse(data.unmatchedName("Another topic"))
    val result=HostedSearchReply(data,true,question).resolvePublic(JSONObject().put("provider",JSONObject()),{true}){request->
      val text=request.getJSONObject("context").getString("document")
      assertTrue(text,"Moonstone" in text && "Sunstone" !in text)
      assertFalse(first.body in text || other.snippet in text || first.url in text)
      JSONObject().put("text","Possibly Moonstone.[[S1]]").put("snapshot","next").put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertPartial(result)
    assertEquals("Possibly Moonstone.",result.getString("text"))
  }

  @Test fun summaryDoesNotRepeatCaveatsOrExposePerQueryDiagnostics(){
    val p=PublicPage("网页","Museum",listOf(PublicHit("Hours","https://museum.dev/hours","10 to 5")),
      PublicLookup.Failure.DOCUMENT_DNS_BLOCKED.description)
    val rows=GoalEvidence().apply{add(p);add(p.copy(term="Hours",unavailable=PublicLookup.Failure.DOCUMENT_RESTRICTED.description))}
    val short="据搜索摘要，博物馆今天 10 点开门。"
    assertEquals(short,rows.answer(short,false))
    assertEquals("依据搜索摘要，10 点开门。",rows.answer("10 点开门。",false))
    assertTrue(rows.missing().contains("非公网"))
    assertFalse(rows.render(1800).contains("非公网"))
    val reply=HostedSearchReply(p,false).resolvePublic(JSONObject().put("provider",JSONObject()),{true}){req->
      assertFalse(req.getJSONObject("context").getString("document").contains("非公网"))
      JSONObject().put("text",short).put("snapshot","next").put("calls",JSONArray()).put("publicEvidenceRead",true)
    }
    assertPartial(reply)
    assertEquals(short,reply.getString("text").substringBefore("\n"))
    val empty=HostedSearchReply(p.copy(hits=emptyList()),false).resolvePublic(JSONObject(),{true}){error("no evidence")}
    assertPartial(empty)
    assertFalse(empty.getString("text").contains("非公网"))
  }

  @Test fun recoveryRetainsLongSourceUrlsWithoutTruncationOrDuplicateCopies(){
    val url="https://example.org/"+"x".repeat(356)+"?id=100"
    val result=hit.copy(url=url,body="Long published text ".repeat(80))
    val source=page.copy(hits=listOf(result,result,hit))
    for(english in listOf(false,true)){
      val fallback=resolve(source,english){answer().put("calls",JSONArray())}
      assertPartial(fallback)
      val text=fallback.getString("text")
      assertTrue(text.contains(link))
      assertEquals(2,text.split(url).size)
    }
  }
}
