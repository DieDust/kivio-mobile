package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContactReasoningTest{
  private val draft=MessageRequest("冰糖","在楼下等我",channel=MessageChannel.QQ)
  private val page=Page(2,searchText=draft.recipient,field=Source("box"),contacts=listOf(
    Contact("Jenny / 小糖","跑步社 · 冰糖",100,Source("r1")),
    Contact("北岸","项目组",212,Source("r2"))))
  private val chat=Page(3,title="Jenny 🎐",editor="",field=Source("edit"))
  private fun start()=ContactTransfer(draft){it}.apply{
    assertEquals(Job.QUERY,next(page.copy(searchText="")).job)
    repeat(2){assertEquals(Job.WAIT,next(page).job)}
    assertTrue(needsAssessment(page))
  }
  private fun answer(value:String,chat:Boolean=false,look:Boolean=false)=
    ContactReasoning.parse(JSONObject(value),chat,2,look)
  private val first=answer("""{"type":"choose","ids":[1]}""")
  private val same=answer("""{"type":"same","title":"Jenny 🎐"}""",true)
  private fun opened()=start().apply{
    assessed(page,first)
    assertEquals(Command(Job.CONTACT,0),next(page))
    assertTrue(needsAssessment(chat))
    assessed(chat,same)
    assertEquals(Job.WAIT,next(chat).job)
    assertFalse(needsAssessment(chat))
    assertEquals(Command(Job.WRITE,text=draft.content),next(chat))
  }
  @Test fun aDifferentDisplayNameCanBeTheSamePerson(){
    val session=opened()
    val written=chat.copy(editor=draft.content,send=true)
    assertFalse(session.needsAssessment(written))
    assertEquals(Job.WAIT,session.next(written).job)
    assertEquals(Job.SEND,session.next(written).job)
    assertEquals(Job.WAIT,session.next(written).job)
    val receipt=chat.copy(outgoing=1)
    assertEquals(Job.WAIT,session.next(receipt).job)
    assertEquals(Job.DONE,session.next(receipt).job)
  }
  @Test fun unresolvedToolbarTextIsJudgedWithContextAndBoundToTheComposer(){
    val session=start()
    session.assessed(page,first)
    session.next(page)
    val split=chat.copy(title=null,headerIssue=ChatHeader.Issue.CONFLICT,headerLines=listOf(
      ScreenLine("Jenny",20,20,120,54),ScreenLine("仅在电脑端活跃",21,58,145,76)))
    repeat(2){assertEquals(Job.WAIT,session.next(split).job)}
    assertTrue(session.needsAssessment(split))
    session.assessed(split,same)
    assertEquals(Job.WRITE,session.next(split).job)
    val other=split.copy(headerLines=split.headerLines.drop(1),editor=draft.content,send=true)
    assertEquals(Job.STOP,session.next(other).job)
  }
  @Test fun resolvedFragmentsAllowReadOnlyReceiptsButCannotAuthorizeAnotherChat(){
    val session=start()
    session.assessed(page,first)
    session.next(page)
    val split=chat.copy(title=null,headerIssue=ChatHeader.Issue.CONFLICT,headerLines=listOf(
      ScreenLine("Jenny",20,20,120,54),ScreenLine("仅在电脑端活跃",21,58,145,76)))
    repeat(2){assertEquals(Job.WAIT,session.next(split).job)}
    session.assessed(split,same)
    assertEquals(Job.WRITE,session.next(split).job)
    val region=listOf(0,150,1080,1600)
    val written=split.copy(editor=draft.content,send=true)
    assertEquals(Job.WAIT,session.next(written).job)
    assertEquals(ContactReceipt.Read.BEFORE,session.receiptRead(written,region))
    // The first window changed between scheduling and taking a frame.
    session.receipt.accept(ContactReceipt.Read.BEFORE,null)
    assertNull(session.receiptRead(written,region))
    assertEquals(Job.WAIT,session.next(written).job)
    assertEquals(ContactReceipt.Read.BEFORE,session.receiptRead(written,region))
    session.receipt.accept(ContactReceipt.Read.BEFORE,ContactReceipt.Sample(0))
    assertEquals(Job.SEND,session.next(written).job)
    assertEquals("unverified",ContactDelivery.status(session))
    assertNull(session.verifiedContact)
    repeat(2){
      assertEquals(Job.WAIT,session.next(split).job)
      assertNull(session.receiptRead(split.copy(headerLines=split.headerLines.drop(1)),region))
      assertEquals(ContactReceipt.Read.AFTER,session.receiptRead(split,region))
      session.receipt.accept(ContactReceipt.Read.AFTER,ContactReceipt.Sample(1,last=true))
    }
    assertEquals(Job.DONE,session.next(split).job)
    assertNull(ContactDelivery.status(session))
    assertTrue(session.verifiedSend)
    assertEquals(Job.STOP,session.next(written).job)
  }
  @Test fun aChangeAfterWritingCannotBeAuthorizedByAnOldModelAnswer(){
    for(other in listOf(chat.copy(window=17),chat.copy(title="另一人"),chat.copy(field=Source("other")))){
      assertEquals(Job.STOP,opened().next(other.copy(editor=draft.content,send=true)).job)
    }
  }
  @Test fun onlyCurrentRowsMayBePickedAndNoExtraSearchOnAmbiguity(){
    val session=start()
    session.assessed(page,answer("""{"type":"choices","ids":[2,1]}"""))
    assertEquals(Job.REVIEW,session.next(page).job)
    assertEquals(listOf("北岸","Jenny / 小糖"),session.candidates.map{it.name})
    assertTrue(session.select(0))
    assertEquals(Job.WAIT,session.next(page.copy(contacts=page.contacts.reversed())).job)
    val second=start()
    second.assessed(page,first)
    assertEquals(Job.WAIT,second.next(page.copy(contacts=page.contacts.reversed())).job)
    assertEquals(Job.WAIT,second.next(page).job)
  }
  @Test fun modelCanTryNewSearchButNotLoop(){
    val session=start()
    val query=answer("""{"type":"search","term":"小糖"}""")
    session.assessed(page,query)
    assertEquals(Command(Job.QUERY,text="小糖"),session.next(page))
    val refined=page.copy(searchText="小糖")
    repeat(2){session.next(refined)}
    session.assessed(refined,query)
    assertEquals(Job.REVIEW,session.next(refined).job)
  }
  @Test fun dictationOffersReadingsWithoutEnforcingAQueryOrder(){
    fun roman(s:String)=s.map { if(it=='青') "qing" else "he" }.joinToString("")
    val request=draft.copy(recipient="青禾",dictated=true)
    val box=page.copy(searchText="",contacts=emptyList())
    val result=box.copy(searchText=request.recipient)
    val seen=ObservedPage("example",2,emptyList(),emptyList())
    for(term in listOf("QH","qinghe","清荷","摄影社")){
      val session=ContactTransfer(request,::roman)
      assertEquals("青禾",session.next(box).text)
      repeat(NameEvidence.EMPTY_OBSERVATIONS-1){assertEquals(Job.WAIT,session.next(result).job)}
      assertTrue(session.needsAssessment(result))
      val data=ContactReasoning.state("转告青禾",session,result,seen,emptyList())
      assertTrue(data.getBoolean("dictated"))
      assertEquals("qinghe",data.getJSONObject("pronunciation").getString("pinyin"))
      assertEquals("QH",data.getJSONObject("pronunciation").getString("initials"))
      assertEquals(2,data.getInt("remainingSearches"))
      session.assessed(result,answer("""{"type":"search","term":"$term"}"""))
      assertEquals(Command(Job.QUERY,text=term),session.next(result))
      assertEquals(listOf("青禾",term),session.searchHistory.toList())
      assertEquals(request,session.draft)
    }
    val latin=ContactTransfer(request.copy(recipient="Alex")){it}
    assertFalse(ContactReasoning.state("Alex",latin,box,seen,emptyList()).has("pronunciation"))
  }

  @Test fun currentEvidenceMayResolveDictationWithoutAnySpellingChange(){
    val session=ContactTransfer(draft.copy(dictated=true)){it}
    session.next(page.copy(searchText=""))
    repeat(2){session.next(page)}
    session.assessed(page,first)
    assertEquals(Job.CONTACT,session.next(page).job)
    assertEquals(listOf(draft.recipient),session.searchHistory.toList())
    assertEquals("contact_initials",NameEvidence("青禾",{if(it=="青")"qing" else if(it=="禾")"he" else "qinghe"}).searchEvent("qh"))
  }
  @Test fun ambiguityAndDifferentChatFailClosedEvenWhenNamesMatch(){
    for(kind in listOf("different","unknown")){
      val session=start()
      session.assessed(page,first)
      session.next(page)
      val sameText=chat.copy(title=page.contacts.first().name)
      session.assessed(sameText,answer("""{"type":"$kind"}""",true))
      if(kind=="different")assertEquals(Job.STOP,session.next(sameText).job)
      else {
        assertEquals(Job.REVIEW,session.next(sameText).job)
        assertFalse(session.reconsider(1,null))
        assertTrue(session.reconsider(0,null))
        assertEquals(Job.WAIT,session.next(sameText).job)
        assertTrue(session.needsAssessment(sameText))
      }
    }
  }
  @Test fun newEvidenceCanResolveTheTaskButOnlyAfterReturningToTheSamePage(){
    val origin=chat.copy(destinations=listOf(Destination("参赛证","1 14 98 36",Source("member"))))
    val detail=Page(9,returnSource=Source("up"))
    val inspect=JSONObject("""{"type":"inspect","id":1}""")
    assertTrue(runCatching{ContactReasoning.parse(inspect,true,0,true)}.isFailure)
    for(result in listOf("same","unknown","different","otherWindow")){
      val session=start()
      session.assessed(page,first)
      assertEquals(Job.CONTACT,session.next(page).job)
      session.assessed(origin,ContactReasoning.parse(inspect,true,0,true,session.available(origin)))
      assertEquals(Job.INSPECT,session.next(origin).job)
      assertEquals(Job.WAIT,session.next(detail).job)
      assertTrue(session.needsAssessment(detail))
      session.assessed(detail,when(result){
        "unknown","different"->ContactReasoning.Answer(result)
        else->same
      })
      assertEquals(Job.BACK,session.next(detail).job)
      if(result=="otherWindow"){
        assertEquals(Job.STOP,session.next(origin.copy(window=17)).job)
        continue
      }
      assertEquals(Job.WAIT,session.next(origin).job)
      assertTrue(session.available(origin).isEmpty())
      when(result){
        "same"->assertEquals(Command(Job.WRITE,text=draft.content),session.next(origin))
        "different"->assertEquals(Job.STOP,session.next(origin).job)
        "unknown"->assertTrue(session.needsAssessment(origin))
      }
    }
  }
  @Test fun priorPagesProvideBoundedContextWithoutNestedHistoryOrImages(){
    val trail=PageProgress()
    repeat(5){i->
      val state=JSONObject().put("current","place "+i).put("image","base64").put("bearer","token")
      trail.include(state)
      trail.add(state,"planned tap","参赛证")
      trail.add(state,"planned tap","参赛证")
    }
    val now=JSONObject().also{trail.include(it)}
    val past=now.getJSONArray("pastPages")
    assertEquals(3,past.length())
    assertEquals("place 2",past.getJSONObject(0).getString("current"))
    assertFalse(listOf("pastPages","base64","token").any{it in past.toString()})
    trail.clear()
    assertFalse(JSONObject().also{trail.include(it)}.has("pastPages"))
  }
  @Test fun userCanAskForAnotherSearchWithoutRewritingTheirDraft(){
    val origin=chat.copy(backToList=true)
    val session=start()
    session.assessed(page,first)
    session.next(page)
    session.assessed(origin,ContactReasoning.Answer("unknown"))
    assertEquals(Job.REVIEW,session.next(origin).job)
    assertTrue(session.reconsider(1,null))
    assertEquals(Job.RETURN,session.next(origin).job)
    assertEquals(Job.QUERY,session.next(page.copy(searchText="")).job)
    val shown=page.copy(contacts=page.contacts.take(1))
    repeat(2){assertEquals(Job.WAIT,session.next(shown).job)}
    assertFalse(session.needsAssessment(shown))
    assertEquals(Job.REVIEW,session.next(shown).job)
    assertTrue(session.reselecting)
    assertEquals(shown.contacts,session.candidates)
    val input=ReviewInput(1,true,false)
    assertNull(input.answer())
    input.edit("另一个")
    input.edit("")
    assertNull(input.answer())
    assertTrue(session.select(0))
    assertEquals(Job.CONTACT,session.next(shown).job)
    assertFalse(session.reselecting)
    assertEquals(draft.content,session.draft.content)
  }
  @Test fun pageContextRetainsOcrGeometryRemarksControlsAndTextWithoutPixels(){
    val session=start()
    val control=Control(42,"蓝色","TextView","item",false,"0 12 50 29","tap",section="来宾",title="蓝色",detail="演出")
    val view=ObservedPage("example",2,listOf(control),listOf("名称"),positions=listOf(ScreenLine("标题",1,8,60,28)))
    val data=ContactReasoning.state("问冰糖",session,page,view,emptyList())
    val ocr=ScreenReading(480,900,listOf(ScreenLine("其他部分",12,470,86,503),ScreenLine("12345678901234567",5,800,107,844)))
    ScreenReading.attach(data,view,ocr)
    assertEquals("来宾",data.getJSONArray("controls").getJSONObject(0).getString("section"))
    assertEquals("0 12 50 29",data.getJSONArray("controls").getJSONObject(0).getString("bounds"))
    assertEquals(503,data.getJSONArray("ocr").getJSONArray(0).getInt(4))
    assertEquals("标题",data.getJSONArray("labels").getJSONArray(0).getString(0))
    assertEquals("项目组",data.getJSONArray("contactRows").getJSONObject(1).getString("remark"))
    assertTrue(ocr.privateImage)
    assertFalse(data.toString().contains("123456789012"))
    assertTrue(runCatching{ScreenReading.attach(data,view,ocr.copy(lines=listOf(ScreenLine("验证码",1,2,3,4))))}.isFailure)
    assertTrue(runCatching{ScreenReading.attach(data,view.copy(blocked=true),null)}.isFailure)
  }
  @Test fun providerCanInterpretButCannotForgeAnAction(){
    for(value in listOf("""{"type":"send"}""","""{"type":"tap","id":1}""","""{"type":"choose","ids":[0]}""",
      """{"type":"choose","ids":[1,2]}""","""{"type":"choose","ids":[3]}""","""{"type":"choices","ids":[1,1]}""",
      """{"type":"same","title":"人名"}""","""{"type":"look"}"""))
      assertTrue(value,runCatching{answer(value)}.isFailure)
    assertEquals("look",answer("""{"type":"look"}""",look=true).type)
    assertTrue(runCatching{answer("""{"type":"same","title":"讨论组 (37)"}""",true)}.isFailure)
  }
}
