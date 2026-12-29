package app.kivio.agent

import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BodyRecoveryTest {
  private val q=PublicSearch.planned(GoalStep("search","网页","Mira browser release notes"),
    "Read their official release notes.")
  private val notes=PublicHit("Exa · Mira browser","https://docs.mira.dev/changelog","A summary")
  private val other=PublicHit("Mira website","https://mira.dev/blog","Another preview")
  private fun page(vararg hits:PublicHit)=PublicPage(q.source,q.text,hits.toList())
  private open class Reader:TaskResearch.Engine{
    val reads=mutableListOf<String>()
    override fun cancel(){}
    override fun search(queries:List<PublicLookup.Query>):List<PublicPage> = error("No additional search")
    override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
      reads+=hits.map{it.url}
      return PublicPage(query.source,query.text,hits.map{it.copy(body="Read "+it.label)})
    }
    override fun review(input:String):String{
      val row=JSONObject(input).getJSONArray("sources").optJSONObject(0)
      return if(row!=null && row.has("body"))"""{"use":[${row.getInt("id")}]}""" else "{}"
    }
  }

  @Test fun emptyOrInterruptedSelectionReadsThePublisherAndStillRequiresExplicitConfirmation(){
    for(action in listOf("{}","","timeout","network")){
      val reader=object:Reader(){
        override fun review(input:String):String{
          if(reads.isNotEmpty())return super.review(input)
          if(action in listOf("timeout","network"))throw PlanFailure(action)
          return action
        }
      }
      val initial=page(other,notes)
      val result=TaskResearch.reviewAll(listOf(q),listOf(initial),reader,5000,null).single()
      assertEquals(notes.url,reader.reads.first())
      assertTrue(result.selectedByModel && result.verified)
      assertEquals(notes.url,result.hits.single().url)
    }
    val silent=object:Reader(){override fun review(input:String)="{}"}
    val partial=TaskResearch.reviewAll(listOf(q),listOf(page(notes)),silent,5000,null).single()
    assertTrue(partial.hasReadableContent)
    assertFalse(partial.verified || partial.selectedByModel || partial.answerSupported)
    assertEquals(listOf(notes.url),silent.reads)
  }

  @Test fun anExplicitChoiceWinsThenFailedDirectAndIndexedReadsLeadToAnotherAddress(){
    val route=SearchRoute.global()
    route.remember(listOf(notes,other))
    route.fromExa(listOf(notes))
    val extracts=mutableListOf<String>()
    val reader=object:Reader(){
      override fun review(input:String):String{
        if(reads.isEmpty())return """{"read":[2]}"""
        if(reads.size==1)return """{"use":[2]}"""
        return super.review(input)
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        if(reads.isNotEmpty())return super.readResults(query,hits)
        reads+=hits.single().url
        return page().copy(unavailable=PublicLookup.Failure.DOCUMENT_DNS_BLOCKED.description)
      }
      override fun extract(query:PublicLookup.Query,url:String):PublicPage{
        assertTrue(route.claimExtract(url))
        extracts+=url
        return page().copy(unavailable=PublicLookup.Failure.DOCUMENT_TIMEOUT.description)
      }
    }
    val budget=ModelResearch.Budget(listOf(q))
    val result=ModelResearch(q,reader,budget,{true},route){_,_->}.run(page(other,notes))
    assertEquals(listOf(notes.url,other.url),reader.reads)
    assertEquals(listOf(notes.url),extracts)
    assertEquals(AgentContext.MAX_REPLANS-3,budget.remaining())
    assertTrue(result.verified)
    assertEquals(other.url,result.hits.single().url)
  }

  @Test fun automaticReadCanRecoverTheChosenPublicDocumentBeforeTheNextDecision(){
    for(mode in listOf("auto","original"))for(issue in listOf(PublicLookup.Failure.DOCUMENT_TIMEOUT,
        PublicLookup.Failure.DOCUMENT_UNAVAILABLE,PublicLookup.Failure.DOCUMENT_RESTRICTED,
        PublicLookup.Failure.DOCUMENT_EMPTY,PublicLookup.Failure.DOCUMENT_UNVERIFIED,
        PublicLookup.Failure.DOCUMENT_DNS_BLOCKED,PublicLookup.Failure.CHALLENGE)){
      val recover=mode=="auto" && (issue==PublicLookup.Failure.DOCUMENT_TIMEOUT ||
        issue==PublicLookup.Failure.DOCUMENT_UNAVAILABLE || issue==PublicLookup.Failure.DOCUMENT_EMPTY)
      val route=SearchRoute.global()
      route.remember(listOf(notes,other))
      route.fromExa(listOf(notes,other))
      val copies=mutableListOf<String>()
      var decisions=0
      val reader=object:Reader(){
        override fun review(input:String):String{
          if(++decisions==1)return """{"tool":"read_source","source_id":1,"mode":"$mode"}"""
          if(!recover)throw PlanFailure("auth")
          val selected=JSONObject(input).getJSONArray("sources").getJSONObject(0)
          assertTrue(selected.getBoolean("extracted"))
          assertEquals(1,selected.getInt("id"))
          return """{"use":[1]}"""
        }
        override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
          reads+=hits.single().url
          return page(notes).copy(readIssues=mapOf(notes.url to issue))
        }
        override fun extract(query:PublicLookup.Query,url:String):PublicPage{
          copies+=url
          assertTrue(route.claimExtract(url))
          return page(notes.copy(body="Mira changelog from index",extracted=true))
        }
      }
      val budget=ModelResearch.Budget(listOf(q))
      val answer=ModelResearch(q,reader,budget,{true},route){_,_->}.run(page(notes,other))
      assertEquals(listOf(notes.url),reader.reads)
      assertEquals(if(recover)listOf(notes.url) else emptyList<String>(),copies)
      assertEquals(recover,answer.verified && answer.selectedByModel)
      assertEquals(AgentContext.MAX_REPLANS-1-copies.size,budget.remaining())
      if(recover)assertTrue(answer.hits.single().extracted && decisions==2)
    }
  }

  @Test fun automaticCopyCannotSpendAnUnavailableReadOrContinueAfterCancellation(){
    for(condition in listOf("other provider","no budget","cancelled","mixed","denied","optional")){
      val route=SearchRoute.global()
      route.remember(listOf(notes,other))
      if(condition!="other provider")route.fromExa(listOf(notes))
      val goal=q.copy(requireBody=condition!="optional")
      val budget=ModelResearch.Budget(listOf(goal))
      if(condition=="no budget"){
        val spare=budget.Objective(goal)
        while(spare.remaining()>1)assertTrue(spare.claim())
      }
      var active=true
      var copies=0
      val reader=object:Reader(){
        override fun review(input:String):String{
          if(reads.isNotEmpty())throw PlanFailure("auth")
          return if(condition=="mixed")"""{"tool":"read_source","source_ids":[1,2]}"""
            else """{"tool":"read_source","source_id":1}"""
        }
        override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
          reads+=hits.map{it.url}
          if(condition=="cancelled")active=false
          if(condition=="denied")route.stoppedDocuments["docs.mira.dev"]=PublicLookup.Failure.DOCUMENT_RESTRICTED
          val rows=if(condition=="mixed")page(notes,other.copy(body="A visible article")) else page(notes)
          return rows.copy(readIssues=mapOf(notes.url to PublicLookup.Failure.DOCUMENT_EMPTY))
        }
        override fun extract(query:PublicLookup.Query,url:String):PublicPage{copies++;return page()}
      }
      val research=ModelResearch(goal,reader,budget,{active},route){_,_->}
      if(condition=="cancelled")assertThrows(CancellationException::class.java){research.run(page(notes,other))}
      else research.run(page(notes,other))
      assertEquals(condition,if(condition=="mixed")listOf(notes.url,other.url) else listOf(notes.url),reader.reads)
      assertEquals(condition,0,copies)
    }
  }

  @Test fun afterAReadFailsTheModelCanChooseAnotherOriginalBeforeAnyExtraction(){
    val route=SearchRoute.global()
    route.remember(listOf(notes,other))
    route.fromExa(listOf(notes))
    val reader=object:Reader(){
      override fun review(input:String):String{
        val packet=JSONObject(input)
        return when(reads.size){
          0->"""{"read":[1]}"""
          1->{
            val failed=packet.getJSONArray("sources").getJSONObject(0)
            assertEquals("DOCUMENT_TIMEOUT",failed.getString("lastReadIssue"))
            assertTrue(failed.getBoolean("canExtract"))
            """{"read":[2]}"""
          }
          else->"""{"use":[2]}"""
        }
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        if(reads.isNotEmpty())return super.readResults(query,hits)
        reads+=hits.single().url
        return page().copy(unavailable=PublicLookup.Failure.DOCUMENT_TIMEOUT.description)
      }
      override fun extract(query:PublicLookup.Query,url:String):PublicPage=error("Unrequested extraction")
    }
    val budget=ModelResearch.Budget(listOf(q))
    val answer=ModelResearch(q,reader,budget,{true},route){_,_->}.run(page(notes,other))
    assertEquals(listOf(notes.url,other.url),reader.reads)
    assertTrue(answer.verified && route.canExtract(notes.url))
    assertEquals(AgentContext.MAX_REPLANS-2,budget.remaining())
  }

  @Test fun aMixedReadStillOffersExtractionForTheFailedSourceAlone(){
    val route=SearchRoute.global()
    route.remember(listOf(notes,other))
    route.fromExa(listOf(notes))
    var turn=0
    val reader=object:Reader(){
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        reads+=hits.map{it.url}
        return page(other.copy(body="A visible article"),notes)
          .copy(readIssues=mapOf(notes.url to PublicLookup.Failure.DOCUMENT_TIMEOUT))
      }
      override fun extract(query:PublicLookup.Query,url:String):PublicPage{
        assertEquals(notes.url,url)
        assertTrue(route.claimExtract(url))
        return page(notes.copy(body="Source text from index",extracted=true))
      }
      override fun review(input:String):String{
        val rows=JSONObject(input).getJSONArray("sources")
        return when(++turn){
          1->"""{"read":[1,2]}"""
          2->{
            assertTrue(rows.getJSONObject(0).has("body"))
            assertFalse(rows.getJSONObject(0).optBoolean("canExtract"))
            val failed=rows.getJSONObject(1)
            assertEquals(2,failed.getInt("id"))
            assertEquals("DOCUMENT_TIMEOUT",failed.getString("lastReadIssue"))
            val statuses=JSONObject(input).getJSONArray("attempts").getJSONObject(1).getJSONArray("results")
            assertEquals("PASSAGE",statuses.getJSONObject(0).getString("outcome"))
            assertEquals(2,statuses.getJSONObject(1).getInt("id"))
            assertEquals("DOCUMENT_TIMEOUT",statuses.getJSONObject(1).getString("outcome"))
            assertFalse(failed.getBoolean("canRead"))
            assertTrue(failed.getBoolean("canExtract"))
            """{"extract":2}"""
          }
          else->{
            val recovered=rows.getJSONObject(0)
            assertEquals(2,recovered.getInt("id"))
            assertTrue(recovered.getBoolean("extracted"))
            assertFalse(recovered.has("lastReadIssue") || recovered.has("canExtract"))
            """{"use":[1,2]}"""
          }
        }
      }
    }
    val budget=ModelResearch.Budget(listOf(q))
    val answer=ModelResearch(q,reader,budget,{true},route){_,_->}.run(page(other,notes))
    assertEquals(listOf(other.url,notes.url),reader.reads)
    assertEquals(AgentContext.MAX_REPLANS-2,budget.remaining())
    assertTrue(answer.verified && answer.selectedByModel)
    assertEquals(listOf("A visible article","Source text from index"),answer.hits.map{it.body})
    assertTrue(answer.hits.last().extracted)
    assertTrue(answer.readIssues.isEmpty())
    assertFalse("DOCUMENT_TIMEOUT" in answer.forAnswer().render(5000))
  }

  @Test fun finalReviewNamesTheMissingSourceWithoutOfferingItAsReadEvidence(){
    for(chosen in listOf(1,2)){
      val budget=ModelResearch.Budget(listOf(q))
      repeat(AgentContext.MAX_REPLANS-1){assertTrue(budget.Objective(q).claim())}
      val reader=object:Reader(){
        override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>)=
          page(other.copy(body="A visible paragraph",sourceTruncated=true),notes)
            .copy(readIssues=mapOf(notes.url to PublicLookup.Failure.DOCUMENT_RESTRICTED))
        override fun review(input:String):String{
          val packet=JSONObject(input)
          if(!packet.optBoolean("selectionOnly"))return """{"read":[1,2]}"""
          assertEquals(q.text,packet.getString("originalQuery"))
          assertEquals(1,packet.getJSONArray("sources").length())
          val row=packet.getJSONArray("sources").getJSONObject(0)
          assertTrue(row.getBoolean("sourceTruncated"))
          assertEquals("/blog",row.getString("path"))
          val failed=packet.getJSONArray("failed").getJSONObject(0)
          assertEquals(2,failed.getInt("id"))
          assertEquals("docs.mira.dev",failed.getString("host"))
          assertEquals("DOCUMENT_RESTRICTED",failed.getString("issue"))
          assertFalse(input.contains(notes.snippet))
          return """{"use":[$chosen]}"""
        }
      }
      val answer=ModelResearch(q,reader,budget,{true}){_,_->}.run(page(other,notes))
      assertEquals(chosen==1,answer.verified)
      assertTrue(answer.readIssues.isEmpty())
      assertFalse("DOCUMENT_RESTRICTED" in answer.forAnswer().render(3000))
    }
  }

  @Test fun backupIsBoundToTheOriginalSiteAndTheExactReceiptsOfThisGoal(){
    val scoped=q.copy(text="site:mira.dev report",objective="Read the report")
    val outside=other.copy(url="https://mira.dev.other.dev/changelog")
    val unseen=notes.copy(url="https://docs.mira.dev/other")
    val stopped=other.copy(url="https://archive.mira.dev/release")
    val route=SearchRoute.global()
    route.remember(listOf(notes,outside,stopped))
    route.stoppedDocuments["archive.mira.dev"]=PublicLookup.Failure.DOCUMENT_RESTRICTED
    val hits=listOf(outside,unseen,stopped,notes,other.copy(url="https://mira.dev/account"))
    val reader=Reader()
    val answer=ModelResearch(scoped,reader,ModelResearch.Budget(listOf(scoped)),{true},route){_,_->}
      .run(PublicPage(scoped.source,scoped.text,hits))
    assertEquals(listOf(notes.url),reader.reads)
    assertTrue(answer.verified)
    for(query in listOf(q.copy(requireBody=false),q.copy(posts=PublicLookup.PostAccess.REQUIRED_X),q)){
      val blocked=Reader()
      val blockedPage=if(query==q)page(notes).copy(unavailable=PublicLookup.Failure.CHALLENGE.description)
        else page(notes)
      ModelResearch(query,blocked,ModelResearch.Budget(listOf(query)),{true},route){_,_->}.run(blockedPage)
      assertTrue(blocked.reads.isEmpty())
    }
  }

  @Test fun delayedPlannerLeavesTimeToReadButCannotSelectAnUnseenBody(){
    val gate=CountDownLatch(1)
    val reader=object:Reader(){
      override fun review(input:String):String{
        gate.await(5,TimeUnit.SECONDS)
        return """{"use":[1]}"""
      }
      override fun cancel(){gate.countDown()}
    }
    val partial=TaskResearch.reviewAll(listOf(q),listOf(page(notes)),reader,1200,null).single()
    assertEquals(listOf(notes.url),reader.reads)
    assertTrue(partial.hasReadableContent)
    assertFalse(partial.verified || partial.selectedByModel)
  }

  @Test fun repeatedRewordingsLeaveOneReadForEachConcurrentGoal(){
    concurrentReads(false)
    concurrentReads(true)
  }
  private fun concurrentReads(freshEvidence:Boolean){
    val queries=listOf("Northern report","Southern report").map{
      PublicSearch.planned(GoalStep("search","网页",it),"Read both original documents.")
    }
    assertTrue(queries.all{it.requireBody})
    val pages=queries.mapIndexed{i,target->PublicPage(target.source,target.text,
      listOf(PublicHit(target.text,"https://publisher.dev/report/$i","Preview")))}
    val searches=CopyOnWriteArrayList<String>()
    val opened=CopyOnWriteArrayList<String>()
    val reader=object:TaskResearch.Engine{
      override fun cancel(){}
      override fun search(queries:List<PublicLookup.Query>)=queries.map{
        searches+=it.text
        val report=pages.single{p->it.text.startsWith(p.term)}.hits.single()
        PublicPage(it.source,it.text,if(freshEvidence)listOf(report.copy(snippet=it.text)) else emptyList())
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        val hit=hits.single()
        opened+=hit.url
        return PublicPage(query.source,query.text,listOf(hit.copy(body="Original "+hit.label)))
      }
      override fun review(input:String):String{
        val packet=JSONObject(input)
        if(packet.getJSONArray("sources").getJSONObject(0).has("body"))return """{"use":[1]}"""
        val words=packet.getString("originalQuery")+" edition "+packet.getJSONArray("attempts").length()
        return JSONObject().put("query",words).toString()
      }
    }
    val result=TaskResearch.reviewAll(queries,pages,reader,6000,null)
    if(freshEvidence)assertEquals(AgentContext.MAX_REPLANS,searches.size+opened.size)
    // One empty revision per goal is enough to switch to the original.
    // Further rewrites would consume budget without adding evidence.
    else queries.forEach{q->assertEquals(1,searches.count{it.startsWith(q.text)})}
    assertEquals(pages.map{it.hits.single().url}.sorted(),opened.sorted())
    result.forEachIndexed{i,answer->
      assertTrue(answer.verified && answer.selectedByModel)
      assertEquals("Original "+queries[i].text,answer.hits.single().body)
    }
  }

  @Test fun aFailedReadAndAnEmptySecondIndexLeaveTheThirdIndexAvailable(){
    val route=SearchRoute.global()
    route.note(q.text,SearchRoute.Engine.PARALLEL)
    route.remember(listOf(notes))
    val indexes=mutableListOf<SearchRoute.Engine>()
    val reader=object:Reader(){
      override fun search(queries:List<PublicLookup.Query>):List<PublicPage>{
        val request=queries.single()
        assertTrue(request.otherIndex && !request.allowService)
        assertEquals(q.text,request.text)
        val index=checkNotNull(route.unusedIndex(request))
        route.note(request.text,index)
        indexes+=index
        if(index==SearchRoute.Engine.EXA)return listOf(page())
        route.remember(listOf(other))
        return listOf(page(other))
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        if(hits.single().url==other.url)return super.readResults(query,hits)
        reads+=hits.single().url
        return page().copy(unavailable=PublicLookup.Failure.DOCUMENT_TIMEOUT.description)
      }
    }
    val result=ModelResearch(q,reader,ModelResearch.Budget(listOf(q)),{true},route){_,_->}
      .run(page(notes))
    assertEquals(listOf(SearchRoute.Engine.EXA,SearchRoute.Engine.BING),indexes)
    assertEquals(listOf(notes.url,other.url),reader.reads)
    assertTrue(result.verified && result.selectedByModel)
  }

  @Test fun rejectingAnUnhelpfulBodyStillLeavesTheOtherDocumentAvailable(){
    val reader=object:Reader(){
      override fun review(input:String)=if(reads.isEmpty())"{}" else super.review(input)
    }
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(other.copy(body="Home page"),notes)),
      reader,5000,null).single()
    assertEquals(listOf(notes.url),reader.reads)
    assertTrue(result.verified)
    assertEquals(notes.url,result.hits.single().url)
  }

  @Test fun twoPublisherPagesOutrankASameNameEntryOnAnotherSite(){
    val home=other.copy(url="https://mira.dev/")
    val post=notes.copy(url="https://mira.dev/changelog")
    val unrelated=PublicHit("Mira dictionary","https://dictionary.dev/mira")
    val reader=Reader()
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(home,unrelated,post)),reader,5000,null).single()
    assertEquals(listOf(post.url,home.url),reader.reads)
    assertEquals(post.url,result.hits.single().url)
  }

  @Test fun aSelectionOfTwoRequiredDocumentsCannotDiscardTheUnreadOne(){
    val reader=object:Reader(){override fun review(input:String)="""{"use":[1,2]}"""}
    val initial=page(other.copy(body="First document"),notes)
    val result=TaskResearch.reviewAll(listOf(q),listOf(initial),reader,5000,null).single()
    assertEquals(listOf(notes.url),reader.reads)
    assertTrue(result.verified && result.selectedByModel)
    assertEquals(listOf("First document","Read "+notes.label),result.hits.map{it.body})
  }

  @Test fun cancellationAndNonTransientErrorsDoNotStartARead(){
    val cancelled=object:Reader(){override fun review(input:String):String=throw PlanFailure("cancelled")}
    assertThrows(CancellationException::class.java){
      TaskResearch.reviewAll(listOf(q),listOf(page(notes)),cancelled,5000,null)
    }
    assertTrue(cancelled.reads.isEmpty())
    val denied=object:Reader(){override fun review(input:String):String=throw PlanFailure("auth")}
    TaskResearch.reviewAll(listOf(q),listOf(page(notes)),denied,5000,null)
    assertTrue(denied.reads.isEmpty())
  }

  @Test fun aLateDecisionIsDiscardedAndTheFreshBodyCanStillBeConfirmed(){
    val read=CountDownLatch(1)
    var confirms=0
    val reader=object:Reader(){
      override fun review(input:String):String{
        if(JSONObject(input).optBoolean("selectionOnly")){
          confirms++
          return """{"use":[1]}"""
        }
        read.await(4,TimeUnit.SECONDS)
        return """{"use":[999]}"""
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>):PublicPage{
        read.countDown()
        return super.readResults(query,hits)
      }
    }
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(notes)),reader,1600,null).single()
    assertEquals(1,confirms)
    assertTrue(result.selectedByModel && result.verified)
  }

  @Test fun noToolBudgetStillOffersOnlyBodyIdsForOneLastDecision(){
    val budget=ModelResearch.Budget(listOf(q))
    repeat(AgentContext.MAX_REPLANS){assertTrue(budget.Objective(q).claim())}
    var calls=0
    val reader=object:Reader(){
      override fun review(input:String):String{
        calls++
        val packet=JSONObject(input)
        assertTrue(packet.getBoolean("selectionOnly"))
        assertEquals(0,packet.getInt("remaining"))
        val rows=packet.getJSONArray("sources")
        assertEquals(1,rows.length())
        assertEquals(2,rows.getJSONObject(0).getInt("id"))
        assertEquals("Read this document",rows.getJSONObject(0).getString("body"))
        assertFalse(input.contains("Another preview"))
        return """{"use":[2]}"""
      }
    }
    val result=ModelResearch(q,reader,budget,{true}){_,_->}
      .run(page(other,notes.copy(body="Read this document")))
    assertTrue(result.verified && result.selectedByModel)
    assertEquals(1,calls)
    assertEquals(0,budget.remaining())
  }

  @Test fun onlyNewEvidenceCanReopenConfirmation(){
    var confirmations=0
    val reader=object:Reader(){
      override fun review(input:String):String{
        if(JSONObject(input).optBoolean("selectionOnly") && ++confirmations==2)return """{"use":[2]}"""
        return "{}"
      }
    }
    val result=ModelResearch(q,reader,ModelResearch.Budget(listOf(q)),{true}){_,_->}
      .run(page(other.copy(body="Home page"),notes))
    assertTrue(result.verified)
    assertEquals(2,confirmations)
    assertEquals(listOf(notes.url),reader.reads)
  }
}
