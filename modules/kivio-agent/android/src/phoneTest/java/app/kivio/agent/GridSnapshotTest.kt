package app.kivio.agent

import org.junit.Test
import org.junit.Assert.*

class GridSnapshotTest {
  @Test fun legiblePortraitColumns(){
    assertEquals(68,(430f/GridMetrics.cell(430f,7.2f,12,true)).toInt())
    assertEquals(80,(430f/GridMetrics.cell(430f,6f,10,true)).toInt())
    assertEquals(9f,GridMetrics.cell(430f,9f,15,true),.001f)
    assertEquals(7.2f,GridMetrics.cell(430f,7.2f,12,false),.001f)
    assertEquals(7.2f,GridMetrics.cell(1000f,7.2f,12,true),.001f)
    assertTrue(GridMetrics.cell(296f,7.2f,12,true)>=7.2f*.86f)
  }

  @Test fun zoomIsContinuousUntilOneCommitFromTheSameSession(){
    val drag=GridPinch(100f,12,44)
    assertFalse(drag.move(103f))
    assertTrue(drag.move(112f))
    assertEquals(1.12f,drag.scale,.001f)
    assertTrue(drag.move(160f))
    assertEquals(19,drag.size)
    assertEquals(19,drag.finish(44,12))
    assertEquals(19f/12f,drag.scale,.001f)
    assertNull(drag.finish(44,12))
    for((version,font) in listOf(0 to 12,45 to 12,44 to 13)){
      val stale=GridPinch(100f,12,44)
      assertTrue(stale.move(140f))
      assertNull(stale.finish(version,font))
    }
  }

  @Test fun zoomClampsAndRejectsJitterAndCollapsedPointers(){
    for(span in listOf(0f,5f,Float.NaN,Float.POSITIVE_INFINITY)){
      val gesture=GridPinch(span,14,4)
      assertFalse(gesture.move(350f))
      assertNull(gesture.finish(4,14))
    }
    val valid=GridPinch(140f,14,4)
    assertFalse(valid.move(143f))
    assertFalse(valid.move(Float.NaN))
    valid.move(400f)
    assertEquals(24,valid.size)
    valid.move(2f)
    assertEquals(10,valid.size)
    valid.move(140f)
    assertNull(valid.finish(4,14))
  }

  @Test fun controlPasteAndComposition() {
    assertEquals("\u0003", GridInput.key('c'.code,true,false))
    assertEquals("中", GridInput.key('中'.code,false,false))
    assertEquals("\u001ba", GridInput.key(97,false,true))
    assertNull(GridInput.key(0xd800,false,false))
    assertFalse(GridInput.needsReview("echo 中文"))
    assertTrue(GridInput.needsReview("first\nsecond"))
    assertTrue(GridInput.needsReview("one\ttwo"))
    assertTrue(GridInput.needsReview("one\u2028two"))
    assertTrue(GridInput.needsReview("\u001b[H"))
    assertNull(GridInput.paste("\u001b[201~", true))
    assertEquals("echo a\recho b", GridInput.paste("echo a\r\necho b", false))
    assertEquals("\u001b[200~中\u001b[201~", GridInput.paste("中", true))
    assertNull(GridInput.paste("a".repeat(16385), true))
  }

  @Test fun copyOnlyVisibleSelectionAndJoinSoftWraps() {
    val grid=GridSnapshot("""{"cols":5,"rows":3,"x":0,"y":2,"cursor":false,"wrapped":true,
      "bracketed":true,"alternate":false,"application":false,"offset":5,"total":10,
      "wraps":[true,false,false],"lines":[[[0,5,-1,-1,0,"12345"]],
      [[0,2,-1,-1,0,"字"],[4,5,-1,-1,0,"z"]],[[0,2,-1,-1,0,"OK"]]]}""")
    assertEquals("12345字  z\nOK",grid.copy())
    assertEquals("字  z\nOK",grid.copy(2,1))
    assertEquals("字  z",grid.copy(1,1))
  }
}
