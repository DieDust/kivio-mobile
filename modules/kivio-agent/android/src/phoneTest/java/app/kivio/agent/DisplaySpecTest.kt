package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DisplaySpecTest {
  @Test fun tallPhonesLayOutTheAppAtNineBySixteenBeforeCapture(){
    val pixel=DisplaySpec.virtual(1344,2992,480)
    assertEquals(DisplaySpec(1344,2389,480),pixel)
    assertEquals(DisplaySpec(1080,1920,420),DisplaySpec.virtual(1080,2520,420))
    assertEquals(DisplaySpec(1080,1800,420),DisplaySpec.virtual(1080,1800,420))
    assertEquals(DisplaySpec(2992,1344,480),DisplaySpec.virtual(2992,1344,480))
    assertEquals(DisplaySpec(1840,2208,420),DisplaySpec.virtual(1840,2208,420))
    assertEquals(810,pixel.imageWidth)
    assertEquals(1440,pixel.imageHeight)
    val fit=MiniFit.fit(pixel,1284,2740,3f)
    val resting=fit.at(fit.resting)
    assertEquals(288*3,resting.frameHeight)
    assertEquals(174*3,resting.width)
    assertTrue(resting.width>fit.small.width && resting.width<fit.large.width)
    val stroke=PreviewStroke.from(pixel,189,336,47.25f,84f,141.75f,252f,200,6)!!
    assertEquals(336f,stroke.x,.1f)
    assertEquals(597.25f,stroke.y,.1f)
    assertEquals(1008f,stroke.endX,.1f)
    assertEquals(1791.75f,stroke.endY,.1f)
    for(i in 0..100){
      val size=fit.at(i/100f)
      assertTrue(kotlin.math.abs(size.width-2*MiniFit.EDGE*3-pixel.frameWidth(size.frameHeight))<=1)
    }
    val detail=StageLayout.fit(pixel,390,820,true)
    assertEquals(336,detail.frameHeight(false,false))
    assertTrue(detail.frameHeight(true,false)>336)
    assertTrue(StageLayout.fit(pixel,360,497,true).frameHeight(false,true)<=195)
  }
  @Test fun aPreviewNeverChangesAppDensityOrTouchCoordinates(){
    val pixel=DisplaySpec.match(1344,2992,480)
    assertEquals(DisplaySpec(1344,2992,480),pixel)
    assertEquals(1440,pixel.imageHeight)
    for(s in listOf(pixel,DisplaySpec.match(2992,1344,480),DisplaySpec.match(2208,1840,420),DisplaySpec.match(2560,3840,500))){
      assertTrue(s.width.toLong()*s.height<=DisplaySpec.MAX_PIXELS)
      assertTrue(maxOf(s.imageWidth,s.imageHeight)<=1440)
      for((w,h) in listOf(440 to 520,312 to 800,1000 to 490)){
        val g=PreviewGeometry(s,w,h,7,11,0,1)
        val tap=g.finish(g,w/2f,h/2f,w/2f,h/2f,90,6)!!
        assertEquals(s.width/2f,tap.x,.1f)
        assertEquals(s.height/2f,tap.y,.1f)
        assertNull(g.finish(g.copy(spec=DisplaySpec(1024,768,240)),1f,2f,1f,2f,50,6))
      }
    }
    assertNull(PreviewStroke.from(pixel,530,510,5f,40f,6f,41f,100,8))
    assertTrue(runCatching{DisplaySpec.match(100,0,0)}.isFailure)
  }

  @Test fun miniResizesFromEitherDockAndFitsLandscape(){
    for((w,h) in listOf(1212 to 2496,2880 to 1140,1400 to 1992,844 to 384,410 to 466)){
      for(s in listOf(DisplaySpec(1344,2992,480),DisplaySpec(2992,1344,480),DisplaySpec(1024,768,240))){
        val fit=MiniFit.fit(s,w,h,if(w>1000)3f else 1f)
        assertTrue(fit.resting in 0f..1f)
        val rim=MiniFit.CHROME*(if(w>1000)3 else 1)
        for(size in listOf(fit.small,fit.at(fit.resting),fit.large)){
          assertTrue(kotlin.math.abs(size.width-rim-s.frameWidth(size.frameHeight))<=1)
          assertTrue(size.frameHeight+rim<=h)
        }
        assertEquals(fit.small,fit.at(-1f))
        assertEquals(fit.large,fit.at(2f))
        assertTrue(fit.large.width<=w)
        assertTrue(fit.large.frameHeight+MiniFit.CHROME*(if(w>1000)3 else 1)<=h)
        assertTrue(fit.dx>=0 && fit.dy>=0)
        if(fit.dx>0)assertEquals(.5f,fit.drag(0f,fit.dx*.5f,0f),.001f)
        if(fit.dy>0)assertEquals(.5f,fit.drag(1f,0f,-fit.dy*.5f),.001f)
        val sheet=StageLayout.fit(s,w,h,true)
        if(sheet.split)assertTrue(sheet.sheetWidth-sheet.sideWidth(true)>=330)
        else assertTrue(s.frameWidth(sheet.frameHeight(true,false))<=sheet.sheetWidth)
      }
    }
  }

  @Test fun interruptedEffectsAreClosedOnceAndCannotBeReplayed(){
    val turn=JSONObject().put("task","task1").put("retryTask",true).put("messagePolicy","sensitive")
    assertTrue(InterruptedTask.recover(turn))
    assertTrue(turn.getString("text").contains("避免重复"))
    assertFalse(turn.getBoolean("completed"))
    assertFalse(turn.has("retryTask"))
    assertFalse(InterruptedTask.recover(turn))
    assertFalse(InterruptedTask.recover(JSONObject().put("task","done").put("reported",true)))
    assertFalse(InterruptedTask.recover(JSONObject().put("prompt","running")))
  }
}
