package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class StableReadEvidenceTest {
  private val app=TargetApp("example.room","传感器")
  private val temperature="客厅温度 21 ℃"
  private val humidity="客厅湿度 42%"
  private fun panel(title:String):ObservedPage {
    val card=Control(8,title,"View","card",false,"30 420 690 600","tap",inCollection=true)
    return ObservedPage(app.packageId,2,listOf(card),listOf(temperature,humidity,title),
      viewport=listOf(0,0,720,1280),positions=listOf(ScreenLine(temperature,30,160,600,220),
        ScreenLine(humidity,30,230,600,290)),observation=PageFacts.Observation(
          listOf(temperature,humidity),emptyList(),listOf(title)))
  }
  private val sample=panel("本周亮点")
  private val first=panel("房间资讯")
  private val live=panel("今日提醒")
  private fun proof(page:ObservedPage=first)=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(app,"查看客厅温湿度")))
    observe(app,page)
  }
  private fun done(refs:List<TaskEvidence.Claim>)=Decision("done",value="$temperature，$humidity",checks=refs)

  @Test fun aMovingPanelOffersIndependentRecordsBeforePlanning(){
    val proof=proof()
    val whole=proof.references(app,first,emptyList()).single{it.observation!=null}
    val refs=proof.plannerReferences(app,first,emptyList(),sample)
    assertEquals(listOf(temperature,humidity),refs.map{it.quote})
    assertFalse(proof.stableReadResult(app,first,live,done(listOf(whole))))
    assertTrue(proof.stableReadResult(app,first,live,done(refs)))
    assertFalse(proof.stableReadResult(app,first,live,done(emptyList())))
    assertFalse(proof.stableReadResult(app,first,live,done(refs).copy(reason="vision")))
    assertEquals(0,proof.count)
    proof.accept(app,first,live,refs)
    assertEquals(1,proof.count)
  }

  @Test fun loadingShellDoesNotSuppressNewRecordsAndOtherWindowsCannotFilter(){
    val proof=proof()
    val refs=proof.references(app,first,emptyList())
    val empty=sample.copy(nodes=emptyList(),text=emptyList(),positions=emptyList(),observation=null)
    for(other in listOf(null,empty,sample.copy(window=3),sample.copy(hasEditor=true),sample.copy(blocked=true)))
      assertEquals(refs,proof.plannerReferences(app,first,emptyList(),other))
  }

  @Test fun aStableFirstReferenceDoesNotHideAChangedSecondReadingOnAnIdenticalActionTree(){
    val proof=proof()
    val refs=proof.plannerReferences(app,first,emptyList(),sample)
    val changed=first.copy(text=first.text.map{if(it==humidity)"客厅湿度 53%" else it},observation=null)
    assertFalse(proof.stableReadResult(app,first,changed,done(refs)))
    proof.accept(app,first,changed,refs)
    proof.accept(app,first,first.copy(headings=setOf("另一房间")),refs)
    assertEquals(0,proof.count)
    proof.accept(app,first,changed,refs.take(1))
    assertEquals(1,proof.count)
  }

  @Test fun verbatimOutputCanBeProvedLocallyButASummaryWithoutChecksCannot(){
    val proof=proof()
    val missing=Decision("done",value=temperature)
    val ref=TaskEvidence.Claim(1,temperature)
    val verified=proof.verbatimRead(app,first,live,missing)!!
    assertEquals(listOf(ref),verified.checks)
    val summary=missing.copy(value="房间很舒适。")
    assertTrue(proof.missingReadChecks(app,first,live,summary))
    for(bad in listOf(summary,missing.copy(value="21 ℃"),missing.copy(value=first.nodes.first().label),
        missing.copy(value="客厅温度 22 ℃"),missing.copy(type="ask"),missing.copy(id=8),
        missing.copy(reason=LocalPageRead.EXCERPT)))
      assertNull(proof.verbatimRead(app,first,live,bad))
    for(other in listOf(live.copy(positions=emptyList()),live.copy(window=9),live.copy(hasEditor=true),
        live.copy(positions=live.positions+live.positions.first()),live.copy(text=live.text+temperature)))
      assertNull(proof.verbatimRead(app,first,other,missing))
    assertEquals(0,proof.count)
    proof.accept(app,first,live,verified.checks)
    assertEquals(1,proof.count)
  }

  @Test fun oldPixelsCannotExplainAnyPartOfAVerbatimResult(){
    val proof=proof()
    val refs=proof.plannerReferences(app,first,emptyList(),sample)
    val image=done(refs).copy(reason="vision")
    assertEquals(done(refs),proof.verbatimRead(app,first,live,image))
    for(bad in listOf(image.copy(value=image.value+"，暂无变化"),image.copy(checks=refs.take(1)),
        image.copy(checks=refs.map{it.copy(step=2)}),image.copy(checks=refs.map{it.copy(page=1)})))
      assertNull(proof.verbatimRead(app,first,live,bad))
    assertNull(proof.verbatimRead(app,first,live.copy(text=live.text-humidity),image))
    assertNull(proof.verbatimRead(app,first,live.copy(blocked=true),image))
  }

  @Test fun aCompleteStructuredRowCanMoveOutOfTheShortListButCannotChangeOwner(){
    val rows=List(13){listOf("站点 $it","温度 $it ℃")}
    fun page(rows:List<List<String>>)=ObservedPage(app.packageId,5,emptyList(),rows.flatten(),
      entries=rows.flatten().toSet(),rows=rows)
    val old=page(rows.takeLast(4))
    val current=page(rows)
    val proof=proof(old)
    val ref=proof.references(app,old,emptyList()).last()
    assertFalse(ref in proof.references(app,current,emptyList()))
    assertTrue(ref in proof.plannerReferences(app,current,emptyList(),old))
    assertTrue(proof.stableReadResult(app,old,current,done(listOf(ref))))
    val swapped=page(rows.dropLast(2)+listOf(listOf("站点 12","温度 11 ℃"),listOf("站点 11","温度 12 ℃")))
    assertFalse(proof.stableReadResult(app,old,swapped,done(listOf(ref))))
    assertFalse(proof.stableReadResult(app,old,page(rows+listOf(rows.last())),done(listOf(ref))))
  }
}
