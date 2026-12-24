package app.kivio.agent

import org.json.JSONObject

/**
 * Only show the display belonging to the active assistant turn. Neither the
 * floating control nor spoken updates need goals, page text or screenshots.
 */
@ConsistentCopyVisibility
internal data class LiveDisplay private constructor(
  val key: String,
  val phase: DisplayPhase,
  val paused: Boolean,
  val hidden: Boolean,
  val steps: Int,
  private val app: String,
  private val current: Int,
  private val total: Int,
) {
  fun caption(english: Boolean): String {
    fun t(zh: String, en: String) = if (english) en else zh
    return when {
      hidden -> t("预览已隐藏", "Preview hidden")
      paused -> t("副屏已暂停", "Display paused")
      phase == DisplayPhase.CREATING -> t("正在创建副屏", "Starting display")
      phase == DisplayPhase.PLANNING -> t("正在规划", "Planning")
      phase == DisplayPhase.OPENING -> if (app.isEmpty()) t("正在打开应用", "Opening app")
        else t("正在打开 $app", "Opening $app")
      current > 0 && total > 1 -> "$current/$total · " + app.ifEmpty { t("副屏执行中", "Working") }
      app.isNotEmpty() -> t("正在操作 $app", "Using $app")
      else -> t("副屏执行中", "On display")
    }
  }

  // A short, single-step job can finish before a progress utterance would.
  // The live caption still follows every display transition immediately.
  fun spokenProgress(english: Boolean, elapsed: Long): String? {
    val delay = if (total > 1) 2500L else 6000L
    return if (elapsed < delay) null else report(english)
  }

  // Announce verified progress only, never a speculative step or private page.
  fun report(english: Boolean): String? = when {
    hidden || paused || phase != DisplayPhase.LIVE -> null
    current > 1 && total > 1 -> if (english) "On task $current of $total" else "正在处理第 ${current} 项，共 ${total} 项"
    app.isEmpty() -> null
    else -> if (english) "Using $app in the background" else "正在副屏操作 $app"
  }

  companion object {
    fun from(key: String?, status: String?, stage: JSONObject?): LiveDisplay? {
      if (key.isNullOrEmpty() || stage == null || stage.optString("key") != key) return null
      if (status != "running" && status != "paused") return null
      val phase = DisplayPhase.entries.firstOrNull { it.wire == stage.optString("display") } ?: return null
      if (phase == DisplayPhase.DONE) return null
      val hidden = stage.optBoolean("protectedPage")
      val goals = if (hidden) null else stage.optJSONArray("goals")
      val total = goals?.length() ?: 0
      val active = (0 until total).firstOrNull { goals?.optJSONObject(it)?.optString("state") == "active" }
      val app = if (hidden) "" else stage.optString("app").trim().take(36).filterNot { it.isISOControl() }
      return LiveDisplay(key, phase, status == "paused", hidden, stage.optInt("step").coerceAtLeast(0),
        app, active?.plus(1) ?: 0, total)
    }
  }
}
