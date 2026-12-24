package app.kivio.agent

/** Identify a navigation control without looking for the requested person's
 * name. A row number is useful only for walking this one tree. */
internal object ContactEntry {
  data class Item(
    val left:Int,val top:Int,val right:Int,val bottom:Int,val parent:Int=-1,
    val text:String="",val description:String="",val hint:String="",val key:String="",val role:String="",
    val clickable:Boolean=false,val enabled:Boolean=true,val selected:Boolean=false,
    val forbidden:Boolean=false,val history:Boolean=false,val row:Int=-1,val heading:Boolean=false
  ){
    val width get()=right-left
    val height get()=bottom-top
    val x get()=left+width/2
    val y get()=top+height/2
    fun contains(other:Item)=other.x in left until right && other.y in top until bottom
    fun labels()=listOf(text,description,hint).filter{it.isNotBlank()}.distinct()
  }
  data class Match(val target:Int,val evidence:List<Int>)
  data class Entries(val search:Match?=null,val directory:Match?=null,val messages:Match?=null)

  private val launchers=setOf("搜索","查找","搜一搜","全局搜索","搜索框","点击搜索","点击进入搜索","进入搜索",
    "打开搜索","搜索入口","搜索栏","搜索图标","search","search qq","search wechat","global search",
    "search box","search bar","open search","search icon","find friends","find contacts")
  private val button=Regex("""(?:[\s,，、·]*按钮|[\s,，·]+button)$""")
  private val prefix=Regex("""^(?:搜索|查找|搜|search\s+|find\s+)[:：\s]*""")
  private val people=setOf("好友","联系人","朋友","qq好友","qq联系人","friends","contacts")
  private val scopes=people+setOf("群","群聊","群组","群消息","聊天记录","消息","文件","小程序","频道",
    "groups","group chats","chat history","messages","files","channels")
  private val separator=Regex("""\s*[,，、/／·|｜;；&和及]\s*""")
  private val chineseScope=Regex("""(?:qq好友|qq联系人|好友|联系人|朋友|群聊|群组|群消息|群|聊天记录|消息|文件|小程序|频道)""")
  private val iconOnly=setOf("🔍","🔎","\uD83D\uDD0D\uFE0F","\uD83D\uDD0E\uFE0F")
  private val keys=setOf("search","btn_search","iv_search","action_search","search_icon","search_button",
    "search_btn","toolbar_search","search_view","search_bar","search_box","search_layout",
    "globalsearch","global_search","global_search_bar","searchbar","searchview","searchbutton")
  private val unsafeKey=Regex("""(?:^|_)(?:add|invite|web|history|group|send|delete|voice|camera|scan|avatar|nickname|timestamp|preview|bubble|chat_item|message_item|msg_content|message_content|chat_content)(?:_|$)""")
  private fun clean(value:String)=value.trim().lowercase().replace(button,"").trim().trimEnd('.','…','。').trim()
  private fun scoped(value:String):Boolean{
    if(value.isBlank())return false
    val terms=value.removeSuffix("等").split(separator).flatMap{piece->
      val part=piece.replaceFirst(prefix,"").trim()
      if(part in scopes)listOf(part) else {
        // QQ may concatenate or space-separate several Chinese scopes.
        val joined=part.replace(" ","")
        val matches=chineseScope.findAll(joined).map{it.value}.toList()
        if(matches.joinToString("")!=joined)return false
        matches
      }
    }
    return terms.any{it in people} && terms.all{it in scopes}
  }
  fun searchLabel(raw:CharSequence?):Boolean{
    if(raw==null || raw.length !in 1..80)return false
    val label=clean(raw.toString())
    return label in launchers || prefix.containsMatchIn(label) && scoped(label.replaceFirst(prefix,""))
  }
  private val excludedField=Regex("""添加|加好友|加群|邀请|扫一扫|网页|网络|查找聊天记录|搜索记录|添加联系人|\b(?:add|invite|web|online|scan)\b""")
  private val otherScope=Regex("""群|聊天记录|文件|频道|公众号|\b(?:groups?|chat history|files?|channels?)\b""")
  fun field(key:String,hint:CharSequence?,description:CharSequence?,cancel:Boolean):Boolean{
    val labels=listOfNotNull(hint?.toString(),description?.toString()).map(::clean).filter(String::isNotBlank)
    // A pronunciation hint can qualify an existing search control. It
    // cannot on its own make an unrelated editor a contact search field.
    fun spelling(value:String)=SearchHint.of(value)!=SearchHint.UNKNOWN
    if(unsafeKey.containsMatchIn(key.lowercase()) || labels.any{value->
        excludedField.containsMatchIn(value) || !searchLabel(value) && !scoped(value) &&
          (otherScope.containsMatchIn(value) || value in scopes || prefix.containsMatchIn(value) && !spelling(value))
      })return false
    return key.contains("search",true) || labels.any(::searchLabel) ||
      cancel && labels.all{scoped(it) || spelling(it) || it=="输入关键词" || it=="enter keywords"}
  }

