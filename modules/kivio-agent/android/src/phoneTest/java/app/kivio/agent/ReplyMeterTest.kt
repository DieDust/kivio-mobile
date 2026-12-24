package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReplyMeterTest {
  @Test fun aggregatesOnlyMeasuredStreams(){
    val stats=ReplyMeter()
    assertNull(stats.values("plan"))
    stats.add(JSONObject("""{"inputTokens":10,"outputTokens":160,"modelMs":4200,"firstMs":230,"decodeMs":3500,"decodeTokens":154}"""))
    val turn=JSONObject().put("duration",65000).put("performance",stats.values("actions"))
    assertEquals("160 tok · 44.0 tok/s · 65.0s",ReplyMeter.label(turn))
    stats.add(JSONObject("""{"outputTokens":40,"modelMs":500,"decodeMs":4,"decodeTokens":40}"""))
    stats.add(JSONObject("""{"outputTokens":0,"modelMs":50}"""))
    val all=stats.values("actions")!!
    assertEquals(4700,all.getInt("modelMs"))
    assertFalse(all.has("inputTokens"))
    assertEquals(230,all.getInt("firstMs"))
    assertEquals("200 tok · 44.0 tok/s · 65.0s",ReplyMeter.label(turn.put("performance",all)))
  }
  @Test fun noInventedMetrics(){
    val turn=JSONObject()
    assertEquals("",ReplyMeter.label(turn))
    assertEquals("4.3s",ReplyMeter.label(turn.put("duration",4321)))
    turn.put("performance",JSONObject("""{"outputTokens":12258,"modelMs":70000}"""))
    turn.remove("duration")
    assertEquals("12.3k tok · 175 tok/s · 70.0s",ReplyMeter.label(turn))
  }
  @Test fun fitThreeColumnsOfProseWithoutShrinkingLargeType(){
    val table=ReplyBlocks.Table(listOf(listOf("操作","设备","结果"),listOf("查看消息","后台虚拟屏测试","读取并整理三条收件箱内容")))
    val columns=table.layout(1f)
    val fit=table.fit(columns,316,1f)!!
    assertEquals(316,fit.sum())
    assertTrue(fit.all{it>=80})
    assertTrue(fit[2]>fit[0])
    assertNull(table.fit(columns,316,1.6f))
    assertNull(table.fit(columns,700,1f))
  }
}
