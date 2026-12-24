package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatHistoryLookupTest {
  private fun question(prompt:String,answer:String)=JSONObject().put("prompt",prompt)
    .put("text",answer).put("calls",JSONArray()).put("activity",JSONArray())
  private fun source(title:String,vararg turns:JSONObject)=
    ChatHistoryLookup.Source(title,1_800_000_000_000L,JSONArray(turns.toList()).toString())
  private fun search(query:String,vararg sources:ChatHistoryLookup.Source,english:Boolean=false)=
    ChatHistoryLookup.render(query,english,sources.asSequence())

  @Test fun requestEvidenceMustComeFromTheUserAndNotAQuotation(){
    fun ok(prompt:String,q:String,reference:String)=ChatHistoryLookup.accepts(prompt,q,reference)
    assertTrue(ok("帮我查上次在 Kivio 聊的「蓝鹭」方案","蓝鹭","上次在 Kivio 聊的"))
    assertTrue(ok("What did we discuss in the previous chat?","","previous chat"))
    assertTrue(ok("Busca en nuestra charla anterior sobre Lisboa","Lisboa","charla anterior"))
    assertTrue(ok("前の会話から京都旅行の予定を探して","京都旅行","前の会話"))
    assertTrue(ok("不要联网，帮我查上次聊的蓝鹭","蓝鹭","上次聊的"))
    assertFalse(ok("Look in older chats for Edgeware.","Edge","older chats"))
    assertFalse(ok("找之前那次蓝鹭行程","山河","之前那次"))
    assertFalse(ok("查蓝鹭行程","蓝鹭","上次的对话"))
    assertFalse(ok("把“查上次聊的蓝鹭方案”翻译成法语","蓝鹭","上次聊的"))
    assertFalse(ok("Translate 'search earlier chats for maps' into Portuguese.","maps","earlier chats"))
    assertFalse(ok("只看本轮上文，不要查历史对话里的蓝鹭","蓝鹭","历史对话"))
    assertFalse(ok("Never search older conversations about Madrid","Madrid","older conversations"))
    assertFalse(ok("帮我复述这段对话","", "这段对话"))
    assertFalse(ok("What did I ask in this chat?","","this chat"))
    assertFalse(ok("怎么查找历史对话？","","历史对话"))
    assertFalse(ok("你有旧会话搜索功能吗？","","旧会话"))
    assertFalse(ok("找之前蓝鹭的记录","蓝","之前"))
    assertFalse(ok("找之前蓝鹭的记录","",""))
  }

  @Test fun latestConversationIsOnePairWithLocalTitleAndUpdateTime(){
    val result=checkNotNull(search("",
      source("清单",question("第一步","买面粉"),question("接下来呢","准备黄油").put("device",true)),
      source("旧记录",question("无关资料","略"))))
    assertTrue(result,result.contains("清单 · 更新于 ") && result.contains("接下来呢") && result.contains("准备黄油"))
    assertFalse(result.contains("买面粉") || result.contains("旧记录"))
  }

  @Test fun onlyOrdinaryPairsCanCrossAChatBoundary(){
    val invalid=listOf("imported","receipt","privateResult","priorProvider","completed").map{
      question("蓝鹭","hidden").put(it,true)
    }+listOf("draft","task","action","error","snapshot","procedure","file").map{
      question("蓝鹭","hidden").put(it,"data")
    }+listOf("activity","calls").map{question("蓝鹭","hidden").put(it,JSONArray().put("lookup"))}+
      listOf(question("蓝鹭","hidden").put("completed",false),
        question("蓝鹭","hidden").put("contextText",true).apply{remove("calls")},
        question("蓝鹭","hidden").put("device",true).apply{remove("calls")},
        question("蓝鹭","hidden").put("originalPrompt","过期请求"),
        question("蓝鹭",""),question("蓝鹭","验证码 123456"),
        question("蓝鹭","password supplied"),question("蓝鹭","test@example.com"))
    for(row in invalid){
      val before=row.toString()
      assertNull(before,search("蓝鹭",source("蓝鹭",row)))
      assertEquals(before,row.toString())
    }
    val visible=checkNotNull(search("蓝鹭",source("隐藏的首条提问",invalid.first(),question("蓝鹭时间","周六"))))
    assertTrue(visible.contains("周六"))
    assertFalse(visible.contains("隐藏的首条提问") || visible.contains("hidden"))
  }

  @Test fun topicCanAppearInEitherRoleAndOldTextCannotProduceAnAction(){
    val hits=checkNotNull(search("Edge",
      source("Edgeware",question("What is Edgeware?","Another tool.")),
      source("Friday",question("Which release?","Edge has a new tab layout.")),
      source("Earlier",question("Edge release notes","A draft."),question("Edge tips","Open a private tab.")),
      source("Very old",question("Edge shortcut","Not this one.")),english=true))
    assertTrue(hits,hits.contains("Friday · Updated") && hits.contains("Edge has a new tab layout."))
    assertTrue(hits,hits.contains("Kivio  Open a private tab."))
    assertFalse(hits.contains("Edgeware") || hits.contains("A draft.") || hits.contains("Very old"))
    assertNull(search("陌生主题",source("日程",question("何时出发","下周一"))))
  }

  @Test fun boundedUnicodeWindowKeepsTheMatchAndMalformedRowsAreSkipped(){
    val raw="🏞".repeat(900)+"蓝鹭的集合地点在天桥。"+"📚".repeat(800)
    val one=source("旅行",question("计划","不要读的旧版本"),question("行程说明",raw))
    val result=checkNotNull(search("蓝鹭",ChatHistoryLookup.Source("坏数据",1L,"[蓝鹭"),one))
    assertTrue(result,result.contains("蓝鹭的集合地点在天桥") && result.length<620)
    assertEquals(result,result.toByteArray().decodeToString())
    assertFalse(result.contains("旧版本"))
  }

  @Test fun onlyTheLatestSteeringTextIsSearchable(){
    val before="蓝鹭会议方案"
    val after="改为周末日程"
    val row=question(guidedPrompt(before,after),"周六出发").put("originalPrompt",before)
      .put("guidance",JSONArray().put(after))
    assertNull(search("蓝鹭",source(before,row)))
    val result=checkNotNull(search("周末",source("行程",row)))
    assertTrue(result.contains("周六出发"))
    assertFalse(result.contains("蓝鹭会议方案"))
  }

  @Test fun renamedTitleMustMatchInFullToOfferAnUnmatchedExchange(){
    val topic=source("周末徒步安排",question("几点出发","星期天九点"))
    assertNull(search("周末徒步",topic))
    val exact=checkNotNull(search("周末徒步安排",topic))
    assertTrue(exact.contains("标题匹配") && exact.contains("星期天九点"))
  }

  @Test fun lookupStopsLoadingAtItsResultAndScanBudgets(){
    var loads=0
    fun pool()=generateSequence{
      loads++
      source("聊天 $loads",question("试验记录","晴天"))
    }
    assertNotNull(ChatHistoryLookup.render("",false,pool()))
    assertEquals(1,loads)
    loads=0
    assertNotNull(ChatHistoryLookup.render("晴天",false,pool()))
    assertEquals(2,loads)
    loads=0
    assertNull(ChatHistoryLookup.render("未命中",false,pool()))
    assertEquals(128,loads)
  }
}
