package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReadingRowsTest{
  @Test fun repeatedLabelIsKeptWithTheCorrectValue(){
    val rows=ReadingRows()
    rows.add(1,"阿橙",0,0,300,40)
    rows.add(2,"明天下午",70,70,190,112)
    rows.add(2,"阿橙",0,73,62,109)
    rows.add(3,"收到",150,115,220,150)
    rows.add(3,"我",240,112,280,153)
    rows.add(4,"不在可见文字",0,172,60,209)
    rows.add(4,"旧资料",80,176,160,212)
    val visible=setOf("阿橙","明天下午","我","收到","旧资料")
    val groups=rows.visible(visible)
    assertEquals(listOf(listOf("阿橙","明天下午"),listOf("收到","我")),groups)
    assertEquals(listOf(listOf("阿橙","明天下午")),ReadingRows.hints(groups,"阿橙\n明天下午\n收到"))
  }

  @Test fun noJoiningOverlappingLayersOtherParentsOrStackedLines(){
    val r=ReadingRows()
    r.add(1,"甲",0,10,60,40)
    r.add(1,"乙",0,40,60,70)
    r.add(1,"丙",30,45,80,75)
    r.add(2,"丁",100,10,160,40)
    assertTrue(r.visible(setOf("甲","乙","丙","丁")).isEmpty())
  }

  @Test fun appOptionsAreSuggestionsFilteredOnDevice(){
    val question="用哪个应用继续？"
    val plan=GoalPlan.decode("""{"tool":"ask","value":"用哪个应用继续？","apps":["风铃","纸片","Wind","WIND","未知"]}""")
    assertTrue(plan.device.isEmpty())
    val apps=listOf(TargetApp("a","风铃"),TargetApp("b","纸片"),TargetApp("c","纸片"),TargetApp("d","Wind"),
      TargetApp("com.tencent.mm","WeChat"),TargetApp("com.tencent.mobileqq","QQ"))
    val help=TaskHelp.appChoice(question,TaskRouter.options(plan.appOptions,apps),false)
    assertEquals(listOf("WeChat","QQ"),TaskRouter.options(listOf("微信","QQ","WeChat","短信"),apps))
    assertEquals(listOf("风铃","Wind"),help.choices.map{it.name})
    assertNull(help.supplement(-1,null))
    assertEquals("Wind",help.supplement(1,null))
    assertEquals("用「风铃」继续吗？",TaskHelp.appChoice(question,listOf("风铃"),false).title)
    assertTrue(GoalPlan.decode("""{"tool":"open","target":"风铃","apps":["纸片"]}""").appOptions.isEmpty())
  }
}
