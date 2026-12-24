package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic contacts and observations. No provider, app or send transport. */
class ContactAnswerTest {
  private val oldName="风和"
  private val newName="枫禾"
  @Test fun aPointingAnswerIsNotASearchTerm(){
    for(word in listOf("上面第二个","最后一位","这个","the second one","that row")){
      assertNull(ContactAnswer.name(word))
      assertNull(ContactAnswer.request(word))
    }
    assertEquals("第二个",ContactAnswer.name("「第二个」"))
  }
  private val draft=MessageRequest(oldName,"备注叫边界，明早见",surface="visible",dictated=true,
    channel=MessageChannel.QQ,check=MessageCheck(),detail="旧分组",fromMemory=true)
  private val box=Page(2,searchText="",field=Source("field"))
  private fun results(name:String)=box.copy(searchText=name,contacts=listOf(Contact(name,"测试组",32,Source(name))))
  private fun ContactTransfer.settle(page:Page):Command{
    repeat(24){val next=next(page);if(next.job!=Job.WAIT)return next}
    error("unbounded wait")
  }
  private fun review(surface:String)=ContactTransfer(draft.copy(surface=surface)){it}.also{
    assertEquals(Command(Job.QUERY,text=oldName),it.next(box))
    assertEquals(Job.REVIEW,it.settle(results(oldName)).job)
    it.previous={0}
  }

  @Test fun onlyTheSavedNameReachesTheSearchCommandOnBothDisplays(){
    for(surface in listOf("visible","background"))for(words in listOf("备注叫枫禾","他的备注名是「枫禾」。","她叫 枫禾","昵称：枫禾","枫禾")){
      val run=review(surface)
      val input=ReviewInput(1,true)
      input.edit("备注叫枫") // partial dictation
      input.edit(words)
      val (index,reply)=input.answer()!!
      assertEquals(ReviewSpec.SUPPLEMENT,index)
      assertTrue(words,run.correct(reply!!))
      assertFalse(run.select(0))
      val command=run.next(results(oldName))
      // ContactWindow.enact uses command.text as ACTION_SET_TEXT's value.
      assertEquals(words,Command(Job.QUERY,text=newName),command)
      assertEquals(newName,run.draft.recipient)
      assertEquals(draft.content,run.draft.content)
      assertEquals(draft.channel,run.draft.channel)
      assertEquals(surface,run.draft.surface)
      assertEquals("",run.draft.detail)
      assertFalse(run.draft.fromMemory)
      assertTrue(run.updatedByUser)
      assertNull(run.previous)
      assertEquals(listOf(newName),run.searchHistory.toList())
      assertEquals(Job.WAIT,run.next(results(oldName).copy(searchText=newName)).job)
      assertEquals(Job.REVIEW,run.settle(results(newName)).job)
      assertEquals(newName,run.candidates.single().name)
      assertNull(run.selectedRow)
      assertFalse(run.sent)
    }
  }

  @Test fun quotedLiteralNamesAndNamesAcrossLanguagesAreNotReinterpreted(){
    for((input,name) in listOf("「备注叫星河」" to "备注叫星河","备注是“昵称叫禾”" to "昵称叫禾",
        "Her saved name is River  Moon." to "River  Moon","I saved them as 'April Sky'" to "April Sky",
        "A. Moon" to "A. Moon","佐藤 りん" to "佐藤 りん","Chloé D’Arcy" to "Chloé D’Arcy",
        "摄影组的枫禾" to "摄影组的枫禾","备注本" to "备注本","小叫花" to "小叫花")){
      assertEquals(input,name,ContactAnswer.name(input))
    }
  }

  @Test fun unclearOrUnsafeRepliesKeepTheOriginalCardAndDoNotChooseARow(){
    val run=review("background")
    for(text in listOf("备注叫","备注名是枫禾还是枫荷","枫禾或者枫荷","昵称：‘枫禾’和‘枫荷’","River or Brook",
        "取消","备注叫「枫禾","备注叫枫禾，发给他","枫\n禾","枫".repeat(49))){
      assertFalse(text,run.correct(text))
      assertTrue(run.reviewing)
      assertEquals(draft.recipient,run.requestedName)
      assertEquals(Job.REVIEW,run.next(results(oldName)).job)
      assertFalse(run.sent)
    }
    assertTrue(run.correct("备注叫枫禾"))
    assertEquals(Job.STOP,run.next(results(oldName).copy(searchText="用户自己填过")).job)
  }

