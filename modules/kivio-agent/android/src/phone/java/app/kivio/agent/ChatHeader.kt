package app.kivio.agent

/** Interpret the window independently of the requested name. Looking for a
 * match in the whole tree would also find search terms and old messages. */
internal object ChatHeader {
  data class Line(val text:String,val top:Int,val bottom:Int,val heading:Boolean=false,
                  val textView:Boolean=true,val left:Int=0,val right:Int=0,
                  val parent:Any?=null) {
    val middle get()=top+(bottom-top)/2
  }
  private const val network="""(?:[2-5]G\+?|Wi-?Fi|WLAN)"""
  private val status=Regex("""(?:(?:手机|电脑|设备|平板|$network|iPhone|iPad|Android|QQ)\s*)?(?:在线|离线|忙碌|离开|请勿打扰|Online|Offline)(?:\s*[-–—·|]\s*$network)?|正在输入(?:中)?[.…]*|Typing[.…]*""",RegexOption.IGNORE_CASE)
  private val counted=Regex(""".*[(（]\s*[0-9]{1,5}\+?\s*[)）]$""")
  private val profile=setOf("个人资料","详细资料","资料","资料卡","详细信息","Profile","Contact info")

  fun blocked(label:String)=label.lineSequence().any{
    val name=it.trim()
    ContactSection.nonContact(name) || counted.matches(name)
  }

  enum class Issue { MISSING, CONFLICT, UNREADABLE }
  data class Result(val name:String?,val issue:Issue=Issue.MISSING)
  private val conflict=Result(null,Issue.CONFLICT)

  // Join adjacent text runs of one container, never two independently marked
  // headings or unrelated views. Preserve explicit spaces in highlighted runs.
  private fun joined(lines:List<Line>):String?{
    val sorted=lines.sortedBy{it.left}
    val first=sorted.firstOrNull()?:return null
    if(first.parent==null || first.right<=first.left || sorted.count{it.heading}>1)return null
    var last=first
    val result=StringBuilder(first.text)
    for(part in sorted.drop(1)){
      if(part.parent!=first.parent || part.right<=part.left || part.middle !in first.top until first.bottom ||
        first.middle !in part.top until part.bottom || part.left-last.right !in 0..maxOf(1,(first.bottom-first.top)/10))return null
      result.append(part.text)
      last=part
    }
    return result.toString().trim().takeUnless{blocked(it) || it in profile || it.length>48}
  }

  /** Vertical coordinates relative to the window. When a back control or
   * toolbar is visible, it bounds the title even on very tall displays. */
  fun read(lines:List<Line>,height:Int,bar:IntRange?,profileButton:Int?=null):String?=
    assess(lines,height,bar,profileButton).name

  fun assess(lines:List<Line>,height:Int,bar:IntRange?,profileButton:Int?=null):Result{
    val top=lines.filter{l->
      l.top>=0 && l.bottom>l.top && l.middle<=height/6 &&
        if(bar!=null) l.middle in bar else l.middle<height/8 && (l.heading || l.textView)
    }
    val names=mutableListOf<Line>()
    for(line in top.sortedWith(compareBy<Line>{status.matches(it.text.trim())}.thenBy{it.top})){
      if(blocked(line.text))return conflict
      val pieces=line.text.lines().map(String::trim).filter(String::isNotEmpty)
      if(pieces.isEmpty() || pieces.size>2 || pieces.size==2 && !status.matches(pieces.last()))return conflict
      val value=pieces.first()
      if(status.matches(value)){
        // A status is only evidence about a preceding label, never a name.
        if(line.heading || names.none{it.middle<line.middle ||
            bar!=null && it.right>it.left && it.right<=line.left && line.middle in it.top until it.bottom})return conflict
        continue
      }
      names.add(if(pieces.size==1)line else line.copy(text=value))
    }
    if(profileButton!=null && names.singleOrNull()?.text?.trim() in profile){
      // The intervening profile has no editor. Only an explicit, unique
      // heading above its message action can authorize opening the chat.
      val candidate=lines.singleOrNull{it.heading && it.top>=height/6 &&
        it.bottom<=profileButton && it.middle<=height*2/3}?:return conflict
      return Result(candidate.text.trim().takeUnless{blocked(it) || status.matches(it) || it in profile}?:return conflict)
    }
    // Outside a bounded navigation row an explicit heading takes priority
    // over ordinary text further down. Repeated semantics of the same
    // overlapping view are one label, not two different people.
    val labels=if(bar==null)names.filter{it.heading}.ifEmpty{names} else names
    val first=labels.firstOrNull()?:return Result(null)
    if(labels.all{l->l.text.trim()==first.text.trim() && l.top<first.bottom && l.bottom>first.top &&
        (l.right==l.left || first.right==first.left || l.left<first.right && l.right>first.left)})
      return Result(first.text.trim().takeUnless{it in profile}?:return conflict)
    return if(bar!=null)Result(joined(labels)?:return conflict) else conflict
  }
}
