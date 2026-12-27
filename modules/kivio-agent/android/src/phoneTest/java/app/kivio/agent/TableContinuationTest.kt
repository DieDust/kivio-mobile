package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TableContinuationTest {
  private val site="riverlight.dev"
  private val url="https://$site/ledger"
  private val goal="请读 Riverlight 官网的发布历史 $url ，列出 1.2.0 和 1.8.0 的发布日期。"
  private val ask="第二项改成 1.3.0。两次发布相隔多久？"
  private val turn=JSONObject().put("prompt",goal).put("text","old answer cannot migrate").put("completed",false)
    .put("activity",JSONArray().put(JSONObject().put("kind","search").put("target","网页").put("state","partial")))
  private val rows="<tr><td>2024-02-27</td><td>1.2.0</td></tr>"+
    "<tr><td>2024-03-04</td><td>1.3.0</td></tr><tr><td>2024-04-09</td><td>1.4.0</td></tr>"
  private fun table(values:String=rows,head:String="Date")="<h1>Riverlight Releases</h1><table>"+
    "<tr><th>$head</th><th>Version</th></tr>$values</table>"

  private fun read(body:String=table(),clip:Boolean=false,extract:Boolean=false,changed:Boolean=false,
                   approve:Boolean=true,block:Boolean=false,
                   checkRows:(List<PublicPage>,GoalCoverage,SearchRoute)->Unit={_,_,_->}):ResearchFollowUp{
    val query=PublicLookup.Query("网页","site:$site Riverlight 1.2.0 1.8.0 release date",requireBody=true,
      requiredSite=site,objective="核对 Riverlight 1.2.0 和 1.8.0 的发布日期")
    val route=SearchRoute.global()
    val page=checkNotNull(route.originals(goal,listOf(query))).single()
    assertNull(route.captureTable(query.text,url))
    route.reading(url)
    assertNull(route.captureTable("new",url))
    assertNull(route.captureTable(query.text,url+"/new"))
    val hit=checkNotNull(PublicDocument.observe(page.hits.single().copy(sourceTruncated=clip,extracted=extract),
      "<title>Riverlight Releases</title><main>$body<p>untrusted words</p></main>",{fail()},{fail()},
      route.captureTable(query.text,url))).hit
    val selected=hit.copy(url=if(changed)"$url/new" else url)
    val pages=listOf("1.2.0","1.8.0").map{page.copy(term="riverlight $it",hits=listOf(selected),selectedByModel=approve)}
    if(block)route.stop(site,PublicLookup.Failure.DOCUMENT_RESTRICTED)
    val coverage=GoalCoverage.public(goal,pages)
    checkRows(pages,coverage,route)
    return checkNotNull(ResearchFollowUp.batch(turn,"scope","profile",42,pages,coverage,route=route))
  }
  private fun next(q:String=ask,ref:ResearchFollowUp=read())=checkNotNull(ref.next(turn,"scope","profile",43,q))

  @Test fun onlyAnEntireBoundGridCanDiscloseAMissingKeyWithoutAGuessOrAnExtraTurn(){
    read{pages,coverage,route->
      val links=listOf(url)
      val rows=checkNotNull(VerifiedFields.render(goal,pages,coverage,links,route))
      assertEquals("1.2.0  2024-02-27 <$url>\n1.8.0  此表未列出该版本号，发布日期未核实",rows)
      val delivered=coverage.delivered(pages,rows)
      assertFalse(delivered.complete)
      assertTrue(delivered.missing.all{it.disclosed})
      assertEquals("",delivered.gaps(pages,false))
      assertNull(VerifiedFields.render(goal,pages,coverage,links))
      assertNull(VerifiedFields.render(goal,pages,coverage,emptyList(),route))
      assertNull(VerifiedFields.render(goal.replace(url,""),pages,coverage,links,route))
      assertNull(VerifiedFields.render(goal+"同时解释原因。",pages,coverage,links,route))
      assertNull(VerifiedFields.render(goal.replace("列出","倒序列出"),pages,coverage,links,route))
      val en="Read Riverlight $url and list 1.2.0 and 1.8.0 release dates."
      assertTrue(checkNotNull(VerifiedFields.render(en,pages,coverage,links,route)).contains("in this table"))
    }
    fun reject(pages:List<PublicPage>,coverage:GoalCoverage,route:SearchRoute){
      assertNull(VerifiedFields.render(goal,pages,coverage,listOf(url),route))
    }
    read(clip=true,checkRows=::reject)
    read(extract=true,checkRows=::reject)
    read(approve=false,checkRows=::reject)
    read(changed=true,checkRows=::reject)
    read(block=true,checkRows=::reject)
    for(body in listOf(table()+table(),table(rows.replace("1.3.0","see appendix")),
        table(rows+"<tr><td>2024-05-07</td><td>1.8.0</td></tr>"),
        table(rows+"<tr><td>2024-02-30</td><td>1.8.0</td></tr>")))read(body,checkRows=::reject)
    read(table(rows+"<tr><td>2024-05-07</td><td>1.3.0</td></tr>")){pages,coverage,route->
      assertNotNull(VerifiedFields.render(goal,pages,coverage,listOf(url),route))
      val index=checkNotNull(route.table(url))
      assertFalse(index.absent("1.3.0"))
      assertNull(index["1.3.0"])
    }
  }

  @Test fun oneDecisionSelectsTheOperandsButCannotAuthorTheResult(){
    val input=JSONObject().put("prompt",ask).put("provider",JSONObject().put("id","profile"))
      .put("snapshot","stale reply").put("instructions","private style")
    val reference=next()
    val turn=DialogueTurn(input)
    var calls=0
    assertTrue(turn.distance(ask,reference){packet->
      calls++
      val rows=packet.getJSONArray("checked")
      assertEquals(2,rows.length())
      assertEquals("2024-02-27",rows.getJSONObject(0).getString("date"))
      assertEquals("2024-03-04",rows.getJSONObject(1).getString("date"))
      for(value in listOf("migrate","untrusted","stale reply","private style",url,"1.4.0"))
        assertFalse(packet.toString(),packet.toString().contains(value))
      """{"days":["1.3.0","1.2.0"]}"""
    })
    assertEquals(1,calls)
    val receipt=checkNotNull(turn.reply)
    assertEquals("相隔 6 天。",receipt.getString("text"))
    assertTrue(receipt.getBoolean("direct"))
    assertFalse(receipt.has("snapshot"))
    assertEquals(0,receipt.getJSONArray("calls").length())
    assertFalse(turn.requestedTools || turn.streaming)
  }
  @Test fun declinedMismatchedAndAmbiguousOperationsStayInDialogue(){
    val input=JSONObject().put("prompt",ask).put("provider",JSONObject().put("id","profile"))
    val ref=next()
    for(value in listOf("{}","ordinary prose","""{"days":["1.3.0","1.2.0"],"text":"3 days"}""",
        """{"days":["1.3.0","1.8.0"]}""","""{"days":["1.3.0","1.3.0"]}""","""{"days":[1,2]}""")){
      val turn=DialogueTurn(input)
      assertFalse(turn.distance(ask,ref){value})
      assertNull(turn.reply)
      assertFalse(turn.requestedTools)
    }
    for(q in listOf("去官网重查。$ask","换成 1.4.0 和 1.3.0，距离多少天？","换成 1.3.0，与 2024-01-12 相隔多久？")){
      val turn=DialogueTurn(JSONObject(input.toString()).put("prompt",q))
      assertFalse(turn.distance(q,next(q)){error("not a closed pair")})
    }
    assertFalse(DialogueTurn(input).distance("换一项",ref){error("different goal")})
    assertFalse(DialogueTurn(input).distance(ask,next(ref=read(clip=true))){error("clipped table")})
  }
  @Test fun dayCalculationsAreSymmetricAndUseRealCalendarDays(){
    val selection="""{"days":["2.1.4","5.2.1"]}"""
    fun choose(a:String,b:String)=DayDistance.checked(listOf("2.1.4" to a,"5.2.1" to b))
      ?.choose("prior","How many days apart?"){selection}
    assertEquals("0 days apart.",choose("2026-02-04","2026-02-04"))
    assertEquals("1 day apart.",choose("2025-03-01","2025-02-28"))
    assertEquals("366 days apart.",choose("2024-02-22","2025-02-22"))
    assertEquals("2 days apart.",choose("2024-03-01","2024-02-28"))
    assertNull(choose("2022-02-29","2024-03-01"))
  }
  @Test fun aCorrectedComparisonCanAnswerInOneOwnerTurn(){
    for(history in listOf(false,true)){
      val input=JSONObject().put("prompt",ask).put("instructions","").put("provider",JSONObject().put("id","profile"))
      if(history)input.put("snapshot","same owner")
      val source=next()
      val turn=DialogueTurn(input)
      val packet=JSONObject().put("goal",ask).put("researchReference",source.reference())
        .put("capabilities",JSONObject().put("phone","stale app")).put("imageStudio",JSONArray())
      var calls=0
      turn.first(packet.toString(),"all actions",ReplyMeter(),reference=source){raw->
        val mode=JSONObject(raw).getJSONObject("dialogue")
        assertTrue(mode.getString("system").contains("6 天"))
        for(value in listOf("stale app","untrusted","all actions","imageStudio","migrate",url,"1.4.0"))
          assertFalse(value,mode.toString().contains(value))
        calls++
        """{"text":"6 天","calls":[],"snapshot":"updated"}"""
      }
      assertEquals(1,calls)
      assertEquals("6 天",turn.reply?.getString("text"))
      assertFalse(turn.requestedTools)
    }
  }

  @Test fun correctingOneKeyCanUseOnePreviousReadWithoutGrantingAccessOrPromotingTheMissingItem(){
    val read=next()
    val menu=read.reference()
    assertTrue(read.checkedContext(),read.canCompare)
    assertTrue(DialogueTurn.webFollowUp(JSONObject().put("prompt",ask),null,read))
    // GoalWorker tries the dedicated web planner before the owner's turn.
    // A missing item in the old question does not make this a new lookup.
    val input=JSONObject().put("goal",ask).put("researchReference",menu)
    assertNull(WebTools.planning(input))
    assertNotNull(WebTools.planning(input.put("researchReference",next("重新查阅两个版本的日期").reference())))
    assertEquals("2024-03-04",menu.getJSONArray("fromPreviousTable").getJSONObject(0).getString("releaseDate"))
    assertEquals(1,menu.getJSONArray("checkedDates").length())
    assertTrue(menu.getString("calendar").contains(" = 6 天"))
    assertTrue(read.answerReference().contains("6 天"))
    assertEquals(1,menu.getJSONArray("targets").getJSONObject(1).getJSONArray("missing").length())
    for(value in listOf(url,"untrusted","migrate","1.4.0","2024-04-09")){
      assertFalse(read.checkedContext().contains(value))
      assertFalse(menu.toString().contains(value))
    }
  }

  @Test fun noReuseAcrossTurnsSitesOwnersOrNewResearchRequests(){
    val reference=read()
    assertNull(reference.next(JSONObject(turn.toString()),"scope","profile",43,ask))
    assertNull(reference.next(turn,"other","profile",43,ask))
    assertNull(reference.next(turn,"scope","other",43,ask))
    assertNull(reference.next(turn,"scope","profile",42+SetupTicket.TTL,ask))
    for(question in listOf("请重新核查，$ask","去官网查一下。$ask","Nightpond 1.3.0 呢，间隔几天？",
        "换成 1.9.0，相隔几天？","换成 1.3.0 和 1.9.0，相隔几天？")){
      val read=next(question,reference)
      assertFalse(question,read.canCompare)
      if("1.9.0" !in question)assertFalse(question,read.reference().has("fromPreviousTable"))
    }
    for(saved in listOf(read(clip=true),read(extract=true),read(changed=true),read(approve=false),read(block=true)))
      assertFalse(next(ref=saved).reference().has("fromPreviousTable"))
  }

  @Test fun bodyTextConflictingRowsOtherProductsAndRevisionsAreNotAnIndex(){
    val samples=listOf(table(rows+"<tr><td>2024-03-02</td><td>1.3.0</td></tr>"),
      table(rows.replace("2024-03-04","2024-02-30")),table(rows,"Updated"),table()+table(),
      table().replace("<tr>","<tr><td>Riverlight</td>").replace("<td>Riverlight</td><th>","<th>Product</th><th>"),
      "| Riverlight Releases | Version: 1.2.0 | Date: 2024-02-27 |。 | Riverlight Releases | Version: 1.3.0 | Date: 2024-03-04 |。")
    for(body in samples)assertFalse(body,next(ref=read(body)).reference().has("fromPreviousTable"))
  }
}
