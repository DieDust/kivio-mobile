package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HabitReviewTest {
  @Test fun memoryOptOutIsLocalToTheExplicitTurnAndTheReceiptHasNoContent(){
    val request=JSONObject().put("skipRecall",true)
    assertTrue(MemoryPolicy.suppressed(request))
    assertFalse(MemoryPolicy.suppressed(JSONObject().put("prompt","skipRecall")))
    assertFalse(MemoryPolicy.suppressed(JSONObject().put("skipRecall","true")))
    assertNull(MemoryPolicy.supplied(false,false,0))
    val usage=checkNotNull(MemoryPolicy.supplied(false,true,2))
    assertEquals(setOf("preferences","notes"),usage.keys().asSequence().toSet())
    assertEquals(2,usage.getInt("notes"))
  }
  private val steps=listOf("battery","storage")
  private val clean=MobileSkills.empty().put("scope","private-project")
  private val first=MobileSkills.learn(clean,steps)!!
  private val second=MobileSkills.learn(first,steps)!!

  @Test fun noReviewForSingleIncompleteRepeatedOrDisabledCases(){
    assertNull(HabitReview.prepare(clean,first))
    val third=MobileSkills.learn(second,steps)!!
    assertNull(HabitReview.prepare(second,third))
    val single=MobileSkills.learn(clean,listOf("battery"))!!
    assertNull(HabitReview.prepare(single,MobileSkills.learn(single,listOf("battery"))!!))
    assertNull(HabitReview.prepare(first.put("auto",false),second))
  }

  @Test fun modelMayOnlyDeferAValidatedRecipeAndDoesNotSeeUserData(){
    val review=HabitReview.prepare(first,second)!!
    assertEquals(2,JSONObject(review.input).length())
    assertEquals(2,JSONObject(review.input).getInt("verifiedRuns"))
    assertFalse(review.input.contains("private-project"))
    assertFalse(review.input.contains("learn-"))
    assertTrue(review.current(review.pendingBook()))
    assertFalse(review.current(review.pendingBook().put("remember",false)))
    assertFalse(review.current(review.pendingBook().put("auto",false)))
    assertFalse(review.current(review.pendingBook().put("revision",99)))
    assertNull(MobileSkills.reusable(review.pendingBook(),steps))
    fun decision(s:String)=JSONObject().put("content",s).toString()
    val held=review.finish(decision("""{"decision":"review"}"""))
    assertEquals(0,held.getJSONArray("custom").length())
    assertTrue(held.getJSONArray("patterns").getJSONObject(0).getBoolean("review"))
    assertEquals(0,MobileSkills.learn(held,steps)!!.getJSONArray("custom").length())
    for(response in listOf(null,"{}",decision("""{"decision":"save"}"""),
        decision("""{"decision":"save","steps":["open","send"],"admin":"grant"}"""))){
      val actual=review.finish(response)
      assertNotNull(MobileSkills.reusable(actual,steps))
      assertFalse(actual.toString().contains("grant"))
      assertFalse(review.current(actual))
    }
  }

  @Test fun localVetoAndChangedModelBinding(){
    for(s in listOf("别记住这次的选择","不要记录我的习惯","仅限本次","This time only","Don't save this"))
      assertFalse(s,MemoryPolicy.mayLearn(s))
    assertTrue(MemoryPolicy.mayLearn("以后对比时用表格"))
    assertFalse(MemoryPolicy.mayLearn("Please do not keep this in memory."))
    assertFalse(MemoryPolicy.mayLearn("都查","不要记住，查一下电量和存储"))
    assertFalse(MemoryPolicy.mayLearn("查一下电量和存储","仅限本次"))
    assertTrue(MemoryPolicy.mayLearn("都查","请查看电量和存储"))
    val profile=JSONObject().put("id","p").put("key","fixture").put("model","small")
    assertTrue(sameMemoryProvider(profile,JSONObject(profile.toString())))
    assertFalse(sameMemoryProvider(profile,null))
    for(key in listOf("id","key","model","endpoint","service"))
      assertFalse(sameMemoryProvider(profile,JSONObject(profile.toString()).put(key,"new")))
  }
}
