package app.kivio.agent

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import org.json.JSONArray
import kotlin.math.*

/** Native paint only. Gestures, role/keyboard actions, default and model writes stay in EffortSlider. */
class PhoneLiquidView(context:Context,appContext:AppContext):ExpoView(context,appContext) {
  private val density=resources.displayMetrics.density
  private val p=Paint(Paint.ANTI_ALIAS_FLAG)
  private val fluid=Path()
  private val clip=Path()
  private val sparkle=Path()
  private val water=WaterMotion()
  private val jets=arrayOf(SplashJet(-207f,-128f,.008f),SplashJet(-116f,-180f,.042f),
    SplashJet(-32f,-195f,0f),SplashJet(33f,-145f,.023f))
  private var first=0
  private var middle=0
  private var last=0
  private var bed=0
  private var muted=0
  private var rim=0
  private var neutral=false
  private var count=0
  private var dark=false
  private var stamp=0L
  private var spectrum:LinearGradient?=null
  private val glass=LinearGradient(0f,-15f,0f,15f,
    intArrayOf(0x2119173f,0x2effffff,0x03ffffff,0x161e0d44,0x40ffffff),
    floatArrayOf(0f,.16f,.55f,.86f,1f),Shader.TileMode.CLAMP)
  private val beam=RadialGradient(0f,0f,30f,0x75ffffff,0x00ffffff,Shader.TileMode.CLAMP)
  // A stationary, neutral contact shadow. Using only rounded contours keeps
  // the same falloff at both caps without an offscreen blur or mirror shader.
  private val halo=RadialGradient(0f,2f,28f,intArrayOf(0x35081530,0x30081530,0x00081530),
    floatArrayOf(0f,.53f,1f),Shader.TileMode.CLAMP)
  var held=false
    set(v){field=v;invalidate()}
  var fraction=0f
    set(v){field=v;invalidate()}
  var burst=0
    set(v){field=v;invalidate()}
  var reduced=false
    set(v){field=v;invalidate()}
  init {
    setWillNotDraw(false)
    isFocusable=false
    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
  }

  fun palette(raw:String){
    val a=JSONArray(raw)
    first=a.getInt(0);middle=a.getInt(1);last=a.getInt(2)
    bed=a.getInt(3);muted=a.getInt(4);rim=a.getInt(5)
    neutral=a.getBoolean(6);count=a.getInt(7).coerceIn(1,24);dark=a.getBoolean(8)
    spectrum=null
    invalidate()
  }

  private fun ink(color:Int,opacity:Float=1f,stroke:Float=0f,shader:Shader?=null){
    p.shader=shader
    p.color=color
    p.alpha=(Color.alpha(color)*opacity.coerceIn(0f,1f)).roundToInt()
    p.style=if(stroke>0f)Paint.Style.STROKE else Paint.Style.FILL
    p.strokeWidth=stroke
  }
  private fun star(c:Canvas,x:Float,y:Float,r:Float){
    val k=r*.2f
    sparkle.rewind()
    sparkle.moveTo(x,y-r)
    sparkle.lineTo(x+k,y-k);sparkle.lineTo(x+r,y)
    sparkle.lineTo(x+k,y+k);sparkle.lineTo(x,y+r)
    sparkle.lineTo(x-k,y+k);sparkle.lineTo(x-r,y)
    sparkle.lineTo(x-k,y-k);sparkle.close()
    c.drawPath(sparkle,p)
  }
  private fun wave(c:Canvas,w:Float,at:Float,front:Boolean,alpha:Float){
    val speed=water.phase*(if(front)3.7f else -2.9f)
    val amp=(if(front)1.7f else 2.3f)+water.strength*2.4f
    val impact=(1-water.splash)*(1-water.splash)*8
    fluid.rewind()
    for(i in 0..44){
      val x=w*i/44
      val u=(at-x)/w
      val bulge=water.force*7*exp(-abs(u)*7)
      val d=(w-16f-x)/w-water.splash*1.45f
      val wake=cos(d*25)*impact*exp(-d*d*12f)
      val h=amp*(sin(x*.047f-speed+(if(front)0f else 2.4f))+.35f*sin(x*.079f+speed))
      val y=water.surface(front,h+bulge+wake)
      if(i==0)fluid.moveTo(x,y) else fluid.lineTo(x,y)
    }
    ink(Color.WHITE,.55f*water.air*alpha,if(front).85f else .68f)
    c.drawPath(fluid,p)
    fluid.lineTo(w,16f);fluid.lineTo(0f,16f);fluid.close()
    ink(Color.WHITE,alpha*(if(front)1f else .67f),shader=spectrum)
    c.drawPath(fluid,p)
  }

