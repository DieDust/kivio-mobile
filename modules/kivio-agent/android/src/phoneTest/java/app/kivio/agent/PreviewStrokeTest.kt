package app.kivio.agent
import org.junit.Assert.*
import org.junit.Test
class PreviewStrokeTest {
  @Test fun touchCannotOutliveItsTransformOrReturnToTheSameLayout(){
    val base=PreviewGeometry(DisplaySpec(720,1280,300),360,640,7,12,0,7L)
    fun end(g:PreviewGeometry?)=base.finish(g,80f,200f,81f,202f,130L,5)
    assertNotNull(end(base))
    listOf(null,base.copy(left=9),base.copy(top=40),base.copy(rotation=2),
      base.copy(width=361),base.copy(height=639),base.copy(generation=9L)).forEach{assertNull(end(it))}
  }
  @Test fun currentDisplayAndStableControlBoundsRequired(){
    val initial=ObservedPage("test",44,listOf(Control(1,"Apps","Button","list",false,"12,20,30,45","tap")),listOf("Apps"))
    val target=PreviewTarget(6,101,5,initial)
    assertTrue(target.matches(initial))
    assertFalse(target.matches(initial.copy(window=42)))
    assertFalse(target.matches(initial.copy(blocked=true)))
    assertFalse(target.matches(initial.copy(nodes=listOf(initial.nodes.first().copy(bounds="12,50,30,75")))))
    assertTrue(target.belongsTo(6,101,5))
    assertFalse(target.belongsTo(6,101,7))
    assertFalse(target.belongsTo(7,101,5))
    assertFalse(target.belongsTo(6,102,5))
  }
  @Test fun preciseAtBothSizesAndNoClicksInLetterboxing(){
    for((w,h) in listOf(180 to 320, 450 to 800, 450 to 1000, 500 to 800)){
      val s=PreviewStroke.from(DisplaySpec(720,1280,300),w,h,w/2f,h/2f,w/2f+1,h/2f,106,5)!!
      assertEquals(360f,s.x,.001f)
      assertEquals(640f,s.y,.001f)
      assertFalse(s.swipe)
    }
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),450,1000,10f,20f,200f,500f,133,6))
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),500,800,60f,100f,490f,500f,190,6))
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),450,800,450f,10f,450f,10f,80,6))
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),0,800,5f,10f,5f,10f,80,6))
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),450,800,5f,10f,5f,10f,1880,6))
    assertNull(PreviewStroke.from(DisplaySpec(720,1280,300),450,800,Float.NaN,5f,90f,10f,80,6))
  }
  @Test fun swipeStaysOnDeviceAndItsDurationIsBounded(){
    val s=PreviewStroke.from(DisplaySpec(720,1280,300),360,640,20f,520f,20f,150f,900,5)!!
    assertTrue(s.swipe)
    assertEquals(1040f,s.y,0f)
    assertEquals(300f,s.endY,0f)
    assertEquals(480L,s.duration)
  }
}
