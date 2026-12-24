package app.kivio.agent

import java.text.Normalizer

/** Compare names against the caller's permitted launchers only. Category
 * translations qualify a brand, never supply one. Keep this separate from
 * the more permissive suggestions for files and contacts. */
internal object AppNames {
  private val categories=listOf(
    "weather|天气|天氣", "calendar|日历|日曆", "maps|map|地图|地圖", "navigation|导航|導航",
    "browser|浏览器|瀏覽器", "search|搜索", "mail|email|邮箱|邮件|郵箱", "notes|笔记|筆記|便签",
    "music|音乐|音樂", "video|视频|視頻", "news|新闻|新聞", "camera|相机|相機", "photos|相册|相簿",
    "shopping|商城|购物|購物", "delivery|外卖|外賣", "travel|旅行", "reader|阅读|閱讀",
    "drive|网盘|云盘", "files|文件", "calculator|计算器|計算器", "clock|时钟|時鐘",
    "dictionary|词典|字典", "translate|translator|翻译|翻譯", "sports|运动|運動", "health|健康"
  ).flatMap{group->group.split('|').map{it to group.substringBefore('|')}}.sortedByDescending{it.first.length}
  private val edition=Regex("""(?:极速版|专业版|国际版|轻量版|标准版|企业版|体验版|测试版|lite|pro|plus|beta|hd|\d+)$""")
  private val separators=Regex("""[\p{Zs}_-]+""")
  private val letters=Regex("[a-z]{4,32}")
  private val chinese=Regex("""\p{IsHan}{2,12}""")
  private val plain=Regex("""[a-zA-Z\p{IsHan} ]+""")
  private val packageName=Regex("""[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*)+""")
  private val generic=setOf("android","mobile","apps","free","best","system","local","today","daily","live","global")
  private data class Name(val full:String,val brand:String,val category:String?,val edition:String)
  private fun parse(raw:String):Name?{
    if(raw.length !in 2..48 || !LookupTarget.accepts(raw) || packageName.matches(raw) ||
        raw.any{it in "/\\:@<>;"})return null
    val full=Normalizer.normalize(raw,Normalizer.Form.NFKC).lowercase().replace(separators,"")
    val suffix=edition.find(full)?.value.orEmpty()
    val base=full.removeSuffix(suffix)
    val category=categories.firstOrNull{base.endsWith(it.first)}
    return Name(full,if(category==null)base else base.removeSuffix(category.first),category?.second,suffix)
  }
  private fun spelling(word:String,romanize:(String)->String):String{
    if(letters.matches(word))return word
    if(!chinese.matches(word))return ""
    return romanize(word).lowercase().replace(" ","").takeIf(letters::matches).orEmpty()
  }

  /** This checks one candidate, not uniqueness. The caller must still
   * reject ambiguous matches, require the user's words and rebind locally. */
  fun corroborated(name:String,app:TargetApp,romanize:(String)->String):Boolean{
    if(!plain.matches(name) || !plain.matches(app.title) || !packageName.matches(app.packageId))return false
    val wanted=parse(name)?:return false
    val actual=parse(app.title)?:return false
    if(wanted.category==null || wanted.category!=actual.category ||
        wanted.edition.isNotEmpty() || actual.edition.isNotEmpty())return false
    // A homophone written with different Chinese characters is not a translation.
    if(wanted.brand!=actual.brand && chinese.matches(wanted.brand) && chinese.matches(actual.brand))return false
    val key=spelling(wanted.brand,romanize)
    if(key.isEmpty() || key in generic || categories.any{it.first==key} || key!=spelling(actual.brand,romanize))return false
    return app.packageId.split('.').drop(1).any{it.equals(key,true)}
  }

  /** Suggestions preserve alternative editions and duplicate labels across
   * packages. No fuzzy match, prefix or shortened version authorizes a launch. */
  fun candidates(name:String,apps:List<TargetApp>,romanize:(String)->String):List<TargetApp>{
    val wanted=parse(name)?:return emptyList()
    val cache=mutableMapOf<String,String>()
    fun sound(s:String)=cache.getOrPut(s){spelling(s,romanize)}
    fun same(a:String,b:String)=a==b || sound(a).let{it.isNotEmpty() && it==sound(b)}
    fun rank(app:TargetApp):Int?{
      val actual=parse(app.title)?:return null
      if(name.equals(app.title,true))return 0
      if(actual.full==wanted.full)return 1
      if(wanted.brand.isBlank())return null
      if(wanted.category!=null){
        if(wanted.category!=actual.category || !same(wanted.brand,actual.brand))return null
        return if(wanted.edition==actual.edition)2 else 3
      }
      if(same(wanted.full,actual.full))return 2
      if(wanted.edition.isNotEmpty())return null
      if(same(wanted.full,actual.brand))return 3
      if(chinese.matches(wanted.full) || letters.matches(wanted.full)){
        if(actual.full.startsWith(wanted.full))return 4
        if(letters.matches(wanted.full) && chinese.matches(actual.brand) &&
            sound(actual.brand).startsWith(wanted.full))return 5
      }
      return null
    }
    return apps.mapNotNull{app->rank(app)?.let{it to app}}.sortedBy{it.first}
      .map{it.second}.distinctBy{it.packageId}.take(5)
  }
}
