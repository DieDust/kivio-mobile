package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TurnArchiveTest {
  private val owner="active"
  private fun pair(q:String,a:String)=JSONObject().put("prompt",q).put("text",a).put("calls",JSONArray())
  private fun history()=JSONArray().apply{
    repeat(60){i->put(pair("第 $i 次讨论，安排展览", "第 $i 份说明。"+"材料".repeat(150)))}
    put(pair("周日改到周六","最后的安排在周六。"))
  }

  @Test fun providerCatalogBindsCapacityToTheModelAndEndpoint(){
    val catalog=parseCatalog("""{"data":[{"id":"small","context_length":32768},{"id":"large","context_window":1000000},{"id":"other","max_tokens":4096},{"id":"invalid","context_window":-1}]}""")
    assertEquals(mapOf("small" to 32768,"large" to 1000000),catalog.windows)
    val vault=JSONObject().put("profiles",JSONObject()).put("active",OFFLINE)
    val config=ServiceConfig("provider","https://provider.test/v1","key",listOf("small","large"),catalog)
    val group=updateModels(vault,null,config)
    fun sizes()=serviceGroup(vault.getJSONObject("profiles"),group).associate{
      it.getString("model") to DialogueArchive.tokens(it)
    }
    assertEquals(catalog.windows,sizes())
    updateModels(vault,group,config.copy(catalog=null))
    assertEquals(catalog.windows,sizes())
    updateModels(vault,group,config.copy(catalog=null,url="https://another.test/v1"))
    assertEquals(setOf(DialogueArchive.DEFAULT_WINDOW),sizes().values.toSet())
  }

  @Test fun sameHistoryUsesTheDeclaredWindowAndRetainsTheLastCorrection(){
    val english=DialogueArchive(listOf(DialogueArchive.Entry("q","a".repeat(14500))))
    assertEquals(14500,english.forModel(8192,"").getJSONObject(0).getString("text").length)
    assertEquals(6144,DialogueArchive.budget(4096))
    val history=history()
    fun projected(size:Int):JSONArray{
      val input=JSONObject().put("provider",JSONObject().put("id",owner).put("contextWindowTokens",size))
        .put("prompt","继续按最新时间排期")
      val prior=RecentDialogue.project(input,history,false)!!
      assertEquals(prior.read(owner).toString(),input.getJSONArray("imported").toString())
      return input.getJSONArray("imported")
    }
    val large=projected(1_000_000)
    assertEquals(61,large.length())
    assertEquals(history.getJSONObject(0).getString("text"),large.getJSONObject(0).getString("text"))
    val small=projected(8192)
    assertTrue(MemoryShelf.bytes(small.toString())<=DialogueArchive.budget(8192))
    assertTrue(small.length()<large.length())
    assertEquals("最后的安排在周六。",small.getJSONObject(small.length()-1).getString("text"))
    assertEquals(61,history.length())
  }

  @Test fun originalMiddleRemainsSearchableAfterCompactionWithRoleAndOwnerChecks(){
    val archive=history()
    archive.put(20,pair("雨天改去南厅","旧稿".repeat(12000)+"仅此原句：青石拱桥。"+"段落".repeat(12000)))
    val prior=RecentDialogue.captureSized(archive,owner,false,"找原文",8192)!!
    assertFalse("青石拱桥" in prior.read(owner).toString())
    val q="把你提到青石拱桥的原文找回来"
    assertTrue("仅此原句：青石拱桥。" in prior.search(owner,q,"青石拱桥","assistant",false)!!)
    assertNull(prior.search("other",q,"青石拱桥","assistant",false))
    assertNull(prior.search(owner,q,"青石拱桥","user",false))
    assertNull(prior.search(owner,q,"南厅","user",false))
    assertTrue("雨天改去南厅" in prior.search(owner,"我提过南厅吗","南厅","user",false)!!)
    val tool=GoalPlan.decode("""{"tool":"search_context","target":"assistant","value":"青石拱桥"}""")
    assertTrue(prior.permits(tool))
    assertTrue(runCatching{GoalPlan.decode("""{"steps":[{"tool":"search_context","value":"青石拱桥"},{"tool":"open","target":"地图"}]}""")}.isFailure)
  }

  @Test fun receiptsStayLocalAndOnlyOurLookupIsTransparent(){
    val receipt=pair("找原文","本地摘录").put("receipt",true).put("privateResult",true).put("contextLookupOwner",owner)
    val rows=JSONArray().put(pair("早期项目","公开说明")).put(receipt).put(pair("继续","新计划"))
    fun lookup(key:String)=RecentDialogue.capture(rows,owner)!!.search(owner,"找$key",key,"",false)
    assertNotNull(lookup("公开说明"))
    assertNull(lookup("本地摘录"))
    receipt.put("contextLookupOwner","other")
    assertNull(lookup("公开说明"))
    receipt.remove("contextLookupOwner")
    assertNull(lookup("公开说明"))
    assertNotNull(lookup("新计划"))
  }

  @Test fun smallerServerWindowUsesOnlyTheExistingRepairSlot(){
    val prior=RecentDialogue.capture(history(),owner)!!
    val sizes=mutableListOf<Int>()
    val plan=GoalPlan.decide(owner,owner,{false},{false},null,null,prior,"继续排期"){_,_,rows->
      assertTrue("最后的安排在周六" in rows.toString())
      sizes.add(MemoryShelf.bytes(rows.toString()))
      if(sizes.size==1)throw PlanFailure("context")
      """{"tool":"chat","replyTo":0}"""
    }
    assertEquals("chat",plan.steps.single().tool)
    assertEquals(2,sizes.size)
    assertTrue(sizes.last()<sizes.first())
    assertEquals(61,prior.read(owner)!!.length())
  }

  @Test fun cursorPagesDoNotSplitUnicodeOrLoseAnExactMultiple(){
    for(text in listOf("a".repeat(262143)+"🌍天气".repeat(250000),"b".repeat(524288))){
      val bytes=text.toByteArray()
      assertEquals(text,DialogueArchive.readPages{at,n->bytes.copyOfRange(at,minOf(at+n,bytes.size))})
    }
  }
}
