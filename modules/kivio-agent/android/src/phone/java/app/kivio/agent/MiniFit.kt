package app.kivio.agent

import kotlin.math.roundToInt

/** Geometry is in parent pixels. The two endpoints fit inside both the safe
 * width and height. A tall source stays tall even on a landscape host. */
internal data class MiniSize(val width:Int,val frameHeight:Int)
internal data class MiniFit(val small:MiniSize,val large:MiniSize,val resting:Float){
  val dx get()=large.width-small.width
  val dy get()=large.frameHeight-small.frameHeight
  fun at(fraction:Float):MiniSize {
    val t=fraction.coerceIn(0f,1f)
    return MiniSize(small.width+(dx*t).roundToInt(),small.frameHeight+(dy*t).roundToInt())
  }
  fun drag(fraction:Float,horizontal:Float,vertical:Float):Float {
    val a=if(dx>0)horizontal/dx else 0f
    val b=if(dy>0)vertical/dy else 0f
    // Use the longer component. A slow sideways or vertical drag can each
    // resize the window on their own, with no diagonal-only dead zone.
    return (fraction+if(kotlin.math.abs(a)>kotlin.math.abs(b))a else b).coerceIn(0f,1f)
  }
  companion object {
    // The rim contains the resize arc. No controls consume space along the
    // frame or add constant-sized rows as the user changes the zoom.
    const val EDGE=6
    const val CHROME=2*EDGE
    fun fit(spec:DisplaySpec,availableWidth:Int,availableHeight:Int,density:Float):MiniFit{
      fun dp(value:Int)=(value*density).roundToInt()
      val width=availableWidth.coerceAtLeast(1)
      val inset=2*dp(EDGE)
      val height=(availableHeight-inset).coerceAtLeast(1)
      val widthLimit=(minOf(width,dp(480))-inset).coerceAtLeast(1)
      val maxH=minOf(height,dp(720),spec.frameHeight(widthLimit))
      val minH=minOf(maxH,dp(128),spec.frameHeight(dp(120)))
      val homeH=minOf(maxH,dp(288),spec.frameHeight(dp(if(spec.width>spec.height)248 else 192)))
      fun card(h:Int)=MiniSize((spec.frameWidth(h)+inset).coerceAtMost(width),h)
      val rest=if(maxH==minH)0f else (homeH-minH).toFloat()/(maxH-minH)
      return MiniFit(card(minH),card(maxH),rest)
    }
  }
}

internal class MiniPose {
  var right=true
  var initialized=false
  var fraction=0f
  var position:Float?=null
}
