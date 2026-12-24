package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SkillTicketTest {
  private fun turn()=JSONObject().put("completed",true).put("recordId","answer")
    .put("text","计算器读数为 884").put("prompt","内部测试 34*26").put("procedure",JSONArray(listOf("calculate")))
  private fun book()=MobileSkills.empty().put("scope","scope")
  private fun ticket(item:JSONObject,skills:JSONObject=book())=
    SkillTicket.create(OverlayReply.fromTurn("chat",item,emptyMap()),item,skills,false)
  @Test fun completedWakeAndChatUseOneBookWithoutOldValues(){
    val item=turn()
    val first=ticket(item)!!
    assertFalse(first.saved)
    // A new row uses a random UUID. It can include "884" by coincidence.
    val reusable=JSONObject(first.row).apply{remove("id")}.toString()
    assertFalse(reusable.contains("884"))
    assertFalse(reusable.contains("34*26"))
    val edited=JSONObject(first.row).put("name","核算算式")
    val stored=MobileSkills.reconcile(first.apply(book(),edited,false),book()).put("scope","scope")
    val second=ticket(item,stored)!!
    assertTrue(second.saved)
    assertEquals("核算算式",JSONObject(second.row).getString("name"))
    assertEquals(edited.getString("id"),JSONObject(second.row).getString("id"))
    assertTrue(runCatching{first.apply(stored,edited,false)}.isFailure)
    assertTrue(runCatching{first.apply(book().put("scope","wrong"),edited,false)}.isFailure)
    assertTrue(runCatching{first.apply(book(),edited.put("id","mine-not-owner"),false)}.isFailure)
  }
  @Test fun failedEmptyAndRunningToolsCannotBeReused(){
    for(state in listOf("running","failed","empty")){
      val item=turn().put("activity",JSONArray().put(JSONObject().put("kind","search").put("state",state)))
      assertNull(ticket(item))
    }
    assertNull(ticket(turn().put("error","failure")))
    assertNull(ticket(turn().put("task","in-flight")))
    assertNull(ticket(turn().put("completed",false)))
    assertNull(ticket(turn().put("procedure",JSONArray().put("content"))))
  }
  @Test fun compoundReadingsKeepExactlyTheRequestedScope(){
    val steps=listOf(GoalStep("status",value="battery, storage"),GoalStep("status",value="battery"))
    assertEquals(listOf("battery","storage"),DeviceReadings.direct(steps))
    assertNull(DeviceReadings.direct(steps+GoalStep("search")))
    assertNull(DeviceReadings.direct(listOf(GoalStep("status"))))
    assertNull(DeviceReadings.fields("battery,other"))
    assertEquals(DeviceReadings.all,DeviceReadings.fields("all"))
    val recipe=MobileSkills.recipe(GoalPlan(steps))
    val saved=MobileSkills.template(recipe)!!
    assertEquals("电量与可用空间",saved.getString("name"))
    assertTrue(listOf("充电","内存","时间").none{it in saved.toString()})
    val extra=MobileSkills.template(listOf("charging","memory"))!!
    assertTrue(extra.getString("instructions").contains("充电"))
    assertTrue(extra.getString("instructions").contains("内存"))
  }
  @Test fun distinctPurposesAndSafeAliases(){
    val a=GoalPlan.decode("""{"steps":[{"tool":"search","target":"GitHub","value":"sample"}],"format":"release"}""")
    assertEquals(listOf("search",":release"),MobileSkills.recipe(a))
    assertNotEquals(MobileSkills.recipe(a),MobileSkills.recipe(a.copy(format="fact")))
    assertEquals(listOf("search"),MobileSkills.recipe(a.copy(format="private")))
    assertTrue(SkillRecipes.same("battery|storage","storage|battery"))
    assertFalse(SkillRecipes.same("files.inspect|files.recent","files.recent|files.inspect"))
    assertNull(SkillRecipes.make(listOf("search|open")))
    val list=book().put("remember",true).put("auto",true)
    val learned=MobileSkills.learn(MobileSkills.learn(list,listOf("storage","battery"))!!,listOf("battery","storage"))!!
    assertEquals(1,learned.getJSONArray("custom").length())
    val saved=learned.getJSONArray("custom").getJSONObject(0)
    assertEquals("电量与可用空间",saved.getString("name"))
    val selected=MobileSkills.Index(MobileSkills.menu(learned,saved.getString("id")),saved.getString("id"))
    assertFalse(selected.rows.toString().contains(saved.getString("id")))
    assertEquals(saved.getString("id"),selected.resolve("s0"))
    assertEquals("",selected.resolve("s1"))
    assertEquals("s0",selected.explicit)
    val extra=MobileSkills.learn(MobileSkills.learn(learned,listOf("search"),saved.getString("id"))!!,
       listOf("search"),saved.getString("id"))!!
    assertEquals(1,extra.getJSONArray("custom").length())
    assertTrue(extra.getJSONArray("patterns").getJSONObject(0).getBoolean("review"))
  }
  @Test fun mergingKeepsBothEntryPointsAndNeverEnablesADisabledTarget(){
    val old=MobileSkills.template(listOf("search"))!!.put("from","search").put("id","mine-old")
    val saved=book().put("custom",JSONArray().put(old)).put("disabled",JSONArray().put("mine-old"))
    val item=turn().put("procedure",JSONArray(listOf("search",":release")))
    val fresh=ticket(item,saved)!!
    val combined=JSONObject(old.toString()).put("instructions","保留所有专用要求")
    val after=MobileSkills.reconcile(fresh.apply(saved,combined,true),saved).put("scope","scope")
    assertEquals("mine-old",after.getJSONArray("disabled").getString(0))
    assertEquals(1,after.getJSONArray("custom").length())
    assertTrue(ticket(item,after)!!.saved)
    assertEquals("mine-old",SkillRecipes.equivalent(after,listOf("search"))!!.getString("id"))
    assertNull(MobileSkills.find(after,"mine-old"))
  }
}
