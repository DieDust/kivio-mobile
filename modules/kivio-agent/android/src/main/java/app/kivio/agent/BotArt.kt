package app.kivio.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.graphics.PathParser
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import java.io.File
import java.util.concurrent.Executors

/** Files stay in app-private storage. The model only sees the text role. */
internal object BotArt {
  private val pattern=Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.(?:gif|webp|jpg|png)")
  private val code=Regex("[a-z]{1,18}")
  fun mascot(value:String)=value.takeIf{code.matches(it)}
  fun id(value:String)=value.takeIf{pattern.matches(it)}
  private val worker=Executors.newSingleThreadExecutor{job->Thread({
    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
    job.run()
  },"kivio-portrait")}

  private val main=Handler(Looper.getMainLooper())
  fun load(c:Context,id:String,target:Int,receive:(Drawable?)->Unit){
    val folder=File(c.filesDir,"kivio-bot-portraits")
    worker.execute{
      val drawable=runCatching{
        require(BotArt.id(id)!=null)
        val art=File(folder,id)
        require(art.canonicalFile.parentFile==folder.canonicalFile && art.isFile &&
          art.length() in 1L..2L*1024*1024)
        if(Build.VERSION.SDK_INT<28){
          val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
          BitmapFactory.decodeFile(art.path,options)
          require(options.outWidth in 1..2048 && options.outHeight in 1..2048)
          options.inJustDecodeBounds=false
          while(maxOf(options.outWidth,options.outHeight)>288*options.inSampleSize.coerceAtLeast(1))
            options.inSampleSize=2*options.inSampleSize.coerceAtLeast(1)
          android.graphics.drawable.BitmapDrawable(c.resources,requireNotNull(BitmapFactory.decodeFile(art.path,options)))
        }else ImageDecoder.decodeDrawable(ImageDecoder.createSource(art)){decoder,info,_->
          val w=info.size.width
          val h=info.size.height
          val limit=if(info.isAnimated)768 else 2048
          require(w in 1..limit && h in 1..limit && info.mimeType in setOf("image/png","image/jpeg","image/gif","image/webp"))
          val scale=minOf(1f,target.coerceIn(48,288).toFloat()/maxOf(w,h))
          if(scale<1f)decoder.setTargetSize(maxOf(1,(w*scale).toInt()),maxOf(1,(h*scale).toInt()))
        }
      }.getOrNull()
      main.post{receive(drawable)}
    }
  }
}

/** The OS decodes animation frames. Play one pass on entry or a tap, never
 * an infinite list of decoders. A hidden surface owns no running drawable. */
internal class PortraitLayer(private val view:View):Drawable.Callback {
  private var art:Drawable?=null
  private var name=""
  private var present=false
  private var requested=0
  private var epoch=0
  private val clip=Path()
  private val events=Handler(Looper.getMainLooper())
  fun show(id:String,visible:Boolean,play:Int){
    val next=BotArt.id(id).orEmpty()
    if(name==next && present==visible){
      if(requested!=play){requested=play;animate()}
      return
    }
    clear()
    requested=play
    name=next
    present=visible
    if(visible && next.isNotBlank()){
      val ticket=epoch
      BotArt.load(view.context,next,maxOf(view.width,(view.resources.displayMetrics.density*72).toInt())){loaded->
        if(ticket!=epoch || !present || !view.isAttachedToWindow)return@load
        art=loaded
        loaded?.callback=this
        animate()
        view.invalidate()
      }
    }
  }
  fun clear(){
    epoch++
    present=false
    if(Build.VERSION.SDK_INT>=28)(art as? AnimatedImageDrawable)?.stop()
    art?.callback=null
    art?.let{events.removeCallbacksAndMessages(it)}
    art=null
    view.invalidate()
  }
  fun replay(){
    if(requested>0)animate()
  }
  private fun animate(){
    if(Build.VERSION.SDK_INT<28)return
    val gif=art as? AnimatedImageDrawable?:return
    if(gif.isRunning)gif.stop()
    if(present && requested>0 && ValueAnimator.areAnimatorsEnabled()){
      gif.repeatCount=0
      gif.start()
    }
  }
  override fun invalidateDrawable(who:Drawable){if(art===who && present)view.invalidate()}
  override fun scheduleDrawable(who:Drawable,what:Runnable,at:Long){
    if(art===who && present)events.postAtTime(what,who,at)
  }
  override fun unscheduleDrawable(who:Drawable,what:Runnable){events.removeCallbacks(what,who)}
  fun draw(canvas:Canvas):Boolean{
    val d=art?:return false
    val r=minOf(view.width,view.height)/2f
    val cx=view.width/2f
    val cy=view.height/2f
    if(r<=0 || d.intrinsicWidth<=0 || d.intrinsicHeight<=0)return false
    val k=r/minOf(d.intrinsicWidth,d.intrinsicHeight)
    val rx=d.intrinsicWidth*k
    val ry=d.intrinsicHeight*k
    clip.rewind()
    clip.addCircle(cx,cy,r,Path.Direction.CW)
    val saved=canvas.save()
    canvas.clipPath(clip)
    d.setBounds((cx-rx).toInt(),(cy-ry).toInt(),(cx+rx).toInt(),(cy+ry).toInt())
    d.draw(canvas)
    canvas.restoreToCount(saved)
    return true
  }
}

class PhoneBotPhotoView(context:Context,appContext:AppContext):ExpoView(context,appContext) {
  private val art=PortraitLayer(this)
  private var visible=false
  var idOnDevice=""
    set(value){field=value;sync()}
  var play=0
    set(value){field=value;sync()}
  init{setWillNotDraw(false)}
  private fun sync(){art.show(idOnDevice,visible && isAttachedToWindow,play)}
  override fun onDraw(c:Canvas){art.draw(c)}
  override fun onVisibilityAggregated(shown:Boolean){
    super.onVisibilityAggregated(shown)
    visible=shown
    sync()
  }
  override fun onDetachedFromWindow(){
    visible=false
    art.clear()
    super.onDetachedFromWindow()
  }
}

/** Eight native voice marks use the same desktop outlines as the phone. */
internal class WakeMascot(private val body:Path,private val eyes:Path,val ink:Int){
  fun draw(c:Canvas,p:Paint,r:Float,gaze:Float,blink:Float){
    c.save()
    c.scale(r/92f,r/92f)
    c.translate(-28f,-28f)
    p.color=ink
    c.drawPath(body,p)
    c.translate(gaze*92f,0f)
    c.scale(1f,blink,120f,89f)
    p.color=Color.WHITE
    c.drawPath(eyes,p)
    c.restore()
  }
  companion object{
    private val cache=mutableMapOf<String,WakeMascot>()
    fun get(c:Context,id:String):WakeMascot?{
      if(id.isEmpty() || BotArt.mascot(id)==null)return null
      return cache[id]?:runCatching{
        val paths=c.assets.open("kivio/marks/"+id+".txt").bufferedReader().use{it.readLines()}
        WakeMascot(PathParser.createPathFromPathData(paths[1]),PathParser.createPathFromPathData(paths[2]),Color.parseColor(paths[0]))
          .also{cache[id]=it}
      }.getOrNull()
    }
  }
}
