package app.kivio.agent

/** What may be entered in an already verified search field. A query is data,
 * not a button caption. "更新" and "release" must work as search terms.
 * The model picks the query, language and native search operators. */
internal object PublicQuery {
  private val privateText=Regex("""验证码|密码|密钥|身份证|手机号|私信|通讯录|联系人|聊天记录|\b(?:password|passcode|secret|token|otp|authorization|api.?key|direct messages?|inbox|private messages?)\b|\d{7,}|[\p{Cc}\p{Cf}]|://|[\w.+-]+@[\w.-]+\.""",RegexOption.IGNORE_CASE)
  private val word=Regex("""[a-z0-9][a-z0-9_+.-]{1,48}|[\p{L}\p{M}&&[^\p{IsHan}]]{2,48}""",RegexOption.IGNORE_CASE)
  private val han=Regex("""\p{IsHan}{2,}""")
  private val common=setOf("search","look","for","find","check","the","it","from","on","in","what","and","of","new","is","or","to","this","please","me","latest","recent","version","update","updates","release","releases","notes","twitter","web","app","about","browser")
  private val emptyHan=setOf("帮我","查找","一下","搜索","看看","版本","更新","最新","网上","还有","什么","浏览","帖子","功能")
  private val filter=Regex("""(?:^|\s)-?(?:lang|since|until|filter|is|has|min_faves|min_replies|min_retweets):\S+""",RegexOption.IGNORE_CASE)

  fun supports(app:String,request:String)=request.isNotBlank() &&
    TaskRouter.knownHandler("social",TargetApp(app,"")) && !privateText.containsMatchIn(request)

  private val spaces=Regex("""[\s\p{Zs}]+""")
  fun key(v:String)=v.lowercase().trim().replace(spaces," ")
  fun allowed(app:String,request:String,value:String):Boolean{
    if(value.length !in 1..120 || value.isBlank() || value.any(Char::isISOControl))return false
    if(!supports(app,request))return value in request && NavigationGoal.safe(value)
    if(privateText.containsMatchIn(value) || ScreenPrivacy.scrub(value)!=value)return false
    // Privacy and app eligibility use the full goal. A reply-language
    // preference alone cannot anchor the text typed into a search field.
    val subject=PublicSearch.sourceScope(request)
    if(subject.contains(value,true))return true
    // Keep a topical anchor when combining/translating terms. Page content
    // cannot redirect a search to an unrelated account or a private value.
    val topic=key(value).replace(filter," ")
    val original=key(subject)
    val names=word.findAll(original).map{it.value.trim('.','-')}.filter{it.length>1 && it !in common && it.any(Char::isLetter)}
    if(names.any{name->Regex("(?<![a-z0-9_])"+Regex.escape(name)+"(?![a-z0-9_])").containsMatchIn(topic)})return true
    return han.findAll(topic).any{part->part.value.windowed(2).any{it !in emptyHan && it in original}}
  }
}
