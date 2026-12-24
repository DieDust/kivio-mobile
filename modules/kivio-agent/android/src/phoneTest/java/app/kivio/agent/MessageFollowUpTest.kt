package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MessageFollowUpTest {
  private fun turn(input:String,text:String)=JSONObject().put("prompt",input).put("text",text).put("calls",JSONArray())

  @Test fun thirdTurnCanChooseTheAppWithoutAuthorizingProposedText(){
    val original=turn("给林冬发一条消息，表达感谢","想怎么说？")
    val first=MessageFollowUp.remember(original,"same","bot",100L,null,"")!!
    val second=turn("你拟吧，谢谢他和我做朋友","谢谢你做我的朋友！")
    val previous=MessageFollowUp.remember(second,"same","bot",160L,first.user,"")!!
    assertTrue(previous.user.current(second,"same","bot","same",200L))
    assertFalse(previous.user.current(second,"same","bot","same",160L+SetupTicket.TTL))
    assertFalse(previous.user.current(second,"same","other","same",200L))
    assertNull(previous.context("different"))
    val data=previous.context("same")!!
    assertEquals(original.getString("prompt"),data.getString("request"))
    assertEquals(second.getString("text"),data.getString("candidateText"))
    assertFalse(previous.user.words.contains(second.getString("text")))
    val proposal=GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"林冬","value":"谢谢你做我的朋友！","composed":true,"continues":true}""")
    assertTrue(previous.matches(proposal))
    assertFalse(previous.matches(proposal.copy(continues=false)))
    assertFalse(previous.matches(GoalPlan(listOf(GoalStep("approve_message")),continues=true)))
    val draft=MessageRequest.decode(proposal)!!
    assertTrue(draft.check!!.edited)
    val reply="你用QQ给他发呀"
    val bound=MessageBinding.resolve(draft,reply,previous.user.words,continued=true)
    assertTrue(bound.review)
    assertEquals("林冬",bound.draft?.recipient)
    assertNull(MessageBinding.resolve(draft.copy(recipient="别人"),reply,previous.user.words,continued=true).draft)
  }

  @Test fun explicitChatAndTaskTranscriptsAreNotTransferable(){
    for(key in listOf("privateResult","device","action","draft","error","completed","chatOnly","task")){
      val row=turn("只起草","这是一份草稿").put(key,true)
      assertNull(MessageFollowUp.remember(row,"same","bot",100L,null,""))
    }
    assertNull(MessageFollowUp.remember(turn("a","b").put("calls",JSONArray().put("phone_status")),"same","",0L,null,""))
    assertThrows(IllegalArgumentException::class.java){
      GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"Alex","value":"hello","composed":"false"}""")
    }
  }
}
