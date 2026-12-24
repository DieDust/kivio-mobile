package app.kivio.agent

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo as Node
import app.kivio.agent.ContactTransfer.Job

/** A counted section title is still a boundary. In particular, a group
 * returned below a friend must never be offered as a recipient. */
internal object ContactSection {
  private val friends=setOf("联系人","好友","我的好友","我的联系人","qq好友","qq 好友","qq联系人","qq 联系人",
    "微信联系人","微信好友","friends","my friends","contacts","my contacts","qq contacts","qq friends","wechat contacts")
  private val mixedTitles=setOf("最常使用","最常用","常用","经常使用","frequently used","most frequently used","most used")
  private val badges=setOf("联系人","好友","contact","friend")
  fun mixedSection(label:String)=clean(label) in mixedTitles
  fun contactBadge(label:String)=label.trim().lowercase() in badges
  private val others=setOf("群聊","群","群组","qq群","群成员","群文件","group chats","groups","chats",
    "聊天记录","消息记录","相关聊天记录","聊天消息","公众号","频道","qq频道","文件","查看更多","搜索网络","更多",
    "people","chat history","recent","files","official accounts","subscriptions","mini programs","小程序","搜一搜",
    "网络结果","朋友圈","moments","services","服务","企业微信联系人","微信群","更多结果","more","see more",
    "channels","recent searches","news","搜索历史","最近搜索","群聊记录","群消息","群聊天记录","群组消息",
    "历史记录","来自群聊","聊天群","我的群聊","我的群","qq 群","group messages","group members","message history",
    "添加好友","添加联系人","查找群聊","搜索群聊","搜索聊天记录","add friends","add contacts")
  private val count=Regex("""(?:\s*[(（]\s*(?:共\s*)?[0-9]{1,5}\+?\s*[个位条]?\s*[)）]|\s+[0-9]{1,5}\+?)$""")
  private val quantity=Regex("""(?:[(（]\s*)?(?:共\s*)?[0-9]{1,5}\+?\s*[个位条]?(?:\s*[)）])?""")
  private val more=setOf("更多","查看更多","查看全部","more","see more","view all","show more")
  private val arrow=setOf(">","›","》","〉","»","＞")
  private val send=setOf("发送","Send","发消息","发送消息","添加","邀请","加好友","Send message","Invite","Add",
    "加群","转账","扫码","语音通话","视频通话","搜索更多","查找更多")
  private val disclosure=Regex("""(?:\s*(?:查看更多|查看全部|更多)(?:联系人|好友|群聊|聊天记录)?|\s+(?:see more|show more|view all|more))$""")
  private val denied=Regex("""^(?:群聊|群组|群消息|群成员|群文件|聊天记录|消息记录|来自群聊|聊天消息|group chats?|groups|chat history|message history)\s*[:：,，·|｜]|(?:更多|查看全部)(?:群聊|聊天记录)$""")
  private val membership=Regex("""^(?:(?:包含(?:成员|群成员)?|contains|group members?)\s*[:：]|(?:共\s*)?[0-9]+\+?\s*条\s*(?:相关)?(?:聊天|消息)记录)""")
  private val memberPrefixes=setOf("包含","包含成员","包含群成员","contains","group member","group members")
  private val typeSeparator=Regex("""\s*[,，·|｜]\s*""")
  private fun clean(label:String):String{
    // A decorative left rule can be a separate glyph in an image. Strip
    // it from section labels only, never from a person's actual spelling.
    val title=label.trim().trimStart('|','｜','丨','│').trimStart()
      .trimEnd{it.toString() in arrow}.trimEnd().lowercase()
    // Some trees collapse a heading and its trailing action into one label.
    val base=title.replace(disclosure,"").trimEnd(' ',',','，','·').replace(count,"").trim()
    return if((base in friends || base in others || base in mixedTitles) && !denied.containsMatchIn(title))base
      else title.replace(count,"").trim()
  }
  fun nonContact(label:String):Boolean{
    val title=clean(label)
    return title in others || denied.containsMatchIn(title) || membership.containsMatchIn(title)
  }
  // Some apps put the contact type INSIDE the row instead of above the list.
  // A type badge certifies only its own row, never the rows following it.
  fun friendRow(section:Boolean?,tags:List<Boolean?>):Boolean =
    section!=false && false !in tags && (section==true || true in tags)
  fun boundary(label:String,heading:Boolean=false):Boolean?{
    val title=clean(label)
    return when {
      title in mixedTitles->null
      title in friends->true
      heading || title in others || denied.containsMatchIn(title) || title.startsWith("更多") ||
        title.startsWith("查看更多") || title.startsWith("查看全部") || title.endsWith("聊天记录")->false
      else->null
    }
  }
  data class Label(val text:String,val left:Int,val top:Int,val right:Int,val bottom:Int,
                   val heading:Boolean=false,val icon:Boolean=false,val excluded:Boolean=false,
                   val description:String=""){
    val middle get()=(top+bottom)/2
    val height get()=bottom-top
    val width get()=right-left
    fun contains(other:Label)=left<=other.left && top<=other.top && bottom>=other.bottom && right>=other.right
    fun aligned(other:Label)=middle in other.top until other.bottom && other.middle in top until bottom
    // Smaller glyph runs may occupy only the lower half of the line.
    fun sharesLine(other:Label):Boolean{
      val overlap=minOf(bottom,other.bottom)-maxOf(top,other.top)
      return overlap>0 && overlap*3>=minOf(height,other.height)*2
    }
  }
  private val clock=Regex("""[0-9]{1,2}[:：][0-9]{2}(?:[:：][0-9]{2})?""")
  private val groupPrefix=Regex("""(?:来自分组|好友分组|分组|备注|group|remark)\s*[:：]""",RegexOption.IGNORE_CASE)
  private fun valid(text:String)=text.length<=48 && LookupTarget.accepts(text) && !clock.matches(text)
  private fun validTitle(text:String)=valid(text) && !groupPrefix.containsMatchIn(text) && !nonContact(text) &&
    text !in send && !text.endsWith('…') && !text.endsWith("...")
  private fun pairedNotes(first:String,second:String):String?{
    // Keep one explicitly labelled group and one explicitly labelled
    // remark. Two plain captions may instead be two different people.
    fun remark(value:String):Boolean?{
      val prefix=groupPrefix.find(value)?.takeIf{it.range.first==0}?:return null
      val body=value.substring(prefix.range.last+1).trim()
      if(!valid(body) || nonContact(body))return null
      return prefix.value.startsWith("备注") || prefix.value.startsWith("remark",true)
    }
    val a=remark(first)?:return null
    val b=remark(second)?:return null
    return if(a==b)null else "$first · $second".takeIf(::valid)
  }

  // A row description can contain a name and a separate labelled remark.
  // A comma alone is not a separator: it may be part of the actual name.
  private fun described(raw:String):Pair<String,String>?{
    if(raw.length>256)return null
    val lines=raw.lines().map{it.trim()}.dropLastWhile{it.isEmpty() || clock.matches(it)}
    if(lines.size==3 && validTitle(lines.first()))
      return pairedNotes(lines[1],lines[2])?.let{lines.first() to it}
    if(lines.size !in 1..2 || lines.any(::nonContact))return null
    val group=groupPrefix.find(lines.first())
    val name=if(group==null)lines.first() else lines.first().take(group.range.first).trimEnd(' ',',','，','·','；',';')
    if(!validTitle(name) || group!=null && lines.size>1)return null
    val detail=if(group==null)lines.getOrNull(1) else lines.first().substring(group.range.first)
    return name to detail?.takeIf(::valid).orEmpty()
  }

