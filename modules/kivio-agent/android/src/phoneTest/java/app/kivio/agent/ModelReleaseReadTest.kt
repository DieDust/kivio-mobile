package app.kivio.agent

import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelReleaseReadTest{
  private val name="Nova/Nova"
  private val repo="https://github.com/$name"
  private val q=PublicSearch.planned(GoalStep("search","网页","Nova latest version","Nova 安卓版何时发布？"),"查一下公开信息")
  private fun hit(url:String)=PublicHit("untrusted foreign/Project",url,"foreign/Project")
  private fun released(owner:String=name,platform:String="Android")=PublicDocument.release(owner,
    JSONObject().put("draft",false).put("prerelease",false).put("tag_name","v1.2.3")
      .put("published_at","2025-01-03T12:00:00Z").put("html_url","https://github.com/$owner/releases/tag/v1.2.3")
      .put("name","Nova $platform").put("body","Better tabs").toString())!!.hit
  private inner class Reader(vararg val replies:String):TaskResearch.Engine{
    val packets=mutableListOf<JSONObject>()
    val sent=mutableListOf<PublicLookup.Query>()
    var response:()->PublicHit={released()}
    override fun review(input:String):String{
      assertTrue(input.toByteArray().size<24000)
      packets+=JSONObject(input)
      return replies.getOrNull(packets.size-1)?:"{}"
    }
    override fun search(queries:List<PublicLookup.Query>)=queries.map{
      sent+=it
      PublicPage(it.source,it.text,listOf(response()))
    }
    override fun cancel(){}
    fun study(hits:List<PublicHit>,query:PublicLookup.Query=q,budget:ModelResearch.Budget=ModelResearch.Budget(listOf(query)),
              live:()->Boolean={true})=ModelResearch(query,this,budget,live){_,_->}.run(PublicPage(query.source,query.text,hits))
  }
  private val read="""{"readRelease":1}"""
  @Test fun usesOnlyAGroundedFixedLookupAndReturnsItsCheckedBodyForSelection(){
    for(path in listOf("","/","/releases","/releases/latest","/releases/tag/v1.1.0")){
      val reader=Reader(read,"""{"use":[2]}""")
      val result=reader.study(listOf(hit(repo+path)))
      val request=reader.sent.single()
      assertEquals("GitHub Release",request.source)
      assertEquals(name,request.text)
      assertFalse(request.allowService || request.allowBackup)
      assertTrue(result.verified && result.selectedByModel)
      assertEquals(released(),result.hits.single())
      assertEquals(q.text,result.term)
      val packet=reader.packets.last()
      assertEquals("readRelease",packet.getJSONArray("attempts").getJSONObject(1).getString("tool"))
      val row=packet.getJSONArray("sources").getJSONObject(0)
      assertEquals("2025-01-03",row.getString("published"))
      assertEquals("1.2.3",row.getString("version"))
      assertTrue("Better tabs" in row.getString("body"))
      assertFalse(row.optBoolean("canReadRelease"))
    }
  }
  @Test fun rejectsUnrelatedOrAmbiguousPathsAndModelProvidedDestinations(){
    for(url in listOf("https://publisher.dev/Nova/Nova", "https://github.com.evil.dev/Nova/Nova",
        "$repo/issues/5","$repo/blob/main/README.md","$repo/releases/download/v1/some.exe",
        "https://github.com/Other/Other","$repo/releases?page=3")){
      val reader=Reader(read)
      reader.study(listOf(hit(url).copy(label=repo)))
      assertTrue(url,reader.sent.isEmpty())
    }
    for(action in listOf("""{"readRelease":2}""","""{"readRelease":"Nova/Nova"}""",
        """{"readRelease":1,"name":"Nova/Nova"}""","""{"readRelease":[1]}""")){
      val reader=Reader(action)
      reader.study(listOf(hit(repo)))
      assertTrue(action,reader.sent.isEmpty())
    }
    for(query in listOf(q.copy(text="site:publisher.dev Nova"),q.copy(posts=PublicLookup.PostAccess.REQUIRED_X))){
      val reader=Reader(read)
      reader.study(listOf(hit(repo)),query)
      assertTrue(reader.sent.isEmpty())
    }
  }
  @Test fun noForeignOrUnverifiedReleaseAndNoPlatformSubstitution(){
    for(value in listOf(released("Other/Nova"),released(platform="Windows"),released(platform=""),
        released().copy(currentVersion="8.9.0"),released().copy(body="wrong"))){
      val reader=Reader(read,"""{"use":[2]}""")
      reader.response={value}
      val answer=reader.study(listOf(hit(repo)))
      assertFalse(answer.verified)
      assertEquals(listOf(hit(repo)),answer.hits)
    }
  }
  @Test fun respectsCancellationAndOneSharedRepositoryBudget(){
    val budget=ModelResearch.Budget(listOf(q))
    val reader=Reader(read,read)
    reader.study(listOf(hit(repo)),budget=budget)
    val other=Reader(read)
    other.study(listOf(hit("$repo/releases")),budget=budget)
    assertTrue(other.sent.isEmpty())
    assertEquals(1,reader.sent.size)
    assertEquals(AgentContext.MAX_REPLANS-1,budget.remaining())
    val cancelled=Reader(read)
    assertThrows(CancellationException::class.java){
      cancelled.study(listOf(hit(repo)),live={cancelled.sent.isEmpty()})
    }
    assertEquals(1,cancelled.packets.size)
  }
  @Test fun multipleUsefulSnippetsAreRetainedWithoutInventingAReadOrForcingMoreRequests(){
    val reader=Reader("""{"excerpts":[{"id":1,"quote":"Nova 安卓版发布于 2025-01-03"},{"id":2,"quote":"2025-01-03 发布安卓版本"}]}""")
    val rows=List(18){hit("https://publisher$it.dev/news").copy(
      snippet=(if(it==0)"Nova 安卓版发布于 2025-01-03" else "2025-01-03 发布安卓版本")+"。详情".repeat(330))}
    val result=reader.study(rows)
    assertTrue(result.selectedByModel)
    assertTrue(result.answerSupported)
    assertFalse(result.verified)
    assertEquals(rows.take(2),result.hits)
    assertEquals(900,reader.packets.single().getJSONArray("sources").getJSONObject(0).getString("snippet").length)
    assertTrue(reader.sent.isEmpty())
  }
}
