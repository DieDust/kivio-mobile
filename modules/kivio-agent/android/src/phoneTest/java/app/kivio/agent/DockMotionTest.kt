package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DockMotionTest {
  private fun DockMotion.tick(mode:Int,width:Float=376f,left:Boolean=true,drag:Float=-1f,
      elapsed:Float=1/60f,reduced:Boolean=false)=frame(width,mode,left,drag,false,elapsed,reduced)
  private fun close(expected:Float,actual:Float)=assertEquals(expected.toDouble(),actual.toDouble(),.004)

  @Test fun physicalSizeAndTapCentersAgreeAtBothEnds() {
    for(w in listOf(245f,266f,350f,424f,724f)) for(left in listOf(true,false)){
      val m=DockMotion()
      m.tick(0,w,left)
      close(0f,m.length)
      close(24f,m.halfHeight)
      close(if(left)28f else w-28f,m.startX)
      m.tick(-1,w,left,reduced=true)
      close(144f,m.length)
      for(i in 0..3)close(i*48f,m.item(i))
      val bar=if(w>=268f)min(430f,w-68f)else w
      val pad=max(0f,(w-68f-bar)*.5f)
      for(index in 1..3){
        assertFalse(m.tick(index,w,left,reduced=true))
        close(0f,m.axisY)
        close(bar-56f,m.length)
        close(1f,m.opacity(3))
        val center=pad+4+(index+.5f)*(bar-8)/4
        close(if(left)center else w-center,m.startX+m.axisX*m.highlight)
        close(if(left)w-pad-28f else pad+28f,m.composeX)
        close(m.item(index),m.highlight)
        close(24f,m.halfHeight)
        close(if(w>=268f)1f else 0f,m.composeAlpha)
      }
    }
  }

  @Test fun verticalAndHorizontalAreOneContinuousTrajectory() {
    for(rate in listOf(30,60,90,120,144))for(w in listOf(260f,370f,424f,732f))for(left in listOf(true,false)){
      val m=DockMotion()
      m.tick(-1,w,left)
      var intermediates=0
      var previous=0f
      var playing=true
      repeat(rate){
        playing=m.tick(2,w,left,elapsed=1f/rate)
        if(m.horizontal in .04f..0.96f)intermediates++
        assertTrue(m.horizontal>=previous)
        assertTrue(m.startX in 27.99f..w-27.99f && m.startX+m.length*m.axisX in 27.99f..w-27.99f)
        assertTrue(m.length>=143.99f && m.slot>=47.99f)
        assertTrue(m.item(3)*-m.axisY<=144.01f)
        for(i in 0..3)close(1f,m.opacity(i))
        previous=m.horizontal
      }
      assertFalse(playing)
      assertTrue(intermediates>=rate*.18f)
      close(1f,m.horizontal)
      close(2f,m.index)
    }
  }

  @Test fun retargetInFlightDoesNotResetVelocityOrBlink() {
    val s=DockSpring()
    repeat(4){s.move(1f,18f,.016f)}
    val before=s.value
    val speed=s.speed
    s.move(0f,18f,0f)
    close(before,s.value)
    close(speed,s.speed)
    val m=DockMotion()
    m.tick(0)
    repeat(180){i->
      val dest=listOf(-1,3,0,2,1,0)[(i/7)%6]
      m.tick(dest,drag=if(i%3==0)i%4+.05f else -1f)
      close(1f,m.opacity(0))
      assertTrue(m.highlight-m.halfWidth >= -24.01f)
      assertTrue(m.highlight+m.halfWidth<=m.length+24.01f)
      assertTrue(m.startX.isFinite() && m.axisX.isFinite() && m.axisY.isFinite())
    }
    repeat(80){m.tick(0)}
    close(0f,m.length)
    close(0f,m.index)
    close(0f,m.opacity(1))
  }

  @Test fun movingFingerHasContinuousLagAndDoesNotSnapToASlot() {
    val m=DockMotion()
    m.tick(1)
    var at=1f
    for(i in 1..40){
      val desired=1f+i*.045f
      m.tick(1,drag=desired,elapsed=1/90f)
      assertTrue(at<m.index && m.index<desired && m.index>desired-.25f)
      assertTrue(m.halfWidth>m.slot/2)
      at=m.index
    }
    repeat(75){m.tick(3,elapsed=1/90f)}
    close(3f,m.index)
    close(m.slot/2,m.halfWidth)
    close(24f,m.halfHeight)
  }

  @Test fun nativeRefreshRateDoesNotChangeThePace() {
    val samples=listOf(30,60,90,120).map{rate->
      val m=DockMotion()
      m.tick(-1)
      repeat(rate/5){m.tick(1,elapsed=1f/rate)}
      m.horizontal
    }
    for(v in samples)close(samples.first(),v)
  }

  @Test fun rightHandedModeMirrorsEveryFrameIncludingWhenReversing(){
    for(w in listOf(246f,320f,424f,724f))for(rate in listOf(30,60,90,120)){
      val left=DockMotion()
      val right=DockMotion()
      for(mode in listOf(0,-1,3,1,-1,2,0,3)){
        repeat(rate/5){i->
          val drag=if(mode>0 && i<rate/10)i.toFloat()*23/rate else -1f
          left.tick(mode,w,true,drag,1f/rate)
          right.tick(mode,w,false,drag,1f/rate)
          close(w-left.startX,right.startX)
          close(w-left.composeX,right.composeX)
          close(left.length,right.length)
          close(-left.axisX,right.axisX)
          close(left.axisY,right.axisY)
          close(left.highlight,right.highlight)
          for(n in 0..3){
            close(w-left.startX-left.item(n)*left.axisX,right.startX+right.item(n)*right.axisX)
            close(left.opacity(n),right.opacity(n))
          }
        }
      }
    }
  }

  @Test fun aSlowMountCannotSkipTheFirstPartOfATurn() {
    for (w in listOf(320f,424f,724f)) {
      val m=DockMotion()
      m.tick(-1,w)
      m.tick(1,w,elapsed=.21f)
      assertTrue(m.horizontal in 0f..0.04f)
      assertTrue(m.length*m.axisX<11f)
      var lastX=m.length*m.axisX
      repeat(30) {
        m.tick(1,w,elapsed=.032f)
        val x=m.length*m.axisX
        assertTrue(x>=lastX-.01f)
        assertTrue(x-lastX < (if(w==724f)83f else 72f))
        lastX=x
      }
      close(1f,m.horizontal)
    }
  }

  @Test fun changingDirectionDoesNotDiscardAcceleration() {
    val spring=DockSpring(glide=true)
    repeat(4){spring.move(1f,18.5f,.016f)}
    val h=.0001f
    val v=spring.speed
    spring.move(1f,18.5f,h)
    val v1=spring.speed
    spring.move(0f,18.5f,h)
    assertTrue(v1>v)
    assertTrue(spring.speed>v1)
    assertTrue(abs((spring.speed-v1)-(v1-v)) < .0002f)
    repeat(110){spring.move(0f,18.5f,.01f)}
    close(0f,spring.value)
    close(0f,spring.speed)
  }

  @Test fun reducedMotionTakesEffectMidGesture() {
    val m=DockMotion()
    m.tick(-1)
    repeat(5){m.tick(3,drag=it*.6f)}
    assertFalse(m.tick(3,reduced=true))
    close(1f,m.horizontal)
    close(3f,m.index)
    close(0f,m.pressure)
    assertFalse(m.tick(0,reduced=true))
    close(0f,m.length)
    close(0f,m.composeAlpha)
  }
}