  // A highlight can split one name into several adjacent text runs. Preserve
  // the exact spaces inside the runs and never invent separators or characters.
  private fun line(parts:List<Label>,hasSubtitle:Boolean=false):Pair<String,Label?>?{
    if(parts.isEmpty())return null
    // A rich-text wrapper and the spans it draws may both be exposed.
    // Collapse the wrapper only when all inner runs reconstruct it exactly.
    if(parts.size in 3..32){
      val outer=parts.singleOrNull{parent->parts.all(parent::contains)}
      if(outer!=null){
        val children=parts.filterNot{it===outer}
        val inner=join(children,hasSubtitle)
        if(inner?.second==null && inner?.first==outer.text.trim())return inner
      }
    }
    return join(parts,hasSubtitle)
  }

  private fun join(parts:List<Label>,hasSubtitle:Boolean):Pair<String,Label?>?{
    val ordered=parts.sortedBy{it.left}
    var last=ordered.first()
    val text=StringBuilder(last.text)
    var side:Label?=null
    for(part in ordered.drop(1)){
      val gap=part.left-last.right
      val height=maxOf(last.height,part.height)
      // Gaps scale with text size. A padded full-width title and a separate
      // trailing remark are not two pieces of the same word.
      val fragment=hasSubtitle || ordered.size>2 || last.height==part.height ||
        last.text.last().isWhitespace() || part.text.first().isWhitespace() ||
        last.text.length==1 || part.text.length==1
      when {
        gap<0 && part.text.trim()==last.text.trim() && (last.contains(part) || part.contains(last))->continue
        // Highlight spans can overlap by a small amount at glyph edges.
        // A larger overlap or a competing title is ambiguous.
        gap<0 && side==null && fragment && -gap*10<=height &&
          -gap*4<=minOf(last.width,part.width)->text.append(part.text)
        gap<0 || side!=null->return null
        gap<=1 || fragment && gap*4<=height->text.append(part.text)
        else ->side=part
      }
      last=part
    }
    return text.toString().trim() to side
  }

  fun row(labels:List<Label>):Pair<String,String>?{
    val visible=labels.filterNot{it.icon || it.text.isBlank()}.distinct()
    val words=visible.filterNot{n->n.text.trim().length==1 && visible.any{other->
      other.text.trim().length>1 && other.text.trim().startsWith(n.text.trim()) &&
        n.right<=other.left && other.top<=n.middle && n.bottom-n.top>other.bottom-other.top
    }}.sortedBy{it.top}
    val lead=words.firstOrNull()?:return null
    // A custom-drawn row may expose its two lines only in its description.
    // Never tokenize names at a space or choose a later line as the name.
    val content=words.filterNot{clock.matches(it.text.trim())}
    val title=content.firstOrNull()?:return null
    if(title!=lead && (title.top>lead.middle || !title.sharesLine(lead) || title.right>lead.left))return null
    if(content.size==1)return described(title.text)
    val (top,below)=content.partition{title.sharesLine(it)}
    val (name,side)=line(top,below.isNotEmpty())?:return null
    if(!validTitle(name) || below.any{it.heading} || side!=null && below.isNotEmpty())return null
    val detail=if(below.isNotEmpty()){
      val start=below.first()
      // A shared parent may span several separate results. Never select
      // the first name while silently discarding another complete line.
      val (caption,extra)=below.partition{start.sharesLine(it)}
      if(extra.isEmpty())line(caption)?.first else {
        if(extra.any{!extra.first().sharesLine(it)})return null
        val first=line(caption)?.takeIf{it.second==null}?.first?:return null
        val second=line(extra)?.takeIf{it.second==null}?.first?:return null
        pairedNotes(first,second)?:return null
      }
    }else side?.text?.trim()?.takeIf{it.any(Char::isLetter)}
    return name to detail?.takeIf(::valid).orEmpty()
  }

  // A section heading and its trailing disclosure action can be siblings
  // with slightly different bounds. A standalone "more" still ends the list.
  data class Entry<T:Any>(val target:T?,val box:Label,val labels:List<Label>)
  data class Found<T:Any>(val target:T,val name:String,val detail:String,val top:Int)
  // Observation only. A visible row without a type may be compared with a
  // fresh image of this same window, but cannot authorize a contact action.
  data class Observed<T:Any>(val target:T,val box:Label,val labels:List<Label>,val section:Boolean?,
                            val excluded:Boolean,val name:String?,val detail:String)
  data class Boundary(val box:Label,val friend:Boolean)
  data class Diagnostics(val unbound:Int,val unclassified:Int,val excluded:Int,val unreadable:Int)
  data class Results<T:Any>(val contacts:List<Found<T>>,val unreadable:Set<T>,val sectioned:Boolean,
                           val rows:List<Observed<T>>,val boundaries:List<Boundary>,val diagnostics:Diagnostics){
    val hasUnreadableContacts get()=unreadable.isNotEmpty() || diagnostics.unbound>0
  }

  // A clickable container may expose the entire identity even when its only
  // accessible children are the timestamp, avatar or group caption. Resolve
  // both sources on this row only. Disagreeing names cannot be combined.
  private fun identity(box:Label,labels:List<Label>):Pair<String,String>?{
    val parts=labels.filterNot{it.icon || it.text.isBlank() || clock.matches(it.text.trim())}
    // When only the lower caption is readable, do not promote it to a name.
    val onlyCaption=parts.isNotEmpty() && parts.all{it.top>=box.middle && !it.heading}
    val visible=if(onlyCaption)null else row(labels)
    val structured=box.description.takeIf{'\n' in it || groupPrefix.containsMatchIn(it)}
    val owner=structured?:box.text.takeUnless{box.icon || box in labels || it.isBlank()}
    if(owner==null || boundary(owner)!=null)return visible
    val whole=described(owner)?:return null
    if(parts.isEmpty())return whole
    val (name,note)=whole
    val caption=if(parts.all{it.sharesLine(parts.first())})line(parts)?.takeIf{it.second==null}?.first else null
    if(!caption.isNullOrBlank()){
      if(onlyCaption || groupPrefix.find(caption)?.range?.first==0){
        if(caption==note)return whole
        if(note.isBlank() && valid(caption))return name to caption
      }
    }
    visible?:return null
    if(name!=visible.first){
      if(visible.second.isNotBlank() && owner.trim()==visible.first+" "+visible.second)return visible
      return null
    }
    if(note.isNotBlank() && visible.second.isNotBlank() && note!=visible.second)return null
    return if(note.isEmpty())visible else whole
  }

  // TalkBack may expose the type and list position as fields of one
  // description. Only peel explicit trailing fields, never split a name
  // at whitespace or discard an unknown field after a supposed badge.
  private val position=Regex("""(?:^|[,，\r\n])\s*(?:(?:列表\s*)?第\s*\d+\s*项(?:\s*[,，]\s*共\s*\d+\s*项)?|(?:位置\s*[:：]\s*|position\s+)?\d+\s*(?:/|of)\s*\d+)$""",RegexOption.IGNORE_CASE)
  private val badgeEnd=Regex("""(?:^|[,，\r\n|｜])\s*(?:${badges.joinToString("|")})$""",RegexOption.IGNORE_CASE)
  private data class Typed(val person:Pair<String,String>?)
  private fun Label.hasBadge()=!icon && badges.any{text.contains(it,true) || description.contains(it,true)}

