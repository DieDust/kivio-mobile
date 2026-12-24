package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

class ContactSearchTest {
  private val draft=MessageRequest("芝盟","草稿",channel=MessageChannel.QQ,dictated=true)
  private val box=Page(8,searchText="",field=Source("box"))
  private val miss=box.copy(searchText="芝盟",searchFeedback=SearchFeedback.EMPTY)
  private val blank=miss.copy(searchFeedback=SearchFeedback.UNKNOWN)
  private val seen=ObservedPage("example",8,emptyList(),emptyList())
  private val person=Contact("志萌","编辑部",73,Source("1"))
  private fun roman(s:String)=s.map{when(it){
    '芝','致','志'->"zhi"
    '盟','萌'->"meng"
    else->""
  }}.joinToString("")
  private fun start(hint:String="",remark:String="",prior:Page=box)=
    ContactTransfer(draft.copy(detail=remark),::roman).apply{
      assertEquals("芝盟",next(prior.copy(searchHint=SearchHint.of(hint))).text)
    }
  private fun ContactTransfer.observe(page:Page,count:Int){
    repeat(count){assertEquals(Job.WAIT,next(page).job)}
  }
  private fun ContactTransfer.suggest(page:Page,term:String):Command{
    assessed(page,ContactReasoning.Answer("search",value=term))
    return next(page)
  }
  @Test fun unsupportedIsDifferentFromNotMentioned(){
    val forms=listOf("芝盟","zhimeng","ZM")
    fun choices(label:String)=SearchHint.of(label).options(forms,listOf("芝盟"))
    assertEquals(listOf("ZM"),choices("仅支持首字母搜索"))
    assertEquals(listOf("ZM"),choices("Search by pinyin initials only"))
    assertEquals(listOf("ZM"),choices("不支持全拼，支持首字母"))
    assertEquals(listOf("zhimeng"),choices("只支持全拼"))
    assertEquals(listOf("zhimeng"),choices("不支持拼音首字母"))
    assertEquals(listOf("zhimeng"),choices("Full pinyin, no initials"))
    assertEquals(listOf("ZM","zhimeng"),choices("按首字母查找"))
    for(label in listOf("仅支持原名","仅支持中文搜索","不支持拼音","No pinyin","不支持全拼和首字母"))
      assertTrue(label,choices(label).isEmpty())
    assertEquals(listOf("zhimeng"),SearchHint.BOTH.options(forms,listOf("芝盟","Ｚ ｍ")))
  }
  @Test fun oneRemainingSupportedFormOnAClearMissSavesTheRemoteTurn(){
    for((label,nextTerm) in listOf("仅支持首字母搜索" to "ZM","仅支持全拼搜索" to "zhimeng")){
      val s=start(label)
      s.observe(miss,3)
      assertFalse(s.needsAssessment(miss))
      assertEquals(Command(Job.QUERY,text=nextTerm),s.next(miss))
      assertEquals("芝盟",s.requestedName)
      val residual=miss.copy(searchText=nextTerm)
      s.observe(residual,8)
      assertEquals(Job.REVIEW,s.next(residual).job)
      assertEquals(listOf("芝盟",nextTerm),s.searchHistory.toList())
    }
    val detail=start("仅支持首字母搜索","编辑部")
    detail.observe(miss,3)
    assertTrue(detail.needsAssessment(miss))
  }
  @Test fun loadingOrStaleEmptyMarkersNeverPromoteAQuery(){
    val s=start(prior=box.copy(searchFeedback=SearchFeedback.EMPTY))
    s.observe(miss,7)
    assertFalse(s.needsAssessment(miss))
    val busy=miss.copy(searchFeedback=SearchFeedback.LOADING)
    s.observe(busy,3)
    assertFalse(s.needsAssessment(busy))
    val answer=blank.copy(contacts=listOf(person))
    s.observe(answer,2)
    assertEquals(Job.REVIEW,s.next(answer).job)
    assertEquals(listOf(person),s.candidates)
    assertFalse(s.sent)
    val hidden=start()
    hidden.observe(blank.copy(unreadableContacts=true),1)
    hidden.observe(miss,9)
    assertFalse(hidden.needsAssessment(miss))
    assertEquals(1,hidden.searchHistory.size)
  }
  @Test fun negativeEvidenceCannotInventAReplacementNameOrDiscardARemark(){
    for(label in listOf("不支持拼音","No pinyin","仅支持中文搜索")){
      for(invented in listOf("致盟","盟","zhi meng","ZM")){
        val s=start(label)
        s.observe(miss,3)
        assertFalse(s.needsAssessment(miss))
        val state=ContactReasoning.state("给芝盟发草稿",s,miss,seen,emptyList())
        assertFalse("\"search\"" in ContactReasoning.rules(state))
        assertEquals(Job.REVIEW,s.suggest(miss,invented).job)
        assertEquals(setOf("芝盟"),s.searchHistory)
        assertFalse(s.sent)
      }
      val alias=start(label,"海棠")
      alias.observe(miss,3)
      assertTrue(alias.needsAssessment(miss))
      assertEquals(Command(Job.QUERY,text="海棠"),alias.suggest(miss,"海棠"))
      assertEquals("芝盟",alias.requestedName)
      assertFalse(alias.sent)
      val delayed=start(label)
      delayed.observe(miss,2)
      val rows=blank.copy(contacts=listOf(person))
      delayed.observe(rows,2)
      assertTrue(delayed.needsAssessment(rows))
      assertEquals(Job.REVIEW,delayed.next(rows).job)
    }
  }
  @Test fun theCollectorNeverReadsInstructionsOrRowContentsAsStatus(){
    fun status(role:String,text:String,single:Boolean=true,rows:Boolean=false)=SearchFeedback.Signals().run{
      see(role,text,single)
      result(rows)
    }
    assertEquals(SearchFeedback.EMPTY,status("TextView","未找到联系人"))
    assertEquals(SearchFeedback.EMPTY,status("TextView","No results found."))
    assertEquals(SearchFeedback.UNKNOWN,status("TextView","No results",false))
    assertEquals(SearchFeedback.UNKNOWN,status("TextView","没有结果",rows=true))
    assertEquals(SearchFeedback.UNKNOWN,status("Button","没有结果"))
    assertEquals(SearchFeedback.UNKNOWN,status("TextView","没有结果，换成其他人"))
    val signals=SearchFeedback.Signals()
    signals.see("TextView","未找到联系人",true)
    signals.see("ProgressBar","",false)
    assertEquals(SearchFeedback.LOADING,signals.result(false))
  }
  @Test fun suggestionsMustRespectTheCurrentEvidenceAndKeepAUsefulAlias(){
    for(term in listOf("芝","盟","ＺＨＩ ＭＥＮＧ")){
      val s=start(if(term.length>1)"不支持全拼" else "")
      s.observe(miss,3)
      assertTrue(s.needsAssessment(miss))
      assertEquals(Job.WAIT,s.suggest(miss,term).job)
      assertEquals(setOf("芝盟"),s.searchHistory)
      val data=ContactReasoning.state("给芝盟发消息",s,miss,seen,emptyList())
      assertTrue(data.has("lastSearchIssue"))
      assertTrue(s.needsAssessment(miss))
      assertEquals(Command(Job.QUERY,text="ZM"),s.suggest(miss,"ZM"))
      assertEquals("芝盟",s.requestedName)
      assertNull(s.searchFeedback)
      assertFalse(s.sent)
    }
    for(alias in listOf("盟","编辑部","小芝")){
      val s=start("仅支持原名",alias)
      s.observe(miss,3)
      assertEquals(Command(Job.QUERY,text=alias),s.suggest(miss,alias))
    }
    val twice=start()
    twice.observe(miss,3)
    assertEquals(Job.WAIT,twice.suggest(miss,"芝").job)
    assertEquals(Job.REVIEW,twice.suggest(miss,"盟").job)
    assertEquals(1,twice.searchHistory.size)
  }
  @Test fun unresolvedRowsCannotBeDismissedAsSearchFailures(){
    for(result in listOf(blank.copy(contacts=listOf(person)),blank.copy(unreadableContacts=true))){
      val s=start()
      s.observe(result,2)
      assertEquals(Job.REVIEW,s.suggest(result,"zhimeng").job)
      assertFalse(s.sent)
      assertEquals(1,s.searchHistory.size)
    }
  }
  @Test fun aLateRowRefreshDiscardsTheOldOpinionButNeverReplaysInput(){
    val s=start()
    val old=blank.copy(contacts=listOf(person,person.copy(name="致盟",source=Source("2"))))
    val fresh=old.copy(contacts=old.contacts.reversed())
    s.observe(old,2)
    s.assessed(old,ContactReasoning.Answer("choose",listOf(0)))
    for(other in listOf(fresh.copy(window=2),fresh.copy(searchText="改过"),fresh.copy(field=Source("new")),
        fresh.copy(editor="我的草稿"),fresh.copy(send=true),fresh.copy(title="会话"))){
      assertFalse(s.reobserveSearch(old,other))
    }
    assertTrue(s.reobserveSearch(old,fresh))
    s.observe(fresh,2)
    assertTrue(s.needsAssessment(fresh))
    assertTrue(s.reobserveSearch(fresh,old))
    s.observe(old,2)
    assertTrue(s.reobserveSearch(old,fresh))
    s.observe(fresh,2)
    assertFalse(s.reobserveSearch(fresh,old))
    assertEquals(setOf("芝盟"),s.searchHistory)
    assertFalse(s.sent)
  }
  @Test fun thePlannerSeesOnlyFreshReadingsAndCurrentPageOperations(){
    val s=start("支持全拼或首字母")
    s.observe(miss,3)
    assertEquals(Job.QUERY,s.suggest(miss,"ZM").job)
    val state=ContactReasoning.state("给芝盟发消息",s,miss.copy(searchText="ZM"),seen,emptyList())
    assertEquals("zhimeng",state.getJSONObject("pronunciation").getString("pinyin"))
    assertFalse(state.getJSONObject("pronunciation").has("initials"))
    assertEquals(1,state.getInt("remainingSearches"))
    assertEquals("芝盟",state.getString("recipient"))
    val rules=ContactReasoning.rules(state)
    assertTrue("\"search\"" in rules && "\"choose\"" !in rules)
    assertTrue("\"choose\"" in ContactReasoning.rules(
      ContactReasoning.state("给芝盟发消息",s,blank.copy(contacts=listOf(person)),seen,emptyList())))
    assertFalse("\"same\"" in rules || "\"inspect\"" in rules)
    val chat=ContactReasoning.rules(state.put("contactPage","chat"))
    assertTrue("\"same\"" in chat && "\"choose\"" !in chat && "\"search\"" !in chat)
    assertFalse("\"inspect\"" in chat)
  }
  @Test fun anInvalidResponseCanNeverChooseSomeoneOrSupplyText(){
    for(raw in listOf("not json","[]","{}","""{"type":"send"}""","""{"type":"choose","ids":[2,300]}""",
        """{"type":"choose","ids":["1"]}""","""{"type":"search","term":42}""")){
      val result=blank.copy(contacts=listOf(person))
      val s=start()
      s.observe(result,2)
      val reply=ContactReasoning.decode(raw,false,1,false,emptySet())
      assertEquals("unusable",reply.type)
      s.assessed(result,reply)
      assertEquals(Job.REVIEW,s.next(result).job)
      assertNull(s.selectedRow)
      assertFalse(s.sent)
      assertEquals("unusable",ContactReasoning.decode(raw,true,0,false,emptySet()).type)
    }
    val s=start("可用首字母搜索")
    s.observe(miss,3)
    s.assessed(miss,ContactReasoning.decode("{}",false,0,false,emptySet()))
    assertEquals(Command(Job.QUERY,text="ZM"),s.next(miss))
  }
  @Test fun theNetworkAndSchemaFailuresAreHandledSeparately(){
    val s=start()
    val state=ContactReasoning.state("给芝盟发消息",s,miss,seen,emptyList())
    val provider=org.json.JSONObject().put("model","test")
    val unavailable=DecisionError("offline","connection")
    val client=AgentPlanner{throw unavailable}
    assertSame(unavailable,runCatching{client.identify(provider,state,null,emptySet())}.exceptionOrNull())
    val invalid=AgentPlanner{
      org.json.JSONObject("""{"choices":[{"message":{"content":"bad reply"}}]}""")
    }
    assertEquals("unusable",invalid.identify(provider,state,null,emptySet()).type)
  }
}
