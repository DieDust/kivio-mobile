package app.kivio.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.animation.AnimationUtils
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import org.json.JSONArray
import kotlin.math.*

/** Paint-only view. The React Native siblings own taps, drags and TalkBack
 * semantics. No second set of icons, no per-frame JS layout or bitmap capture. */
class PhoneDockView(context:Context,appContext:AppContext):ExpoView(context,appContext) {
  private val motion=DockMotion()
  private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    strokeCap=Paint.Cap.ROUND
    strokeJoin=Paint.Join.ROUND
    textAlign=Paint.Align.CENTER
  }
  private val medium=Typeface.create("sans-serif-medium",Typeface.NORMAL)
  private val bold=Typeface.create("sans-serif",Typeface.BOLD)
  private val titles=arrayOf("对话","Bots","任务","设置")
  private val home=path("M20.25 14.25a2.75 2.75 0 0 1-2.75 2.75H8.1l-4.35 3.5V6.5A2.75 2.75 0 0 1 6.5 3.75h11a2.75 2.75 0 0 1 2.75 2.75z")
  private val lines=path("M8.5 9.5h7M8.5 13h4.5")
  private val stand=path("M12 16.5V20.5M8 20.5H16")
  private val sliders=path("M4 7.5h9.5M17.5 7.5H20M4 16.5h3.5M11.5 16.5H20")
  private val compose=path("M11 4H6.5A2.5 2.5 0 0 0 4 6.5v11A2.5 2.5 0 0 0 6.5 20h11a2.5 2.5 0 0 0 2.5-2.5V13M17.2 3.3a1.9 1.9 0 0 1 2.7 2.7L12 13.9l-3.4.7.7-3.4z")
  private fun path(s:String):Path=checkNotNull(PathParser.createPathFromPathData(s))

  private var glass=0xf6f6f6f8.toInt()
  private var border=0x2018181b
  private var active=Color.WHITE
  private var ink=0xff1c1c1e.toInt()
  private var neutral=0xff63636a.toInt()
  private var shade=0x2218181b
  private var outside:Penumbra?=null
  private var inside:Penumbra?=null
  private var stamp=0L
  private var density=resources.displayMetrics.density
  private var font=1f
  var mode=0
    set(v){
      val next=v.coerceIn(-1,3)
      if(field==next)return
      // Time spent inflating the destination must not advance a new rotation.
      if((field>0)!=(next>0))stamp=0L
      field=next
      invalidate()
    }
  var fromLeft=true
    set(v){field=v;invalidate()}
  var drag=-1f
    set(v){field=v;invalidate()}
  var composing=false
    set(v){field=v;invalidate()}
  var reduced=false
    set(v){field=v;invalidate()}

  init {
    setWillNotDraw(false)
    isFocusable=false
    importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
  }

  private val symbols=IntArray(4){it}

  fun palette(raw:String) {
    val a=JSONArray(raw)
    glass=a.getInt(0)
    border=a.getInt(1)
    active=a.getInt(2)
    ink=a.getInt(3)
    neutral=a.getInt(4)
    if(shade!=a.getInt(5)){
      shade=a.getInt(5)
      outside=null
      inside=null
    }
    for(i in titles.indices){
      titles[i]=a.getString(i+6)
      symbols[i]=a.optInt(i+10, i).coerceIn(0,3)
    }
    invalidate()
  }

  private fun fill(color:Int,opacity:Float=1f) {
    paint.style=Paint.Style.FILL
    paint.color=color
    if(opacity<1)paint.alpha=(Color.alpha(color)*opacity).roundToInt().coerceIn(0,255)
  }
  private fun stroke(width:Float,color:Int,opacity:Float=1f) {
    fill(color,opacity)
    paint.strokeWidth=width
    paint.style=Paint.Style.STROKE
  }

  /** Rasterize just two small, soft shadows, once per palette. The middle
   * strip stretches along the track. Caps and radius never get distorted by
   * the width animation, including when the thumb is stretched by a drag. */
  private class Penumbra(radius:Int,blur:Float,lift:Float,color:Int){
    private val margin=16
    private val half=radius+margin
    private val texture=Bitmap.createBitmap(half*4+4,half*4,Bitmap.Config.ARGB_8888)
    private val start=Rect(0,0,half*2,half*4)
    private val middle=Rect(half*2,0,half*2+4,half*4)
    private val end=Rect(half*2+4,0,half*4+4,half*4)
    private val dst=RectF()
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    init{
      val brush=Paint(Paint.ANTI_ALIAS_FLAG)
      brush.setShadowLayer(blur*2,0f,lift*2,color)
      val c=Canvas(texture)
      val p=margin*2f
      val d=radius*2f
      c.drawRoundRect(p,p,texture.width-p,texture.height-p,d,d,brush)
      brush.clearShadowLayer()
      brush.xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR)
      c.drawRoundRect(p,p,texture.width-p,texture.height-p,d,d,brush)
    }
    fun draw(c:Canvas,left:Float,right:Float,r:Float,alpha:Float) {
      ink.alpha=(255f*alpha).roundToInt().coerceIn(0,255)
      val a=left+r
      val b=right-r
      val h=r+margin
      dst.set(a-h,-h,a,h)
      c.drawBitmap(texture,start,dst,ink)
      if(b>a){
        dst.set(a,-h,b,h)
        c.drawBitmap(texture,middle,dst,ink)
      }
      dst.set(b,-h,b+h,h)
      c.drawBitmap(texture,end,dst,ink)
    }
  }

  private fun Canvas.pill(left:Float,right:Float,r:Float,inner:Boolean=false,alpha:Float=1f) {
    if(alpha<.001f)return
    val shadow=if(inner)inside?:Penumbra(24,3.5f,1.25f,shade).also{inside=it}
      else outside?:Penumbra(28,10f,4f,shade).also{outside=it}
    shadow.draw(this,left,right,r,alpha*if(inner).69f else .81f)
    fill(if(inner)active else glass,alpha)
    drawRoundRect(left,-r,right,r,r,r,paint)
    stroke(1f/density,border,alpha*(if(inner).77f else 1f))
    drawRoundRect(left,-r,right,r,r,r,paint)
  }

  private fun Canvas.symbol(i:Int,opacity:Float,selected:Float) {
    val color=ColorUtils.blendARGB(neutral,ink,selected)
    val hole=ColorUtils.blendARGB(color,ColorUtils.compositeColors(active,glass),selected)
    val weight=1.84f+.26f*selected
    save()
    translate(0f,-7.4f)
    val s=(19f+.7f*motion.pressure*selected)/24f
    scale(s,s)
    translate(-12f,-12f)
    stroke(weight,color,opacity)
    when(symbols[i]){
      0->{
        drawPath(home,paint)
        if(selected>.01f) {
          fill(color,selected*opacity)
          drawPath(home,paint)
          stroke(1.8f,hole,selected*opacity)
          drawPath(lines,paint)
        }
      }
      1->{
        drawLine(12f,3.5f,12f,6.5f,paint)
        drawRoundRect(3.5f,6.5f,20.5f,19.5f,4.5f,4.5f,paint)
        fill(color,selected*opacity)
        drawRoundRect(3.5f,6.5f,20.5f,19.5f,4.5f,4.5f,paint)
        fill(hole,opacity)
        drawCircle(9.25f,13f,1.26f,paint)
        drawCircle(14.75f,13f,1.26f,paint)
      }
      2->{
        drawPath(stand,paint)
        drawRoundRect(2.5f,3.5f,21.5f,16.5f,2.3f,2.3f,paint)
        fill(color,selected*opacity)
        drawRoundRect(2.5f,3.5f,21.5f,16.5f,2.3f,2.3f,paint)
      }
      else->{
        drawPath(sliders,paint)
        drawCircle(15.5f,7.5f,2.1f,paint)
        drawCircle(9.5f,16.5f,2.1f,paint)
        fill(color,selected*opacity)
        drawCircle(15.5f,7.5f,2.1f,paint)
        drawCircle(9.5f,16.5f,2.1f,paint)
      }
    }
    restore()
    fill(color,opacity)
    paint.typeface=if(selected>.68f)bold else medium
    paint.textSize=11f*font
    drawText(titles[i],0f,14.7f+(font-1f)*4f,paint)
  }

  override fun onDraw(canvas:Canvas) {
    super.onDraw(canvas)
    density=resources.displayMetrics.density
    font=resources.configuration.fontScale.coerceIn(.95f,1.18f)
    val now=AnimationUtils.currentAnimationTimeMillis()
    val elapsed=if(stamp==0L)1/120f else (now-stamp)/1000f
    val moving=motion.frame(width/density-32f,mode,fromLeft,drag,composing,elapsed,
      reduced || !ValueAnimator.areAnimatorsEnabled())
    stamp=if(moving)now else 0L
    canvas.save()
    canvas.scale(density,density)
    canvas.translate(16f,height/density-44f)
    canvas.save()
    canvas.translate(motion.startX,0f)
    canvas.save()
    canvas.rotate(atan2(motion.axisY,motion.axisX)*(180f/PI.toFloat()))
    canvas.pill(-28f,motion.length+28f,28f)
    canvas.pill(motion.highlight-motion.halfWidth,motion.highlight+motion.halfWidth,motion.halfHeight,true)
    canvas.restore()
    for(i in titles.indices) {
      val opacity=motion.opacity(i)
      if(opacity<.001f)continue
      val along=motion.item(i).coerceAtMost(motion.length)
      val amount=(1f-abs(i-motion.index)).coerceIn(0f,1f)
      canvas.save()
      canvas.translate(motion.axisX*along,motion.axisY*along)
      canvas.symbol(i,opacity,amount*amount*(3-2*amount))
      canvas.restore()
    }
    canvas.restore()
    if(motion.composeAlpha>.001f) {
      canvas.save()
      canvas.translate(motion.composeX,0f)
      canvas.scale(motion.composeScale,motion.composeScale)
      canvas.pill(-28f,28f,28f,alpha=motion.composeAlpha)
      canvas.scale(.89f,.89f)
      canvas.translate(-12f,-12f)
      stroke(2f,ink,motion.composeAlpha)
      canvas.drawPath(compose,paint)
      canvas.restore()
    }
    canvas.restore()
    if(moving)postInvalidateOnAnimation()
  }
}
