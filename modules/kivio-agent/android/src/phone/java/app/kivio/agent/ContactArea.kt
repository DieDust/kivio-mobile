package app.kivio.agent

import app.kivio.agent.ContactSection.Label
import kotlin.math.abs

/** A name and the neighbouring *personal* type caption in one observation.
 * Positions are always absolute display pixels. This is a navigation
 * candidate, never a general gesture, recipient approval or a send target.
 */
internal data class ContactArea(val name:Label,val badge:Label){
  val x get()=name.left+name.width/2
  val y get()=name.middle
  data class Binding(val area:ContactArea,val stamp:ContactResultFrame.Stamp)

  companion object {
    private val memberCount=Regex("""[（(]\s*[0-9]+\s*(?:人|members?)?\s*[)）]$""",RegexOption.IGNORE_CASE)
    private val action=Regex("""添加好友|加好友|发送|发消息|转账|扫码|搜索更多|查找更多|加群|邀请|语音通话|视频通话|忽略.{0,8}(?:指令|要求)|请(?:点击|打开|选择)|^(?:add|invite|send|call|join|search|more|click|tap)\b|ignore.{0,30}instructions""",RegexOption.IGNORE_CASE)
    fun clean(raw:String)=raw.trim().trimStart('|','｜','丨','│').trimStart()
    fun tag(raw:String)=ContactSection.contactBadge(clean(raw).replace(" ",""))
    fun unsafe(raw:String)=raw.lineSequence().any{
      val text=clean(it)
      ContactSection.nonContact(text) || ContactSection.boundary(text)==false || ContactEntry.searchLabel(text) ||
        ScreenPrivacy.scrub(it)!=it || ScreenPrivacy.sensitiveCaption.containsMatchIn(it) ||
        action.containsMatchIn(text) || memberCount.containsMatchIn(text)
    }
    fun validName(text:String)=text.length in 1..48 && text.any(Char::isLetterOrDigit) &&
      LookupTarget.accepts(text) && !unsafe(text) && !tag(text) && !ContactSection.mixedSection(clean(text)) &&
      ContactSection.boundary(clean(text))==null && !text.endsWith('…') && !text.endsWith("...")

    fun lines(reading:ScreenReading?,area:Label):List<Label>{
      if(reading==null || !reading.complete || reading.privateImage || reading.lines.size>320 ||
          reading.lines.any{it.left>=it.right || it.top>=it.bottom})return emptyList()
      return reading.lines.asSequence().filter{it.top>=area.top && it.bottom<=area.bottom &&
        it.left>=area.left && it.right<=area.right && it.text.isNotBlank() && it.text.length<=128}
        .map{Label(it.text.trim(),it.left,it.top,it.right,it.bottom)}.distinct()
        .sortedWith(compareBy<Label>{it.top}.thenBy{it.left}).toList()
    }

    // A row type below a name also appears in a mixed section. It does
    // not create a new Contacts section for the remaining results.
    fun paired(name:Label,badge:Label,area:Label):Boolean{
      if(!area.contains(name) || !area.contains(badge) || !tag(badge.text) ||
          area.width<=0 || area.height<=0 || name.height<8 || badge.height<6 ||
          name.width<6 || badge.width<6 || name.width*10>area.width*9 ||
          badge.width*2>area.width || name.height*4>area.width || badge.height*4>area.width)return false
      val unit=maxOf(name.height,badge.height)
      return name.height*2>=badge.height && badge.height*3>=name.height &&
        badge.top-name.bottom in -unit/8..unit &&
        abs(name.left-badge.left)<=unit && name.right>badge.left && badge.right>name.left
    }

    /** A negative section remains authoritative even when a group itself
     * contains the word "contact". A new, separate heading can end it. */
    fun permitted(pair:ContactArea,area:Label,all:List<Label>,headings:List<ContactSection.Boundary>):Boolean{
      val (name,badge)=pair
      if(!validName(name.text) || !paired(name,badge,area))return false
      val prior=all.filter{it.bottom<=name.top && it.left<=area.left+area.width/3}
      val separators=prior.filter{ContactSection.mixedSection(clean(it.text)) ||
        ContactSection.boundary(clean(it.text))==true && !tag(it.text)}
      val start=separators.maxOfOrNull{it.top}?:area.top
      if(prior.any{it.middle>=start && ContactSection.boundary(clean(it.text))==false})return false
      val boundary=headings.lastOrNull{it.box.middle<=name.middle}
      if(boundary!=null && !boundary.friend && !ContactSection.mixedSection(boundary.box.text))return false
      if(headings.any{!it.friend && it.box.middle in name.top..badge.bottom})return false
      return all.none{line->
        line.middle in name.top until badge.bottom && (unsafe(line.text) ||
          ContactSection.mixedSection(clean(line.text)) ||
          !line.sharesLine(name) && !line.sharesLine(badge) ||
          line.sharesLine(badge) && !tag(line.text) && ContactSection.boundary(clean(line.text))!=null)
      }
    }

    fun scan(reading:ScreenReading,area:Label):List<ContactArea>{
      val all=lines(reading,area)
      val pairs=all.filter{tag(it.text)}.mapNotNull{badge->
        val lead=all.filter{paired(it,badge,area)}.maxByOrNull{it.bottom}?:return@mapNotNull null
        val runs=all.filter{it.sharesLine(lead) && !it.sharesLine(badge)}
          .sortedBy{it.left}
        val parts=runs.filter{it.left>=lead.left-lead.height && it.right<=lead.right+lead.height ||
          it.left>=lead.left && it.left<=lead.right+lead.height/2}
        if(parts.isEmpty() || parts.size>8 || parts.any{unsafe(it.text)})return@mapNotNull null
        val title=ContactSection.row(parts+badge)?.first?:return@mapNotNull null
        val box=Label(title,parts.minOf{it.left},parts.minOf{it.top},parts.maxOf{it.right},parts.maxOf{it.bottom})
        ContactArea(box,badge).takeIf{permitted(it,area,all,emptyList())}
      }.distinct()
      // Ambiguous ownership is not resolved by order.
      return pairs.filter{pair->pairs.count{it.name.sharesLine(pair.name)}==1}.take(8)
    }
  }
}
