package app.kivio.agent

import kotlin.math.*

/** All distances are fractions of travel. Work stops once the last ripple settles. */
internal class WaterMotion {
  private var target=Float.NaN
  private var velocity=0f
  private var heat=0f
  private var idle=0f
  private var press=0f
  private var dragging=false
  private var pulse=-1
  var position=0f
    private set
  var force=0f
    private set
  var phase=0f
    private set
  var splash=1f
    private set
  var scale=1f
    private set
  var strength=0f
    private set
  // 'air' is the fraction of headroom, independent of the selected stop.
  // The surface settles even if the finger is still resting on the end cap.
  var air=0f
    private set
  private var lifted=0f
  private var quiet=1f
  fun surface(front:Boolean,ripple:Float)=(-15f+air*((if(front)9f else 5.6f)-ripple)).coerceIn(-15f,2f)
  val flowing get()=press>.02f || position!=target || splash<1f || air>0f
  fun update(fraction:Float,held:Boolean,burst:Int,reduced:Boolean,elapsed:Float):Boolean {
    val goal=if(fraction.isFinite())fraction.coerceIn(0f,1f) else 0f
    if(target.isNaN()){position=goal;target=goal;pulse=burst}
    val dt=elapsed.coerceIn(.001f,.044f)
    val step=goal-target
    val moving=step!=0f || (held && !dragging) || pulse!=burst
    if(pulse!=burst){pulse=burst;splash=0f;idle=0f}
    if(step!=0f || dragging!=held || held)idle=0f
    dragging=held
    target=goal
    if(reduced){
      position=goal;velocity=0f;heat=0f;force=0f;press=0f
      strength=0f;scale=1f;splash=1f;idle=3f;quiet=1f;lifted=0f;air=0f
      return false
    }
    if(moving){
      quiet=0f
      air+=(1-air)*(1-exp(-19f*dt))
      lifted=air
    } else {
      quiet+=dt
      val ease=((quiet-.042f)/.82f).coerceIn(0f,1f)
      air=lifted*(1f-ease*ease*(3f-2f*ease))
    }
    idle+=dt
    phase=(phase+dt)%400f
    val x=position-goal
    val v=velocity+34f*x
    val decay=exp(-34f*dt)
    position=if(held)goal else (goal+(x+v*dt)*decay).coerceIn(0f,1f)
    velocity=if(held)0f else (velocity-34f*v*dt)*decay
    if(abs(position-goal)<.00018f && abs(velocity)<.02f){position=goal;velocity=0f}
    val impulse=(step/max(.006f,dt)*.26f).coerceIn(-1f,1f)
    force=(force*exp(-8f*dt)+impulse*.53f).coerceIn(-1f,1f)
    heat=min(1f,heat*exp(-5f*dt)+abs(impulse)*.38f)
    val wanted=if(held)1f else 0f
    press+=(wanted-press)*(1-exp(-21f*dt))
    splash=min(1f,splash+dt/.68f)
    val bang=if(splash==1f)0f else sin(splash*8.16814f)*exp(-splash*4)
    scale=1f+press*.085f+bang*.28f
    strength=.24f*max(0f,1f-idle*.5f)+heat+.34f*press
    return idle<2.25f || held || flowing
  }
}

// Each jet first stretches from the rail. Its neck thins before the bead
// separates and falls back. The origin stays on the rim when the thumb turns.
internal class SplashJet(private val vx:Float,private val vy:Float,private val delay:Float){
  var x=0f;private set
  var y=0f;private set
  var neck=0f;private set
  var radius=0f;private set
  var control=0f;private set
  fun update(width:Float,progress:Float):Boolean {
    val t=(progress-delay)*1.24f
    if(t<=0f || t>=1f)return false
    val origin=width-16
    x=origin+min(1f,(width-32f)/206f)*vx*t
    y=-7f+vy*t+187f*t*t
    if(y>9 || x<4 || x>width+11)return false
    val life=((t-.11f)/.29f).coerceIn(0f,1f)
    neck=1f-life*life*(3f-2f*life)
    control=-7f+vy*t*.58f
    radius=(1-t)*(if(vx< -130f)4.7f else 5.15f)*((9-y)/12).coerceIn(0f,1f)
    return true
  }
}
