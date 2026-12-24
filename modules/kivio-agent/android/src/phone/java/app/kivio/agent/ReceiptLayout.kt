package app.kivio.agent

import app.kivio.agent.ContactReceipt.Sample
import java.text.Normalizer
import kotlin.math.abs

/** One history observation. Only the bounds of complete outgoing matches
 * survive this call. A side control or timestamp is never proof of delivery. */
internal object ReceiptLayout {
  private val failed=Regex("""^(?:发送失败|未发送|重新发送|消息发送失败|发送不成功|未送达|重试|failed\s*to\s*send|send\s*failed|(?:message\s*)?not\s*sent|not\s*delivered|retry|resend)(?:[\s，,。.!！:：…]|点击|$)""",RegexOption.IGNORE_CASE)
  private val pending=Regex("""^(?:正在发送|发送中|sending|pending)(?:[\s，,。.!！:：…]|$)""",RegexOption.IGNORE_CASE)
  private val avatar=Regex("""(?:(?:我的|自己(?:的)?|个人|用户|好友|对方|QQ)?头像|(?:my )?(?:avatar|profile photo|profile picture))""",RegexOption.IGNORE_CASE)
  private val buttons=setOf("更多","选项","展开","转发","回复","复制","More","Options","Forward","Reply","Copy")
  private val time=Regex("""(?:(?:今天|昨天|上午|下午)\s*)?(?:[01]?\d|2[0-3])[:：][0-5]\d(?:[:：][0-5]\d)?(?:\s*[ap]m)?""",RegexOption.IGNORE_CASE)
  private val status=setOf("已读","未读","已送达","已发送","read","unread","delivered","sent","seen")
  private val ScreenLine.height get()=bottom-top
  private val ScreenLine.width get()=right-left
  private fun ScreenLine.overlap(other:ScreenLine)=minOf(bottom,other.bottom)-maxOf(top,other.top)
  private fun ScreenLine.box()=listOf(left,top,right,bottom)
  private fun ScreenLine.merge(next:ScreenLine,body:String)=ScreenLine(body,
    minOf(left,next.left),minOf(top,next.top),maxOf(right,next.right),maxOf(bottom,next.bottom))

  // Preserve word and number boundaries. OCR sometimes inserts spaces
  // between Han glyphs and omits a single final punctuation mark.
  private fun normalize(raw:String,ocr:Boolean):String {
    val text=Normalizer.normalize(raw,Normalizer.Form.NFC)
    val result=StringBuilder()
    var gap=false
    for(c in text){
      if(c=='\u200b')continue
      if(c.isWhitespace()){gap=true;continue}
      if(gap && result.isNotEmpty() && word(result.last()) && word(c))result.append(' ')
      gap=false
      result.append(if(!ocr)c else when(c){
        '，'->','; '。'->'.'; '！'->'!'; '？'->'?'; '：'->':'; else->c
      })
    }
    return result.toString()
  }
  private fun word(c:Char)=c.isLetterOrDigit() && Character.UnicodeScript.of(c.code)!=Character.UnicodeScript.HAN
  private fun sameFont(a:ScreenLine,b:ScreenLine)=minOf(a.height,b.height)*2>=maxOf(a.height,b.height)
  private fun sameRow(a:ScreenLine,b:ScreenLine)=sameFont(a,b) && a.overlap(b)*2>maxOf(a.height,b.height)
  private fun adjacent(a:ScreenLine,b:ScreenLine):Boolean {
    val h=maxOf(a.height,b.height)
    return sameRow(a,b) && b.left-a.right in -h/6..h
  }
  // OCR boxes for separate runs on the same baseline can differ by a few
  // pixels. Keep the vertical order between rows and read across each row.
  private fun readingOrder(lines:List<ScreenLine>):List<ScreenLine>{
    val sorted=lines.sortedBy{it.top}.toMutableList()
    var start=0
    while(start<sorted.size){
      var end=start+1
      while(end<sorted.size && sameRow(sorted[start],sorted[end]))end++
      if(end>start+1)sorted.subList(start,end).sortBy{it.left}
      start=end
    }
    return sorted
  }

  // OCR can split one baseline into several runs. A short Latin run
  // alone is a poor reference for the next row's height or the icon edge.
  fun baselines(lines:List<ScreenLine>):List<ScreenLine>{
    val result=mutableListOf<ScreenLine>()
    for(line in readingOrder(lines)){
      val prev=result.lastOrNull()
      if(prev!=null && adjacent(prev,line))
        result[result.lastIndex]=prev.merge(line,prev.text+line.text)
      else result.add(line)
    }
    return result
  }

