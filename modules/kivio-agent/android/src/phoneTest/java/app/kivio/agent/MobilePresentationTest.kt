package app.kivio.agent

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class MobilePresentationTest {
  @Test fun assistantAndChatCountTheSameObjectives(){
    val turn=org.json.JSONObject("""{"text":"42","checklist":[{"app":"Clock","goal":"秒表","state":"done"},{"app":"Files","state":"pending"}],"activity":[{"kind":"open"},{"kind":"tap"},{"kind":"inspect"}]}""")
    assertTrue(OverlayReply.fromTurn("chat",turn,emptyMap()).checklist.isEmpty())
    turn.put("reported",true).put("completed",false)
    val reply=OverlayReply.fromTurn("chat",turn,emptyMap())
    assertEquals(3,reply.receipts.size)
    assertEquals(1,reply.checkedCount)
    assertEquals(listOf("Clock","Files"),reply.checklist.map{it.app})
    assertEquals("秒表",reply.checklist.first().goal)
    assertFalse(reply.checklist.last().done)
    turn.getJSONArray("checklist").put(org.json.JSONObject().put("state","done"))
    assertTrue(OverlayReply.fromTurn("chat",turn,emptyMap()).checklist.isEmpty())
  }
  @Test fun overlayUsesSelectedLanguageWithoutTranslatingUserContent(){
    val turn=org.json.JSONObject("""{"text":"保留原文","activity":[{"kind":"click","state":"sent","target":"计算器"},{"kind":"click","state":"sent","target":"计算器"}]}""")
    val en=OverlayReply.fromTurn("chat",turn,emptyMap(),english=true)
    assertEquals("保留原文",en.raw)
    val item=en.receipts.single()
    assertEquals(2,item.count)
    assertEquals("计算器",item.target)
    assertEquals("Tap control",item.title)
    // Dispatch only means the system received the request. The subsequent
    // observation has a separate, stronger status in both languages.
    assertEquals("Sent to system",item.status)
    assertEquals("已交给系统",OverlayReply.entries(turn).single().status)
    val observed=org.json.JSONObject("""{"activity":[{"kind":"click","state":"done","target":"计算器"}]}""")
    assertEquals("Verified",OverlayReply.entries(observed,english=true).single().status)
    assertEquals("已核实",OverlayReply.entries(observed).single().status)
    assertEquals("点按控件",OverlayReply.entries(turn).single().title)
    assertEquals("Verified",OverlayReply.entries(org.json.JSONObject("""{"calls":["phone_status"]}"""),english=true).single().status)
  }
  private val list="""{"type":"checklist","title":"出门","items":[{"label":"钥匙"},{"label":"牛奶","detail":"2 盒"}]}"""
  private fun block(data:String)="说明\n\n```kivio\n$data\n```"

  @Test fun chartLabelsPreserveSignCurrencyPrecisionAndUnits(){
    val series="""{"type":"line","title":"净额","unit":"¥","items":[["甲",10000000.01],["乙",10000000.02],["丙",-5]]}"""
    val view=MobilePresentation.present(block(series))
    val card=requireNotNull(view.chart)
    assertEquals("¥10000000.02",card.label(1))
    assertEquals("+¥0.01",card.format(card.difference(1)))
    assertEquals("-¥5",card.label(2))
    assertEquals("—",card.format(card.difference(0)))
    assertEquals("12.5%",card.format("12.5","%"))
    assertTrue(view.plain(emptySet()).contains("丙  -¥5"))
  }

  @Test fun voicePanelReadsChartAndChecklistWithoutMarkup(){
    val data="""{"type":"line","title":"净值","items":[{"label":"一月","value":-3.5},{"label":"二月","value":0}],"unit":"元"}"""
    assertEquals("说明\n\n净值\n一月  -3.5元\n二月  0元",MobilePresentation.plain(block(data)))
    assertEquals("说明\n\n出门\n☑ 钥匙\n☐ 牛奶  2 盒\n\n未获取 · 附件",
      MobilePresentation.plain(block(list)+"\n\n未获取 · 附件",JSONArray("[0]")))
  }
  @Test fun compactCardsStreamAndKeepSelectionsBoundToTheExactPayload(){
    val series="""{"type":"line","view":"table","title":"销量","items":[["三月",6],["四月",9]]}"""
    val stream=block(series)
    assertEquals("说明",MobilePresentation.live(stream.dropLast(5)).body)
    val completed=MobilePresentation.live(stream+"\n\n结论")
    assertTrue(completed.chart!!.table)
    assertEquals("结论",completed.suffix)
    assertEquals(9.0,completed.chart!!.number(1),0.0)
    val a=OverlayReply("说明",visual=completed.chart,stream="a",selected=OverlayReply.stateFor(completed.chart))
    val state=a.selected.copy(index=0,table=false)
    assertEquals(state,a.copy(after="结论").continuing(a,state))
    assertNull(a.copy(stream="b").continuing(a,state))
    assertNull(a.copy(visual=completed.chart!!.copy(title="另一组")).continuing(a,state))
    assertNull(a.copy(stream="").continuing(a,state))
    val compact=block("""{"type":"checklist","title":"清单","items":[["牛奶","两盒"],["苹果"]]}""")
    assertTrue(MobilePresentation.plain(compact,JSONArray("[1]")).contains("☑ 苹果"))
  }
  @Test fun recipeScalesFromTheOriginalAndNeverRunsAnExpression(){
    val recipe="""{"type":"recipe","title":"贝果","base":3,"count":7,"items":[["面粉",225,"克"],["酵母",2,"克"]]}"""
    val raw=block(recipe)
    val card=MobilePresentation.present(raw).chart!!
    assertEquals(7,card.count)
    assertEquals("525",card.quantity(card.items[0],7))
    assertEquals("≈4.667",card.quantity(card.items[1],7))
    assertEquals("2",card.quantity(card.items[1],3))
    val turn=org.json.JSONObject().put("recordId","case").put("text",raw).put("servings",6)
    val view=OverlayReply.fromTurn("demo",turn,emptyMap())
    assertTrue(view.copyText(view.selected).contains("450 克"))
    assertTrue(MobilePresentation.plain(raw,servings=6).contains("450 克"))
    listOf(recipe.replace("225","0"),recipe.replace("225","0.00001"),recipe.replace("225","123456789"),
      recipe.replace(":3,",":-1,"),recipe.replace(":7,",":7.5,"),recipe.replace("酵母","面粉"),
      recipe.replace("酵母","www.test"),recipe.replace("225","\"2+3\""),recipe.replace("225,","225,5,")
    ).forEach{assertNull(MobilePresentation.present(block(it)).chart)}
  }
  @Test fun invalidBodiesRemainOrdinaryText(){
    val raw=block(list)
    listOf(raw.replace("牛奶","钥匙"),raw.replace("牛奶","https://test.org"),raw.replace("checklist","action"),
      raw+"\nmore","```md\n"+raw,raw.replace("2 盒","a".repeat(9000)),raw.dropLast(6),
      raw.replace("\"牛奶\"","\"牛奶\",\"execute\":true")).forEach{assertEquals(it,MobilePresentation.plain(it))}
  }
}
