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
        PublicPage(it.source,it.text)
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
    assertEquals(AgentContext.MAX_REPLANS,searches.size+opened.size)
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