  fun inspect(lines:List<ScreenLine>,region:List<Int>,expected:String,ocr:Boolean,
              rightPortrait:((ScreenLine)->Boolean)?=null):Sample {
    if(region.size!=4 || expected.isBlank())return Sample(0,reliable=false)
    val (l,t,r,b)=region
    val width=r-l
    val target=normalize(expected,ocr)
    if(width<32 || b<=t || target.isEmpty())return Sample(0,reliable=false)
    val visible=lines.filter{it.top>=t && it.bottom<=b && it.left>=l && it.right<=r &&
      it.height>0 && it.width>0 && it.text.isNotBlank()}.distinct()
    val icons=visible.filter{it.width<=width/5 && it.height<=width/4 &&
      (it.left>=r-width/5 || it.right<=l+width/5) && avatar.matches(it.text.trim())}
    fun peer(row:ScreenLine,icon:ScreenLine)=row.overlap(icon)*3>=minOf(row.height,icon.height) &&
      row.top in (icon.top-row.height)..icon.bottom
    fun author(row:ScreenLine)=icons.firstOrNull{icon->icon.left>=r-width/5 && peer(row,icon) &&
      icon.left-row.right in -row.height/4..width/7 && !icon.text.startsWith("对方") && !icon.text.startsWith("好友")}
    fun outgoing(row:ScreenLine,first:ScreenLine):Boolean {
      if(row.right<l+width*3/5 || icons.any{peer(first,it) &&
          (it.right<=l+width/5 || it.text.startsWith("对方") || it.text.startsWith("好友"))})return false
      val bias=(row.left-l)-(r-row.right)
      if(bias>width/12)return true
      // A wide outgoing bubble may be centred. Require a right-side
      // author marker at its leading line before accepting that shape.
      if(row.width<width*2/5 || bias< -width/12)return false
      val leading=first.copy(right=row.right)
      return author(leading)!=null || ocr && rightPortrait?.invoke(leading)==true
    }

    val rows=readingOrder(visible.filterNot{line->line in icons ||
      line.left>=r-width/6 && line.width<=width/7 && line.text.trim() in buttons})
    // Keep status checks independent of matching. A failed or in-flight
    // message must still veto a matching body, even if OCR split its label.
    var waiting=false
    fun veto(value:String):Boolean {
      if(pending.containsMatchIn(value))waiting=true
      return failed.containsMatchIn(value)
    }
    for((i,line) in rows.withIndex()){
      val compact=line.text.filterNot(Char::isWhitespace)
      if(veto(compact) || line.text.lineSequence().any{veto(it.trim())})return Sample(0,blocked=true)
      val next=rows.getOrNull(i+1)?:continue
      if(adjacent(line,next) && veto(compact+next.text.filterNot(Char::isWhitespace)))return Sample(0,blocked=true)
    }
    if(waiting)return Sample(0,pending=true)

    val hits=mutableListOf<ScreenLine>()
    var uncertainBottom:Int?=null
    val canDropFinal=ocr && target.last() in ".!?" && target.count(Char::isLetterOrDigit)>=5
    fun matches(text:String)=text==target || canDropFinal && text.length+1==target.length && target.startsWith(text)
    fun footer(line:ScreenLine,body:ScreenLine):Boolean {
      val label=line.text.trim()
      if(!time.matches(label) && label.lowercase() !in status)return false
      return line.width<=width/4 && line.height*4<=body.height*3 &&
        line.top-body.bottom in -body.height..body.height*2 && author(line)?.let{peer(body,it)}!=false
    }
    fun wraps(a:ScreenLine,next:ScreenLine,x:Int):Boolean {
      val h=maxOf(a.height,next.height)
      return sameFont(a,next) && next.top-a.bottom in -h/4..h*3/4 &&
        abs(x-next.left)<=h && icons.none{peer(next,it) && !peer(a,it)} && !footer(next,a)
    }
    var lastLine:ScreenLine?=null
    for((i,first) in rows.withIndex()){
      var text=normalize(first.text,ocr)
      if(text.isEmpty() || !target.startsWith(text))continue
      var before=rows.getOrNull(i-1)
      var index=i-2
      while(before!=null && index>=0 && adjacent(rows[index],before)){
        before=rows[index--].merge(before,before.text)
      }
      if(before!=null && footer(first,before))continue
      if(before!=null && !footer(before,first) &&
         (adjacent(before,first) || wraps(before,first,before.left)))continue
      var group=first
      var prev=first
      var baseline=first
      var leading=first
      for(j in i until minOf(rows.size,i+24)){
        val line=rows[j]
        if(j>i){
          val inline=adjacent(prev,line)
          if(!inline && !wraps(baseline,line,first.left))break
          val part=normalize(line.text,ocr)
          if(part.isEmpty())break
          if(word(text.last()) && word(part.first())){
            if(target.getOrNull(text.length)==' ')text+=" "
            else if(inline && line.left-prev.right>maxOf(prev.height,line.height)/3)break
          }
          text+=part
          if(!target.startsWith(text))break
          val firstRow=leading===baseline
          baseline=if(inline)baseline.merge(line,text) else line
          if(inline && firstRow)leading=baseline
          group=group.merge(line,text)
          prev=line
        }
        if(!matches(text))continue
        val following=rows.getOrNull(j+1)
        if(following!=null && !footer(following,baseline) &&
            (adjacent(line,following) || wraps(baseline,following,first.left)))continue
        if(outgoing(group,leading)){
          if(hits.none{it.overlap(group)>0}){
            hits.add(group)
            lastLine=baseline
          }
        }else if(ocr && group.width>=width*2/5 && abs(group.left+group.right-l-r)<=width/12){
          // A previously loaded body may acquire its avatar later. Remember
          // its lower edge without counting it as an outgoing message.
          uncertainBottom=maxOf(uncertainBottom?:t,group.bottom)
        }
        break
      }
    }
    val tail=lastLine
    val latest=tail!=null && rows.none{it.top>tail.bottom && it.text.any(Char::isLetterOrDigit) && !footer(it,tail) &&
      (it.left+it.right>l+r && it.right>=l+width*3/5 || outgoing(it,it))}
    return Sample(hits.size,last=latest).also{
      it.boxes=hits.map{line->line.box()}
      it.track=ReceiptTrack.capture(lines,region,it.boxes,uncertainBottom)
    }
  }
}
