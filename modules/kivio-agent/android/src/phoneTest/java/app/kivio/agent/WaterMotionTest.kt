package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WaterMotionTest{
  @Test fun splashStretchesThenSeparatesWithinTheOverlay(){
    for(width in listOf(62f,124f,304f,540f)){
      val jet=SplashJet(-207f,-128f,.008f)
      assertFalse(jet.update(width,0f))
      assertTrue(jet.update(width,.095f))
      assertEquals(1f,jet.neck,.001f)
      val first=jet.x
      assertTrue(jet.update(width,.34f))
      assertTrue(jet.x<first && jet.neck<.001f)
      for(i in 0..120)if(jet.update(width,i/120f)){
        assertTrue(jet.y in -76f..27f && jet.x in 0f..width)
        assertTrue(jet.radius in 0f..5.2f && jet.neck in 0f..1f)
      }
      assertFalse(jet.update(width,1f))
    }
  }
  @Test fun fillsToTopAtEveryStopEvenWhileFingerRests(){
    for(held in listOf(true,false))for(goal in listOf(.25f,.5f,1f)){
      val m=WaterMotion()
      m.update(0f,false,0,false,.016f)
      repeat(30){m.update(goal*(it+1)/30,true,0,false,.016f)}
      assertTrue(m.air>.9f)
      var before=m.air
      repeat(80){
        m.update(goal,held,0,false,.016f)
        assertTrue(m.air<=before)
        before=m.air
      }
      assertEquals(goal,m.position)
      assertEquals(0f,m.air)
      for(r in -20..20)assertEquals(-15f,m.surface(true,r.toFloat()))
      m.update(0f,true,1,true,.016f)
      assertEquals(0f,m.air)
    }
  }
  @Test fun followsFingerAndSettles(){
    val m=WaterMotion()
    m.update(1f,false,0,false,.016f)
    assertEquals(1f,m.splash)
    m.update(.625f,true,0,false,.016f)
    assertEquals(.625f,m.position)
    m.update(1f,true,1,false,.016f)
    assertTrue(m.splash<1)
    repeat(200){m.update(.75f,false,1,false,.016f)}
    assertFalse(m.update(.75f,false,1,false,.016f))
    assertEquals(.75f,m.position)
    assertFalse(m.update(1f,true,2,true,.016f))
    assertEquals(1f,m.scale)
    assertEquals(1f,m.splash)
  }
}
