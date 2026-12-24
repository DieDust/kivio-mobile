package app.kivio.agent

/** Search results in the X app can replace the editable node with a
 * clickable title. A recent search, a suggestion and a post mentioning a
 * keyword are not results. Never infer a lookup from generic page text. */
internal object PostResultPage {
  private const val X="com.twitter.android"
  private val bars=setOf("search_bar","search_query","search_text","toolbar_search","search_box",
    "search_src_text","search_view","query_view","search_input","search_edit_text","search_field",
    "search_query_text","search_toolbar","search_bar_text","search_box_text","search_query_view")
  private val suggestions=setOf("search_suggestion","search_suggestion_text","search_for","search_query",
    "search_typeahead","search_typeahead_query","search_suggestion_query","typeahead_query","typeahead_search")
  private val queryRows=setOf("search_typeahead_query","search_suggestion_query","typeahead_query","search_suggestion_text")
  private val rowRoles=setOf("View","ViewGroup","TextView","FrameLayout","LinearLayout")
  private val recent=setOf("recent_query","recent_search","recent_search_item","recent_search_query",
    "search_history_item","search_recent_query")
  private val roles=setOf("View","ViewGroup","TextView","FrameLayout","LinearLayout","Button","SearchView")
  private val inputs=setOf("EditText","AutoCompleteTextView","SearchAutoComplete","SearchView","View")
  private val prompt=setOf("search","search x","search twitter","搜索","搜索 x","搜索x","搜索推特","搜索 twitter")
  private val tabs=setOf("top","latest","people","media","lists","热门","最新","用户","人物","媒体","列表")
  private val primary=setOf("top","latest","热门","最新")
  private val header=Regex("""(?i)^(?:search results for\s+|搜索结果[：:]\s*|搜索结果\s+)(.+)$""")
  private val command=Regex("""(?i)^(?:search for\s+|搜索[：:]\s*|搜索\s+|搜索(?=[「“"]))(.+)$""")
  private val privateChars=Regex("""[\p{Cc}\p{Cf}]|://|\d{7,}""")
  private val quotes=mapOf('“' to '”','「' to '」','"' to '"','‘' to '’','\'' to '\'')
  private fun unquote(value:String):String {
    val v=value.trim()
    return if(v.length>2 && quotes[v.first()]==v.last())v.substring(1,v.length-1).trim() else v
  }
  private fun valid(term:String)=term.length in 1..120 && term.isNotBlank() &&
    term.lowercase() !in prompt && !privateChars.containsMatchIn(term) && " · " !in term &&
    !ScreenPrivacy.sensitiveCaption.containsMatchIn(term) && ScreenPrivacy.scrub(term)==term

  private fun title(label:String):String? {
    val parts=label.split(" · ").map{it.trim()}.filter{it.isNotBlank() && it.lowercase() !in prompt}
    val single=parts.singleOrNull()?:return null
    val text=header.matchEntire(single)?.let{unquote(it.groupValues[1])}?:single
    return text.takeIf(::valid)
  }
  private fun explicit(node:Control):String? {
    if(node.kind!="tap" || node.role !in roles || node.selected || node.imeSearch.isNotEmpty() ||
       node.key !in suggestions && node.key.isNotBlank())return null
    return command.matchEntire(node.label.trim())?.let{unquote(it.groupValues[1])}?.takeIf(::valid)
  }
  /** A title containing a search for 更新 or 发布 is otherwise discarded
   * as an update or publish action. Never extend this to buttons or rows
   * that could actually perform the named action. */
  fun searchChrome(app:String,role:String,key:String,words:List<String>,inCollection:Boolean):Boolean {
    if(app!=X || role !in roles || key !in bars && key !in suggestions)return false
    val label=words.distinctBy{it.lowercase()}.joinToString(" · ")
    val term=if(key in suggestions && command.matches(label))
      unquote(command.matchEntire(label)!!.groupValues[1]).takeIf(::valid)
    else if(key in bars && !inCollection)title(label) else null
    if(term==null || !term.contains("更新") && !term.contains("发布"))return false
    val remaining=term.replace("更新","").replace("发布","").trim()
    return remaining.any{it.isLetter()} && NavigationGoal.safe(remaining)
  }

  private fun bar(node:Control)=node.kind=="tap" && node.role in roles && !node.inCollection &&
    !node.selected && node.imeSearch.isEmpty() && (node.key in bars ||
      node.key.isEmpty() && node.label.split(" · ").any{it.lowercase() in prompt}) &&
    explicit(node)==null && title(node.label)!=null

