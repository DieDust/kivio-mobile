package app.kivio.agent

import app.kivio.agent.ContactEntry.Item
import app.kivio.agent.ContactEntry.Match

/** A conversation row is only a way to navigate. Its preview, timestamp and
 * unread count are never a person's name, a saved remark or send authority. */
internal object RecentConversation {
  const val SECTION="recent_conversation"
  data class Row(val name:String,val match:Match)
  /** Read-only lookup has a separate traversal. Borrow its node references
   * only until this observation is assembled, and export the title alone. */
  class Observation<T:Any>{
    private val parts=mutableListOf<Item>()
    private val refs=mutableListOf<T>()
    private val positions=mutableMapOf<Int,Int>()
    fun add(id:Int,parent:Int,ref:T,read:(Int)->Item){
      val index=positions[parent]?:-1
      positions[id]=parts.size
      refs.add(ref)
      parts.add(read(index))
    }
    fun bind(width:Int,height:Int,controls:MutableList<Control>,targets:Map<Int,T>){
      val entries=ContactEntry.find(parts,width,height)
      val rows=find(parts,width,height,entries)
      if(rows.isEmpty())return
      val byOwner=rows.associateBy{refs[it.match.target]}
      if(byOwner.size!=rows.size)return
      for((i,control) in controls.withIndex()){
        if(control.kind!="tap" || !control.inCollection || control.selected)continue
        val row=byOwner[targets[control.id]]?:continue
        controls[i]=control.copy(title=row.name,detail="",label=row.name,section=SECTION)
      }
    }
  }
  private val group=Regex("""群聊|群头像|群成员|群消息|讨论组|群组|群通知|频道|公众号|服务号|\b(?:group|channel|official account)\b""",RegexOption.IGNORE_CASE)
  private val groupId=Regex("""(?:^|_)(?:troop|group|channel|guild|service|subscription|member|sender|author)(?:_|$)""",RegexOption.IGNORE_CASE)
  private val action=Regex("""(?:^|_)(?:delete|call|invite|send|add|remove|mute|switch|toggle|button|menu|more|edit)(?:_|$)""",RegexOption.IGNORE_CASE)
  private val clock=Regex("""(?:[01]?\d|2[0-3])[:：][0-5]\d(?:[:：][0-5]\d)?(?:\s*[ap]m)?|昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|yesterday""",RegexOption.IGNORE_CASE)
  private val sender=Regex("""^(?:\[.+?]\s*)?[^\s:：]{1,32}[:：]\s*\S""")
  private val multiple=Regex("""[/&]|\s(?:and|\+|＋|和|与)\s""",RegexOption.IGNORE_CASE)
  private val number=Regex("""\d{1,5}\+?""")
  private val titleId=Regex("""(?:^|_)(?:name|nickname|nick|title|remark|displayname)(?:_|$)""",RegexOption.IGNORE_CASE)
  private val previewId=Regex("""(?:preview|snippet|last_msg|last_message|content|subtitle|summary|bubble|unread|badge|timestamp|avatar)""",RegexOption.IGNORE_CASE)
  private fun safeName(name:String)=name.isNotEmpty() && !clock.matches(name) && !sender.containsMatchIn(name) &&
    !multiple.containsMatchIn(name) && !group.containsMatchIn(name) && !ChatHeader.blocked(name) && ContactArea.validName(name) &&
    name.none{it in "、，,;；@\n\r"}

  /** A complete final token can be a person's familiar name behind a prefix.
   * Keep both spellings. Neither a substring nor a phonetic match is a tap. */
  fun supports(name:String,wanted:String):Boolean{
    if(!safeName(name) || !safeName(wanted))return false
    val actual=ContactIdentity.displayKey(name)
    val target=ContactIdentity.displayKey(wanted)
    return actual==target || target.count(Char::isLetterOrDigit)>=2 && actual.endsWith(" $target")
  }

