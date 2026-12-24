package app.kivio.agent

import kotlin.math.hypot
import kotlin.math.min

/** The user touched a particular surface, task revision and verified window.
 * A resize, another launch, or a new set of controls cancels the in-flight
 * gesture, even if the same Android window ID was reused. */
internal class PreviewTarget(
  val display:Int, val launch:Long, val epoch:Int, private val source:ObservedPage
) {
  val app get()=source.app
  fun belongsTo(screen:Int,launchId:Long,taskId:Int)=
    display>0 && display==screen && launch==launchId && epoch==taskId
  fun matches(page:ObservedPage)=!source.blocked && !page.blocked &&
    source.app==page.app && source.window==page.window && source.nodes==page.nodes &&
    source.hasDraft==page.hasDraft && source.hasEditor==page.hasEditor &&
    source.headings==page.headings && (source.nodes.isNotEmpty() || source.text==page.text)
}

internal data class PreviewGeometry(
  val spec:DisplaySpec,val width:Int,val height:Int,val left:Int,val top:Int,val rotation:Int,val generation:Long
) {
  fun finish(current:PreviewGeometry?,x:Float,y:Float,ex:Float,ey:Float,ms:Long,slop:Int):PreviewStroke? =
    if(current!=this)null else PreviewStroke.from(spec,width,height,x,y,ex,ey,ms,slop)
}

/** One deliberate touch on the displayed image. FIT_CENTER padding and
 * cancelled drags must never turn into actions on the edge of the app. */
internal data class PreviewStroke private constructor(
  val x:Float, val y:Float, val endX:Float, val endY:Float, val duration:Long
) {
  val swipe get()=x!=endX || y!=endY

  companion object {
    fun from(spec:DisplaySpec,w:Int,h:Int,x:Float,y:Float,ex:Float,ey:Float,elapsed:Long,slop:Int):PreviewStroke? {
      if(w<=0 || h<=0 || elapsed !in 0L..4000L)return null
      val scale=min(w.toFloat()/spec.imageWidth,h.toFloat()/spec.imageHeight)
      val left=(w-spec.imageWidth*scale)/2
      val top=(h-spec.imageHeight*scale)/2
      fun u(a:Float)=(a-left)/scale*spec.width/spec.imageWidth
      fun v(a:Float)=(a-top)/scale*spec.height/spec.imageHeight
      fun inside(a:Float,b:Float)=u(a)>=0 && u(a)<spec.width && v(b)>=0 && v(b)<spec.height
      if(!inside(x,y) || !inside(ex,ey))return null
      val tap=hypot(ex-x,ey-y)<=slop
      if(tap && elapsed>700L)return null
      return PreviewStroke(u(x),v(y),u(if(tap)x else ex),v(if(tap)y else ey),
        if(tap)60 else elapsed.coerceIn(100L,480L))
    }
  }
}
