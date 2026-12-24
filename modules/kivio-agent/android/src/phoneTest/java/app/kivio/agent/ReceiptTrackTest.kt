package app.kivio.agent

import app.kivio.agent.ContactReceipt.*
import org.junit.Assert.*
import org.junit.Test

class ReceiptTrackTest {
  private val expected="周六下午见"
  private val area=listOf(0,100,1080,1250)
  private val bubble=ScreenLine(expected,501,1120,891,1172)
  private val upper=ScreenLine("第一行",167,410,390,456)
  private val lower=ScreenLine("第二个位置",172,604,518,658)
  private fun sample(vararg rows:ScreenLine,rect:List<Int> = area)=
    ContactReceipt.inspect(rows.toList(),rect,expected,true)
  private fun observe(before:Sample,after:Sample,second:Sample=after):ContactReceipt {
    val result=ContactReceipt()
    assertEquals(Read.BEFORE,result.plan(false,before.track!!.area,1))
    result.accept(Read.BEFORE,before)
    listOf(after,second).forEachIndexed{i,s->
      assertEquals(Read.AFTER,result.plan(true,s.track!!.area,1+2*i))
      result.accept(Read.AFTER,s)
    }
    return result
  }
  @Test fun aNewOccurrenceReplacesOneClippedAtTheTop(){
    fun shift(row:ScreenLine)=row.copy(top=row.top-290,bottom=row.bottom-290)
    val old=bubble.copy(top=128,bottom=180)
    val before=sample(old,upper,lower)
    val after=sample(shift(upper),shift(lower),bubble)
    assertEquals(before.matches,after.matches)
    assertTrue(observe(before,after).confirmed)
    assertFalse(observe(before,sample(shift(upper),bubble)).confirmed)
    assertFalse(observe(before,sample(shift(upper),lower,bubble)).confirmed)
    assertFalse(observe(before,before).confirmed)
  }
  @Test fun aLargerWindowAfterKeyboardDismissalCanRevealHistoryButDoesNotProveAnAppend(){
    val large=listOf(0,100,1080,1600)
    val newArea=sample(bubble.copy(top=1470,bottom=1522),rect=large)
    val reflow=sample(bubble.copy(top=262,bottom=314),bubble.copy(top=1470,bottom=1522),rect=large)
    assertFalse(observe(sample(bubble),newArea).confirmed)
    assertFalse(observe(sample(bubble),reflow).confirmed)
    assertFalse(observe(sample(),sample(bubble.copy(top=165,bottom=217),rect=large)).confirmed)
    assertTrue(observe(sample(),newArea).confirmed)
  }
  @Test fun exposingAnOlderCopyInTheSameWindowDoesNotConfirmTheOldTail(){
    val prior=bubble.copy(top=412,bottom=464)
    assertFalse(observe(sample(bubble),sample(prior,bubble)).confirmed)
    assertFalse(observe(sample(bubble),sample(prior,bubble.copy(top=1104,bottom=1156))).confirmed)
    assertTrue(observe(sample(prior),sample(prior,bubble)).confirmed)
  }
  @Test fun tolerateSmallInsetsButRejectAReplacementViewportOrMovingBubble(){
    val before=sample(upper,lower)
    val after=sample(upper,lower,bubble,rect=listOf(0,124,1080,1250))
    assertTrue(observe(before,after).confirmed)
    val moved=sample(upper,lower,bubble.copy(top=940,bottom=992),rect=after.track!!.area)
    assertFalse(observe(before,after,moved).confirmed)
    assertFalse(ReceiptTrack.compatible(area,listOf(20,100,1100,1250)))
    assertFalse(ReceiptTrack.compatible(area,listOf(0,790,1080,1250)))
    assertFalse(ReceiptTrack.compatible(area,listOf(0,100,810,1250)))
  }
  @Test fun settleWithinTheSameChatDespiteTinyInsetChanges(){
    val before=sample(upper,lower)
    val after=sample(upper,lower,bubble)
    fun resized(top:Int,bottom:Int)=sample(upper,lower,bubble,rect=listOf(0,top,1080,bottom))
    assertTrue(observe(before,after,resized(101,1252)).confirmed)
    assertFalse(observe(before,after,resized(101,1350)).confirmed)
    assertFalse(observe(before,after,resized(150,1252)).confirmed)
  }
  @Test fun laterReadableFramesCanRecoverFromAMissedPostSendRead(){
    val receipt=ContactReceipt()
    receipt.accept(receipt.plan(false,area,1)!!,sample())
    receipt.accept(receipt.plan(true,area,1)!!,null)
    assertFalse(receipt.compared)
    receipt.accept(receipt.plan(true,area,3)!!,sample())
    assertTrue(receipt.compared)
    val right=sample(bubble)
    receipt.accept(receipt.plan(true,area,6)!!,right)
    assertFalse(receipt.confirmed)
    receipt.accept(receipt.plan(true,area,7)!!,right)
    assertTrue(receipt.confirmed)
    assertNull(receipt.plan(true,area,8))
  }
}
