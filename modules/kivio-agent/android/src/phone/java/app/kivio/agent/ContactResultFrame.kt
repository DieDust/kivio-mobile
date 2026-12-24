package app.kivio.agent

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.roundToInt

/** One task-owned crop. No status bar, query echo, IME, stored screenshot,
 * or target spelling is needed to read the list. Never recycle the owner's
 * preview. Only the crop and its temporary line images are ours. */
internal class ContactResultFrame private constructor(
  val image:Bitmap, val layout:ContactVisualRows<AccessibilityNodeInfo>,
  val page:ContactTransfer.Page, private val window:ContactSection.Label
):AutoCloseable {
  private val area=layout.area
  val viewport=listOf(area.left,area.top,area.right,area.bottom)
  private val hash by lazy {
    val bytes=ByteBuffer.allocate(image.byteCount)
    image.copyPixelsToBuffer(bytes)
    try{MessageDigest.getInstance("SHA-256").digest(bytes.array())}finally{bytes.array().fill(0)}
  }
  val key:Long get()=ByteBuffer.wrap(hash).long
  data class Stamp @JvmOverloads constructor(val page:ContactTransfer.Page,val area:ContactSection.Label,
    val rows:List<ContactSection.Observed<AccessibilityNodeInfo>>,val headings:List<ContactSection.Boundary>,
    val fingerprint:List<Byte>,val window:ContactSection.Label=area,
    val hidden:List<ContactSection.Label> = emptyList())
  fun stamp()=Stamp(page,area,layout.rows,layout.boundaries,hash.toList(),window,layout.hidden)
  override fun close(){if(!image.isRecycled)image.recycle()}

  /** Worker only. The larger crop retains sections and negative evidence.
   * Tight crops improve glyph recognition, but may not define a section,
   * erase a warning or pull in a line from a neighbouring row. */
  fun read():ScreenReading? {
    val first=ScreenReading.read(image,viewport)?:return null
    if(first.privateImage || !first.complete)return first
    val all=ContactHighlight.refine(image,viewport,first)
    if(all.privateImage || !all.complete || layout.rows.isEmpty())return all
    val lines=all.lines.toMutableList()
    val started=android.os.SystemClock.elapsedRealtime()
    val candidates=layout.read(all).map{it.id}.toSet()
    for((index,row) in layout.rows.withIndex()){
      if(index>=4 || android.os.SystemClock.elapsedRealtime()-started>2200L)break
      if(index+1 !in candidates && row.section!=true)continue
      val b=row.box
      val original=all.lines.filter{it.top>=b.top && it.bottom<=b.bottom && it.left>=b.left && it.right<=b.right}
      if(original.any{layout.preserve(it.text) || it.text.lineSequence().any(ContactSection::nonContact)})continue
      val topLine=original.filter{it.top<b.middle}.minByOrNull{it.left}
      // When the app exposes its avatar, crop in the gap beside it. A
      // partial avatar otherwise looks like a glyph. Canvas-only rows use
      // the control height as a stable reference across viewport changes.
      val avatar=row.labels.singleOrNull{it.icon && b.contains(it) && it.right<=b.left+b.width/3}
      val from=when{
        topLine==null->b.left
        avatar!=null && avatar.right<topLine.left->
          maxOf(avatar.right,topLine.left-(topLine.bottom-topLine.top)*2/3)
        avatar!=null->row.labels.filter{!it.icon && b.contains(it) && it.left>avatar.right}
          .minOfOrNull{it.left}?.let{maxOf(avatar.right,it-b.height/5)}?:b.left
        else->minOf(b.left+b.height*3/4,maxOf(b.left,topLine.left-b.height/5))
      }
      val box=listOf(from,b.top,b.right,b.bottom)
      val part=crop(image,viewport,box)?:continue
      val read=try{ScreenReading.read(part,box)}finally{part.recycle()}
      if(read==null || !read.complete)continue
      if(read.privateImage)return read.copy(complete=false)
      val fresh=read.lines
      if(fresh.isEmpty() || fresh.size>6 || fresh.none{it.top<b.middle} ||
          fresh.any{it.top<b.top || it.bottom>b.bottom || it.left<from || it.right>b.right})continue
      // Keep all old negative text. A second read is never permission to
      // reinterpret a group, record, search action or another user's row.
      lines.removeAll(original.toSet())
      lines.addAll(fresh)
    }
    return all.copy(lines=lines.sortedWith(compareBy<ScreenLine>{it.top}.thenBy{it.left}))
  }

  companion object {
    fun crop(source:Bitmap,viewport:List<Int>,box:List<Int>):Bitmap? {
      if(viewport.size!=4 || source.isRecycled)return null
      val (l,t,r,b)=viewport
      if(r<=l || b<=t || box[0]<l || box[1]<t || box[2]>r || box[3]>b)return null
      fun x(v:Int)=((v-l)*source.width.toDouble()/(r-l)).roundToInt()
      fun y(v:Int)=((v-t)*source.height.toDouble()/(b-t)).roundToInt()
      val rect=Rect(x(box[0]),y(box[1]),x(box[2]),y(box[3]))
      if(rect.width()<32 || rect.height()<16)return null
      return runCatching{
        val cut=Bitmap.createBitmap(source,rect.left,rect.top,rect.width(),rect.height())
        if(cut===source)source.copy(Bitmap.Config.ARGB_8888,false) else cut
      }.getOrNull()
    }
    fun capture(view:ContactWindow,source:Bitmap,viewport:List<Int>):ContactResultFrame?{
      if(viewport.size!=4)return null
      val window=view.resultLayout?.area?:return null
      // A virtual display can be shorter than the reported window. Do
      // not stretch its pixels, or use a row that straddles the last scanline.
      val visible=view.visibleResults(viewport[3])
      val layout=visible.resultLayout?:return null
      if(visible.page!=view.page)return null
      val a=layout.area
      if(view.page.searchText.isNullOrBlank() || view.page.editor!=null || view.page.send ||
          view.page.openChat || view.page.field==null || view.page.searchFeedback!=SearchFeedback.UNKNOWN)return null
      val image=crop(source,viewport,listOf(a.left,a.top,a.right,a.bottom))?:return null
      if(layout.hidden.isEmpty())return ContactResultFrame(image,layout,view.page,window)
      val safe=try{image.copy(Bitmap.Config.ARGB_8888,true)}finally{image.recycle()}?:return null
      try{
        val canvas=android.graphics.Canvas(safe)
        val paint=android.graphics.Paint().apply{color=android.graphics.Color.BLACK}
        fun x(v:Int)=((v-a.left)*safe.width.toDouble()/a.width).roundToInt()
        fun y(v:Int)=((v-a.top)*safe.height.toDouble()/a.height).roundToInt()
        for(h in layout.hidden)canvas.drawRect(Rect(x(h.left)-1,y(h.top)-1,x(h.right)+1,y(h.bottom)+1),paint)
        return ContactResultFrame(safe,layout,view.page,window)
      }catch(e:RuntimeException){safe.recycle();throw e}
    }
  }
}
