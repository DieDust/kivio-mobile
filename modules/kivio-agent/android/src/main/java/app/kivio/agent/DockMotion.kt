package app.kivio.agent

import kotlin.math.*

/** Single critically damped trajectory, in density-independent units. Re-targeting
 * keeps its current velocity, including when a gesture interrupts the transition. */
internal class DockSpring(private val glide:Boolean=false) {
  var value=0f
    private set
  var speed=0f
    private set
  private var acceleration=0f
  fun snap(target:Float) { value=target; speed=0f; acceleration=0f }
  fun move(target:Float,frequency:Float,seconds:Float):Boolean {
    val delta=value-target
    if(delta==0f && speed==0f && acceleration==0f)return false
    val v=speed+frequency*delta
    val decay=exp(-frequency*seconds)
    if(glide){
      // Exact third-order critically damped solution. The long edge has a
      // gentle takeoff and can reverse without discontinuous acceleration.
      val a=acceleration+frequency*(speed+v)
      val position=delta+(v+.5f*a*seconds)*seconds
      val slope=v+a*seconds
      value=target+position*decay
      speed=(slope-frequency*position)*decay
      acceleration=(a-frequency*(2f*slope-frequency*position))*decay
    }else{
      value=target+(delta+v*seconds)*decay
      speed=(speed-frequency*v*seconds)*decay
    }
    if(abs(value-target)<.0007f && abs(speed)<.016f && abs(acceleration)<.35f){
      snap(target)
      return false
    }
    return true
  }
}

/** The four upright glyphs share one axis, glass track and moving highlight.
 * State -1 is the expanded chat menu, 0 the compact one, 1–3 the other tabs. */
internal class DockMotion {
  private val reveal=DockSpring(glide=true)
  private val turn=DockSpring(glide=true)
  private val cursor=DockSpring()
  private val touch=DockSpring()
  private val button=DockSpring()
  private var initialized=false

  var startX=0f; private set
  var axisX=0f; private set
  var axisY=0f; private set
  var length=0f; private set
  var slot=48f; private set
  var highlight=0f; private set
  var halfWidth=24f; private set
  var halfHeight=24f; private set
  var composeX=0f; private set
  var composeAlpha=0f; private set
  var composeScale=1f; private set
  var horizontal=0f; private set
  var index=0f; private set
  var pressure=0f; private set

  fun item(i:Int)=max(0f,(slot-48f)*.5f)+slot*i
  fun opacity(i:Int):Float {
    if(i==0)return 1f
    // Items never pile up at the anchor when the shell contracts.
    return smooth((length-item(i)+24f)/24f)
  }
  private fun smooth(t:Float):Float {val k=t.coerceIn(0f,1f);return k*k*(3f-2f*k)}

  fun frame(width:Float,mode:Int,fromLeft:Boolean,drag:Float,composing:Boolean,
            elapsed:Float,reduceMotion:Boolean):Boolean {
    val pressed=drag.isFinite() && drag>=-.1f
    // Don't skip across the diagonal after a costly view mount. Pointer
    // tracking still runs in real time on a slow device.
    val dt=elapsed.coerceIn(0f,.05f)
    var running=false
    fun step(s:DockSpring,dest:Float,frequency:Float) {
      if(!initialized || reduceMotion)s.snap(dest)
      else if(s.move(dest,frequency,if(s===turn || s===reveal)min(dt,.034f) else dt))running=true
    }
    // If the pill is already closed, choose its next direction while it is round.
    if(reveal.value<.002f && mode!=0)turn.snap(if(mode>0)1f else 0f)
    step(turn,if(mode>0)1f else 0f,if(mode==0)19f else 18.5f)
    step(reveal,if(mode!=0)1f else 0f,if(mode==0)23f else 28f)
    step(cursor,if(pressed)drag.coerceIn(-.07f,3.07f) else max(0,mode).toFloat(),if(pressed)38f else 24f)
    step(touch,if(pressed)1f else 0f,if(pressed)34f else 22f)
    step(button,if(composing)1f else 0f,32f)
    initialized=true

    val w=max(56f,width)
    val canCompose=w>=268f
    val bar=if(canCompose)min(430f,w-68f) else w
    val inset=max(0f,(w-bar-68f)/2)
    horizontal=turn.value.coerceIn(0f,1f)
    // A straight angular sweep throws a long horizontal bar across a tablet
    // in the first few frames. Ease the wide end over its longer arc.
    val eccentricity=(1f-144f/(bar-56f).coerceAtLeast(144f))*.78f
    val angle=horizontal*(1f-eccentricity*(1f-horizontal))*(PI.toFloat()/2)
    val travel=reveal.value.coerceIn(0f,1f)
    // Elliptical travel keeps the 48dp gaps while rotating through the diagonal.
    val dx=(bar-56f)*sin(angle)
    val dy=-144f*cos(angle)
    val distance=hypot(dx,dy)
    axisX=(if(fromLeft)1f else -1f)*(if(distance<.001f)1f else dx/distance)
    axisY=if(distance<.001f)0f else dy/distance
    length=distance*travel
    slot=48f+((distance+48f)/4-48f)*travel
    // Mirror the anchor, sweep and hit order; never slide the root tab
    // through every icon on the way to the other side of the phone.
    val edgeX=(28f+inset*sin(angle)*travel).coerceIn(28f,max(28f,w-28f-length*abs(axisX)))
    startX=if(fromLeft)edgeX else w-edgeX
    pressure=if(reduceMotion)0f else touch.value.coerceIn(0f,1f)
    index=cursor.value.coerceIn(-.07f,3.07f)
    val lag=min(.135f,abs(cursor.speed)*.015f)*pressure
    halfWidth=min((length+48f)/2,slot*.5f*(1f+pressure*.034f+lag))
    halfHeight=24f*(1f-.035f*pressure-lag*.21f)
    val edge=halfWidth-24f
    val ideal=item(0)+slot*index
    highlight=ideal.coerceIn(edge,max(edge,length-edge))
    composeX=if(fromLeft)w-inset-28f else inset+28f
    composeAlpha=if(canCompose)smooth((horizontal*travel-.45f)/.55f) else 0f
    composeScale=if(reduceMotion)1f else .78f+.22f*composeAlpha-.085f*button.value
    return running
  }
}
