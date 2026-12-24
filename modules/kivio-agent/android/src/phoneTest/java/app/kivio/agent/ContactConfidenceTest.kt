package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Replay an overconfident model on real row numbers, including a filtered
 * response. Only the display owner can bind a contact to the current task. */
class ContactConfidenceTest {
  private val ask=MessageRequest("青禾","带上画册",dictated=true,channel=MessageChannel.QQ)
  private val box=Page(3,searchText="",field=Source("editor"))
  private val one=Contact("青禾","摄影组",50,Source(2))
  private val sameSound=one.copy(name="清荷")
  private fun sound(word:String)=word.map{when(it){
    '青','清'->"qing"
    '禾','荷'->"he"
    else->it.toString()
  }}.joinToString("")
  private fun runQuery(rows:List<Contact>,request:MessageRequest=ask,selection:Int=0,
                       type:String="choose",remembered:Int?=null):Pair<ContactTransfer,Page>{
    val result=box.copy(searchText=request.recipient,contacts=rows)
    val run=ContactTransfer(request,::sound)
    run.previous={remembered}
    assertEquals(Job.QUERY,run.next(box).job)
    repeat(2){assertEquals(Job.WAIT,run.next(result).job)}
    assertTrue(run.needsAssessment(result))
    val response=JSONObject().put("type",type).put("ids",org.json.JSONArray(listOf(selection+1)))
    run.assessed(result,ContactReasoning.parse(response,false,rows.size,false))
    return run to result
  }
  @Test fun hidingAnIdenticalRowFromTheResponseCannotMakeItUnique(){
    val duplicate=one.copy(top=370,source=Source(12))
    for(type in listOf("choose","choices"))for(pick in 0..1){
      val (run,page)=runQuery(listOf(one,duplicate),selection=pick,type=type)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertTrue(run.ambiguous)
      assertTrue(run.incomplete)
      assertFalse(run.select(0))
      assertTrue(run.correct("摄影组的青禾"))
      assertEquals(Command(Job.QUERY,text="摄影组的青禾"),run.next(page))
    }
  }
  @Test fun aNameWithoutTheDistinguishingRemarkCannotPickOneOfTwoRows(){
    val two=one.copy(description="校友",top=201,source=Source(4))
    for(rows in listOf(listOf(one,two),listOf(two,one)))for(pick in 0..1){
      val (run,page)=runQuery(rows,selection=pick)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertEquals(rows,run.candidates)
      assertNull(run.userPick)
      assertFalse(run.sent)
      assertTrue(run.select(1))
      assertEquals(Command(Job.CONTACT,1),run.next(page))
      assertEquals(rows.last(),run.userPick)
    }
  }
  @Test fun aHomophoneWithoutCorroborationStillNeedsTheUserEvenWhenRemembered(){
    for(hint in listOf(null,0)){
      val (run,page)=runQuery(listOf(sameSound),remembered=hint)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertEquals(listOf(sameSound),run.candidates)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertFalse(run.sent)
    }
  }
  @Test fun anExplicitRemarkCannotBeIgnoredEvenForOneExactName(){
    for(row in listOf(one.copy(description="校友"),one.copy(description=""))){
      val (run,page)=runQuery(listOf(row),ask.copy(detail="摄影组"))
      assertEquals(Job.REVIEW,run.next(page).job)
      assertEquals(listOf(row),run.candidates)
      assertFalse(run.sent)
    }
  }
  @Test fun choosingAnUnrelatedRowCannotHideTheRequestedName(){
    val stranger=one.copy(name="陆明",description="同事",source=Source(7))
    for(voice in listOf(true,false))for(rows in listOf(listOf(one,stranger),listOf(stranger,one))){
      val (run,page)=runQuery(rows,ask.copy(dictated=voice),rows.indexOf(stranger))
      assertEquals(Job.REVIEW,run.next(page).job)
      assertTrue(one in run.candidates)
      assertNull(run.selectedRow)
      assertFalse(run.sent)
    }
  }
  @Test fun conflictingOrExpiredMemoryCannotSilentlyChooseTheNewOwner(){
    for((remember,answer) in listOf(true to null,true to -1,false to -1)){
      val (run,page)=runQuery(listOf(one),ask.copy(fromMemory=remember),remembered=answer)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertFalse(run.sent)
      assertTrue(run.select(0))
      assertEquals(Job.CONTACT,run.next(page).job)
    }
  }
  @Test fun currentRemarkCanDisambiguateAndAliasesRemainModelDecisions(){
    val other=one.copy(description="绘画组",top=230,source=Source("other"))
    for(rows in listOf(listOf(one,other),listOf(sameSound),listOf(one.copy(name="Spring",description="摄影组 · 青禾")))){
      val (run,page)=runQuery(rows,ask.copy(detail="摄影组"))
      assertEquals(Job.CONTACT,run.next(page).job)
      assertEquals(rows.first(),run.selectedRow)
      assertFalse(run.sent)
    }
    val (valid,result)=runQuery(listOf(one),ask.copy(fromMemory=true),remembered=0)
    assertEquals(Job.CONTACT,valid.next(result).job)
  }
  @Test fun theSameRulesApplyToACombinedSearchAcrossApps(){
    val request=ask.copy(searchApps=listOf(MessageChannel.QQ,MessageChannel.WECHAT),surface="background")
    for(row in listOf(sameSound,one.copy(visual=true))){
      val (run,page)=runQuery(listOf(row),request)
      assertEquals(Job.REVIEW,run.next(page).job)
      assertNull(run.automatic)
      assertEquals(listOf(row),run.candidates)
    }
  }
  @Test fun explicitCorrectionGetsFreshQueriesWithoutChangingTheBodyOrRevivingAnOldHint(){
    val (run,page)=runQuery(listOf(one),ask.copy(fromMemory=true,detail="摄影组"),type="choices",remembered=0)
    assertEquals(Job.REVIEW,run.next(page).job)
    assertTrue(run.correct("小岑"))
    assertEquals(Command(Job.QUERY,text="小岑"),run.next(page))
    val revised=page.copy(searchText="小岑",contacts=listOf(one.copy(name="小岑")))
    val state=ContactReasoning.state("请给青禾发消息",run,revised,ObservedPage("test",3,emptyList(),emptyList()),emptyList())
    assertEquals("小岑",state.getString("recipient"))
    assertTrue(state.getBoolean("recipientUpdated"))
    assertFalse(state.has("rememberedRow"))
    assertFalse(state.getBoolean("fromMemory"))
    assertEquals("",state.getString("detail"))
    assertEquals(listOf("小岑"),run.searchHistory.toList())
    assertEquals(2,run.remainingSearches)
    assertEquals(ask.content,state.getString("message"))
    run.assessed(revised,ContactReasoning.Answer("choose",listOf(0)))
    assertEquals(Job.REVIEW,run.next(revised).job)
  }
  @Test fun returningToAnAliasQueryKeepsTheActualRecipientAndRemark(){
    val run=ContactTransfer(ask.copy(detail="摄影组"),::sound)
    val none=box.copy(searchText=ask.recipient)
    run.next(box)
    run.assessed(none,ContactReasoning.Answer("search",value="qinghe"))
    assertEquals("qinghe",run.next(none).text)
    val list=box.copy(searchText="qinghe",contacts=listOf(sameSound))
    run.assessed(list,ContactReasoning.Answer("choices",listOf(0)))
    assertEquals(Job.REVIEW,run.next(list).job)
    assertTrue(run.select(0))
    assertEquals(Job.CONTACT,run.next(list).job)
    val chat=Page(8,title="清荷",editor="",backToList=true)
    run.assessed(chat,ContactReasoning.Answer("unknown"))
    assertEquals(Job.REVIEW,run.next(chat).job)
    assertTrue(run.reconsider(1,null))
    assertEquals(Job.RETURN,run.next(chat).job)
    assertEquals("qinghe",run.next(box).text)
    assertEquals("青禾",run.requestedName)
    assertEquals("摄影组",run.draft.detail)
    assertEquals(listOf("青禾","qinghe"),run.searchHistory.toList())
    assertFalse(run.sent)
  }
}