  fun unique(labels:List<String>,names:NameEvidence):Int?{
    val wanted=names.heard
    val candidate=labels.indices.singleOrNull{supports(labels[it],wanted)}?:return null
    if(labels.indices.any{it!=candidate && names.contactCandidate(labels[it],wanted)})return null
    return candidate
  }

  private fun Item.caption()=text.ifBlank{description}.trim()
  private fun Item.chrome()=role=="ImageView" || role=="ImageButton" ||
    key.contains("avatar",true) || key.contains("badge",true) || key.contains("unread",true)
  private fun Item.disallowed()=forbidden || heading || groupId.containsMatchIn(key) ||
    action.containsMatchIn(key) || labels().any{group.containsMatchIn(it) || ChatHeader.blocked(it)}
  private fun name(row:Item,parts:List<Item>):String?{
    if(parts.any{it.disallowed() || !row.contains(it) || it!==row && it.clickable})return null
    val captions=parts.filter{it!==row && !it.chrome() && it.caption().isNotEmpty()}
    // A merged provider must still expose a separate first line and a clock.
    // Never split a person's name at a comma, space, or arbitrary substring.
    if(captions.isEmpty()){
      val lines=row.caption().lines().map(String::trim).filter(String::isNotEmpty)
      if(lines.size !in 2..4 || lines.drop(1).none{clock.matches(it)} ||
        lines.drop(1).any{!clock.matches(it) && sender.containsMatchIn(it)})return null
      return lines.first().takeIf(::safeName)
    }
    val times=captions.filter{it.x>row.x && clock.matches(it.caption())}
    val words=captions.filterNot{it in times || it.x>row.x && number.matches(it.caption())}
    val lower=words.filter{it.y>=row.y}
    if(lower.any{sender.containsMatchIn(it.caption()) || titleId.containsMatchIn(it.key) && !previewId.containsMatchIn(it.key)})return null
    val first=words.singleOrNull{it.y<row.y}?:return null
    if(first.left>=row.x || first.top<row.top || first.right>row.right || previewId.containsMatchIn(first.key) ||
      first.labels().map(String::trim).distinct().size!=1)return null
    val title=first.caption().takeIf(::safeName)?:return null
    if(row.caption().isNotEmpty() && row.caption().lineSequence().first().trim()!=title)return null
    val structured=titleId.containsMatchIn(first.key)
    val aligned=lower.any{it.top>=first.y && kotlin.math.abs(it.left-first.left)<=first.height}
    if(!structured && (!aligned || times.isEmpty() && parts.none{it.chrome() && it.right<=first.left}))return null
    return title.takeIf{aligned || times.isNotEmpty()}
  }

  /** Bind the label to its actual clickable ancestor in this observation.
   * No coordinate matching across sibling controls or other windows. */
  fun find(items:List<Item>,width:Int,height:Int,entries:ContactEntry.Entries):List<Row>{
    val tab=entries.messages?:return emptyList()
    val floor=items[tab.target].top
    val owners=IntArray(items.size){-1}
    val groups=linkedMapOf<Int,MutableList<Int>>()
    for((i,v) in items.withIndex()){
      if(v.parent !in -1 until i)return emptyList()
      val above=if(v.parent<0)-1 else owners[v.parent]
      val owner=if(above>=0)above else if(v.clickable && (v.history || v.row>=0) &&
          v.width>=width/2 && v.height in 1..height/5 && v.top>=0 && v.bottom<=floor &&
          v.left>=0 && v.right<=width)i else -1
      owners[i]=owner
      if(owner>=0)groups.getOrPut(owner){mutableListOf()}.add(i)
    }
    return groups.mapNotNull{(i,indices)->
      val row=items[i]
      if(!row.enabled || row.selected || indices.size>48 || i==entries.search?.target)return@mapNotNull null
      val title=name(row,indices.map(items::get))?:return@mapNotNull null
      Row(title,Match(i,indices+tab.evidence))
    }
  }
}
