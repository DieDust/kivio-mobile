package app.kivio.agent

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** One worker-side OCR result for a single PageProgress. Never keep the
 * bitmap, native controls, action choices, or an authorization decision.
 * A fresh capture and all post-read privacy checks are still mandatory. */
internal class FrameReadings(private val time:()->Long={System.nanoTime()/1_000_000}) {
  private data class Key(val app:String,val window:Int,val viewport:List<Int>,val width:Int,val height:Int)
  private class Entry(val key:Key,val pixels:ByteArray,val result:ScreenReading,val at:Long)
  private var last:Entry?=null
  private var repeated:ScreenReading?=null
  private var generation=0L

  @Synchronized fun clear(){last=null;repeated=null;generation++}
  @Synchronized fun unchanged(result:ScreenReading?)=result!=null && result===repeated

  fun read(page:ObservedPage,frame:Bitmap,spec:DisplaySpec?=null):ScreenReading?{
    val viewport=if(spec==null)page.viewport else listOf(0,0,spec.width,spec.height)
    if(spec!=null && (frame.width!=spec.imageWidth || frame.height!=spec.imageHeight)){
      clear()
      return null
    }
    return reuse(page,frame.width,frame.height,viewport,{digest(frame)}){ScreenReading.read(frame,viewport)}
  }

  internal fun reuse(page:ObservedPage,width:Int,height:Int,viewport:List<Int>,
                     pixels:()->ByteArray?,recognize:()->ScreenReading?):ScreenReading? {
    if(page.blocked || page.window<0 || page.app.isBlank() || viewport.size!=4 || viewport!=page.viewport ||
        page.searchFeedback==SearchFeedback.LOADING || !NavigationHint.eligible(page) ||
        MessageChannel.aliases.any{it.packageId==page.app}){
      clear()
      return recognize()
    }
    val key=Key(page.app,page.window,viewport.toList(),width,height)
    val id=synchronized(this){repeated=null;++generation}
    val hash=pixels()?:run{clear();return recognize()}
    val cached=synchronized(this){
      val item=last
      if(id==generation)last=null
      item?.takeIf{id==generation && it.key==key && time()-it.at in 0..4000 &&
        it.pixels.contentEquals(hash)}?.also{last=it}
    }
    if(cached!=null){
      AgentTiming.OCR_REUSED.mark()
      return cached.result.copy().also{copy->synchronized(this){if(id==generation)repeated=copy}}
    }
    val result=recognize()?:return null
    if(result.complete && !result.privateImage && result.lines.any{it.text.isNotBlank()} &&
       result.width==viewport[2]-viewport[0] && result.height==viewport[3]-viewport[1]){
      synchronized(this){if(id==generation)last=Entry(key,hash.copyOf(),result,time())}
    }
    return result
  }

  // Read every pixel, including the outer edges. Sampling a few rows can
  // miss changed digits. A small stripe avoids a second full-frame buffer.
  private fun digest(image:Bitmap):ByteArray? {
    if(image.config!=Bitmap.Config.ARGB_8888 || image.width !in 1..8192 || image.height !in 1..8192 ||
        android.os.Build.VERSION.SDK_INT>=26 && image.colorSpace?.isSrgb!=true)return null
    return runCatching{
      val md=MessageDigest.getInstance("SHA-256")
      val rows=minOf(32,16384/image.width)
      val stripe=IntArray(image.width*rows)
      val bytes=ByteBuffer.allocate(stripe.size*4).order(ByteOrder.nativeOrder())
      val words=bytes.asIntBuffer()
      for(y in 0 until image.height step rows){
        val height=minOf(rows,image.height-y)
        val count=image.width*height
        image.getPixels(stripe,0,image.width,0,y,image.width,height)
        words.rewind()
        words.put(stripe,0,count)
        md.update(bytes.array(),0,count*4)
      }
      md.digest()
    }.getOrNull()
  }
}
