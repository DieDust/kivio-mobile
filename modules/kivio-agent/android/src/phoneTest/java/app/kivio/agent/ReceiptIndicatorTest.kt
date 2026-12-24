package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReceiptIndicatorTest {
  private val row=ScreenLine("Any message",365,508,850,563)
  private fun failed(cx:Int=280,cy:Int=534,ink:Boolean=true,square:Boolean=false,
                     line:ScreenLine=row,background:Int=0xff303040.toInt()):Boolean {
    return ReceiptIndicator.failed(1080,1240,listOf(line)){x,y->
      val dx=kotlin.math.abs(x-cx)
      val dy=kotlin.math.abs(y-cy)
      when{
        ink && dx<4 && dy<16->-1
        if(square)dx<=29 && dy<=29 else dx*dx+dy*dy<=29*29->0xffdc3737.toInt()
        else->background
      }
    }
  }
  @Test fun iconCanBeTheOnlyVisibleErrorAndMayOverlapTheFirstOcrGlyph(){
    assertTrue(failed())
    assertTrue(failed(background=-1))
    assertTrue(failed(line=row.copy(left=277)))
  }
  @Test fun aMergedIconNeedsItsWholeRightEdgeAndASeparatedDot(){
    // The release recognizer included the outline as the first digit of
    // a line. Never strip that digit or relax body comparisons.
    val merged=ScreenLine("0Hello",253,1113,875,1172)
    fun found(cx:Int)=ReceiptIndicator.failed(1080,1464,listOf(merged)){x,y->
      val dx=x-cx
      val dy=y-1141
      when {
        kotlin.math.abs(dx)<=4 && dy in -17..3 || dx*dx+(dy-14)*(dy-14)<=20 -> -1
        dx*dx+dy*dy<=900 -> 0xffdc3737.toInt()
        else -> 0xffeff2f6.toInt()
      }
    }
    assertTrue(found(285))
    assertFalse(found(344))
  }
  @Test fun textAndDecorationsAreNotAReceiptOrAFailure(){
    assertFalse(failed(ink=false))
    assertFalse(failed(square=true))
    assertFalse(failed(cx=997))
    assertFalse(failed(cy=303))
    assertFalse(failed(line=row.copy(left=126,right=510)))
    assertFalse(failed(line=row.copy(text="")))
  }

  @Test fun aLongCentredMessageCanLeaveLittleRoomForAFailureIcon(){
    val wide=ScreenLine("合成文本",203,508,874,563)
    assertTrue(failed(cx=115,line=wide))
    assertFalse(failed(cx=115,line=wide,ink=false))
    val parts=listOf(wide.copy(text="合成",right=438),wide.copy(text="文本",left=452))
    assertTrue(ReceiptIndicator.failed(1080,1240,parts){x,y->
      val dx=x-115
      val dy=y-534
      when{
        kotlin.math.abs(dx)<4 && kotlin.math.abs(dy)<16->-1
        dx*dx+dy*dy<=29*29->0xffdc3737.toInt()
        else->0xff303040.toInt()
      }
    })
  }

  @Test fun paddingOnAnIconRecognizedAsTheFirstGlyphDoesNotHideTheFailure(){
    val merged=ScreenLine("①示例文本 PDF 记录",130,1115,892,1170)
    fun blocked(cx:Int)=ReceiptIndicator.failed(1080,1464,listOf(merged)){x,y->
      val dx=x-cx
      val dy=y-1141
      when{
        kotlin.math.abs(dx)<=4 && dy in -17..3 || dx*dx+(dy-14)*(dy-14)<=20->-1
        dx*dx+dy*dy<=900->0xffdc3737.toInt()
        else->0xffeff2f6.toInt()
      }
    }
    assertTrue(blocked(177))
    assertFalse(blocked(216))
  }
}
