package app.kivio.agent

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Called on a worker. The system returns just the requested application
 * window. No display-wide fallback, saved file or cached previous image.
 */
@android.annotation.TargetApi(34)
internal fun visibleFrame(service:ClickService,id:Int,longEdge:Int=1280):Bitmap? {
  val result=CompletableFuture<Bitmap?>()
  return try {
    service.takeScreenshotOfWindow(id,service.mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
      override fun onFailure(errorCode:Int){result.complete(null)}
      override fun onSuccess(screenshot:AccessibilityService.ScreenshotResult){
        val hardware=runCatching{
          screenshot.hardwareBuffer.use{buffer->Bitmap.wrapHardwareBuffer(buffer,screenshot.colorSpace)}
        }.getOrNull()
        if(!result.complete(hardware))hardware?.recycle()
      }
    })
    val hw=result.get(1800,TimeUnit.MILLISECONDS)?:return null
    try {
      val scale=minOf(1.0,longEdge.coerceIn(320,3200).toDouble()/maxOf(hw.width,hw.height))
      val width=(hw.width*scale).toInt().coerceAtLeast(1)
      val height=(hw.height*scale).toInt().coerceAtLeast(1)
      val copy=hw.copy(Bitmap.Config.ARGB_8888,false)?:return null
      if(width==copy.width && height==copy.height)copy
      else try {
        Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).also {small->
          Canvas(small).drawBitmap(copy,null,Rect(0,0,width,height),Paint(Paint.FILTER_BITMAP_FLAG))
        }
      }finally{copy.recycle()}
    }finally{hw.recycle()}
  }catch(_:Exception){
    if(!result.cancel(false) && !result.isCancelled)result.getNow(null)?.recycle()
    null
  }
}

/** The optional local OCR package may be absent. Do not trust an image claim
 * that can't also be read locally, even when the model is very confident. */
internal fun readImageText(image:Bitmap):String?=runCatching{
  val latch=java.util.concurrent.CountDownLatch(1)
  var text:String?=null
  // ML Kit may finish after the caller's deadline. Its own copy lives until the callback.
  val copy=image.copy(Bitmap.Config.ARGB_8888,false)?:return@runCatching null
  try {
    recognize(com.google.mlkit.vision.common.InputImage.fromBitmap(copy,0)){raw->
      text=raw?.take(4200)
      copy.recycle()
      latch.countDown()
    }
  } catch(error:Exception){copy.recycle();throw error}
  // Initializing the local Chinese and Latin readers can take more than
  // three seconds on a cold or busy device. A timeout is inconclusive, not
  // evidence that the OCR module is missing. Never retry via the network.
  if(latch.await(6500,TimeUnit.MILLISECONDS))text else ""
}.getOrNull()