  fun priority(node:Control)=bar(node) || explicit(node)!=null
  fun editField(node:Control)=node.kind=="search" && !node.inCollection && node.role in inputs &&
    (node.key in bars || node.key.isEmpty() && node.label.trim().lowercase() in prompt) &&
    (node.label.isBlank() || node.label.trim().lowercase() in prompt)
  private fun Control.rect():List<Int>? {
    val values=bounds.split(" ").map{it.toIntOrNull()?:return null}
    return values.takeIf{it.size==4 && it[0]<it[2] && it[1]<it[3]}
  }
  private fun tabs(page:ObservedPage,field:Control?):Boolean {
    val possible=page.nodes.filter{node->node.kind=="tap" && node.imeSearch.isEmpty() &&
      (node.role=="Tab" || !node.inCollection && node.role in roles) && node.label.trim().lowercase() in tabs}
    val chosen=possible.singleOrNull{it.selected}?:return false
    val bounds=chosen.rect()?:return false
    if(field!=null && (field.rect()?.get(3)?:return false)>bounds[1])return false
    val selected=chosen.label.trim().lowercase()
    return possible.any{other->
      val name=other.label.trim().lowercase()
      if(other.selected || name==selected || selected !in primary && name !in primary)return@any false
      val peer=other.rect()?:return@any false
      bounds[1]<peer[3] && peer[1]<bounds[3] && (peer[2]<=bounds[0] || bounds[2]<=peer[0])
    }
  }
  fun query(page:ObservedPage):String? {
    if(!PostNavigation.safe(page) || page.searchFeedback==SearchFeedback.LOADING ||
       page.nodes.any{explicit(it)!=null || it.kind=="tap" && it.key in recent})return null
    val fields=page.nodes.filter{it.kind=="search"}
    val titles=page.nodes.filter(::bar)
    if(fields.size>1 || titles.size>1)return null
    val field=fields.firstOrNull()
    if(field!=null && (field.inCollection || !valid(field.context) ||
        !VisibleNavigation.canEditSearch(field.imeSearch)))return null
    val heading=page.headings.mapNotNull{header.matchEntire(it.trim())?.let{m->unquote(m.groupValues[1])}}
    val terms=(listOfNotNull(field?.context,titles.firstOrNull()?.let{title(it.label)})+heading).distinct()
    val result=terms.singleOrNull()?.takeIf(::valid)?:return null
    if(heading.isEmpty() && !tabs(page,field?:titles.firstOrNull()))return null
    return result
  }

  // Compose can expose the title as plain accessibility text with no
  // clickable search bar. Only match a task-owned term above the pair of
  // result tabs. This receipt never grants editing, tapping or post proof.
  fun matches(page:ObservedPage,expected:String):Boolean {
    val key=PublicQuery.key(expected)
    query(page)?.let{return PublicQuery.key(it)==key}
    if(!valid(expected) || !PostNavigation.safe(page) || page.searchFeedback==SearchFeedback.LOADING ||
       page.headings.any{header.matches(it.trim())} || page.nodes.any{it.kind=="search" ||
         bar(it) || explicit(it)!=null || it.key in recent || it.key in suggestions} ||
       !tabs(page,null) || page.viewport.size!=4)return false
    val tab=page.nodes.singleOrNull{it.selected && it.kind=="tap" && it.label.trim().lowercase() in tabs}
      ?.rect()?:return false
    val (left,top,right,bottom)=page.viewport
    if(tab[1]<=top || tab[3]>top+(bottom-top)/3)return false
    return page.positions.count{line->
      line.left>=left && line.right<=right && line.left<line.right && line.top>=top &&
        line.top<line.bottom && line.bottom<=tab[1] &&
        title(line.text)?.let(PublicQuery::key)==key
    }==1
  }

  fun reopen(page:ObservedPage,request:String):Control? {
    if(page.app!=X || page.nodes.any{it.kind=="search"} || !PublicQuery.supports(page.app,request))return null
    val control=page.nodes.singleOrNull(::bar)?:return null
    val term=query(page)?:return null
    return control.takeIf{PublicQuery.allowed(page.app,request,term) && it.navigationSafe(page.app)}
  }

  // Some result toolbars remain editable but unfocused. A tap there only
  // expands search. Existing editor contents do not grant typing rights.
  fun activate(page:ObservedPage,node:Control,request:String)=page.app==X && editField(node) &&
    node.imeSearch.isEmpty() && node.context.isNotBlank() && !node.selected &&
    page.nodes.singleOrNull{it.kind=="search"}==node &&
    PostAttempts.requestedTerm(node.context,page.app,request)!=null && query(page)==node.context

