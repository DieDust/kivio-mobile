package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WakeSheetFitTest {
  @Test fun smallLandscapeKeepsTheComposerAndRestoresTheHeaderAfterTyping(){
    assertEquals(WakeSheetFit(false,true),WakeSheetFit.measure(120,true,false,false))
    assertEquals(WakeSheetFit(false,false),WakeSheetFit.measure(172,true,false,false))
    assertEquals(WakeSheetFit(false,true),WakeSheetFit.measure(172,true,false,true))
    assertEquals(WakeSheetFit(true,false),WakeSheetFit.measure(360,false,false,true))
  }
  @Test fun reviewHasItsOwnControlsAndDoesNotUseTheCompactComposer(){
    assertEquals(WakeSheetFit(false,false),WakeSheetFit.measure(120,true,true,true))
    assertEquals(WakeSheetFit(true,false),WakeSheetFit.measure(476,true,true,true))
  }
  @Test fun aFullTouchTargetFitsAboveTheKeyboard(){
    for(h in 86..512)for(content in listOf(false,true)){
      val fit=WakeSheetFit.measure(h,true,false,content)
      val used=12+13+9+8+(if(fit.grip)30 else 0)+(if(fit.composerOnly)0 else 44)
      assertTrue(h-used>=44)
    }
  }
}
