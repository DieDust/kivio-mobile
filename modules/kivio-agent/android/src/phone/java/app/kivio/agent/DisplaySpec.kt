package app.kivio.agent

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Immutable for the life of one display. Resizing the floating preview must
 * never relaunch the app, shift the keyboard or change an in-flight tap. */
internal data class DisplaySpec(val width:Int,val height:Int,val density:Int) {
  init{
    require(width in 1..8192 && height in 1..8192 && density in 72..1000)
    require(width.toLong()*height<=MAX_PIXELS)
  }
  // Only preview/vision bitmaps shrink. Window layout, accessibility and input
  // all use the virtual display's full coordinate space.
  private val shrink=minOf(1.0,1440.0/maxOf(width,height))
  val imageWidth=(width*shrink).roundToInt().coerceAtLeast(1)
  val imageHeight=(height*shrink).roundToInt().coerceAtLeast(1)
  fun frameWidth(frameHeight:Int)=(frameHeight.toDouble()*width/height).roundToInt().coerceAtLeast(1)
  fun frameHeight(frameWidth:Int)=(frameWidth.toLong()*height/width).toInt().coerceAtLeast(1)

  companion object {
    const val MAX_PIXELS=5_000_000L
    // Lay the app out on a shorter display from the start. This is not a crop
    // of the physical screen. Keep the phone's width and effective density,
    // including on tall phones, and leave tablets and landscape layouts alone.
    fun virtual(width:Int,height:Int,density:Int):DisplaySpec {
      require(width in 1..32768 && height in 1..32768)
      val portraitLimit=(width*16+4)/9
      return match(width,minOf(height,portraitLimit),density)
    }
    fun match(width:Int,height:Int,density:Int):DisplaySpec {
      require(width in 1..32768 && height in 1..32768 && density>0)
      val scale=minOf(1.0,sqrt(MAX_PIXELS.toDouble()/(width.toLong()*height)),8192.0/maxOf(width,height))
      return DisplaySpec((width*scale).toInt().coerceAtLeast(1),(height*scale).toInt().coerceAtLeast(1),
        (density*scale).roundToInt().coerceIn(72,1000))
    }
  }
}