  private fun crest(c:Canvas,w:Float,at:Float) {
    for((i,jet) in jets.withIndex()){
      if(!jet.update(w,water.splash))continue
      val cx=at+(jet.x-at)*.42f
      val hue=if(i%2==0)middle else last
      val r=jet.radius
      if(jet.neck>.006f){
        val foot=jet.neck*12f
        val tip=jet.neck*r*.78f
        fluid.rewind()
        fluid.moveTo(at-foot,-7f)
        fluid.quadTo(cx-tip,jet.control,jet.x-tip,jet.y)
        fluid.lineTo(jet.x+tip,jet.y)
        fluid.quadTo(cx+tip,jet.control,at+foot,-7f)
        fluid.close()
        ink(hue,.86f*jet.neck)
        c.drawPath(fluid,p)
        fluid.rewind()
        fluid.moveTo(at-foot*.45f,-7f)
        fluid.quadTo(cx-tip*.35f,jet.control,jet.x-tip*.4f,jet.y)
        ink(Color.WHITE,.63f*jet.neck,jet.neck*1.15f)
        c.drawPath(fluid,p)
      }
      ink(hue,.94f);c.drawCircle(jet.x,jet.y,r,p)
      ink(Color.WHITE,.89f);c.drawCircle(jet.x-r*.28f,jet.y-r*.28f,r*.42f,p)
    }
  }

