package app.kivio.agent

/** The compact label and expanded text contain only known task states and counters. */
internal data class TaskNotice(val label:String,val detail:String,val action:String?=null) {
  companion object {
    fun phone(message:String, steps:Int, paused:Boolean, approval:Boolean,
              ready:Boolean, reads:Int, images:Int):TaskNotice {
      val stage=when {
        approval -> "待确认"
        paused -> "已暂停"
        message.startsWith("正在打开") -> "打开应用"
        message.contains("分析") -> "分析画面"
        message.contains("判断需要") -> "选择应用"
        message.contains("判断下一步") -> "判断下一步"
        message.contains("核对") -> "核对结果"
        !ready -> "准备中"
        steps==0 -> "读取控件"
        else -> "执行中"
      }
      val title=if(steps>0 && !approval && !paused)"第 $steps 步 · $stage" else stage
      val details=if(approval)"打开任务，确认本次所需权限" else listOfNotNull(
        "已执行 $steps 步", if(images>0)"看图 $images 次" else if(reads>0)"读控件 $reads 次" else null
      ).joinToString("  ·  ")
      return TaskNotice(title,details,when {
        !ready || approval -> null
        paused -> "继续"
        else -> "暂停"
      })
    }
  }
}
