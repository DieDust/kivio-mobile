package app.kivio.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.Image
import android.util.DisplayMetrics
import android.view.Display
import java.nio.ByteBuffer

@Suppress("DEPRECATION")
internal fun Context.virtualDisplaySpec():DisplaySpec {
  // Service resources can reflect an activity's compatibility bounds. Ask
  // display 0 for physical pixels and effective density as a single sample.
  val metrics=DisplayMetrics()
  getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(metrics)
  if(metrics.widthPixels<=0 || metrics.heightPixels<=0 || metrics.densityDpi<=0)
    metrics.setTo(resources.displayMetrics)
  return DisplaySpec.virtual(metrics.widthPixels,metrics.heightPixels,metrics.densityDpi)
}

/** Maps only frames requested by a visible preview or authorized inspection.
 * Reuse the large private staging bitmap. Published bitmaps are never mutated
 * under an in-flight control check, vision request or view transition. */
internal class FrameReader(private val spec:DisplaySpec) {
  private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
  private val source=Rect(0,0,spec.width,spec.height)
  private val target=Rect(0,0,spec.imageWidth,spec.imageHeight)
  private var staging:Bitmap?=null
  private var packed:ByteBuffer?=null
  private var published:java.lang.ref.WeakReference<Bitmap>?=null

  fun read(image:Image):Bitmap {
    published=null
    require(image.width==spec.width && image.height==spec.height)
    val plane=image.planes.first()
    val buffer=plane.buffer.duplicate()
    val stride=plane.rowStride
    val row=image.width*4
    require(plane.pixelStride==4 && stride>=row && stride<=row+16384)
    // Some devices omit padding in the last row. Never read the padding as
    // pixels or assume the buffer's remaining size equals stride * height.
    val aligned=stride%4==0 && buffer.remaining()>=stride*image.height
    val columns=if(aligned)stride/4 else image.width
    val pixels=if(aligned)buffer else{
      val copy=packed?:ByteBuffer.allocateDirect(row*image.height).also{packed=it}
      copy.clear()
      val origin=buffer.position()
      require(buffer.remaining()>=(image.height-1)*stride+row)
      for(y in 0 until image.height){
        val offset=origin+y*stride
        buffer.limit(offset+row)
        buffer.position(offset)
        copy.put(buffer)
      }
      copy.flip()
      copy
    }
    if(columns==spec.imageWidth && spec.height==spec.imageHeight && source==target)
      return Bitmap.createBitmap(columns,spec.height,Bitmap.Config.ARGB_8888).apply{
        copyPixelsFromBuffer(pixels)
        published=java.lang.ref.WeakReference(this)
      }
    val raw=staging?.takeIf{it.width==columns}?:Bitmap.createBitmap(columns,spec.height,Bitmap.Config.ARGB_8888)
      .also{staging=it}
    raw.copyPixelsFromBuffer(pixels)
    return Bitmap.createBitmap(spec.imageWidth,spec.imageHeight,Bitmap.Config.ARGB_8888).also{
      Canvas(it).drawBitmap(raw,source,target,paint)
      published=java.lang.ref.WeakReference(it)
    }
  }
  /** Called synchronously on the display owner. The preview was scaled
   * for presentation. Copy just the requested list from its original plane,
   * before scaling loses glyph strokes. Neither padding nor the mutable
   * staging buffer can leave this reader. */
  fun captureResult(view:ContactWindow,preview:Bitmap):ContactResultFrame?{
    if(preview.isRecycled || published?.get()!==preview)return null
    val pixels=if(source==target && preview.width==spec.width)preview else staging?:return null
    if(pixels.isRecycled || pixels.width<spec.width || pixels.height!=spec.height)return null
    val area=view.resultLayout?.area?:return null
    if(area.right>spec.width || area.top>=spec.height)return null
    return ContactResultFrame.capture(view,pixels,listOf(0,0,pixels.width,pixels.height))
  }

  /** The private staging bitmap stays on the display owner. Only the
   * local receipt reader receives this disposable history crop. */
  fun captureReceipt(preview:Bitmap,region:List<Int>):Bitmap?{
    if(preview.isRecycled || published?.get()!==preview || region.size!=4 ||
        region[2]>spec.width || region[3]>spec.height)return null
    val pixels=if(source==target && preview.width==spec.width)preview else staging?:return null
    if(pixels.isRecycled || pixels.width<spec.width || pixels.height!=spec.height)return null
    return ContactResultFrame.crop(pixels,listOf(0,0,pixels.width,pixels.height),region)
  }
  fun clear(){
    published=null
    staging?.recycle()
    staging=null
    packed=null
  }
}
