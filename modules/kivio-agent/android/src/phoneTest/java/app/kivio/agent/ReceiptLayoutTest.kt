package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** Synthetic on-screen text, with no account, phone or transport. */
class ReceiptLayoutTest {
  private val region=listOf(0,100,1000,1500)
  private val body="明早在西门见。"
  private val note=ScreenLine(body,534,1130,854,1180)
  private val icon=ScreenLine("头像",886,1110,976,1200)
  private val wide=note.copy(left=146,right=854)
  private val other=icon.copy(left=24,right=114)
  private val button=ScreenLine("更多",911,1165,979,1195)
  private fun read(vararg lines:ScreenLine,text:String=body,ocr:Boolean=false)=
    ContactReceipt.inspect(lines.toList(),region,text,ocr)

  @Test fun aWideBubbleNeedsAnIndependentAuthorMarkerAtTheCorrectEdge(){
    assertEquals(0,read(wide).matches)
    assertEquals(0,read(wide,button).matches)
    assertEquals(0,read(wide,other).matches)
    assertEquals(0,read(wide,other,icon).matches)
    assertEquals(0,read(wide,icon.copy(text="对方头像")).matches)
    assertEquals(0,read(wide,icon.copy(top=1210,bottom=1300)).matches)
    assertEquals(0,read(wide.copy(left=92,right=701),icon).matches)
    for(label in listOf("头像","我的头像","Avatar","My profile picture")){
      val found=read(wide,icon.copy(text=label),button)
      assertTrue(label,found.last)
      assertEquals(listOf(listOf(146,1130,854,1180)),found.boxes)
    }
  }

  @Test fun sideControlsDoNotBreakTheTextColumnOrBecomeMessageEvidence(){
    val start=note.copy(text="明早在",right=720)
    val end=note.copy(text="西门见。",top=1190,bottom=1240,right=753)
    val found=read(end,icon,button,start)
    assertEquals(1,found.matches)
    assertTrue(found.last)
    assertEquals(listOf(listOf(534,1130,753,1240)),found.boxes)
    assertEquals(0,read(start,end.copy(left=50,right=247),button,icon).matches)
    assertEquals(0,read(start,end.copy(top=1310,bottom=1360)).matches)
    assertEquals(0,read(button,text=button.text).matches)
    assertEquals(0,read(icon,text=icon.text).matches)
    assertEquals(0,read(note.copy(left=200,right=470),button,icon).matches)
  }

  @Test fun adjacentWordsAreOrderedByReadingDirectionDespiteSmallBaselineDrift(){
    val first=note.copy(text="明早在",right=680,top=1134)
    val next=note.copy(text="西门见。",left=691,top=1130)
    val found=read(next,first,icon)
    assertEquals(listOf(listOf(534,1130,854,1180)),found.boxes)
    assertEquals(0,read(first,next,text=first.text).matches)
    assertEquals(0,read(first,next,text=next.text).matches)
    assertEquals(0,read(note,note.copy(text="车站",top=1188,bottom=1238)).matches)
  }

  @Test fun aSoftWrapUsesTheWholeBaselineWhenTheLastLatinRunIsShort(){
    val first=ScreenLine("请带上",450,1050,655,1108)
    val word=ScreenLine("PDF",663,1059,845,1091)
    val last=ScreenLine("文件",454,1132,550,1183)
    val rows=listOf(first,word,last)
    val body="请带上 PDF 文件"
    assertEquals(1,ContactReceipt.inspect(rows,region,body,true).matches)
    assertEquals(0,ContactReceipt.inspect(rows,region,"请带上 PDF",true).matches)
    assertEquals(0,ContactReceipt.inspect(rows,region,"请带上 P0F 文件",true).matches)
    assertEquals(0,ContactReceipt.inspect(rows.dropLast(1)+last.copy(top=1183,bottom=1234),region,body,true).matches)
  }

