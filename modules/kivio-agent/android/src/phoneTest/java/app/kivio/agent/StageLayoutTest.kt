package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class StageLayoutTest {
  @Test fun openingDoesNotTakeOverAndManualControlStillAllowsResume(){
    val live=StageControls(false,true,false,false,false,false,false,false)
    assertTrue(live.showTake && live.showToggle && live.toggleEnabled)
    assertFalse(live.copy(ready=false).toggleEnabled)
    val paused=live.copy(paused=true)
    assertTrue(paused.showTake && paused.toggleEnabled)
    val manual=paused.copy(manual=true)
    assertFalse(manual.showTake)
    assertTrue(manual.toggleEnabled)
    val opened=paused.copy(handoff=true)
    assertTrue(opened.showTake)
    assertFalse(opened.showToggle)
    assertFalse(paused.copy(protectedPage=true).showTake)
    assertFalse(paused.copy(messaging=true).showTake)
    assertTrue(paused.copy(messaging=true,guideEntry=true).showTake)
    assertFalse(paused.copy(choosing=true).showToggle)
    assertFalse(paused.copy(choosing=true).showTake)
  }

  @Test fun veryShortLandscapeKeepsControlsOutsideTheScrollingArea(){
    for(h in listOf(148,164,179,180,208,252,384)){
      val fit=StageLayout.fit(DisplaySpec(720,1280,300),740,h,true)
      if(fit.split)assertTrue(fit.rowHeight+54<=h)
      else assertTrue(h<180)
    }
  }
  @Test fun portraitLeavesRoomForPinnedControlsAtFullZoom(){
    val view=StageLayout.fit(DisplaySpec(720,1280,300),424,812,true)
    assertFalse(view.split)
    assertEquals(424,view.sheetWidth)
    assertTrue(view.frameHeight(true,false)+232<=812)
    assertTrue(view.frameHeight(true,true)+302<=812)
    assertTrue(view.frameHeight(true,false)>view.frameHeight(false,false))
  }
  @Test fun longListsStayLocalAndReservePreviewAndControls(){
    for(h in listOf(472,532,621,696,802,908,1160)){
      val v=StageLayout.fit(DisplaySpec(720,1280,300),405,h,true)
      for(edit in listOf(false,true)){
        val cap=v.stepHeight(edit)
        assertTrue(cap in 62..196)
        assertTrue(cap+156+63+124+(if(edit)64 else 0)<=h)
        assertTrue(cap<=h/4)
      }
    }
    for(h in listOf(292,331,420,778,900)){
      val v=StageLayout.fit(DisplaySpec(720,1280,300),950,h,true)
      for(edit in listOf(false,true)){
        assertTrue(v.stepHeight(edit) in 54..318)
        assertTrue(v.stepHeight(edit)+(if(v.rowHeight<380)48 else 56)+63+(if(edit)66 else 0)<=v.rowHeight)
      }
    }
  }
  @Test fun scrollingKeepsContextAndDoesNotBounceOnTallSteps(){
    assertEquals(0,StepLocation.offset(9,196,27,65,124,7))
    assertEquals(66,StepLocation.offset(66,196,105,144,454,7))
    assertEquals(104,StepLocation.offset(0,196,183,221,454,7))
    assertEquals(258,StepLocation.offset(17,196,414,452,454,7))
    assertEquals(0,StepLocation.offset(102,102,6,35,454,7))
    assertEquals(112,StepLocation.offset(112,84,95,305,576,7))
  }
  @Test fun rotateAndResizeUseAvailableWindowNotDisplayClass(){
    for((w,h) in listOf(915 to 337,598 to 322,800 to 1024,727 to 834)){
      val v=StageLayout.fit(DisplaySpec(720,1280,300),w,h,true)
      assertTrue(v.split)
      assertTrue(v.rowHeight+54<=h)
      for(big in listOf(true,false)){
        val height=v.frameHeight(big,false)
        assertTrue(height+24<=v.rowHeight)
        assertTrue(v.sideWidth(big)>=height*9/16)
        assertTrue(v.sheetWidth-v.sideWidth(big)-54>=285)
      }
    }
    for(w in listOf(314,352,424,512,560,600,710)){
      val v=StageLayout.fit(DisplaySpec(720,1280,300),w,806,true)
      assertFalse(v.split)
      assertTrue(v.sheetWidth<=w)
      assertTrue(v.frameHeight(true,false)*9/16+76<=w)
    }
    assertFalse(StageLayout.fit(DisplaySpec(720,1280,300),890,348,false).split)
  }
}
