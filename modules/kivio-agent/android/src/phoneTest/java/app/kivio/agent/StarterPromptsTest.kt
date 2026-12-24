package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StarterPromptsTest{
  private val scope="""["profile-A","person-B",""]"""
  private fun input()=JSONObject().put("lang","zh").put("memoryScope",scope)
    .put("generation",14).put("topics",JSONArray(listOf("search","clock","compare")))
  private val hidden="do not pass internal text"
  private fun memory()=JSONObject()
    .put("notes",JSONArray().put(JSONObject().put("topic","数据分析").put("body",hidden))
      .put(JSONObject().put("topic","联系 "+hidden).put("title",hidden)))
    .put("items",JSONArray().put(JSONObject().put("key","steps").put("value","list").put("explicit",true))
      .put(JSONObject().put("key","compare").put("value","table").put("explicit",false))
      .put(JSONObject().put("key","tone").put("value",hidden).put("explicit",true)))

  @Test fun categoriesCannotCarryPrivateContentOrCrossConversations(){
    val raw=checkNotNull(StarterPrompts.input(input().toString(),scope,14,memory()))
    for(value in listOf(hidden,"profile-A","person-B","body","title","generation","memoryScope","table","tone"))
      assertFalse(raw.contains(value))
    val obj=JSONObject(raw)
    assertEquals(3,obj.length())
    assertEquals("zh",obj.getString("lang"))
    assertEquals("""["search","clock","compare","chart"]""",obj.getJSONArray("topics").toString())
    assertEquals("""{"steps":"list"}""",obj.getJSONObject("preferences").toString())
    assertNull(StarterPrompts.input(input().toString(),"other",14,memory()))
    assertNull(StarterPrompts.input(input().toString(),scope,15,memory()))
    for(item in listOf(input().put("extra","code"),input().put("generation",14.2),input().put("lang","zh\nembed"),
      input().put("topics",JSONArray(listOf("clock","clock"))),input().put("topics",JSONArray(listOf("search",hidden)))))
      assertNull(StarterPrompts.input(item.toString(),scope,14,memory()))
  }
  @Test fun noContextDoesNotSpendAModelCall(){
    val raw=input().put("topics",JSONArray()).toString()
    assertNull(StarterPrompts.input(raw,scope,14,JSONObject()))
    assertNotNull(StarterPrompts.input(raw,scope,14,memory()))
  }
  @Test fun automaticAllowanceSurvivesRecreationAndManualTapsCannotChangeIt(){
    var saved=0L
    val start=1_000_000L
    var now=start
    fun restart()=StarterBudget({saved},{saved=it;true},{now})
    assertFalse(restart().claim(enabled=false,manual=false))
    assertFalse(restart().claim(enabled=false,manual=true))
    assertEquals(0L,saved)
    assertTrue(restart().claim(enabled=true,manual=false))
    now+=599_999L
    assertFalse(restart().claim(enabled=true,manual=false))
    assertTrue(restart().claim(enabled=true,manual=true))
    assertEquals(start,saved)
    now++
    assertTrue(restart().claim(enabled=true,manual=false))
    assertEquals(now,saved)
    now=start
    assertFalse(restart().claim(enabled=true,manual=false))
    assertEquals(start,saved)
    assertFalse(StarterBudget({0L},{false},{now}).claim(enabled=true,manual=false))
  }
  @Test fun phoneProjectUsesOnlyTheCurrentCategoryListAndNeverForwardsItsGuard(){
    val local="""["profile-A","","project-B"]"""
    fun raw()=input().put("memoryScope",local).put("kind","project")
    fun parse(data:JSONObject)=StarterPrompts.projectInput(data.toString(),local,14)
    val payload=checkNotNull(parse(raw()))
    assertFalse(payload.contains("project-B"))
    assertFalse(payload.contains("profile-A"))
    val doc=JSONObject(payload)
    assertEquals(setOf("lang","kind","project","recent","todo"),doc.keys().asSequence().toSet())
    assertEquals("本机项目",doc.getString("project"))
    assertEquals("""[["search",""],["clock",""],["compare",""]]""",doc.getJSONArray("recent").toString())
    assertEquals(0,doc.getJSONArray("todo").length())
    assertEquals("Local project",JSONObject(checkNotNull(parse(raw().put("lang","en").put("kind","set")))).getString("project"))
    for(data in listOf(raw().put("generation",15),raw().put("memoryScope",scope),raw().put("kind","other"),
        raw().put("title",hidden),raw().put("topics",JSONArray().put(hidden)),raw().put("topics",JSONArray()),
        raw().put("topics",JSONArray(listOf("plan","chart","files","read")))))assertNull(parse(data))
  }
  private fun actions(last:String="核对这张表里的总数是否正确")=JSONObject()
    .put("actions",JSONArray(listOf("查一下手机浏览器的新版本","帮我整理今天的计划",last)))
  @Test fun acceptOnlyThreeDistinctEditablePromptsInTheSelectedLanguage(){
    assertNotNull(StarterPrompts.read(actions().toString(),"zh"))
    assertNotNull(StarterPrompts.read("\u0060\u0060\u0060json\n"+actions()+"\n\u0060\u0060\u0060","zh"))
    assertNull(StarterPrompts.read(actions().toString(),"en"))
    val en="""{"actions":["Find the newest public releases","Compare prices in a short table","Review my plan for Friday"]}"""
    assertNotNull(StarterPrompts.read(en,"en"))
    assertNull(StarterPrompts.read(en,"zh"))
    assertNull(StarterPrompts.read(actions().put("tool","send").toString(),"zh"))
    assertNull(StarterPrompts.read(actions().toString()+actions(),"zh"))
    for(item in listOf("帮我整理今天的计划！","http://malicious.test/网页","/手机执行命令","输入验证码 1234",
      "翻译这句话\u202E","查看 <执行>","一二三","参数".repeat(60),"查看电话 123456789","Hi there"))
      assertNull(item,StarterPrompts.read(actions(item).toString(),"zh"))
  }
}
