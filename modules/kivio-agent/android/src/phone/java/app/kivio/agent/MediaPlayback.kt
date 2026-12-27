package app.kivio.agent

/** A single foreground or isolated display task owns this attempt. Neither
 * model text, a search result nor a successful ACTION_CLICK is a receipt. */
internal class MediaPlayback(private val app:TargetApp,val subject:DeviceSubject) {
  private val name get()=subject.name
  private var sent:List<String>?=null
  private var sentAt=0L
  val attempted get()=sent!=null
  fun expired(now:Long)=attempted && now-sentAt !in 0L..4000L

  private fun safe(page:ObservedPage)=subject.playback && page.app==app.packageId && page.window>=0 &&
    !page.blocked && !page.hasDraft && !page.hasEditor && !page.idleReply &&
    !ScreenPrivacy.shouldHideImage(page) && page.text.none(ScreenPrivacy.sensitiveCaption::containsMatchIn) &&
    name.length in 2..100 && name.any(Char::isLetter) && NavigationGoal.safe(name)

  // Match one complete title or artist field in the accessible name of
  // the actual button. Never join unrelated siblings, headings or OCR.
  private fun item(page:ObservedPage,node:Control,pause:Boolean):List<String>? {
    if(node.kind!="tap" || node.selected || node.role !in buttons || node.fileZone.isNotEmpty() ||
       node.key.isNotEmpty() && !buttonKey.matches(node.key) || node.label.length !in 3..129 ||
       !safeLabel(node.label) || node.label !in page.text)return null
    val prefix=(if(pause)pausing else playing).find(node.label)?:return null
    val anchor=page.positions.singleOrNull{it.text==node.label && !it.paired &&
      "${it.left} ${it.top} ${it.right} ${it.bottom}"==node.bounds && it.right>it.left && it.bottom>it.top}?:return null
    // Ads and purchase badges may be siblings of an innocuous play button.
    if(page.positions.any{it.top<anchor.bottom && it.bottom>anchor.top && !safeLabel(it.text)})return null
    val rest=node.label.drop(prefix.value.length).trim()
    if(anotherAction.containsMatchIn(rest))return null
    val fields=rest.split(separator).map{it.trim().removeSurrounding("《","》").lowercase()}
    return fields.takeIf{it.size in 1..2 && it.all(String::isNotBlank) && name.lowercase() in it}
  }

  fun confirmed(page:ObservedPage,now:Long):Boolean {
    if(!safe(page) || expired(now) || attempted && now<=sentAt)return false
    val current=page.nodes.mapNotNull{item(page,it,true)}.singleOrNull()?:return false
    return sent==null || sent==current
  }

  private fun options(page:ObservedPage):Map<Control,List<String>> {
    if(attempted || !safe(page) || page.nodes.any{item(page,it,true)!=null})return emptyMap()
    val choices=page.nodes.mapNotNull{node->item(page,node,false)?.let{node to it}}
    return choices.filter{(_,title)->choices.count{it.second==title}==1}.toMap()
  }
  fun single(page:ObservedPage)=options(page).keys.singleOrNull()?.let{Decision("tap",it.id)}
  fun offered(page:ObservedPage)=options(page).keys
  fun allows(page:ObservedPage,d:Decision)=d.type=="tap" && options(page).keys.any{it.id==d.id}

  /** Call only after the live display, grant and refreshed node checks.
   * Spend before crossing into Android, including when the reply is lost. */
  fun dispatch(before:ObservedPage,now:ObservedPage,node:Control,at:Long,click:()->Boolean):PageDispatch {
    if(before.window!=now.window || before.app!=now.app || before.selectedTabs!=now.selectedTabs ||
       before.viewport!=now.viewport || node !in options(before))return PageDispatch.BLOCKED
    sent=options(now)[node]?:return PageDispatch.BLOCKED
    sentAt=at
    return PageDispatch.request(click)
  }

  fun result(english:Boolean)=if(english)"${app.title} shows playback of “$name”." else "${app.title} 显示正在播放「$name」。"
  fun missing(english:Boolean)=when {
    attempted->if(english)"Playback of “$name” was not verified. I didn't press play again."
      else "还没核实「$name」正在播放，未重复点击。"
    else->if(english)"I couldn't verify a play control for “$name”. Playback is unconfirmed."
      else "还没找到能核对「$name」的播放入口，未确认播放。"
  }
  companion object {
    const val HINT="搜索命中不能证明已播放。请继续检查目标的播放入口或换一个可用的搜索、翻页路径。"
    private val buttons=setOf("Button","ImageButton")
    private val buttonKey=Regex("""(?:(?:media|player|audio|video|music|action|control|btn|button)_?)*(?:play(?:_?pause)?|pause(?:_?play)?)(?:_?(?:button|btn|control|icon))?""",RegexOption.IGNORE_CASE)
    private val playing=Regex("""^(?:播放\s*|play\b\s*)[：:,，·]?\s*""",RegexOption.IGNORE_CASE)
    private val pausing=Regex("""^(?:暂停\s*|pause\b\s*)[：:,，·]?\s*""",RegexOption.IGNORE_CASE)
    private val separator=Regex("""\s+(?:-|–|—|by)\s+|[·,，]""",RegexOption.IGNORE_CASE)
    private val anotherAction=Regex("""播放|暂停|下一首|上一首|停止|\b(?:play|pause|resume|skip|next|previous|stop)\b""",RegexOption.IGNORE_CASE)
    private val excluded=Regex("""广告|推广|赞助|会员|付费|购买|开通|优惠|试听|试用|全部|歌单|列表|随机|收藏|下载|加购|付钱|续费|注册|权限|私密|关注|分享|直播|[¥$￥]|sponsor|promot|advert|premium|trial|playlist|shuffle|download|follow|signin|signup|register|payment|\b(?:ad|ads|vip|all|like|join|free|live|queue|buy|login|subscription)\b""",RegexOption.IGNORE_CASE)
    private fun safeLabel(text:String)=NavigationGoal.safe(text) && !excluded.containsMatchIn(text)
    fun transport(node:Control)=node.kind=="tap" && (playing.containsMatchIn(node.label) ||
      pausing.containsMatchIn(node.label) || buttonKey.matches(node.key))
  }
}
