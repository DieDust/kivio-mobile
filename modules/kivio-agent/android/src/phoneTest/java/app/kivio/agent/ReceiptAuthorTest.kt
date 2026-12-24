package app.kivio.agent

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class ReceiptAuthorTest {
  private val area=listOf(0,0,1080,1464)
  private val expected="周五上午请带上 PDF 和两支铅笔"
  private val leading=ScreenLine("周五上午请带上 PDF 和两支",259,1118,879,1172)
  private val tail=ScreenLine("铅笔",259,1185,359,1236)
  private val lines=listOf(leading,tail)

  private fun observe(right:Boolean=true,left:Boolean=false,y:Int=1128,r:Int=48,
                      square:Boolean=false,dark:Boolean=false,rows:List<ScreenLine> = lines,
                      wanted:String=expected)=ContactReceipt.inspect(rows,area,wanted,ocr=true){first->
    ReceiptAuthor.right(1080,1464,first){x,py->
      val dx=if(x<540)abs(x-84) else abs(x-996)
      val dy=abs(py-y)
      val marker=if(square)maxOf(dx,dy)<=r else dx*dx+dy*dy<=r*r
      when{
        marker && (if(x<540)left else right)->if(dark)0xff98bbcc.toInt() else 0xff9071bb.toInt()
        x in 226..912 && py in 1080..1274->0xff337799.toInt()
        dark->0xff23272b.toInt()
        else->0xffeff2f6.toInt()
      }
    }
  }

  @Test fun onlyAnIsolatedRightPortraitAtTheLeadingRowCanResolveTheAuthor(){
    for(dark in listOf(false,true)){
      assertTrue(observe(dark=dark).last)
      assertEquals(0,observe(right=false,dark=dark).matches)
      assertEquals(0,observe(right=false,left=true,dark=dark).matches)
      assertEquals(0,observe(left=true,dark=dark).matches)
    }
    assertEquals(0,observe(y=1210).matches)
    assertEquals(0,observe(r=24).matches)
    assertEquals(0,observe(square=true).matches)
    assertEquals(0,observe(rows=lines+ScreenLine("对方头像",944,1080,1040,1178)).matches)
    assertEquals(0,observe(rows=lines+ScreenLine("头像",35,1080,131,1178)).matches)
    assertEquals(0,observe(wanted=expected.replace("PDF","PDE")).matches)
    assertEquals(0,observe(wanted=leading.text).matches)
    assertTrue(observe(rows=lines+ScreenLine("重试",750,1300,870,1340)).blocked)
    assertTrue(observe(rows=lines+ScreenLine("发送中",750,1300,870,1340)).pending)
  }

  @Test fun aSplitFirstLineAndShortWrappedTailPreserveTheFullBody(){
    val split=listOf(leading.copy(text="周五上午请带上",right=604),
      leading.copy(text="PDF",left=610,right=720,top=1120,bottom=1163),
      leading.copy(text="和两支",left=735),tail)
    assertEquals(listOf(listOf(259,1118,879,1236)),observe(rows=split).boxes)
    assertEquals(0,observe(rows=split.dropLast(1)).matches)
    assertEquals(0,observe(rows=split.dropLast(1)+tail.copy(top=1350,bottom=1401)).matches)
  }

  @Test fun loadingAnAvatarOnAnOldRowCannotTurnItIntoANewMessage(){
    val ambiguous=observe(right=false)
    val current=observe()
    assertEquals(0,ambiguous.matches)
    assertFalse(current.track!!.appendedTo(ambiguous.track!!))
    val earlier=observe(right=false,rows=lines.map{it.copy(top=it.top-360,bottom=it.bottom-360)})
    assertTrue(current.track!!.appendedTo(earlier.track!!))
  }

  @Test fun aSingleHanDisagreementNeedsTwoIndependentExactLocalReadings(){
    val original=listOf(ScreenLine("周五上午靖带上PDF 和两支",246,1115,891,1170),
      ScreenLine("铅笔",263,1183,358,1232))
    val context="午请带"
    fun verify(phrase:String,glyph:String)=ReceiptRecheck.refine(original,expected){line,pos,count->
      assertEquals(original.first(),line)
      assertEquals(4,pos)
      assertEquals(7,count)
      phrase to glyph
    }
    assertEquals(0,observe(rows=original).matches)
    val repaired=verify(context,"请")
    assertTrue(observe(rows=repaired).last)
    assertEquals(0,observe(rows=repaired,right=false).matches)
    assertEquals(original.last(),repaired.last())
    assertEquals(original.first().copy(text="周五上午请带上PDF 和两支"),repaired.first())
    for((phrase,glyph) in listOf(context to "清",context to "青","午靖带" to "请",
      "请" to "请","午请带" to "","午请带" to "请带")){
      assertSame(original,verify(phrase,glyph))
    }
    assertSame(original,ReceiptRecheck.refine(original,expected){_,_,_->null})
    for(bad in listOf("周五上午请带上PDF 和两支","周五上午靖带上P0F 和两支",
        "周五中午靖带上PDF 和两支","周五上午7带上PDF 和两支","周五上午靖带上PDF 和三支")){
      val rows=listOf(original.first().copy(text=bad))
      assertSame(rows,ReceiptRecheck.refine(rows,expected){_,_,_->error("not a single Han disagreement")})
    }
  }

  @Test fun localCropsRequireRegularCharacterSpacingAndAreCleared(){
    val w=380
    val h=64
    val blue=0xff2478d0.toInt()
    val pixels=IntArray(w*h){blue}
    assertNull(ReceiptGlyph.extract(pixels,w,h,4,7))
    for(col in 0..6)for(y in 9..54)for(x in 19..61){
      if(x==19 || x==61 || y==9 || y==54 || y==col+12)pixels[y*w+col*50+x]=-1
    }
    val cut=checkNotNull(ReceiptGlyph.extract(pixels,w,h,4,7))
    assertEquals(200,cut.width)
    assertTrue(cut.phrase.any{it==blue})
    assertTrue(cut.glyph.any{it==0xff000000.toInt()})
    cut.close()
    assertTrue(cut.phrase.all{it==0} && cut.glyph.all{it==0})
    assertNull(ReceiptGlyph.extract(pixels,w,h,0,7))
    assertNull(ReceiptGlyph.extract(pixels,w,h,6,7))
    for(x in 0 until w)pixels[20*w+x]=-1
    assertNull(ReceiptGlyph.extract(pixels,w,h,4,7))
  }
}
