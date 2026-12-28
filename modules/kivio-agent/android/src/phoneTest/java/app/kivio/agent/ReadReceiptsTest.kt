package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReadReceiptsTest {
  private val app=TargetApp("example.local","Dashboard")
  private val left="Aster 12.50"
  private val right="Birch 27.00"
  private val a="Read Aster price"
  private val b="Read Birch price"
  private fun page(vararg rows:String)=ObservedPage(app.packageId,5,emptyList(),rows.toList())
  private fun tracker(p:ObservedPage,first:String=a,second:String=b)=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(app,first),TaskEvidence.Item(app,second)))
    observe(app,p)
  }
  private fun TaskEvidence.acceptRows(p:ObservedPage,vararg quotes:String){
    val checks=quotes.mapIndexed{i,text->TaskEvidence.Claim(i+1,text)}
    acceptDecision(app,p,p,Decision("done",value="summary",checks=checks),points=StripReadings())
  }

  @Test fun oneRecordCannotBeSplitAcrossStepsEvenWhenTheValuesMatch(){
    val one=page(left)
    val proof=tracker(one)
    proof.acceptRows(one,left,"12.50")
    assertEquals(listOf(2),proof.review().missing)
    proof.acceptRows(one,left,"12.50")
    assertEquals(listOf(2),proof.review().missing)
    val both=page(left,"Birch 12.50")
    proof.acceptRows(both,left,"Birch 12.50")
    assertTrue(proof.review().missing.isEmpty())
    assertEquals("Aster and Birch both cost 12.50",proof.verifiedAnswer("Aster and Birch both cost 12.50",true))
  }

  @Test fun referencesAndManualQuotesMustBelongToTheRightObjective(){
    val p=page(left,right,"Cedar 33.00")
    val proof=tracker(p)
    val refs=proof.references(app,p,emptyList())
    assertEquals(listOf(1 to left,2 to right),refs.map{it.step to it.quote})
    proof.acceptRows(p,right,left)
    assertEquals(listOf(1,2),proof.review().missing)
    proof.acceptRows(p,"Aster","Birch")
    assertEquals(listOf(1,2),proof.review().missing)
    proof.acceptRows(p,left,"Cedar 33.00")
    assertEquals(listOf(2),proof.review().missing)
    proof.acceptRows(p,left,right)
    assertTrue(proof.review().missing.isEmpty())
  }

  @Test fun finalDeliveryCannotInventSwapOrDropObservedValues(){
    val p=page(left,right)
    val proof=tracker(p)
    proof.acceptRows(p,left,right)
    for(bad in listOf("Aster 27.00, Birch 12.50","Aster 12.50, Birch 27.09","Only Aster 12.50","all done")){
      assertTrue(proof.review(bad).missing.isEmpty())
      val safe=proof.verifiedAnswer(bad,true)
      assertTrue(safe,left in safe && right in safe && "27.09" !in safe)
    }
    val good="Aster costs 12.50 and Birch costs 27.00."
    assertEquals(good,proof.verifiedAnswer(good,true))
    proof.forgetPages()
    assertEquals(listOf(1,2),proof.review().missing)
    assertFalse(proof.verifiedAnswer("unknown",true).contains(left))
  }

  @Test fun labelsRemainDistinctInCompoundRowsAndPreviousObservations(){
    val p=page("南区","81%","北区","42%").copy(entries=setOf("南区","81%","北区","42%"),
      rows=listOf(listOf("南区","81%"),listOf("北区","42%")))
    val proof=tracker(p,"查南区湿度","查北区湿度")
    proof.acceptRows(p,"42%","81%")
    assertEquals(0,proof.count)
    val previous=TaskMemory.Source(app,PageFacts.text(p))
    proof.record(app,p)
    val next=page("其他")
    proof.accept(app,next,next,listOf(TaskEvidence.Claim(1,"北区 · 42%",1)),listOf(previous))
    assertEquals(0,proof.count)
    proof.acceptRows(p,"南区 · 81%","北区 · 42%")
    assertEquals(2,proof.count)
    val wrong="南区 42%，北区 81%"
    assertNotEquals(wrong,proof.verifiedAnswer(wrong,false))
  }

  @Test fun oneQuoteCannotHaveTwoOwnersAndAClippedNumberIsNotAReading(){
    val p=page("Aster 125.76","Birch 123.11")
    val proof=tracker(p)
    proof.acceptRows(p,"Aster 125","Birch 123")
    assertEquals(0,proof.count)
    val plain=page("visible text 125.76")
    val unlabelled=tracker(plain,"取第一项","取第二项")
    unlabelled.acceptRows(plain,"visible text","125.76")
    assertTrue(unlabelled.count<=1)
  }

  @Test fun aSummaryCannotSwapQuantitiesAcrossApplications(){
    val other=TargetApp("example.second","Other")
    val first=page("Balance 45")
    val second=page("Balance 98").copy(app=other.packageId)
    val proof=TaskEvidence()
    proof.start(listOf(TaskEvidence.Item(app,"Read balance"),TaskEvidence.Item(other,"Read balance")))
    proof.observe(app,first)
    proof.accept(app,first,first,listOf(TaskEvidence.Claim(1,"Balance 45")))
    proof.observe(other,second)
    proof.accept(other,second,second,listOf(TaskEvidence.Claim(2,"Balance 98")))
    val result=proof.verifiedAnswer("Dashboard 98 and Other 45",true)
    assertTrue("Dashboard · Read balance\n• Balance 45" in result)
    assertTrue("Other · Read balance\n• Balance 98" in result)
  }
}