  // Derive local evidence from this one clickable ancestor. Keep the
  // original labels intact for the second observation before any action.
  private fun typedRow(box:Label,labels:List<Label>):Typed?{
    if(!box.hasBadge() && labels.none{it.hasBadge()})return null
    var typed=false
    val claims=mutableSetOf<String>()
    val captions=mutableListOf<Label>()
    fun strip(raw:String):String{
      if(raw.isBlank() || raw.length>256)return raw
      val value=raw.trimEnd().replace(position,"").trimEnd()
      val suffix=badgeEnd.find(value)?:return if(value==raw.trimEnd())raw else value
      typed=true
      val name=value.take(suffix.range.first).trim()
      if(name.isNotEmpty())claims.add(ContactIdentity.displayKey(name))
      return name
    }
    fun normalize(label:Label):Label{
      if(label.icon)return label
      val text=strip(label.text)
      val description=strip(label.description)
      if(text.isNotBlank() && description.isNotBlank() && description!=text &&
        '\n' !in description && !groupPrefix.containsMatchIn(description))
        claims.add(ContactIdentity.displayKey(description))
      if(text.isEmpty() && contactBadge(label.text.replace(position,"")))captions.add(label)
      return label.copy(text=text.ifEmpty{description},description=description)
    }
    val owner=normalize(box)
    val visible=labels.map{if(it==box)owner else normalize(it)}
    if(!typed)return null
    val words=visible.filterNot{it.icon || it.text.isBlank() || clock.matches(it.text.trim())}
    // A standalone heading, no matter how it is announced, is not a person.
    if(words.isEmpty() && owner.text.isBlank())return null
    if(words.any{!box.contains(it)} || captions.any{!box.contains(it)})return Typed(null)
    var lower=false
    if(captions.any{it!=box} && words.isNotEmpty()){
      val lead=words.minBy{it.top}
      // A lower caption must belong to the same column and follow one
      // unambiguous title line. Never join names from a multi-row wrapper.
      for(tag in captions){
        if(tag==box || lead.sharesLine(tag))continue
        lower=true
        if(lead.top>=box.middle || tag.top<lead.bottom ||
          words.any{!lead.sharesLine(it)} || words.none{it.left<tag.right && it.right>tag.left})return Typed(null)
      }
    }
    val person=identity(owner,visible)?:return Typed(null)
    if(lower && person.second.isNotEmpty() && !groupPrefix.containsMatchIn(person.second))return Typed(null)
    val name=person.first
    return Typed(person.takeIf{boundary(name)==null && !mixedSection(name) && !contactBadge(name) &&
      claims.all{it==ContactIdentity.displayKey(name)}})
  }

  // A search hit inside a group can split the caption and highlighted
  // member name into adjacent spans, even without a group heading.
  private fun memberMatch(labels:List<Label>)=labels.any{prefix->
    !prefix.icon && prefix.text.trim().lowercase() in memberPrefixes &&
      labels.any{part->part.left>=prefix.right && prefix.sharesLine(part) &&
        part.text.trimStart().let{it.startsWith(':') || it.startsWith('：')}}
  }

  // Proximity can invalidate a would-be heading. It never creates a
  // target or gives an unattached subtitle to some other clickable row.
  private fun <T:Any> detached(title:Label,entries:List<Entry<T>>):Boolean=entries.any{other->
    val b=other.box
    if(other.target!=null && b.contains(title))true else {
      val scale=maxOf(b.height,title.height)
      !title.heading && !b.heading && !b.icon && b.bottom<=title.top &&
        (title.top-b.bottom)*2<=scale && kotlin.math.abs(b.left-title.left)*2<=scale &&
        b.text.isNotBlank() && boundary(b.text)==null && !mixedSection(b.text) && validTitle(b.text.trim())
    }
  }

  private fun Label.denied()=excluded || sequenceOf(text,description).any{raw->
    raw.lineSequence().any{line->line.trim() in send || nonContact(line) ||
      typeSeparator.containsMatchIn(line) && line.split(typeSeparator).any{nonContact(it) && clean(it) !in more}}
  }
  private fun Label.disclosure()=clean(text) in more || disclosure.matches(text.trim().lowercase())
  private fun Label.marker()=(boundary(text)!=null || mixedSection(text)) && !disclosure()
  private val titlePieces=(friends+others+mixedTitles).flatMap{title->(1 until title.length).map{title.take(it)}}.toSet()

  // Only join unattached text to recover a known, continuous heading.
  // An unattached name never acquires a click target by proximity.
  private fun <T:Any> headings(entries:List<Entry<T>>):List<Entry<T>>{
    val loose=entries.filter{it.target==null && !it.box.icon && it.box.text.isNotBlank()}.sortedBy{it.box.left}
    val consumed=mutableSetOf<Entry<T>>()
    val result=mutableListOf<Entry<T>>()
    for(first in loose){
      if(first in consumed || first.box.text.trim().lowercase() !in titlePieces)continue
      val parts=mutableListOf(first)
      var title=first.box
      for(other in loose){
        val next=other.box
        if(other in consumed || next.left<title.right || !title.aligned(next))continue
        if((next.left-title.right)*4>maxOf(title.height,next.height))break
        val word=title.text+next.text
        val combined=title.copy(text=word,right=next.right,top=minOf(title.top,next.top),bottom=maxOf(title.bottom,next.bottom),
          heading=title.heading || next.heading,excluded=title.excluded || next.excluded)
        if(!combined.marker() && word.trim().lowercase() !in titlePieces)break
        parts.add(other)
        title=combined
        if(title.marker() && word.trim().lowercase() !in titlePieces)break
      }
      if(parts.size>1 && title.marker()){
        consumed.addAll(parts)
        result.add(Entry(null,title,listOf(title)))
      }
    }
    // Parent captions remain independently available. A "More" child,
    // count or disclosure arrow is not a replacement for the heading.
    for(entry in entries){
      if(entry in consumed)continue
      val box=entry.box
      val labels=entry.labels.filterNot{it.text.isBlank() || it.text.trim() in arrow}
      val core=labels.filterNot{it.disclosure() || quantity.matches(it.text.trim()) || it.icon && !it.marker()}
      val title=when{
        box.marker() && core.all{clean(it.text)==clean(box.text)}->box
        core.size==1 && core.first().marker()->core.first()
        core.size in 2..10 && core.all{it.aligned(core.first())}->{
          val joined=line(core)
          if(joined==null || joined.second!=null || boundary(joined.first)==null && !mixedSection(joined.first))null
          else core.first().copy(text=joined.first,left=core.minOf{it.left},right=core.maxOf{it.right},
            heading=core.any{it.heading})
        }
        else->null
      }
      val supplemental=labels.filterNot{it in core || it.icon}
      val metadata=title!=null && supplemental.all{it.aligned(title) && (title==box || it.left>=title.right ||
        it.left>title.left && it.left+it.right>title.left+title.right)}
      if(title!=null && metadata && (box.text.isBlank() || box==title || clean(box.text)==clean(title.text))){
        val explicit=title.heading || box.heading || supplemental.isNotEmpty()
        val negative=box.excluded || labels.any{it.excluded || denied.containsMatchIn(clean(it.text)) ||
          it.description.lineSequence().any(::nonContact)}
        result.add(entry.copy(labels=listOf(title.copy(heading=explicit,excluded=negative))))
      }else result.add(entry.copy(labels=labels))
    }
    return result
  }