  private fun scatter(c:Canvas,w:Float){
    val at=w-16f
    val a=water.splash
    if(a>=1f)return
    crest(c,w,at)
    val pulse=1-(1-a)*(1-a)*(1-a)
    ink(middle,.65f*(1-pulse),2.5f-2*pulse)
    c.drawCircle(at,0f,15f+pulse*17f,p)
    for(i in 0 until 24){
      val t=((a-i%4*.027f)*1.16f).coerceIn(0f,1f)
      if(t<=0 || t>=1)continue
      val theta=-PI.toFloat()*(.035f+((i*11+2)%25)*.038f)
      val speed=86f+(i*43)%105
      val x=at+(speed*cos(theta)-55)*t
      val y=max(-181f,speed*sin(theta)-9)*t+155*t*t
      if(y>27 || x>w+12 || x<0)continue
      val r=(1-t)*(1.3f+((i*7)%9)*.41f)*((29-y)/15).coerceIn(0f,1f)
      if(i%4==0){
        ink(middle);star(c,x,y,r*2.25f)
        ink(first,.8f,.55f);star(c,x,y,r*2.25f)
      }else if(r>.25f){
        ink(last);c.drawCircle(x,y,r,p)
        ink(Color.WHITE,.87f);c.drawCircle(x-r*.28f,y-r*.28f,r*.43f,p)
      }
    }
  }
  override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
    super.onSizeChanged(w,h,oldw,oldh)
    spectrum=null
  }
  override fun onDraw(canvas:Canvas) {
    super.onDraw(canvas)
    val w=width/density-36f
    if(w<33f || count==0)return
    val now=SystemClock.uptimeMillis()
    val running=water.update(fraction,held,burst,reduced,if(stamp==0L).016f else (now-stamp)*.001f)
    stamp=if(running)now else 0
    if(spectrum==null)spectrum=LinearGradient(0f,0f,w,0f,intArrayOf(first,middle,last),
        floatArrayOf(0f,.61f,1f),Shader.TileMode.CLAMP)
    canvas.save()
    canvas.scale(density,density)
    canvas.translate(18f,height/(2*density))
    val at=16f+(w-32f)*water.position
    val end=if(neutral)w else min(w,at+16f)
    val opacity=if(!neutral)1f else if(dark).35f else .2f
    for(i in 0..4){
      val radius=15f+i*1.45f
      ink(0xff10203b.toInt(),(5-i)*.006f)
      canvas.drawRoundRect(16f-radius,1.5f-radius,w-16f+radius,1.5f+radius,radius,radius,p)
    }
    ink(bed)
    canvas.drawRoundRect(0f,-15f,w,15f,15f,15f,p)
    canvas.save()
    clip.rewind();clip.addRoundRect(0f,-15f,end,15f,15f,15f,Path.Direction.CW)
    canvas.clipPath(clip)
    ink(Color.WHITE,(if(water.air==0f)1f else .5f)*opacity,shader=spectrum)
    canvas.drawRect(0f,-15f,end,15f,p)
    if(water.air>0f){wave(canvas,w,at,false,opacity);wave(canvas,w,at,true,opacity)}
    val shine=at-18f-((water.phase*.65f)%1)*(at+25)
    canvas.save()
    canvas.translate(shine,0f)
    ink(Color.WHITE,opacity,shader=beam);canvas.drawCircle(0f,0f,30f,p)
    canvas.restore()
    if(water.splash<1f){
      canvas.save()
      canvas.translate(end*(1-water.splash).pow(3),0f)
      ink(Color.WHITE,1-water.splash,shader=beam);canvas.drawCircle(0f,0f,30f,p)
      canvas.restore()
    }
    for(i in 0..26){
      val x=w*(((i*13+1)/29f+water.phase*(.054f+i%5*.009f))%1f)
      val y=(i*7)%17-5+sin(water.phase*3+i)*2
      val l=.5f+.5f*sin(water.phase*(2+i%5)+i*2.1f)
      if(i%5==0){
        ink(Color.WHITE,.93f*opacity);star(canvas,x,y,1.7f+l*2.2f)
      }else{
        ink(Color.WHITE,.6f*opacity);canvas.drawCircle(x,y,.44f+.9f*l,p)
      }
    }
    canvas.restore()
    ink(Color.WHITE,shader=glass)
    canvas.drawRoundRect(0f,-15f,w,15f,15f,15f,p)
    ink(rim,if(dark).13f else .06f,.75f)
    canvas.drawRoundRect(0f,-15f,w,15f,15f,15f,p)
    for(i in 0 until count){
      val x=if(count==1)w-16f else 16f+(w-32f)*i/(count-1)
      if(x<=at)ink(Color.WHITE,.95f) else ink(muted,.52f)
      canvas.drawCircle(x,0f,2.2f,p)
    }
    scatter(canvas,w)
    canvas.translate(at,0f)
    canvas.scale(water.scale+.08f*abs(water.force),water.scale-.055f*abs(water.force))
    ink(Color.WHITE,shader=halo);canvas.drawCircle(0f,2.1f,28f,p)
    ink(Color.WHITE);canvas.drawCircle(0f,0f,17f,p)
    ink(0x20141d35,1f,.5f);canvas.drawCircle(0f,0f,17f,p)
    ink(middle);canvas.drawCircle(0f,0f,4.5f,p)
    ink(Color.WHITE,.6f);canvas.drawCircle(-1.5f,-1.5f,1.35f,p)
    canvas.restore()
    if(running && isShown && isAttachedToWindow){
      if(water.flowing)postInvalidateOnAnimation() else postInvalidateDelayed(40)
    }
  }
}
