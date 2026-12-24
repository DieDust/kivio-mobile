package app.kivio.agent

/** A leased display is not the same thing as a confirmed frame of the new app. */
internal enum class DisplayPhase(val wire: String) {
  CREATING("creating"), PLANNING("planning"), OPENING("opening"), LIVE("live"), DONE("done");

  companion object {
    fun from(wire: String) = entries.firstOrNull { it.wire == wire } ?: CREATING

    fun of(leased: Boolean, launched: Boolean, verified: Boolean, frame: Boolean, finished: Boolean) = when {
      finished -> DONE
      !leased -> CREATING
      !launched -> PLANNING
      !verified || !frame -> OPENING
      else -> LIVE
    }
  }
}

internal fun SheetViews.stageTitle(phase: DisplayPhase, held: Boolean) = when {
  phase == DisplayPhase.DONE -> t("任务完成", "Task complete")
  held -> t("副屏已暂停", "Display paused")
  phase == DisplayPhase.CREATING -> t("正在创建副屏", "Starting display")
  phase == DisplayPhase.PLANNING -> t("正在规划", "Planning")
  phase == DisplayPhase.OPENING -> t("正在打开应用", "Opening app")
  else -> t("独立副屏", "Background display")
}
