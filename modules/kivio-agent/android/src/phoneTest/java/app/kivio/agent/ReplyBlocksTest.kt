package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReplyBlocksTest {
  @Test fun longNamesWrapBeforeAChartOrAmountFallsOffscreen(){
    val table=ReplyBlocks.Table(emptyList())
    fun fit(widths:List<Int>,room:Int,scale:Float=1f)=
      table.fit(widths.map{ReplyBlocks.Table.Column("","",it)},room,scale,numeric=true)
    assertEquals(listOf(94,137,61),fit(listOf(220,137,61),292))
    assertEquals(listOf(189,117),fit(listOf(220,117),306))
    assertEquals(listOf(80,131,67),fit(listOf(220,137,73),278))
    assertEquals(listOf(155,137,61),fit(listOf(220,137,61),292,1.5f))
    assertEquals(listOf(106,186,61),fit(listOf(220,186,61),292))
    assertNull(fit(listOf(220,186,61),292,1.5f))
    assertNull(fit(listOf(92,116),302))
  }
  @Test fun fourSalesColumnsKeepTheirUnitsAndExpandForLargeText() {
    val data=ReplyBlocks.Table(listOf(listOf("门店","销量（杯）","收入 (元)","均价（元/杯）"),
      listOf("湖畔店","52","936","18"),
      listOf("山前店","41","1025","25"),
      listOf("车站店","60","960","16")))
    val titles=TableMetrics.columns(data.rows).mapValues{it.value.title}
    val layout=data.layout(1f,titles)
    assertEquals(listOf(66,70,70,70),layout.map{it.width})
    assertEquals(listOf("","杯","元","元/杯"),layout.map{it.detail})
    assertEquals("均价（元/杯）",titles[3])
    assertTrue(data.layout(1.5f,titles).zip(layout).all{(big,small)->big.width>small.width})
  }
  private val rows = "| 月份 | **销量** |\r\n| :--- | ---: |\r\n| 一月 | 42 |"
  @Test fun proseTableAndSuffixKeepTheirOwnPositions() {
    val parts = ReplyBlocks.split("主要结果\n$rows\n仅含门店。")
    assertEquals(ReplyBlocks.Text("主要结果"),parts[0])
    assertEquals(ReplyBlocks.Text("仅含门店。"),parts[2])
    val table=parts[1] as ReplyBlocks.Table
    assertEquals(listOf(listOf("月份","**销量**"),listOf("一月","42")),table.rows)
    assertEquals(listOf(92,92),table.layout(1f).map{it.width})
    assertEquals(listOf(138,138),table.layout(1.5f).map{it.width})
  }
  @Test fun codeIsNotParsedAsATableOrAction() {
    for(marker in listOf("```","~~~~")){
      val blocks=ReplyBlocks.split(marker+"md\n"+rows+"\n"+marker+"\n\n"+rows)
      assertEquals("md",(blocks[0] as ReplyBlocks.Code).language)
      assertTrue(blocks[1] is ReplyBlocks.Table)
    }
  }
  @Test fun unevenEscapedOrOversizedTablesStayLiteral() {
    val cases=listOf("a|b\n---|---\n1\\|2|3","a|b\n---|---\n1|2|3",
      "a|b\n---|---\n"+"1|2\n".repeat(59), "a|b\n---|--\n1|2")
    for(raw in cases)assertTrue(ReplyBlocks.split(raw).all { it is ReplyBlocks.Text })
  }
}