  fun activated(before:ObservedPage,step:Decision,after:ObservedPage):Boolean {
    if(step.type!="tap" || before.app!=X || after.app!=X || before.window!=after.window)return false
    val old=before.nodes.singleOrNull{it.kind=="search"}?:return false
    if(old.id!=step.id || old.imeSearch.isNotEmpty() || old.context.isEmpty() || !editField(old))return false
    val now=after.nodes.singleOrNull{it.kind=="search"}?:return false
    if(!editField(now) || now.context!=old.context || old.key!=now.key || old.role!=now.role ||
       !PostNavigation.safe(after))return false
    return VisibleNavigation.searchAction(now.imeSearch) || after.nodes.any{suggestion(after,it,now)}
  }

  fun suggestion(page:ObservedPage,button:Control,field:Control):Boolean {
    if(page.app!=X || field.context.isEmpty())return false
    if(explicit(button)==field.context)return page.nodes.singleOrNull{explicit(it)==field.context}==button
    return queryRow(page,button,field)
  }

  /** A launch can populate search without running it. Only a named search
   * key, a neighbouring search button or an explicit "Search for ..." action
   * qualifies. An account, history entry or text-only suggestion never does. */
  fun submitTarget(page:ObservedPage,field:Control):Control? {
    if(!PostNavigation.safe(page) || page.searchFeedback!=SearchFeedback.UNKNOWN ||
       !editField(field) || !valid(field.context) || field.selected ||
       page.nodes.singleOrNull{it.kind=="search"}!=field || tabs(page,null) ||
       page.headings.any{header.matches(it.trim())})return null
    if(VisibleNavigation.searchAction(field.imeSearch))return field
    if(field.imeSearch.isNotEmpty())return null
    return page.nodes.singleOrNull{node->
      node.kind=="tap" && !node.selected && node.imeSearch.isBlank() && node.navigationSafe(page.app) &&
        (VisibleNavigation.searchAction(node.label) && adjacent(field,node) ||
          node.key in suggestions && explicit(node)==field.context) &&
        VisibleNavigation.submitButton(page,Decision("tap",node.id))
    }
  }

  // Some native typeahead lists show just the normalized query. Do not
  // infer an action from a matching display name, history row or a generic
  // button. As with the named search action, the dispatcher still verifies
  // the exact owned Android editor before accepting the proposal.
  fun queryRow(page:ObservedPage,button:Control,field:Control):Boolean {
    if(page.app!=X || button.kind!="tap" || !button.inCollection || button.selected ||
       button.key !in queryRows || button.role !in rowRoles || button.imeSearch.isNotEmpty() ||
       !editField(field) || !valid(field.context) || !button.label.equals(field.context,true) ||
       !button.navigationSafe(page.app) || !PostNavigation.safe(page) ||
       page.nodes.singleOrNull{it.kind=="search"}!=field ||
       page.nodes.singleOrNull{it.kind=="tap" && it.label.equals(field.context,true)}!=button ||
       page.nodes.any{explicit(it)!=null || it.key in recent} || query(page)!=null)return false
    val input=field.rect()?:return false
    val row=button.rect()?:return false
    return row[1]>=input[3] && row[0]<input[2] && row[2]>input[0]
  }
  fun adjacent(field:Control,button:Control):Boolean {
    if(button.role=="Tab" || button.inCollection || button.selected ||
        button.key.contains("tab",true) || button.key.contains("bottom",true))return false
    val a=field.rect()?:return false
    val b=button.rect()?:return false
    return a[1]<b[3] && b[1]<a[3]
  }

  /** A recent query can open the actual results without any type event.
   * Only the text already provided by the caller may be followed. This
   * does not bind an editor until the app echoes it on a results page. */
  fun selectedTerm(page:ObservedPage,button:Control,request:String):String? {
    if(page.app!=X || button.selected || button.kind!="tap" || button.role !in roles)return null
    val term=explicit(button)?:button.label.trim().takeIf{button.inCollection && button.key in recent}?:return null
    if(!button.navigationSafe(page.app) || !PostNavigation.safe(page) ||
       page.nodes.singleOrNull{it.kind=="search"}?.let{!it.inCollection && it.context.isEmpty()}!=true)return null
    if(!valid(term) || PostAttempts.requestedTerm(term,page.app,request)==null)return null
    return term.takeIf{page.nodes.count{node->node.kind=="tap" && node.label.equals(button.label,true)}==1}
  }
}