  fun <T:Any> scan(entries:List<Entry<T>>):Results<T> = scan(entries,null)
  fun <T:Any> scan(entries:List<Entry<T>>,viewport:Label?):Results<T>{
    val found=mutableListOf<Found<T>>()
    val unreadable=mutableSetOf<T>()
    val rows=mutableListOf<Observed<T>>()
    val boundaries=mutableListOf<Boundary>()
    var unbound=0
    val ordered=headings(entries).sortedBy{it.box.top}
    val markers=ordered.flatMap{entry->
      entry.labels.takeIf{labels->labels.all{boundary(it.text,it.heading)!=null}}.orEmpty()
    }.filterNot{it.disclosure()}
    val negativeMarkers=markers.filter{boundary(it.text,it.heading)==false || it.denied()}
    var section:Boolean?=null
    var sectioned=false
    for(entry in ordered){
      val labels=entry.labels
      val single=labels.singleOrNull()?.takeUnless{it.icon}
      val neutral=single?.takeIf{mixedSection(it.text)}
      if(neutral!=null){
        val supported=entry.target==null || neutral.heading || entry.box.heading
        section=if(supported && !neutral.denied() && !entry.box.denied() &&
          negativeMarkers.none{it.aligned(neutral)})null else false
        boundaries.add(Boundary(neutral,false))
        sectioned=true
        continue
      }
      val typed=if(entry.target!=null && section!=false)typedRow(entry.box,labels) else null
      if(typed==null && entry.target==null && single!=null && contactBadge(single.text) && detached(single,ordered)){
        if(section==null)unbound++
        sectioned=true
        continue
      }
      val onlyBadge=typed==null && entry.target!=null && single!=null && contactBadge(single.text) &&
        single.top>=entry.box.middle && single!=entry.box
      if(onlyBadge)sectioned=true
      val tags=labels.map{label->
        // Heading semantics on a title inside a result are local to the
        // clickable row. Unknown standalone headings remain boundaries.
        val local=entry.target!=null && label.heading && (typed!=null || section==true &&
          ('\n' in label.text || labels.any{it!=label && !it.icon && boundary(it.text)==null} ||
            entry.box.text.lineSequence().firstOrNull()?.trim()==label.text.trim() && entry.box!=label))
        // A group name such as "My friends" in a second-line remark
        // belongs to the detail. It cannot certify an untyped row.
        boundary(label.text,label.heading && !local)?.takeUnless{friend->friend &&
          (onlyBadge || entry.target!=null && label.top>=entry.box.middle && !label.heading ||
            labels.any{it.bottom<=label.top && !it.icon && boundary(it.text,it.heading)==null})}
      }
      if(typed==null && labels.isNotEmpty() && tags.all{it!=null}){
        val signs=labels.filterNot{action->action.disclosure() && markers.any{
          it.aligned(action) && it.left<action.left
        }}
        // A clickable result named "Friends" under Groups is not a new
        // heading. Require structural evidence to leave an excluded section.
        if(signs.isNotEmpty()){
          val people=signs.all{boundary(it.text,it.heading)==true && !it.denied()} && !entry.box.denied()
          val mixed=signs.any{title->negativeMarkers.any{it.aligned(title)}}
          val supported=entry.target==null && section!=false || signs.any{it.heading ||
            count.containsMatchIn(it.text.trim()) || disclosure.containsMatchIn(it.text.trim().lowercase())} ||
            signs.size<labels.size
          section=people && !mixed && (section==true || supported)
          boundaries.add(Boundary(entry.box,section))
          if(section==true || signs.any{nonContact(it.text) && !it.disclosure()})sectioned=true
        }
        continue
      }
      val target=entry.target
      val box=entry.box
      if(target==null){
        if(section==true && !box.icon && !box.denied() && !quantity.matches(box.text.trim()) &&
          validTitle(box.text.trim()))unbound++
        continue
      }
      val excluded=section==false || false in tags || box.denied() || labels.any{it.denied()} ||
        typed!=null && typed.person==null || memberMatch(labels) ||
        negativeMarkers.any{it!==box && it !in labels && it.middle in box.top until box.bottom &&
          it.right>box.left && it.left<box.right}
      val kind=when{
        excluded->false
        typed!=null || friendRow(section,tags)->true
        else->null
      }
      val resolved=if(excluded || onlyBadge)null else typed?.person?:identity(box,labels.filterIndexed{i,_->tags[i]==null})
      if(viewport==null || viewport.contains(box) && box.width>=viewport.width/2 && box.height>0)
        rows.add(Observed(target,box,labels,kind,excluded,resolved?.first,resolved?.second.orEmpty()))
      if(kind!=true)continue
      sectioned=true
      if(resolved==null)unreadable.add(target)
      else found.add(Found(target,resolved.first,resolved.second,entry.box.top))
    }
    val diagnostics=Diagnostics(unbound,rows.count{it.section==null},rows.count{it.excluded},unreadable.size)
    return Results(found,unreadable,sectioned,rows,boundaries,diagnostics)
  }
}

/** The chosen app's visible friend search and one-to-one composer only. Never look at
 * another display, type by coordinate, use the clipboard, or press Enter. */