  @Test fun structuredReplyMayOnlyExtractOneLiteralSubstringOfTheSubmittedCorrection(){
    val words="哦，我刚说的是备注里叫枫禾的那个同事。"
    val input=JSONObject(checkNotNull(ContactAnswer.request(words)))
    assertEquals(1,input.length())
    assertEquals(words,input.getString("reply"))
    assertNull(ContactAnswer.request("备注叫枫禾"))
    assertNull(ContactAnswer.request("枫禾还是枫荷"))
    assertEquals(newName,ContactAnswer.extract(words,"""{"name":"枫禾"}"""))
    for(raw in listOf("""{"name":"风和"}""","""{"name":"fenghe"}""","""{"name":"枫禾","send":true}""",
        """{"name":"枫禾"}{}""","""{"name":""}""","""{"name":1}""","unavailable")){
      assertNull(raw,ContactAnswer.extract(words,raw))
    }
  }
  @Test fun conversationalCorrectionsUseThePlannerInsteadOfTypingTheSentence(){
    for((words,name) in listOf("他的备注叫枫禾啊" to "枫禾","不是风和，是枫禾" to "枫禾",
        "他在我这里存的是枫禾" to "枫禾","his name is actually River" to "River",
        "Se llama Río Luna" to "Río Luna","この人の名前は小森です" to "小森")){
      assertNull(words,ContactAnswer.name(words))
      assertEquals(words,JSONObject(checkNotNull(ContactAnswer.request(words))).getString("reply"))
      val parsed=ContactAnswer.extract(words,JSONObject().put("name",name).toString())
      assertEquals(words,name,parsed)
      val run=review("visible")
      assertTrue(run.correct("「$parsed」"))
      assertEquals(Command(Job.QUERY,text=name),run.next(results(oldName)))
      assertFalse(run.sent)
    }
    assertNull(ContactAnswer.extract("不是风和，是枫禾","""{"name":"风和"}"""))
    assertNull(ContactAnswer.extract("his name is actually River","""{"name":"Riv"}"""))
    assertNull(ContactAnswer.extract("他的备注叫枫禾啊","""{"name":"他的备注叫枫禾"}"""))
    assertNull(ContactAnswer.name("枫禾或枫荷"))
    assertNull(ContactAnswer.name("枫禾和枫荷"))
  }

  @Test fun firstTurnAndClarificationRespectBodyQuotesAndExplicitReview(){
    val proposed=draft.copy(recipient="备注叫枫禾",detail="旧分组")
    val message="用QQ给备注叫枫禾发「"+draft.content+"」"
    val initial=MessageBinding.resolve(proposed,message,speech=SpeechEvidence(true))
    val bound=checkNotNull(initial.draft)
    assertEquals(newName,bound.recipient)
    assertEquals(draft.content,bound.content)
    assertTrue(bound.dictated)
    assertFalse(bound.fromMemory)
    assertTrue(initial.review)
    assertEquals(Command(Job.QUERY,text=newName),ContactTransfer(bound){it}.next(box))
    val next=MessageBinding.resolve(proposed,"备注叫枫禾","用QQ发「"+draft.content+"」",continued=true)
    assertEquals(newName,next.draft?.recipient)
    assertEquals(draft.content,next.draft?.content)
    assertTrue(next.review)
    val stale=MessageBinding.resolve(draft,"备注叫枫禾","用QQ给风和发「"+draft.content+"」",continued=true)
    assertEquals(newName,stale.draft?.recipient)
    assertFalse(stale.draft!!.fromMemory)
    assertTrue(stale.review)
    val nickname=MessageBinding.resolve(proposed,"用QQ给「备注叫枫禾」发「"+draft.content+"」")
    assertEquals(proposed.recipient,nickname.draft?.recipient)
    assertNull(MessageBinding.resolve(proposed.copy(recipient="备注叫边界"),message).draft)
  }

  @Test fun initialLookupRetainsLocateOnlyAndLeavesFilesAndSavedPlansAlone(){
    val raw=GoalPlan(listOf(GoalStep("phone","QQ","inspect","只找人",lookup=LookupTarget("contact","备注叫枫禾",true))))
    val updated=ContactAnswer.lookups(raw,"在QQ找备注叫枫禾",false)
    assertEquals(LookupTarget("contact",newName,true),updated.steps.single().lookup)
    assertEquals(raw.steps,GoalPlan.decode(raw.encode()).steps)
    val file=raw.copy(steps=listOf(raw.steps.single().copy(lookup=LookupTarget("file","备注叫枫禾",true))))
    assertSame(file,ContactAnswer.lookups(file,"查文件备注叫枫禾",false))
  }
}
