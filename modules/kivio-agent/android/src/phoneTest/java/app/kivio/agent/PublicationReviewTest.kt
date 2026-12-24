package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PublicationReviewTest {
  private val q=PublicLookup.Query("网页","Lyra latest version",true,PublicLookup.PostAccess.DENIED)
  private val prompt="帮我看看 Lyra 更新到什么版本了，网上搜一下，还有 X 上找一下"
  private val repo="team/Lyra"
  private fun row(tag:String,day:Int,title:String,beta:Boolean)=JSONObject()
    .put("name","Lyra $title").put("tag_name",tag).put("draft",false).put("prerelease",beta)
    .put("html_url","https://github.com/$repo/releases/tag/$tag")
    .put("published_at","2025-02-"+day+"T12:00:00Z").put("body","Fix restore on startup.")
  private val desktop=row("v3.0.2",10,"Windows Linux macOS",false)
  private val mobile=row("android-v1.3.4",11,"Android",true)
  private val nightly=row("v3.0.3-nightly.4",12,"Windows Linux macOS",true)
  private val older=row("android-v1.3.3",10,"Android",true)
  private val stable=checkNotNull(PublicDocument.release(repo,desktop.toString())).hit
  private val first=PublicPage(q.source,q.text,listOf(stable))
  private val list=ReleaseCatalog.parse(repo,JSONArray(listOf(mobile,older,nightly)).toString())
  private val versions=PublicPage(q.source,q.text,list)

  private open inner class Fake(vararg answers:String):TaskResearch.Engine,TaskResearch.RelatedReads {
    private val responses=answers.iterator()
    var requests=0
    var cancelled=false
    val inputs=mutableListOf<JSONObject>()
    val queries=mutableListOf<PublicLookup.Query>()
    override fun search(queries:List<PublicLookup.Query>):List<PublicPage>{
      this.queries.addAll(queries)
      return queries.map{first.copy(term=it.text)}
    }
    override fun review(input:String):String{
      inputs.add(JSONObject(input))
      return if(responses.hasNext())responses.next() else "{}"
    }
    override fun releases(query:PublicLookup.Query,source:PublicHit):PublicPage?{
      requests++
      return versions.copy(term=query.text)
    }
    override fun cancel(){cancelled=true}
  }
  private val read="""{"readReleases":1}"""
  private val use="""{"use":[3,1,2],"compareInstalled":true}"""

  @Test fun aNarrowerRetryDoesNotOverwriteTheOriginalGoalOrTurnAStableTagIntoAnAnswer(){
    val provider=Fake("""{"retry":true,"query":"Lyra desktop official releases"}""",read,use)
    val seed=PublicPage(q.source,q.text,listOf(PublicHit("Lyra","https://lyra.org/download",
      "Lyra desktop releases, discussions and download details.")))
    val trace=RunTrace()
    val checks=mutableListOf<String>()
    val result=TaskResearch.recover(q,seed,true,provider,5000L,prompt,{checks.add(it);"1.3.2"},trace)
    assertEquals(1,provider.queries.size)
    assertTrue(provider.queries.single().posts==q.posts)
    assertEquals(1,provider.requests)
    assertEquals(listOf("Lyra"),checks)
    assertTrue(result.verified && result.publicationSet)
    assertEquals("1.3.2",result.installedVersion)
    assertEquals(listOf("1.3.4","3.0.2","3.0.3-nightly.4"),result.hits.map(ReleaseCatalog::version))
    assertTrue(provider.inputs.all{it.getString("originalQuery")==q.text && it.optString("clientPlatform")=="Android"})
    assertEquals("LIMITED_SCOPE",provider.inputs[1].getString("outcome"))
    assertFalse(provider.inputs[1].getBoolean("canVerify"))
    assertEquals("PUBLICATIONS_READ",provider.inputs.last().getString("outcome"))
    assertTrue(provider.inputs.none{it.toString().contains("1.3.2") || it.toString().contains("帮我") || it.toString().contains("github.com/")})
    assertTrue(provider.cancelled)
    assertEquals("GitHub Releases",trace.snapshot().getJSONObject(0).getString("target"))
    assertEquals("app_search",trace.snapshot().getJSONObject(1).getString("kind"))
    val asked=trace.snapshot().getJSONObject(2).getJSONArray("queries")
    assertEquals(2,asked.length())
    assertEquals(q.text,asked.getString(0))
    assertEquals(provider.queries.single().text,asked.getString(1))
    val sources=TaskSources.collect(GoalEvidence().apply{add(result)},versionOnly=true)
    assertEquals(1,sources.count)
    assertFalse(sources.text.contains("1.3.2"))
    val restored=TaskSources.restore(sources.attach(JSONObject()))
    val summary=restored.report("",false)
    for(text in listOf("Android","1.3.4","预发布","3.0.2","正式版","3.0.3-nightly.4","本机已安装 · 1.3.2"))
      assertTrue(text,summary.contains(text))
    assertFalse(summary.contains("1.3.3"))
    val en=restored.report("",true)
    assertTrue(en.contains("Pre-release") && en.contains("Installed on this phone"))
    val hosted=HostedSearchReply(result,false).resolve({true}){error("private data must not be summarized")}
    assertTrue(hosted.getBoolean("completed"))
    assertEquals(summary,hosted.getString("text"))
  }

  @Test fun explicitStableWithoutPlatformNeedsNoExtraModelOrAppCall(){
    val provider=Fake(read,use)
    val result=TaskResearch.recover(q,first,true,provider,5000L,"Lyra 的最新正式版是什么版本？",{error("not needed")})
    assertTrue(result.verified)
    assertEquals(0,provider.requests)
    assertTrue(provider.inputs.isEmpty())
    assertEquals(first,result)
  }

  @Test fun aSingleUnsupportedPlatformDoesNotInheritTheDesktopVersion(){
    val provider=Fake(read,"""{"use":[1]}""","""{"use":[3]}""")
    val result=TaskResearch.recover(q,first,true,provider,5000L,"Lyra iOS 最新版本")
    assertFalse(result.verified)
    assertTrue(result.hits.isEmpty() || !result.verified)
    assertTrue(provider.inputs.last().has("feedback"))
    assertEquals("iOS",provider.inputs.last().getJSONArray("requestedPlatforms").getString(0))
  }

  @Test fun noAccountOrNewHostCanBeSelectedByAReplyAndNoOldBuildCanWin(){
    val review=checkNotNull(PublicationReview.prepare(q,q,first,ResearchBrief.forRequest(prompt)))
    val records=review.read(stable,versions)
    assertEquals(4,records.size)
    for(bad in listOf("""{"use":[1]}""","""{"use":[1,4]}""","""{"use":[1,3,3]}""",
        """{"use":[1,3],"url":"https://unrelated.org"}""","""{"use":["1","3"]}""",
        """{"use":[1,3],"compareInstalled":"true"}""","""{"use":[1,3]} {}"""))
      assertNull(bad,review.select(records,bad))
    assertNull(ResearchReview.releaseSource("""{"readReleases":1,"target":"other"}"""))
    assertNull(ResearchReview.releaseSource("""{"readReleases":"1"}"""))
    assertNull(review.source(0))
    assertTrue(review.read(stable,versions.copy(term="Other")).isEmpty())
    assertTrue(review.read(stable,versions.copy(hits=list.map{it.copy(url="https://else.org/notes")})).isEmpty())
    assertNotNull(review.select(records,use))
  }

  @Test fun aModelTryingToStopAtTheFirstStableTagGetsTheActualGapAndCanChangeCourse(){
    val provider=Fake("""{"answer":"3.0.2","source":1,"quote":"Lyra v3.0.2"}""",read,
      """{"use":[1]}""","""{"use":[3,1]}""")
    val result=TaskResearch.recover(q,first,true,provider,5000L,prompt)
    assertEquals(4,provider.inputs.size)
    assertTrue(provider.inputs[1].has("feedback"))
    assertTrue(provider.inputs.last().has("feedback"))
    assertTrue(result.verified)
    assertEquals(1,provider.requests)
    assertTrue(result.hits.first().release!!.platforms.contains("android"))
  }

  @Test fun noPrivateLookupOrUnrelatedApplicationsEvenWithStructuredSuggestions(){
    assertNull(InstalledRelease.resolve("Lyra",sequenceOf("p" to "My Lyra")))
    assertNull(InstalledRelease.resolve("Lyra",sequenceOf("one" to "Lyra","two" to "lyra")))
    assertEquals("one",InstalledRelease.resolve("Lyra",sequenceOf("one" to "Lyra","one" to "LYRA")))
    assertFalse(InstalledRelease.bound("Lyra","LyraPro 最新版本",q))
    assertFalse(InstalledRelease.bound("Lyra","只查网页 Lyra 最新版本",q))
    assertFalse(InstalledRelease.bound("Lyra",prompt,q.copy(text="List two products")))
    assertNull(InstalledRelease.clean("1.2.3-private label"))
    val provider=Fake(read,use)
    val result=TaskResearch.recover(q,first,true,provider,5000L,"Lyra latest version, web only",{error("never")})
    assertTrue(result.installedVersion.isBlank())
    assertFalse(provider.inputs.last().getBoolean("compareInstalled"))
  }

  @Test fun pendingAndUnsuccessfulReviewDoNotMarkARestrictedReadComplete(){
    val callbacks=LinkedBlockingQueue<()->Unit>()
    val provider=Fake(read,"{}")
    val task=TaskResearch(listOf(q),true,provider,{callbacks.add(it)},5000L)
    task.configure(prompt)
    task.start()
    while(task.pending){
      (callbacks.poll(5,TimeUnit.SECONDS)?:error("no callback")).invoke()
      assertFalse(task.current.verified)
    }
    val answer=task.current.report("",false)
    assertTrue(answer.contains("预发布") && answer.contains("尚未完成范围核对"))
    assertFalse(task.current.verified)
  }
}
