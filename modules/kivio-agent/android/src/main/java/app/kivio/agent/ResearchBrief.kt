package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Preserve the original success criteria across query changes. Only public
 * search terms and local classifications can enter a web model request.
 * In particular a later, narrower search is not a new user instruction. */
internal data class ResearchBrief(
  val version:Boolean, val changes:Boolean=false, val stableOnly:Boolean=false,
  val platforms:List<String> = emptyList(), val allowLocalComparison:Boolean=false
){
  fun attach(json:JSONObject,query:PublicLookup.Query):JSONObject{
    json.put("originalQuery",query.text)
    if(changes)json.put("needChanges",true)
    if(stableOnly)json.put("stableOnly",true)
    if(platforms.isNotEmpty())json.put("requestedPlatforms",JSONArray(platforms))
    if(version && platforms.isEmpty() && !stableOnly)json.put("clientPlatform","Android")
    return json
  }

  companion object {
    // These flags can restrict a result, never generate new search terms.
    private val stable=Regex("""(?:正式|稳定|穩定)[版本]|(?:不含|排除|不要)(?:预发布|测试版)|\b(?:stable|non[- ]?beta|production) (?:version|build|release)\b""",RegexOption.IGNORE_CASE)
    private val preview=Regex("""预发布|测试版|预览版|内测|公测|夜间版|\b(?:pre[- ]?release|nightly|beta|alpha|canary|preview)\b""",RegexOption.IGNORE_CASE)
    private val externalOnly=Regex("""(?:别|不|勿|仅|只|禁止|拒绝|跳过|无需|避免).{0,10}(?:本机|设备|手机|安装|联网|网上|网页|公开|网络|来源|应用|搜索|网站)|\b(?:only|without|never|avoid|private|do not|don't|skip|exclude)\b""",RegexOption.IGNORE_CASE)
    private val platforms=listOf(
      "Android" to """安卓|安卓端|\bandroid\b""",
      "iOS" to """\b(?:ios|ipad(?:os)?|iphone)\b""",
      "Windows" to """\b(?:windows|win(?:32|64))\b""",
      "macOS" to """\b(?:macos|mac os|mac)\b""",
      "Linux" to """\blinux\b""",
      "Desktop" to """桌面|电脑端|電腦端|\bdesktop\b"""
    ).map{it.first to Regex(it.second,RegexOption.IGNORE_CASE)}
    fun forRequest(prompt:String):ResearchBrief{
      val version=ReleaseEvidence.needsVersion(prompt)
      val targets=platforms.filter{(_,p)->p.containsMatchIn(prompt)}.map{it.first}
      val stableOnly=stable.containsMatchIn(prompt) && !preview.containsMatchIn(prompt)
      return ResearchBrief(version,ReleaseEvidence.wantsChanges(prompt),stableOnly,targets,
        version && !stableOnly && (targets.isEmpty() || "Android" in targets) &&
          !externalOnly.containsMatchIn(prompt))
    }
  }
}