internal class ContactWindow private constructor(
  val page:ContactTransfer.Page, private val targets:Map<Job,List<Node>>, private val packageId:String,
  private val submitLabel:Node?,val regions:List<ContactImage.Zone>,
  private val painted:List<Node> = emptyList(),private val entries:Map<Job,EntryBinding> = emptyMap(),
  val resultLayout:ContactVisualRows<Node>?=null,
  val receiptArea:List<Int> = emptyList(),
  private val recent:List<EntryBinding> = emptyList()
){
  private class EntryBinding(val job:Job,val target:Node,val screen:Rect,
                             val evidence:List<Pair<Node,ContactEntry.Item>>){
    // Order in a traversal is transient. Bind the actual window/node identity
    // and the complete control, including its non-clickable children.
    // Keep preview text in this live observation only. Page equality binds a
    // recent row by source, geometry and title. Refresh all parts at dispatch.
    val source=if(job==Job.CONTACT)ContactTransfer.Source(target to target.bounds())
      else ContactTransfer.Source(Triple(job,target,evidence.toSet()))
  }
  /** Reuse only labels belonging to this observation's own action owners.
   * The caller checks the active window, field, grant and pixels again
   * before applying an OCR or vision read to a freshly collected tree. */
  fun withReading(reading:ScreenReading):ContactWindow{
    val layout=resultLayout?:return this
    return withVisual(layout.read(reading))
  }
  fun readResultPixels(frame:android.graphics.Bitmap,viewport:List<Int>):ScreenReading?=
    ContactResultFrame.capture(this,frame,viewport)?.use{it.read()}
  val listTop get()=resultLayout?.area?.top?:if(recent.isNotEmpty())page.contacts.minOfOrNull{it.top} else null
  fun visibleResults(bottom:Int,hidden:List<ContactSection.Label> = emptyList()):ContactWindow{
    if(recent.isNotEmpty()){
      // A covered row may hide a second person with the same name. Keep the
      // search entry, but do not promote a different, still-visible row.
      val checked=page.contacts.mapIndexed{i,row->
        val b=recent[i].target.bounds()
        if(b.bottom<=bottom && hidden.none{b.intersects(it.left,it.top,it.right,it.bottom)})row
        else row.copy(source=null)
      }
      if(checked==page.contacts)return this
      return ContactWindow(page.copy(contacts=checked),targets,packageId,submitLabel,regions,painted,entries,recent=recent)
    }
    val layout=resultLayout?:return this
    if(layout.area.bottom<=bottom && hidden.isEmpty())return this
    val keep=page.contacts.indices.filter{i->
      val b=targets[Job.CONTACT]?.getOrNull(i)?.bounds()?:return@filter false
      b.bottom<=bottom && hidden.none{b.intersects(it.left,it.top,it.right,it.bottom)}
    }
    val visible=page.copy(contacts=keep.map{page.contacts[it]},
      unreadableContacts=page.unreadableContacts || keep.size<page.contacts.size)
    return ContactWindow(visible,targets+(Job.CONTACT to keep.map{targets.getValue(Job.CONTACT)[it]}),
      packageId,submitLabel,emptyList(),emptyList(),entries,layout.clipped(bottom,hidden))
  }
  fun withVisual(labels:List<ContactVisualRows.Read>):ContactWindow{
    val layout=resultLayout?:return this
    if(labels.isEmpty() || page.searchText.isNullOrBlank() || page.field==null || page.editor!=null ||
        page.send || page.openChat || page.searchFeedback!=SearchFeedback.UNKNOWN)return this
    val rows=page.contacts.toMutableList()
    val actions=targets[Job.CONTACT].orEmpty().toMutableList()
    if(actions.size!=rows.size)return this
    for(label in labels.sortedBy{it.id}){
      val row=layout.rows.getOrNull(label.id-1)?:return this
      if(row.excluded || row.section==false || row.target in actions)return this
      val source=ContactTransfer.Source(row.target to row.box)
      rows.add(ContactTransfer.Contact(label.name,label.detail,row.box.top,source,true))
      actions.add(row.target)
    }
    return ContactWindow(page.copy(contacts=rows),targets+(Job.CONTACT to actions),packageId,
      submitLabel,regions,painted,entries,layout)
  }
  fun withAreas(pairs:List<ContactArea>,stamp:ContactResultFrame.Stamp):ContactWindow{
    val layout=resultLayout?:return this
    if(pairs.isEmpty() || pairs.size>8 || page.searchText.isNullOrBlank() || page.editor!=null ||
        page.send || page.openChat || page.field==null || page.searchFeedback!=SearchFeedback.UNKNOWN ||
        stamp.page.window!=page.window || stamp.page.field!=page.field || stamp.page.searchText!=page.searchText ||
        layout.area!=stamp.area || layout.hidden!=stamp.hidden || layout.rows!=stamp.rows || layout.boundaries!=stamp.headings ||
        targets[Job.CONTACT].orEmpty().size!=page.contacts.size)return this
    val extra=pairs.map{pair->
      if(!layout.standalone(pair,null) || pairs.count{it.name.sharesLine(pair.name)}!=1)return this
      ContactTransfer.Contact(pair.name.text,"",pair.name.top,
        ContactTransfer.Source(ContactArea.Binding(pair,stamp)),true)
    }
    return ContactWindow(page.copy(contacts=page.contacts+extra),targets,packageId,
      submitLabel,regions,painted,entries,layout)
  }
  /** Only a fresh CONTACT command can address an unbound name. Node
   * failures must never be retried by coordinate. */
  fun contactArea(command:ContactTransfer.Command):ContactArea?{
    if(command.job!=Job.CONTACT || command.index<targets[Job.CONTACT].orEmpty().size ||
        page.editor!=null || page.openChat || page.send || page.searchText.isNullOrBlank())return null
    val entry=page.contacts.getOrNull(command.index)?:return null
    if(!entry.visual || entry.source!=command.contactSource)return null
    val (pair,stamp)=entry.source?.area()?:return null
    if(stamp.page.window!=page.window || stamp.page.field!=page.field || stamp.page.searchText!=page.searchText ||
        entry.name!=pair.name.text || entry.top!=pair.name.top || resultLayout?.standalone(pair,null)!=true)return null
    return pair
  }
  fun withLabels(labels:List<ContactImage.Label?>):ContactWindow{
    if(regions.isEmpty() || labels.size!=regions.size)return this
    if(painted.isEmpty()){
      if(page.title!=null || page.headerIssue!=ChatHeader.Issue.MISSING || regions.size!=1)return this
      val label=labels.single()
      val result=page.copy(title=label?.name,headerIssue=label?.issue?:ChatHeader.Issue.UNREADABLE,
        imageTitle=label?.name!=null)
      return ContactWindow(result,targets,packageId,submitLabel,regions,receiptArea=receiptArea)
    }
    val rows=page.contacts.toMutableList()
    val buttons=targets[Job.CONTACT].orEmpty().toMutableList()
    for((i,target) in painted.withIndex()){
      val label=labels[i]?:continue
      val name=label.name?:continue
      rows.add(ContactTransfer.Contact(name,label.detail,regions[i].bounds.top,ContactTransfer.Source(target),true))
      buttons.add(target)
    }
    // Retain the uncertainty flag. Even an exact OCR candidate must be
    // picked by the user and freshly located before it can be opened.
    return ContactWindow(page.copy(contacts=rows),targets+(Job.CONTACT to buttons),packageId,submitLabel,regions,painted)
  }

  fun enact(command:ContactTransfer.Command,allowed:()->Boolean):Boolean{
    val node=targets[command.job]?.getOrNull(command.index)?:return false
    if(!node.refresh() || node.windowId!=page.window || !valid(node,packageId) || !node.isEnabled || !allowed())return false
    fun current(found:EntryBinding,source:ContactTransfer.Source?)=
      command.job==found.job && node==found.target && source==found.source &&
        page.editor==null && page.searchText==null && node.isClickable &&
        found.evidence.all{(part,before)->
          (part===node || part.refresh()) && part.windowId==page.window && valid(part,packageId) &&
            part.entryItem(found.screen,-1,before.history)==before
        }
    return when(command.job){
      Job.WRITE,Job.QUERY->node.isEditable && node.raw()==(if(command.job==Job.QUERY)page.searchText else page.editor) && node.performAction(Node.ACTION_SET_TEXT,Bundle().apply{
        putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,command.text)
      })
      Job.SEND->{
        val label=submitLabel?:return false
        val field=targets[Job.WRITE]?.singleOrNull()?:return false
        label.refresh() && field.refresh() && valid(field,packageId) && field.windowId==page.window &&
          field.isEditable && field.raw()==page.editor && field.isEnabled &&
          sendTarget(label,field.bounds(),packageId,page.window)==node && allowed() &&
          node.performAction(Node.ACTION_CLICK)
      }
      Job.INSPECT->node.isClickable && !node.isCheckable && page.editor=="" &&
        page.destinations.getOrNull(command.index)?.let{it.source==ContactTransfer.Source(node) &&
          it.name==node.label() && it.bounds==node.bounds().flattenToString()}==true &&
        allowed() && node.performAction(Node.ACTION_CLICK)
      Job.RETURN,Job.BACK->{
        val editor=targets[Job.WRITE]?.singleOrNull()
        val safe=if(command.job==Job.BACK)page.editor==null && editor==null else
          page.editor=="" && page.backToList && editor!=null && editor.refresh() &&
            valid(editor,packageId) && editor.windowId==page.window && editor.isEditable && editor.isEnabled &&
            editor.raw().isEmpty() && page.field==ContactTransfer.Source(editor)
        safe && page.searchText==null && page.returnSource==ContactTransfer.Source(node) &&
          node.isClickable && !node.isCheckable && !node.isEditable && !node.isScrollable &&
          node.label().let{it.isBlank() || ChatNavigation.labelled(it)} &&
          allowed() && node.performAction(Node.ACTION_CLICK)
      }
      Job.SEARCH,Job.DIRECTORY->{
        val found=entries[command.job]?:return false
        val source=if(command.job==Job.SEARCH)page.entrySource else page.directorySource
        current(found,source) && allowed() && node.performAction(Node.ACTION_CLICK)
      }
      Job.CONTACT->{
        val contact=page.contacts.getOrNull(command.index)?:return false
        if(command.contactSource!=null && command.contactSource!=contact.source)return false
        if(contact.recent){
          val found=recent.getOrNull(command.index)?:return false
          if(packageId!=MessageChannel.QQ.packageId || page.title!=null || page.openChat || page.send ||
            command.contactSource==null || !current(found,command.contactSource))return false
        }
        if(contact.visual && resultLayout!=null){
          val row=resultLayout.rows.singleOrNull{it.target==node}?:return false
          val b=row.box
          if(contact.source!=ContactTransfer.Source(node to b) || node.bounds()!=Rect(b.left,b.top,b.right,b.bottom) ||
              node.isEditable || node.isScrollable || node.isCheckable || node.isContextClickable)return false
        }
        ContactTree.canOpen(node) && allowed() && node.performAction(Node.ACTION_CLICK)
      }
      Job.CHAT->node.isClickable && node.performAction(Node.ACTION_CLICK)
      else->false
    }
  }
  companion object {
    private val sideEffect=Regex("通话|语音|视频|电话|呼叫|拨号|拍摄|邀请|拉黑|屏蔽|举报|置顶|免打扰|切换|关闭|取消|播放|编辑|修改|添加|加好友|撤回|退出|打赏|voice|video|phone|invite|block|report|mute|toggle|close|edit|add|record|upload|camera|dial|play",RegexOption.IGNORE_CASE)
    fun safeInspection(label:String)=NavigationGoal.safe(label) && !sideEffect.containsMatchIn(label)
    fun searchLabel(raw:CharSequence?)=ContactEntry.searchLabel(raw)
    private val sendLabels=setOf("发送","Send")
    private val composing=setOf("输入消息","发消息","输入内容","输入文字","请输入消息","请输入内容","Type a message","Message")
    private val actions=setOf("更多","更多选项","聊天设置","聊天信息","语音通话","视频通话","电话","设置",
      "More","More options","Chat settings","Voice call","Video call","Call")
    private val avatars=setOf("头像","好友头像","个人头像","Avatar","Profile photo")
    private val titleIds=setOf("title","name","chat_title","tv_title","title_text","aio_title","titleText","nickname")
    private val bodyIds=setOf("message_list","chat_list","message_content","chat_content","msg_list","msg_content")
    private val bodyClasses=setOf("ScrollView","RecyclerView","ListView")
    private val bars=setOf("toolbar","action_bar","title_bar","navigation_bar","top_bar")
    private val voiceControls=setOf("切换到语音输入","切换到语音","按住说话","语音输入","语音消息","Switch to voice","Voice input")
    private val emojiControls=setOf("表情","选择表情","打开表情面板","表情符号","Emoji","Stickers")
    private fun valid(n:Node,packageId:String)=n.isVisibleToUser && n.packageName?.toString()==packageId &&
      !n.isPassword && (android.os.Build.VERSION.SDK_INT<34 || !n.isAccessibilityDataSensitive)
    private fun Node.bounds()=Rect().also{getBoundsInScreen(it)}
    private fun Node.label()=if(isEditable)"" else (text?.takeIf{it.isNotBlank()}?:contentDescription)?.toString()?.trim().orEmpty()
    private fun Node.raw()=if(isShowingHintText)"" else text?.toString().orEmpty()
    private fun Node.visibleHint()=hintText?.takeUnless{it.isBlank()}?:text?.takeIf{isShowingHintText}
    private fun Node.key()=viewIdResourceName.orEmpty().substringAfterLast('/')
    internal fun Node.entryItem(screen:Rect,parent:Int,history:Boolean,r:Rect=bounds()):ContactEntry.Item{
      return ContactEntry.Item(r.left-screen.left,r.top-screen.top,r.right-screen.left,r.bottom-screen.top,
        parent,text?.toString().orEmpty().take(81),contentDescription?.toString().orEmpty().take(81),
        hintText?.toString().orEmpty().take(81),key(),className?.toString()?.substringAfterLast('.').orEmpty(),
        isClickable,isEnabled,isSelected,isCheckable || isEditable || isScrollable || isContextClickable || isPassword,
        history,collectionItemInfo?.rowIndex?:-1,android.os.Build.VERSION.SDK_INT>=28 && isHeading)
    }
    // The visible label may be a child of the clickable button. Never
    // promote the whole action row, the editor or an unrelated ancestor.
    private fun sendTarget(label:Node,field:Rect,app:String,window:Int):Node?{
      if(label.label() !in sendLabels)return null
      var node=label
      repeat(3){
        val r=node.bounds()
        if(!valid(node,app) || node.windowId!=window || !node.isEnabled || node.isEditable ||
          node.isCheckable || r.isEmpty || r.centerY() !in field.top..field.bottom ||
          r.left<field.right-field.width()/20 || r.centerX()<=field.right ||
          r.height()>field.height()*2 || r.width()>field.width() ||
          node.label().let{it.isNotEmpty() && it !in sendLabels})return null
        if(node.isClickable)return node
        node=node.parent?:return null
      }
      return null
    }
    fun read(root:Node,request:MessageRequest,unsafe:(String)->Boolean):ContactWindow?{
      if(!valid(root,request.packageId))return null
      val screen=root.bounds()
      if(screen.width()<160 || screen.height()<240)return null
      val nodes=ArrayList<Node>()
      val parents=ArrayList<Int>()
      var blocked=false
      val history=mutableSetOf<Node>()
      val contactTree=ContactTree()
      fun walk(n:Node,depth:Int,inHistory:Boolean,parent:Node?=null,ancestor:Int=-1){
        if(blocked || !n.isVisibleToUser)return
        if(depth>40 || nodes.size>=1100 || n.windowId!=root.windowId || !valid(n,request.packageId) ||
          unsafe(n.label()) || (n.isEditable && unsafe(n.key()+" "+n.hintText))){blocked=true;return}
        val body=inHistory || n.isScrollable || n.collectionInfo!=null || n.key() in bodyIds ||
          n.className?.toString()?.substringAfterLast('.') in bodyClasses
        var index=ancestor
        if(Rect.intersects(screen,n.bounds())){
          index=nodes.size
          parents.add(ancestor)
          nodes.add(n)
          if(body)history.add(n)
        }
        val owner=contactTree.visit(n,parent)
        for(i in 0 until n.childCount)n.getChild(i)?.let{walk(it,depth+1,body,owner,index)}
      }
      walk(root,0,false)
      if(blocked)return null
      val top=screen.top+screen.height()*27/100
      val lower=screen.top+screen.height()/2
      val labelNodes=nodes.filter{it.label().isNotEmpty()}.sortedBy{it.bounds().top}
      val fixed=labelNodes.filterNot{it in history}
      val edits=nodes.filter{it.isEnabled && it.isEditable}
      if(edits.size>1)return null
      val editor=edits.singleOrNull()
      val search=editor?.takeIf{it.bounds().centerY()<=top &&
        ContactEntry.field(it.key(),it.visibleHint(),it.contentDescription,
          fixed.any{n->n.label() in setOf("取消","Cancel") && n.bounds().centerY()<=top})}
      // Some apps replace the emoji/voice controls with Send only after
      // typing. A lone lower edit box or a message saying "Send" is not proof.
      val composer=editor?.takeIf{field->
        val r=field.bounds()
        val hint=field.hintText?.toString().orEmpty()
        val description=field.contentDescription?.toString().orEmpty()
        if(search!=null || r.centerY()<=lower || field.key().contains("search",true) ||
          listOf(hint,description).any{it.contains("搜索") || it.contains("search",true)})return@takeIf false
        val named=field.key() in setOf("input","chat_input","msg_input","input_edit","input_edit_text","aio_input","et_input") ||
          hint in composing || description in composing
        val controls=fixed.filter{n->n.isEnabled && n.bounds().centerY() in r.top..r.bottom}
        named || controls.any{n->n.label() in sendLabels && sendTarget(n,r,request.packageId,root.windowId)!=null} ||
          (hint.isBlank() && description.isBlank() && r.width()>=screen.width()/3 &&
            controls.any{it.label() in voiceControls && it.bounds().centerX()<r.left} &&
            controls.any{it.label() in emojiControls && it.bounds().centerX()>r.right})
      }
      fun clickable(n:Node):Node?{
        var next:Node?=n
        repeat(4){
          val v=next?:return null
          if(!valid(v,request.packageId)||v.windowId!=root.windowId||v.bounds().height()>screen.height()/4)return null
          if(v.isClickable && v.isEnabled && !v.isCheckable)return v
          next=v.parent
        }
        return null
      }
      val targets=mutableMapOf<Job,List<Node>>()
      val parts=if(editor!=null)emptyList() else nodes.mapIndexed{i,n->n.entryItem(screen,parents[i],n in history)}
      val matches=ContactEntry.find(parts,screen.width(),screen.height())
      val entries=mutableMapOf<Job,EntryBinding>()
      fun binding(job:Job,found:ContactEntry.Match)=EntryBinding(job,nodes[found.target],screen,
        found.evidence.map{i->nodes[i] to parts[i].copy(parent=-1)})
      fun bind(job:Job,found:ContactEntry.Match?){
        found?:return
        val target=nodes[found.target]
        targets[job]=listOf(target)
        entries[job]=binding(job,found)
      }
      bind(Job.SEARCH,matches.search)
      bind(Job.DIRECTORY,matches.directory)
      val names=mutableListOf<ContactTransfer.Contact>()
      val recent=mutableListOf<EntryBinding>()
      if(editor==null && request.channel==MessageChannel.QQ && request.searchApps.isEmpty() && matches.messages!=null){
        for(row in RecentConversation.find(parts,screen.width(),screen.height(),matches)){
          val entry=binding(Job.CONTACT,row.match)
          recent.add(entry)
          names.add(ContactTransfer.Contact(row.name,top=entry.target.bounds().top,source=entry.source,recent=true))
        }
        if(recent.isNotEmpty())targets[Job.CONTACT]=recent.map{it.target}
      }
      val regions=mutableListOf<ContactImage.Zone>()
      val painted=mutableListOf<Node>()
      var unreadableContacts=false
      var resultLayout:ContactVisualRows<Node>?=null
      if(search!=null){
        targets[Job.QUERY]=listOf(search)
        val results=contactTree.read(search,screen)
        unreadableContacts=results.hasUnreadableContacts
        if(search.raw().isNotBlank()){
          val topOfList=maxOf(search.bounds().bottom,screen.top)
          if(topOfList<screen.bottom)resultLayout=ContactVisualRows(results,
            ContactSection.Label("",screen.left,topOfList,screen.right,screen.bottom))
        }
        for(node in results.unreadable.sortedBy{it.bounds().top}.take(4)){
          val r=node.bounds()
          if(r.width()<screen.width()/2 || !screen.contains(r) || r.height()>screen.height()/7 ||
            !node.label().isBlank() || labelNodes.any{Rect.intersects(it.bounds(),r)})continue
          regions.add(ContactImage.Zone(r,ContactTransfer.Source(node)))
          painted.add(node)
        }
        for(friend in results.contacts){
          names.add(ContactTransfer.Contact(friend.name,friend.detail,friend.top,ContactTransfer.Source(friend.target)))
        }
        targets[Job.CONTACT]=results.contacts.map{it.target}
      }
      val toolbar=nodes.singleOrNull{n->
        (n.key() in bars || n.className?.toString()?.endsWith(".Toolbar")==true) &&
          n !in history && n.bounds().bottom<=top && n.bounds().width()>screen.width()/2
      }?.bounds()
      fun corner(n:Node):Boolean{
        val r=n.bounds()
        return n !in history && ChatNavigation.inCorner(r.left-screen.left,r.top-screen.top,
          r.right-screen.left,r.bottom-screen.top,screen.width(),screen.height())
      }
      // QQ and other apps can put "Back" on the image, but the click
      // action on its parent. Require one bounded, app-owned target.
      val markers=nodes.filter{n->
        val icon=n.className?.toString()?.substringAfterLast('.') in setOf("ImageView","ImageButton")
        corner(n) && n.isEnabled && !n.isEditable && !n.isCheckable && !n.isHeading && n.key() !in titleIds &&
          ChatNavigation.marker(n.label(),n.key(),icon,toolbar?.contains(n.bounds())==true)
      }
      val navigation=markers.mapNotNull{n->clickable(n)?.takeIf{v->
        corner(v) && !v.isEditable && !v.isScrollable && !v.isContextClickable && !v.isHeading && v.key() !in titleIds &&
          v.label().let{it.isEmpty() || ChatNavigation.labelled(it)} &&
          (v==n || v.bounds().contains(n.bounds()) && fixed.none{other->
            other!=v && other !in markers && v.bounds().contains(other.bounds())
          })
      }}.distinct().singleOrNull()
      val bar=toolbar?:navigation?.bounds()
      val enter=if(editor==null)fixed.filter{
        ContactEntry.profileAction(it.label(),it.bounds().centerY()>=screen.top+screen.height()*3/4,matches.directory!=null)
      }
        .mapNotNull{clickable(it)}.distinct().singleOrNull() else null
      val left=navigation?.bounds()?.right?:screen.left
      fun tool(n:Node):Boolean{
        val r=n.bounds()
        if(bar==null || r.centerY() !in bar.top until bar.bottom || n.isHeading || n.key() in titleIds)return false
        val icon=n.className?.toString()?.substringAfterLast('.') in setOf("ImageView","ImageButton")
        return r.centerX()>=screen.right-screen.width()/4 && (icon || n.isClickable) && n.label() in actions ||
          r.right<=screen.left+screen.width()/3 && icon && n.label() in avatars
      }
      if(search==null && matches.directory==null && fixed.any{it.bounds().centerY()<=top && !tool(it) &&
          it.label().lineSequence().any(ContactSection::nonContact)})return null
      // Only expose navigation affordances in the app bar. Never run an
      // instruction from a chat bubble or present a state-changing control.
      val links=if(composer==null || bar==null)emptyList() else fixed.filter{n->
        val r=n.bounds()
        val label=n.label()
        n!=navigation && n !in markers && r.centerY() in bar.top until bar.bottom && n.isClickable && n.isEnabled &&
          !n.isCheckable && !n.isEditable && !n.isContextClickable && !n.isScrollable &&
          label.length in 1..80 && safeInspection(label+" "+n.key())
      }
      if(links.isNotEmpty())targets[Job.INSPECT]=links
      val header=if(search!=null || editor==null && enter==null)ChatHeader.Result(null) else ChatHeader.assess(
        fixed.mapNotNull{n->
          val r=n.bounds()
          val heading=n.isHeading || n.key() in titleIds
          val inset=screen.width()/5
          // The actual navigation band bounds even a left-aligned title.
          // No band means we keep the narrower, central reading area.
          val bounded=bar!=null && r.centerY() in bar.top until bar.bottom
          val start=if(bounded)left else screen.left+inset
          val end=if(bounded)screen.right else screen.right-inset
          if(r.centerX() !in start..end || r.top>=lower && enter==null || n==navigation ||
            n==enter || r.height()>screen.height()/6 || tool(n))null
          else ChatHeader.Line(n.text?.toString()?.takeUnless{it.isBlank()}?:n.label(),r.top-screen.top,r.bottom-screen.top,
            heading,n.className?.toString()=="android.widget.TextView",r.left,r.right,if(bounded)n.parent else null)
        },screen.height(),bar?.let{(it.top-screen.top) until (it.bottom-screen.top)},
        enter?.bounds()?.let{it.top-screen.top})
      val title=header.name
      // Preserve unresolved toolbar text and geometry for the model. A group
      // marker and text from the message list are never identity evidence.
      val fragments=if(composer!=null && bar!=null && header.issue==ChatHeader.Issue.CONFLICT){
        fixed.mapNotNull{n->
          val r=n.bounds()
          if(n==navigation || tool(n) || r.centerY() !in bar.top until bar.bottom ||
              r.centerX() !in left..screen.right || r.height()>screen.height()/6)null
          else ScreenLine(n.label(),r.left,r.top,r.right,r.bottom)
        }.takeUnless{lines->lines.any{ChatHeader.blocked(it.text)}}.orEmpty()
      }else emptyList()
      // A visual check can fill a missing label, never arbitrate disagreement
      // or read a conversation body. Bound it by the actual navigation row.
      // With a custom-drawn toolbar use the top band, clipped before the first history row.
      val band=bar?:Rect(screen.left,screen.top,screen.right,minOf(screen.top+screen.height()/8,
        history.minOfOrNull{it.bounds().top}?:screen.bottom))
      if(composer!=null && title==null && header.issue==ChatHeader.Issue.MISSING &&
          band.top>=screen.top && band.bottom<=screen.top+screen.height()/6 && band.height() in 16..screen.height()/8){
        val tools=fixed.filter(::tool).map{it.bounds()}
        val from=maxOf(left,tools.filter{it.centerX()<screen.centerX()}.maxOfOrNull{it.right}?:left)
        val to=tools.filter{it.centerX()>screen.centerX()}.minOfOrNull{it.left}?:screen.right
        val crop=Rect(from,band.top,to,band.bottom)
        if(crop.width()>=screen.width()/3 && history.none{Rect.intersects(it.bounds(),crop)})
          regions.add(ContactImage.Zone(crop))
      }
      val up=navigation?.takeIf{it.isEnabled && it.isClickable && !it.isCheckable}
      val back=up?.takeIf{composer!=null && composer.raw().isEmpty()}
      back?.let{targets[Job.RETURN]=listOf(it)}
      val leave=up?.takeIf{editor==null}
      leave?.let{targets[Job.BACK]=listOf(it)}
      val chat=enter?.takeIf{title!=null}
      chat?.let{targets[Job.CHAT]=listOf(it)}
      val submit=if(composer==null)null else fixed.mapNotNull{label->
        if(label.label() !in sendLabels)null else
          sendTarget(label,composer.bounds(),request.packageId,root.windowId)?.let{label to it}
      }.distinctBy{it.second}.singleOrNull()
      val send=submit?.second
      composer?.let{targets[Job.WRITE]=listOf(it)}
      send?.let{targets[Job.SEND]=listOf(it)}
      // The view may paint the whole bubble, expose the text only as a
      // description, or break it across lines. Exclude the title, composer,
      // its descendants and the keyboard from both observation sources.
      val area=if(composer==null)emptyList() else {
        val start=maxOf(band.bottom,screen.top+screen.height()/8)
        val end=minOf(composer.bounds().top,screen.bottom)
        if(end-start>=32)listOf(screen.left,start,screen.right,end) else emptyList()
      }
      val receipt=if(area.isEmpty())null else ContactReceipt.inspect(labelNodes.mapNotNull{n->
        if(n.isEditable || n.isShowingHintText || n.isCheckable)return@mapNotNull null
        val rect=n.bounds()
        ScreenLine(n.label(),rect.left,rect.top,rect.right,rect.bottom)
      },area,request.content)
      val count=receipt?.matches?:0
      // Only history rows participate. A toolbar title, editor draft or
      // unrelated retry button elsewhere in the window is not a send state.
      val failed=receipt?.blocked==true
      return ContactWindow(ContactTransfer.Page(root.windowId,matches.search!=null,search?.raw(),names,title,
        composer?.raw(),chat!=null,send!=null,count,failed,back!=null,
        field=(search?:composer)?.let{ContactTransfer.Source(it)},submit=send?.let{ContactTransfer.Source(it)},
        unreadableContacts=unreadableContacts,headerIssue=header.issue,headerLines=fragments,
        destinations=links.map{ContactTransfer.Destination(it.label(),it.bounds().flattenToString(),ContactTransfer.Source(it))},
        returnSource=(back?:leave)?.let{ContactTransfer.Source(it)},
        searchHint=SearchHint.of(search?.visibleHint()),searchFeedback=contactTree.feedback,
        entrySource=entries[Job.SEARCH]?.source,directorySource=entries[Job.DIRECTORY]?.source,
        outgoingCurrent=count==0 || receipt?.last==true,outgoingPending=receipt?.pending==true,
        timeline=receipt?.track),
        targets,request.packageId,submit?.first,regions,painted,entries,resultLayout,area,recent)
    }
  }
}
