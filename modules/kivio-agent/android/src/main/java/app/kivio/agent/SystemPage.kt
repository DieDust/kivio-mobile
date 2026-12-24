package app.kivio.agent

/** Only user-facing destinations. No components, permission grants or arbitrary extras. */
internal object SystemPage {
  val labels=mapOf(
    "volume" to "调节音量", "internet" to "查看网络连接", "nfc" to "查看 NFC 设置",
    "display" to "打开显示设置", "sound" to "打开声音设置", "storage" to "查看存储空间",
    "language" to "打开语言设置", "time" to "打开日期和时间设置",
    "location" to "打开定位设置", "alarms" to "查看闹钟列表",
    "keyboard" to "打开输入法设置", "notifications" to "打开通知设置"
  )
  private val englishLabels=mapOf(
    "volume" to "Adjust volume", "internet" to "View network connections", "nfc" to "View NFC settings",
    "display" to "Open display settings", "sound" to "Open sound settings", "storage" to "View storage",
    "language" to "Open language settings", "time" to "Open date and time settings",
    "location" to "Open location settings", "alarms" to "Show alarms",
    "keyboard" to "Open keyboard settings", "notifications" to "Open notification settings"
  )
  fun label(key:String,english:Boolean=false):String {
    val label=labels[key]?:error("Unknown settings destination")
    return if(english)englishLabels.getValue(key) else label
  }
}
