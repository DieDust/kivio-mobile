package app.kivio.agent

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SearchRecoveryTest {
  private val plan=GoalPlan(listOf(GoalStep("search","网页","Acme policy","查公开说明"),
    GoalStep("phone","Example","inspect","核对应用说明")))
  private val queries=TaskResearch.queries(plan,"同时查看应用和网页的公开说明",planned=true)
  private val first=PublicHit("Acme","https://acme.dev/help",snippet="preview",body="original")
  private fun runBranch(firstAction:String,decision:String,body:String="new evidence",
                        webFirst:Boolean=false,cancel:Boolean=false):Pair<Boolean,Boolean>{
    val queue=LinkedBlockingQueue<()->Unit>()
    val engine=object:TaskResearch.Engine{
      override fun search(queries:List<PublicLookup.Query>)=queries.map{q->
        val hit=if(q.text=="Acme policy")first.copy(body=if("read" in firstAction)"" else first.body)
          else first.copy(url="https://acme.dev/news",body=body)
        PublicPage(q.source,q.text,listOf(hit))
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>)=
        PublicPage(query.source,query.text,listOf(hits.single().copy(body=body)))
      override fun review(input:String)=if(JSONObject(input).getJSONArray("attempts").length()==1)firstAction else decision
      override fun cancel(){}
    }
    val task=TaskResearch(queries,false,engine,{queue.add(it)},5000)
    var result:Pair<Boolean,Boolean>?=null
    fun join(){
      assertTrue(task.detach{ready->result=ready.verified to task.searchRecovered})
    }
    try{
      task.start()
      assertFalse(task.searchRecovered)
      if(!webFirst)join()
      while(task.pending)(queue.poll(6,TimeUnit.SECONDS)?:error("missing delivery"))()
      if(cancel)task.cancel()
      if(webFirst)join()
      return checkNotNull(result)
    }finally{task.cancel()}
  }
  @Test fun eitherCompletionOrderCanCreditANewDocumentOrAReadOfTheOriginalLink(){
    for(webFirst in listOf(false,true)){
      assertEquals(true to true,runBranch("""{"query":"Acme rules"}""","""{"use":[2]}""",webFirst=webFirst))
      assertEquals(true to true,runBranch("""{"read":[1]}""","""{"use":[1]}""",webFirst=webFirst))
    }
  }
  @Test fun onlyNovelSelectedEvidenceCountsAndCancellationRevokesIt(){
    val retry="""{"query":"Acme rules"}"""
    val use="""{"use":[2]}"""
    assertEquals(true to false,runBranch(retry,"""{"use":[1]}"""))
    assertEquals(true to false,runBranch(retry,use,"original"))
    assertEquals(false to false,runBranch(retry,"{}"))
    assertEquals(false to false,runBranch(retry,use,""))
    assertEquals(true to false,runBranch(retry,use,webFirst=true,cancel=true))
  }
}
