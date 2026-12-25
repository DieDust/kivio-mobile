package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ScrollGeometryTest {
  private fun container()=ScrollGeometry(40,100,640,260)
  private fun row()=container().apply{
    add(-100,100,190,260)
    add(205,100,405,260)
    add(420,100,695,260)
  }

  @Test fun nativeDimensionsWorkWhenOnlyOneItemIsVisible(){
    val single=container().apply{add(40,100,640,260)}
    assertEquals(ScrollGeometry.Axes(false,true,true),single.resolve(1,10,true))
    assertEquals(ScrollGeometry.Axes(true,false,false),single.resolve(10,1,false))
    for(dimensions in listOf(null to null,1 to 1,1 to -1,4 to 5))
      assertFalse(single.resolve(dimensions.first,dimensions.second,false)!!.horizontal)
  }

  @Test fun clippedDirectChildrenFormOneRowAndRespectWindowDirection(){
    for(rtl in listOf(false,true)){
      val panel=row().apply{
        add(0,0,600,50)
        add(100,260,610,280)
        add(100,120,100,240)
      }
      assertEquals(ScrollGeometry.Axes(false,true,rtl),panel.resolve(null,null,rtl))
      assertEquals(ScrollGeometry.Axes(false,true,rtl),panel.resolve(1,-1,rtl))
    }
  }

  @Test fun realColumnOrderBeatsTraversalAndLocale(){
    fun ordered(left:Int,middle:Int,right:Int)=container().apply{
      add(420,100,695,260,0,right)
      add(-100,100,190,260,0,left)
      add(205,100,405,260,0,middle)
    }
    assertTrue(ordered(5,4,3).resolve(1,10,false)!!.rtl)
    assertFalse(ordered(3,4,5).resolve(1,10,true)!!.rtl)
    assertNull(ordered(3,5,4).resolve(null,null,false))
    assertNull(ordered(3,3,4).resolve(null,null,true))
  }

  @Test fun verticalStacksGridsOverlapsAndCornerToolsAreNotHorizontalEvidence(){
    val stacked=container().apply{add(40,100,640,180);add(40,180,640,260)}
    val overlap=container().apply{add(40,100,360,260);add(320,100,640,260)}
    val labels=container().apply{add(40,100,120,130);add(130,100,220,130)}
    val diagonal=container().apply{add(40,100,300,170);add(310,165,640,260)}
    val twoRows=container().apply{add(40,100,300,260,0,1);add(320,100,640,260,1,2)}
    for(g in listOf(stacked,overlap,labels,diagonal,twoRows))
      assertNotEquals(true,g.resolve(null,null,false)?.horizontal)
    assertNull(stacked.resolve(1,12,false))
    assertFalse(row().resolve(2,4,false)!!.horizontal)
    assertFalse(row().resolve(4,1,false)!!.horizontal)
    assertNull(row().resolve(1,1,false))
  }
}
