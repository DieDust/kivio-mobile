package app.kivio.agent

/** One bounded correction before dispatch. No value, model output, exception
 * text or previous provider's details cross this boundary. */
internal enum class PlanRepair(private val reason:String) {
  FALLBACK(""),
  EMPTY("没有收到内容"),
  FORMAT("结构错误，单步用 tool，多步用 steps 数组，勿同时返回"),
  TOOL("tool 缺失或不支持，只能从协议选择，禁止自造工具"),
  TARGET("缺少 target，填写功能 ID 或用户指明的应用，无法确定就 ask"),
  PAGE("打开应用首页用 open，不填 value。去指定页面用 phone 和对应 value，查内容用 inspect 并列明核实目标"),
  SURFACE("surface 只适用于应用和消息，值为 visible 或 background，未指定就省略"),
  LOOKUP("核对 phone 的查找范围，lookup 仅配 inspect 和非空 objective，locate 必须是布尔值且一致"),
  MESSAGE("objective 只摘用户给的收件人，value 用原文或按用户表达目的拟一条可核对的短消息并标 composed=true，不得代确认或改变渠道"),
  COMPUTER("核对电脑的 entity、delivery 和 machine，其他工具不能带这些字段"),
  TIME("timer 用 duration_seconds 正整数秒，alarm 用 HH:mm，objective 摘原时间，只追问缺项"),
  VALUE("核对本步 value 是否缺失或类型不符，缺必要信息用 ask"),
  SOURCE("search 只用支持的公开来源和简短检索词，不传账号、网址或私密信息。指定应用内查找用 phone 和 inspect，保留平台名"),
  SOURCES("查证来源不全。steps 并列所需来源，网页用独立 search，应用用 phone inspect 写明目标。打开应用或站内链接不能替代查证"),
  SEQUENCE("核对步骤顺序并去重，独立工具不可混排，未核实条件只规划查证");

  val instruction get()=if(reason.isEmpty())"" else "\n上次计划未通过校验，尚未执行。$reason。按原目标和限制重拟，只输出 JSON。"

  class Invalid(val issue:PlanRepair):IllegalArgumentException(issue.name)
  fun ensure(valid:Boolean) { if(!valid)throw Invalid(this) }
  inline fun <T> checked(block:()->T):T = try { block() }
    catch(e:Invalid){throw e}
    catch(_:IllegalArgumentException){throw Invalid(this)}
    catch(_:org.json.JSONException){throw Invalid(this)}
}