  @Test fun aSmallTimeOrReceiptBelowIsNotANewerBubble(){
    val footer=ScreenLine("已读",760,1192,852,1218)
    for(tag in listOf("已读","未读","Delivered","Seen","09:31","8:30 PM","昨天 21:22")){
      val found=read(note,footer.copy(text=tag))
      assertTrue(tag,found.last)
      assertEquals(1,found.matches)
    }
    assertFalse(read(note,footer.copy(text="到了")).last)
    assertFalse(read(note,footer.copy(top=1320,bottom=1350)).last)
    assertFalse(read(note,footer.copy(text="09:31",bottom=1242)).last)
    assertFalse(read(note,footer.copy(text="28:80")).last)
    assertFalse(read(note,footer,icon.copy(top=1188,bottom=1278)).last)
    assertTrue(read(note,footer.copy(text="谢谢",left=98,right=236)).last)
    assertTrue(read(note,footer,icon.copy(bottom=1234)).last)
    assertEquals(0,read(note,footer,text=footer.text).matches)
  }

  @Test fun newerCentredBubbleWithItsOwnRightAvatarDisplacesTheEarlierOne(){
    val newer=wide.copy(top=1320,bottom=1370,text="另一条足够长的新消息")
    val second=icon.copy(top=1310,bottom=1400)
    val seen=read(wide,icon,newer,second)
    assertEquals(1,seen.matches)
    assertFalse(seen.last)
    assertEquals(0,read(wide,icon.copy(top=1179,bottom=1263)).matches)
    assertEquals(0,read(note,icon.copy(text="好友头像")).matches)
  }

  @Test fun loadingOrFailedCaptionOverridesEvenAnExactBodyWithAnAvatar(){
    val tag=ScreenLine("发送中",630,1190,788,1220)
    for(label in listOf("正在发送…","发送中...","Sending…","Pending","发 送 中")){
      val result=read(note,tag.copy(text=label),icon,ocr=true)
      assertTrue(label,result.pending)
      assertFalse(result.last)
      assertTrue(result.boxes.isEmpty())
    }
    for(label in listOf("发送失败","未送达","消息发送失败，点击重试","Retry","Message not sent",
        "Failed to send this message","测试\n未发送")){
      val result=read(note,icon,tag.copy(text=label))
      assertTrue(label,result.blocked)
      assertTrue(result.boxes.isEmpty())
    }
    val split=tag.copy(text="发送",right=701)
    assertTrue(read(note,split,tag.copy(text="失败",left=704)).blocked)
    assertTrue(read(note,split,tag.copy(text="中…",left=704)).pending)
  }

  @Test fun exactWordsAndDigitsSurviveNormalizationWithoutFuzzyMatches(){
    fun ocr(actual:String,wanted:String)=read(note.copy(text=actual),text=wanted,ocr=true).matches
    assertEquals(1,ocr("明早在 西门见",body))
    assertEquals(1,ocr("明早在 西门见.",body))
    assertEquals(0,ocr("明早在 西门见?",body))
    assertEquals(0,ocr("明早在南门见。",body))
    assertEquals(0,ocr("Meet at 07:10","Meet at 07:19"))
    assertEquals(0,ocr("Team7","Team 7"))
    assertEquals(0,ocr("hold on","holdon"))
    assertEquals(0,ocr("OK","OK!"))
    assertEquals(0,read(note.copy(text=body.dropLast(1))).matches)
    assertEquals(0,read(note.copy(text=body+"先别走")).matches)
    val a=note.copy(text="Team",right=668)
    val b=note.copy(text="7",left=700,right=731)
    assertEquals(0,read(a,b,text="Team7").matches)
    assertEquals(1,read(a,b,text="Team 7").matches)
  }

  @Test fun repeatedBubblesRetainSeparateBoundsButParentLabelsDoNot(){
    val earlier=note.copy(top=412,bottom=462)
    val positions=read(note,earlier,earlier.copy(left=530,right=858),note.copy(left=532))
    assertEquals(2,positions.matches)
    assertEquals(2,positions.boxes.size)
    assertEquals(listOf(412,1130),positions.boxes.map{it[1]})
    assertTrue(positions.last)
    val moved=ContactReceipt.inspect(listOf(note.copy(left=254,right=574,top=223,bottom=273)),
      listOf(40,180,640,1250),body)
    assertEquals(listOf(listOf(254,223,574,273)),moved.boxes)
  }
}
