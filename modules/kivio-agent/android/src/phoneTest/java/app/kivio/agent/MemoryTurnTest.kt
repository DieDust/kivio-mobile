package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryTurnTest {
  private val phone=MemoryShelf.Entry("note-private","手机系统","手机系统是 Android 16",topic="设备")
  private val coffee=MemoryShelf.Entry("note-other","咖啡","我偏爱浅烘咖啡",topic="饮品")
  private val desktop=MemoryShelf.Entry("note-computer","Desktop OS","Desktop OS is Linux")
  private val bodyOnly=MemoryShelf.Entry("note-misc","演示资料","演示内容包括手机系统和咖啡")
  private val rows=listOf(phone,coffee,desktop,bodyOnly)
  private val read=GoalPlan.decode("""{"tool":"chat","value":"read_memory"}""")
  private val write=GoalPlan.decode("""{"steps":[{"tool":"chat","value":"update_memory"}]}""")
  private val regular=GoalPlan.decode("""{"tool":"chat"}""")
  private fun select(prompt:String,plan:GoalPlan,canLearn:Boolean=true,
                     current:()->Boolean={true},review:(String)->String={throw AssertionError("unexpected extra request")})=
    MemoryTurn.independent(prompt,plan,MemoryShelf.directory(prompt,rows),canLearn,current,review)

  @Test fun onlyStrongMatchesReachTheAnswerWithoutAnExtraRequest(){
    assertEquals(listOf(phone.body),select("我用的手机系统是什么？",regular).excerpts)
    assertEquals(listOf(desktop.body),select("What is my desktop OS?",regular).excerpts)
    assertTrue(select("What is my desktop OSversion?",regular).excerpts.isEmpty())
    assertTrue(select("我用什么系统？",regular).excerpts.isEmpty())
    assertEquals(listOf(phone.body),select("我用什么系统？",read).excerpts)
    assertEquals(listOf(coffee.body),select("之前的饮品记录呢？",read).excerpts)
    assertTrue(select("讲个故事",read).excerpts.isEmpty())
    assertTrue(select("翻译手机系统",regular.copy(steps=listOf(GoalStep("chat",value="ignore_memory")))).excerpts.isEmpty())
  }

  @Test fun aSeparatePlannerCannotSupplyPrivateIndicesOrWriteContent(){
    val plan=GoalPlan.decode("""{"tool":"chat","recall":[2,3],"remember":[["lang","en","手机系统",2]],"note":[["手机系统","我的手机系统",1]]}""")
    val result=select("我的手机系统",plan)
    assertTrue(result.hints.isEmpty() && result.edits.isEmpty())
    assertEquals(listOf(phone.body),result.excerpts)
    assertEquals(MemoryTurn(),select("我的手机系统",plan.copy(tail=GoalStep("timer",value="30"))))
    assertEquals(MemoryTurn(),select("我的手机系统",plan.copy(continues=true)))
    assertEquals(MemoryTurn(),select("我的手机系统",plan.copy(skill="manual")))
    assertEquals(MemoryTurn(),select("我的手机系统",plan.copy(steps=listOf(GoalStep("open","clock")))))
  }

  @Test fun explicitWriteUsesOneIsolatedRequestAndOnlyVerbatimProposals(){
    val goal="请记住，我的手机系统改成 Android 17"
    var count=0
    val result=select(goal,write){raw->
      count++
      val input=JSONObject(raw)
      assertEquals(setOf("goal","memory"),input.keys().asSequence().toSet())
      assertEquals(goal,input.getString("goal"))
      assertEquals(1,input.getJSONArray("memory").length())
      assertEquals("手机系统",input.getJSONArray("memory").getJSONArray(0).getString(1))
      for(privateText in listOf(phone.id,phone.body,coffee.title,bodyOnly.title))
        assertFalse(raw.contains(privateText))
      """{"note":[["手机系统","我的手机系统改成 Android 17",1,"设备"]]}"""
    }
    assertEquals(1,count)
    assertEquals(phone.id,result.edits.single().replaces)
    assertEquals("我的手机系统改成 Android 17",result.edits.single().body)
    assertTrue(result.excerpts.isEmpty())
    val styled=select("Please remember I prefer brief answers.",write){
      """{"remember":[["length","brief","I prefer brief answers",2],["code","first","brief answers",1]]}"""
    }
    assertEquals(listOf(Recall.Hint("length","brief",true)),styled.hints)
    val created=select("请记住，泡茶偏爱白瓷杯",write){raw->
      assertEquals(0,JSONObject(raw).getJSONArray("memory").length())
      """{"note":[["泡茶","泡茶偏爱白瓷杯",0,"饮品"]]}"""
    }
    assertEquals("泡茶",created.edits.single().title)
    assertNull(created.edits.single().replaces)
  }

  @Test fun refusalRevocationOrStaleScopeCannotTriggerOrCommitAProposal(){
    val goal="请记住，我的手机系统改成 Android 17"
    val rejected=listOf("别记住我的手机系统","This time only, use Android","请保存我的密码 abc","不要记录我的习惯",
      "不要保存我的偏好","别把我的习惯记下","请不要把这次选择保存下来")
    for(prompt in rejected)assertEquals(MemoryTurn(),select(prompt,write))
    assertTrue(MemoryPolicy.mayLearn("不要保存文件，记住我的偏好"))
    assertEquals(MemoryTurn(),select(goal,write,false))
    assertEquals(MemoryTurn(),select(goal,write,current={false}))
    assertEquals(MemoryTurn(),select(goal,read,current={false}))
    var live=true
    val late=select(goal,write,current={live}){
      live=false
      """{"note":[["手机系统","我的手机系统改成 Android 17",1]]}"""
    }
    assertEquals(MemoryTurn(),late)
  }

  @Test fun aReviewCannotTurnIntoAnActionOrSelectAnotherRow(){
    val goal="请记住，我的手机系统改成 Android 17"
    val edit=JSONArray().put(JSONArray(listOf("手机系统","我的手机系统改成 Android 17",1)))
    for(bad in listOf(
      """{"note":[["手机系统","我的手机系统改成 Android 17",2]]}""",
      """{"note":[["手机系统","我的手机系统改成 Android 18",1]]}""",
      JSONObject().put("note",edit).put("tool","open").toString(),
      JSONObject().put("note",edit).put("recall",JSONArray().put(1)).toString(),
      JSONObject().put("note",edit).toString()+"{}",
      "ok",""
    ))assertEquals(MemoryTurn(),select(goal,write){bad})
  }
}
