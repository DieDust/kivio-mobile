package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WakePreferenceTest {
  private val help=checkNotNull(AskChoices.preferences("如何呈现？",listOf("概览","表格"),false))
  private val ask="比较两种方法"
  private fun turn()=JSONObject().put("recordId","r").put("prompt",ask).put("text",help.title)
    .put("receipt",true).put("completed",false).put("calls",JSONArray())
  private fun owner(last:JSONObject,message:MessageRequest?=null,limit:TaskHelp.Limit?=null)=
    TurnQuestion(last,"main","bot","main",10L,ask,help.title,message,"planner",limit=limit)
  private fun choice(last:JSONObject=turn())=checkNotNull(WakePreference.create("chat","scope",last,help,owner(last)))
  private fun card(choice:WakePreference,chat:String="chat",contact:Boolean=false,offer:Boolean=false,
                   message:Boolean=false,other:TaskHelp=help)=
    ReviewSpec("token",chat,other.title,"",other.choices,contact=contact,offer=offer,
      messageApp=if(message)MessageChannel.QQ else null,help=other,preference=choice,
      valid={true}){_,_->error("showing a preference must not answer it")}

  @Test fun freshWakeDoesNotResumeAnAnswerPreferenceEvenIfTheCardWasPostedLate(){
    for(late in listOf(false,true)){
      val state=WakeConversation()
      val target=WakeConversation.Target("chat","bot","main")
      val prior=state.show("bot",target,true)
      val choice=choice()
      val live=if(late)null else card(choice).also{
        assertTrue(it.visibleOn(3))
        it.input.edit("一段文字")
      }
      state.release(prior)
      assertTrue(choice.leaveInChat("chat",explicitReview=false,busy=false))
      val review=live?:card(choice)
      assertFalse(review.visibleOn(3))
      assertFalse(review.visibleOn(1))
      assertTrue(review.visibleOn(2))
      assertEquals(if(late)"" else "一段文字",review.input.draft)
      val opened=state.show("",target,!review.inChatOnly)
      assertFalse(opened.resumed)
      assertEquals("",opened.bot)
      assertEquals(WakeConversation.Route.NEW,state.route(opened,target,"",!review.inChatOnly))
      assertFalse(choice.leaveInChat("chat",false,false))
      state.release(opened)
      assertTrue(review.visibleOn(2))
    }
  }

  @Test fun explicitReviewLiveWorkOrAnotherConversationCannotMoveTheCard(){
    val choice=choice()
    for((id,explicit,busy) in listOf(Triple("chat",true,false),Triple("chat",false,true),Triple("other",false,false))){
      assertFalse(choice.leaveInChat(id,explicit,busy))
      assertTrue(card(choice).visibleOn(3))
      assertNull(choice.resume("chat","scope",turn(),"main","bot","planner",11L))
    }
  }

  @Test fun reloadedAnswerRebindsOnlyTheSameTextAndUsesTheOriginalModelAndExpiry(){
    val first=turn()
    val item=choice(first)
    item.leaveInChat("chat",false,false)
    val last=JSONObject(first.toString())
    first.put("prompt","other").put("task","later")
    val now=10L+SetupTicket.TTL-1
    val restored=checkNotNull(item.resume("chat","scope",last,"main","bot","planner",now))
    assertFalse(restored.current(first,"main","bot","planner",now))
    assertTrue(restored.current(last,"main","bot","planner",now))
    assertFalse(restored.current(last,"main","bot","planner",now+1))
    assertNull(restored.context("planner"))
    assertEquals(ask,restored.context("main")!!.getString("request"))
    val reply=GoalPlan(listOf(GoalStep("chat")),continues=true)
    val action=GoalPlan(listOf(GoalStep("phone","QQ")),continues=true)
    assertTrue(restored.limit!!.answerOnly)
    for(words in listOf(null,"帮我打开 QQ")){
      val picked=checkNotNull(help.pick(restored,words))
      val value=checkNotNull(help.supplement(1,words))
      assertTrue(picked.accepts(reply,value){error("no app lookup")})
      assertFalse(picked.accepts(action,value){error("no app lookup")})
      assertTrue(restored.answerPrompt("main",reply,value,true).startsWith(ask))
    }
    assertNull(item.resume("chat","scope",last,"main","bot","planner",now+1))
  }

  @Test fun modifiedTailProfileActorProjectOrPolicyCannotResume(){
    val saved=choice()
    saved.leaveInChat("chat",false,false)
    fun resume(id:String="chat",scope:String="scope",last:JSONObject=turn(),profile:String="main",
               bot:String="bot",selector:String="planner",at:Long=11L)=
      saved.resume(id,scope,last,profile,bot,selector,at)
    assertNull(resume(id="other"))
    assertNull(resume(scope="different policy or project"))
    assertNull(resume(profile="other"))
    assertNull(resume(bot="other"))
    assertNull(resume(selector="main"))
    assertNull(resume(at=9L))
    for(key in listOf("recordId","text","prompt","action","draft","device","task","error","privateResult",
      "webResult","file","receipt","completed","batch","originalPrompt","calls")){
      assertNull(key,resume(last=turn().put(key,"different")))
    }
    assertNull(resume(last=turn().put("calls",JSONArray().put("search"))))
    assertNotNull(resume())
  }

  @Test fun laterPreferenceKeepsOnlyTheOriginalRequestAndAlreadyGivenAnswers(){
    val last=turn().put("prompt","各举一个例子")
    val prior=owner(turn())
    val follow=checkNotNull(prior.further(last,"main",20L,last.getString("prompt"),help.title,TaskHelp.Limit()))
    val preference=checkNotNull(WakePreference.create("chat","scope",last,help,follow))
    val active=card(preference)
    assertTrue(active.answerPreference)
    assertFalse(active.inChatOnly)
    preference.leaveInChat("chat",false,false)
    val rebound=checkNotNull(preference.resume("chat","scope",JSONObject(last.toString()),"main","bot","planner",21L))
    assertEquals(ask+"\n各举一个例子",rebound.words)
    val prompt=checkNotNull(rebound.context("main"))
    assertEquals(setOf("request","answers","question"),prompt.keys().asSequence().toSet())
    assertEquals("各举一个例子",prompt.getJSONArray("answers").getString(0))
    assertTrue(rebound.limit!!.answerOnly)
  }

  @Test fun actionAndUnclassifiedQuestionsNeverBecomeWakePreferences(){
    val last=turn()
    fun create(task:TaskHelp=help,question:TurnQuestion=owner(last),record:JSONObject=last)=
      WakePreference.create("chat","scope",record,task,question)
    assertNull(create(TaskHelp(help.title)))
    assertNull(create(TaskHelp(help.title,retry=true)))
    assertNull(create(TaskHelp.appChoice(help.title,listOf("QQ","微信"),false)))
    assertNull(create(question=owner(last,MessageRequest("小本","明天见",channel=MessageChannel.QQ))))
    assertNull(create(question=owner(last,limit=TaskHelp.Limit("QQ"))))
    assertNull(create(record=turn().put("action",JSONObject())))
    assertNull(create(record=turn().put("task","receipt")))
    val preference=choice()
    preference.leaveInChat("chat",false,false)
    for(review in listOf(card(preference,"other"),card(preference,contact=true),card(preference,offer=true),
      card(preference,message=true),card(preference,other=TaskHelp(help.title)))){
      assertFalse(review.answerPreference)
      assertFalse(review.inChatOnly)
      assertTrue(review.visibleOn(3))
    }
  }
}
