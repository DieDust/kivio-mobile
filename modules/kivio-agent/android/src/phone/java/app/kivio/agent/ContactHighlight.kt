package app.kivio.agent

import android.graphics.Bitmap
import android.graphics.Paint
import app.kivio.agent.ContactSection.Label
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One local, query-blind second reading of a coloured span. The caller
 * owns the full screenshot. Coordinates and all other evidence stay put. */
internal object ContactHighlight {
  fun refine(image:Bitmap,viewport:List<Int>,all:ScreenReading):ScreenReading{
    if(image.isRecycled)return all
    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=100f}
    return read(image.width,image.height,viewport,all,{box->
      IntArray(box.width*box.height).also{
        image.getPixels(it,0,box.width,box.left,box.top,box.width,box.height)
      }
    },{paint.measureText(it)/paint.textSize}){span->
      // A blue highlight on a dark UI can lose an entire stroke in
      // luminance conversion. Read dark ink on white using the strongest
      // colour channel. Only the transient glyph crop is transformed.
      darkToPaper(span.pixels)
      val cut=Bitmap.createBitmap(span.pixels,span.width,span.height,Bitmap.Config.ARGB_8888)
      try{ScreenReading.read(cut,listOf(0,0,span.width,span.height))}finally{cut.recycle()}
    }
  }

  internal class Span(val width:Int,val height:Int,val pixels:IntArray,
                      val before:Int,val after:Int,val inkHeight:Int)

  internal fun darkToPaper(pixels:IntArray){
    fun value(color:Int)=maxOf(red(color),green(color),blue(color))
    // The first pixel is synthetic padding in the sampled background.
    if(pixels.isEmpty() || value(pixels[0])>=128)return
    for(i in pixels.indices){
      val tone=255-value(pixels[i])
      pixels[i]=(255 shl 24) or (tone*0x010101)
    }
  }

  // Pixel sampling, font measurement and OCR are separate so the last
  // operation only receives the isolated image, never the original title.
  internal fun read(width:Int,height:Int,viewport:List<Int>,all:ScreenReading,
                    sample:(Label)->IntArray,advance:(String)->Float,recognize:(Span)->ScreenReading?):ScreenReading{
    if(viewport.size!=4 || width<=0 || height<=0)return all
    val (l,t,r,b)=viewport
    val area=Label("",l,t,r,b)
    if(area.width!=all.width || area.height!=all.height || area.width<=0 || area.height<=0 ||
        ContactArea.lines(all,area).isEmpty())return all
    val lines=all.lines.map{line->
      if(ContactArea.tag(line.text) && ContactArea.clean(line.text)!=line.text.trim())
        line.copy(text=ContactArea.clean(line.text)) else line
    }.toMutableList()
    val pairs=ContactArea.scan(all.copy(lines=lines),area)
    val started=System.nanoTime()
    fun x(v:Int)=((v-l)*width.toDouble()/area.width).roundToInt()
    fun y(v:Int)=((v-t)*height.toDouble()/area.height).roundToInt()
    for((name,badge) in pairs.take(2)){
      if(System.nanoTime()-started>2_200_000_000L)break
      // Never silently discard a second line, overlaid words or other
      // segments of a nickname. Their original OCR remains authoritative.
      val index=lines.indices.singleOrNull{i->val n=lines[i]
        n.left>=name.left && n.right<=name.right && n.top>=name.top && n.bottom<=name.bottom
      }?:continue
      val original=lines[index]
      if(original.text.trim()!=name.text || ContactArea.unsafe(original.text))continue
      val h=y(name.bottom)-y(name.top)
      val box=Label("",maxOf(0,x(name.left)-h/6),maxOf(0,y(name.top)-h/2),
        minOf(width,x(name.right)+h/5),minOf(y(badge.top),y(name.bottom)+h/3))
      if(h<12 || box.width<12 || box.height<h || box.width.toLong()*box.height>1_000_000L)continue
      val raw=try{sample(box)}catch(_:RuntimeException){continue}
      val span=try{isolate(raw,box.width,box.height,h)}finally{raw.fill(0)}?:continue
      val local=try{recognize(span)}catch(_:RuntimeException){null}finally{span.pixels.fill(0)}?:break
      if(!local.complete || local.privateImage || local.lines.any{ContactArea.unsafe(it.text)})
        return all.copy(complete=false)
      val word=local.lines.singleOrNull()?:continue
      if(!span.covers(word) || !ContactArea.validName(word.text.trim()))continue
      val repaired=merge(name.text,word.text.trim(),span,advance)?:continue
      lines[index]=original.copy(text=repaired)
    }
    return if(lines==all.lines)all else all.copy(lines=lines)
  }

  // A cropped OCR hit on only one letter must not overwrite the whole span.
  private fun Span.covers(word:ScreenLine):Boolean{
    if(word.left<0 || word.top<0 || word.right>width || word.bottom>height)return false
    val l=(inkHeight*.2).roundToInt()
    val r=width-(inkHeight*1.1).roundToInt()
    val t=inkHeight/2
    return (minOf(r,word.right)-maxOf(l,word.left))*3>=(r-l)*2 &&
      (minOf(t+inkHeight,word.bottom)-maxOf(t,word.top))*2>=inkHeight
  }
  private fun red(c:Int)=(c ushr 16) and 255
  private fun green(c:Int)=(c ushr 8) and 255
  private fun blue(c:Int)=c and 255
  private fun chroma(c:Int)=maxOf(red(c),green(c),blue(c))-minOf(red(c),green(c),blue(c))
  private fun difference(c:Int,bg:Int)=maxOf(abs(red(c)-red(bg)),abs(green(c)-green(bg)),abs(blue(c)-blue(bg)))

  /** Fit a single accent to the local background. Different coloured ink,
   * large gaps, thin rules and solid coloured blocks are ambiguous. Blank
   * padding is synthesized, so adjacent neutral letters cannot leak in. */
  private fun isolate(p:IntArray,w:Int,h:Int,unit:Int):Span?{
    if(p.size!=w*h)return null
    val bg=IntArray(9){p[(h/12)*w+(w-1)*it/8]}.sorted()[4]
    val peak=p.maxByOrNull(::chroma)?:return null
    val saturation=chroma(peak)
    if(saturation<maxOf(48,chroma(bg)+30))return null
    val limit=maxOf(36,chroma(bg)+20,saturation/3)
    val colored=IntArray(w)
    val plain=IntArray(w)
    var top=h
    var bottom=0
    var count=0
    var conflict=0
    for(i in p.indices){
      val c=p[i]
      if(c ushr 24<128 || difference(c,bg)<35)continue
      val x=i%w
      val y=i/w
      val s=chroma(c)
      if(s<limit){
        if(difference(c,bg)>=64)plain[x]++
        continue
      }
      if(s*4>=saturation*3 && difference(c,peak)>saturation*2/3)conflict++
      colored[x]++
      top=minOf(top,y)
      bottom=maxOf(bottom,y+1)
      count++
    }
    val glyph=bottom-top
    if(glyph*2<unit || glyph*3>unit*4 || conflict*10>count)return null
    val support=maxOf(2,glyph/24)
    val start=colored.indexOfFirst{it>=support}
    val end=colored.indexOfLast{it>=support}+1
    val ink=end-start
    if(start<0 || ink*2<glyph || ink>glyph*14 || count*18<ink*glyph || count*3>ink*glyph*2)return null
    var gap=0
    for(i in start until end){
      gap=if(colored[i]<support)gap+1 else 0
      if(gap*2>glyph)return null
    }
    val first=plain.indexOfFirst{it>=support}
    val last=plain.indexOfLast{it>=support}
    val before=if(first in 0 until start)start-first else 0
    val after=if(last>=end)last+1-end else 0
    val left=(glyph*.2).roundToInt()
    val above=glyph/2
    val width=ink+left+(glyph*1.1).roundToInt()
    val height=glyph+above+(glyph*.42).roundToInt()
    if(width<32 || height<32)return null
    val pixels=IntArray(width*height){bg}
    for(i in 0 until glyph)
      p.copyInto(pixels,(above+i)*width+left,(top+i)*w+start,(top+i)*w+end)
    return Span(width,height,pixels,before,after,glyph)
  }

  /** Keep the first reading on both sides, including spaces, punctuation
   * and combining marks. Font advances estimate the cuts in the first
   * transcript, never the characters to insert. */
  private fun merge(old:String,word:String,span:Span,advance:(String)->Float):String?{
    if(old.contains(word))return null
    val chars=BreakIterator.getCharacterInstance(Locale.ROOT).apply{setText(old)}
    val cuts=generateSequence(chars.first()){chars.next().takeIf{it!=BreakIterator.DONE}}.toList()
    // A subscript or space may have been transcribed as narrow punctuation.
    // In that case the measured prefix can be off by half a character.
    // Use the opposite, flush edge only when both readings share a glyph
    // there and the width of the old run agrees with the isolated ink.
    val ink=span.width-(span.inkHeight*.2).roundToInt()-(span.inkHeight*1.1).roundToInt()
    val clusters=BreakIterator.getCharacterInstance(Locale.ROOT).apply{setText(word)}
    val count=generateSequence(clusters.first()){clusters.next().takeIf{it!=BreakIterator.DONE}}.count()-1
    fun cut(size:Int,left:Boolean):Int?{
      if(size==0)return if(left)0 else old.length
      fun error(i:Int)=abs(advance(if(left)old.take(i) else old.substring(i))*span.inkHeight-size)
      val flush=if(left)span.after==0 else span.before==0
      if(flush && count in 2 until cuts.lastIndex){
        val edge=if(left)cuts[cuts.lastIndex-count] else cuts[count]
        val prior=if(left)old.substring(edge) else old.take(edge)
        val shared=if(left)word.codePointBefore(word.length)==prior.codePointBefore(prior.length)
          else word.codePointAt(0)==prior.codePointAt(0)
        fun fits(text:String)=abs(advance(text)*span.inkHeight-ink)<=span.inkHeight*.35
        if(shared && fits(prior) && fits(word) && error(edge)<=span.inkHeight*.7)return edge
      }
      val best=cuts.filter{it in 1 until old.length}.minByOrNull(::error)?:return null
      return best.takeIf{error(it)<=span.inkHeight*.46}
    }
    val from=cut(span.before,true)?:return null
    val to=cut(span.after,false)?:return null
    if(from>=to)return null
    val text=old.take(from)+word+old.substring(to)
    return text.takeIf{ContactArea.validName(it)}
  }
}