  private val enterLabels=setOf("发消息","Send message","Send Message","Message","Messages")
  fun profileAction(label:String,bottom:Boolean,home:Boolean)=
    !home && label in enterLabels && !(bottom && label=="Messages")

  private enum class Tab { MESSAGES, CONTACTS }
  private val tabs=mapOf("消息" to Tab.MESSAGES,"messages" to Tab.MESSAGES,"chats" to Tab.MESSAGES,
    "联系人" to Tab.CONTACTS,"通讯录" to Tab.CONTACTS,"contacts" to Tab.CONTACTS)
  private val badge=Regex("""(?:[（(]?\d{1,5}\+?[）)]?|(?:消息)?\d{1,5}\+?条未读(?:消息)?|未读(?:消息)?\s*\d{1,5}\+?条?|\d+\s*/\s*\d+|第\d+项(?:共\d+项)?|标签|标签页|选项卡|已选中|未选中|选中|tab|selected|not selected)""")
  private val tabSplit=Regex("""[\s,，、·\n]+""")
  private val tabMetadata=Regex("""[（(]\d{1,5}\+?[)）]$|\b(?:not selected|\d+\s+of\s+\d+)\b""")
  private fun tab(value:String):Tab?{
    val label=clean(value)
    tabs[label]?.let{return it}
    val parts=label.replace(tabMetadata,"").split(tabSplit)
      .filterNot{it.isBlank() || badge.matches(it)}
    return parts.singleOrNull()?.let(tabs::get)
  }
  private fun decoration(value:String)=value in iconOnly || value.length==1 &&
    Character.getType(value[0])==Character.PRIVATE_USE.toInt()
  private data class Group(val owner:Int,val parts:List<Int>,val labels:List<String>,val selected:Boolean)
  fun find(items:List<Item>,width:Int,height:Int):Entries{
    if(items.isEmpty() || width<=0 || height<=0)return Entries()
    val owner=IntArray(items.size){-1}
    val excluded=BooleanArray(items.size)
    val inRow=BooleanArray(items.size)
    val members=linkedMapOf<Int,MutableList<Int>>()
    val nested=mutableSetOf<Int>()
    for((i,n) in items.withIndex()){
      if(n.parent !in -1 until i)return Entries()
      val parent=n.parent
      val above=if(parent<0)-1 else owner[parent]
      excluded[i]=parent>=0 && excluded[parent] || n.row>0 || unsafeKey.containsMatchIn(n.key.lowercase())
      inRow[i]=n.row>=0 || parent>=0 && inRow[parent]
      if(n.clickable && above>=0)nested.add(above)
      owner[i]=if(n.clickable)i else above
      if(owner[i]>=0)members.getOrPut(owner[i]){mutableListOf()}.add(i)
    }
    val groups=members.mapNotNull{(i,parts)->
      val n=items[i]
      if(i in nested || !n.enabled || n.forbidden || n.width<=0 || n.height<=0 ||
        n.left<0 || n.right>width || n.top<0 || n.bottom>height || n.height>height/5 ||
        n.y>height/3 && n.y<height*3/4 || parts.size>32)return@mapNotNull null
      if(parts.any{j->val v=items[j];v.forbidden || excluded[j] || !n.contains(v)})return@mapNotNull null
      val labels=parts.flatMap{items[it].labels()}.map(String::trim).distinct()
      if(labels.any{it.length>80})return@mapNotNull null
      Group(i,parts,labels.filterNot(::decoration),parts.any{items[it].selected})
    }
    // A lone contact named "消息" or "联系人" is never a navigation tab.
    val bottom=groups.mapNotNull{g->
      val n=items[g.owner]
      if(n.y<height*3/4 || n.width>width*3/5)return@mapNotNull null
      val captions=g.labels.filterNot{badge.matches(it)}
      val role=captions.map{tab(it)}.distinct().singleOrNull()?:return@mapNotNull null
      role to g
    }
    val messages=bottom.singleOrNull{it.first==Tab.MESSAGES}?.second
    val contacts=bottom.singleOrNull{it.first==Tab.CONTACTS}?.second
    val home=if(messages==null || contacts==null)false else {
      val one=items[messages.owner]
      val two=items[contacts.owner]
      one.y in two.top until two.bottom && two.y in one.top until one.bottom &&
        (one.right<=two.left || two.right<=one.left) && kotlin.math.abs(one.x-two.x)>=width/9
    }
    val launch=groups.filter{g->
      val n=items[g.owner]
      if(n.y>height*3/10 || n.height>height/6 || n.heading)return@filter false
      val children=g.parts.map{items[it]}
      val keyed=children.any{it.key.lowercase() in keys}
      val icon=children.any{it.role=="ImageView" || it.role=="ImageButton" || it.labels().any(::decoration)}
      val ownButton=n.role in setOf("Button","ImageButton","SearchView")
      val bar=n.width>=width/2 && n.width>=n.height*3
      val marked=g.labels.any(::searchLabel)
      if(!marked && !(keyed && (icon || ownButton || bar)))return@filter false
      if(g.labels.any{!searchLabel(it) && !scoped(clean(it))})return@filter false
      // A list header may scroll with the message list. Require structural
      // evidence of a search control, never a chat label or preview alone.
      if(n.history || inRow[g.owner]){
        val explicit=children.any{searchLabel(it.description) || searchLabel(it.hint)}
        val center=children.any{it!==n && searchLabel(it.text) && it.x in width/3..width*2/3}
        if(!keyed && !ownButton && !(icon && explicit) && !(bar &&
            (explicit || center && home && !inRow[g.owner])))return@filter false
      }
      true
    }
    val search=launch.singleOrNull()?.let{Match(it.owner,it.parts)}
    // Keep both controls independently addressable. A click accepted by the
    // app need not produce an editor; a tab may still offer a different route.
    val directory=if(home && contacts!=null && messages!=null && !(contacts.selected && messages.selected)){
      val target=if(contacts.selected)messages else contacts
      Match(target.owner,contacts.parts+messages.parts)
    }else null
    // A contact list, profile, or search history can also show clickable names.
    // Only expose a conversation list when the paired tabs identify this page.
    fun Group.active()=selected || labels.any{selectedTab.containsMatchIn(it)}
    // Some custom bottom bars omit isSelected. A matching fixed heading
    // above the list is independent evidence, unlike the first result row.
    val chats=if(directory!=null && messages!=null && contacts!=null && !contacts.active() &&
      messages.labels.none{unselectedTab.containsMatchIn(it)} && (messages.active() || items.any{n->
        !n.history && n.row<0 && n.y in 0..height/5 && (n.heading || n.key in titles) &&
          n.labels().isNotEmpty() && n.labels().all{tab(it)==Tab.MESSAGES}
      }))
      Match(messages.owner,directory.evidence) else null
    return Entries(search,directory,chats)
  }
  private val selectedTab=Regex("""(?:^|[\s,，、·])(?:已选中|(?<!not )selected)(?:$|[\s,，、·])""",RegexOption.IGNORE_CASE)
  private val unselectedTab=Regex("""未选中|\bnot\s+selected\b""",RegexOption.IGNORE_CASE)
  private val titles=setOf("title","toolbar_title","title_text","tv_title")
}
