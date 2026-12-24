package app.kivio.agent

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class TableMetricsTest {
  @Test fun projectionsBelongToOneActualTableAndItsOwnRow(){
    val table="| 店铺 | 份数 | 类型 |\n|---|---:|---|\n| 东区 | 12 | A |\n| 西区 | 9 | B |"
    val view=MobilePresentation.Result(table,suffix=table)
    val saved=mapOf("a0" to TableMetrics.Selection(1,1),"b0" to TableMetrics.Selection(1,0))
    assertEquals(saved,TableMetrics.validated(view,TableMetrics.encode(saved)))
    for(invalid in listOf("""{"a0":[1,8]}""","""{"a0":[1,-1]}""","""{"a0":[1.1,0]}""","""{"a0":[2,0]}""",
        """{"a1":[1,0]}""","""{"c0":[1,0]}""")){
      assertTrue(runCatching{TableMetrics.validated(view,org.json.JSONObject(invalid))}.isFailure)
    }
    val turn=org.json.JSONObject().put("text",table).put("recordId","1").put("metrics",TableMetrics.encode(saved-"b0"))
    val result=OverlayReply.fromTurn("test",turn,emptyMap())
    assertEquals(saved-"b0",result.selected.metrics)
    assertEquals(table,result.copyText(result.selected))
  }
  @Test fun handlesTheSameUntrustedTablesAsChat(){
    val tests=JSONArray(requireNotNull(javaClass.getResourceAsStream("/table-metrics.json")).bufferedReader().use{it.readText()})
    for(i in 0 until tests.length()){
      val test=tests.getJSONObject(i)
      val source=test.getJSONArray("rows")
      val rows=List(source.length()){r->source.getJSONArray(r).let{cells->List(cells.length()){cells.getString(it)}}}
      val metrics=TableMetrics.columns(rows)
      val expected=test.getJSONArray("metrics")
      assertEquals("case $i",expected.length(),metrics.size)
      for(j in 0 until expected.length()){
        val spec=expected.getJSONArray(j)
        val column=metrics.getValue(spec.getInt(0))
        assertEquals(spec.getString(1),column.unit)
        assertEquals("case $i",test.optString("series","bar"),column.type)
        if(column.type=="line")assertEquals(column.items.lastIndex,column.focus)
        val values=spec.getJSONArray(2)
        assertEquals(values.length(),column.items.size)
        column.items.indices.forEach { k->assertEquals(values.getDouble(k),column.number(k),0.0) }
      }
    }
  }
}
