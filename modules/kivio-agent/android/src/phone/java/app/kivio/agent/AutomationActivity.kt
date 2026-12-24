package app.kivio.agent

import android.os.Bundle
import android.widget.*

class AutomationActivity:WorkspaceActivity(){
  override val titleText="跨应用点击"
  private var app:TargetApp?=null
  private lateinit var status:TextView
  private lateinit var selected:TextView
  private lateinit var report:TextView
  private lateinit var input:EditText
  override fun onCreate(state:Bundle?){
    super.onCreate(state)
    note("在指定应用中按顺序点击文字完全匹配的按钮。每次都先核对，可从任务通知停止。本页手动步骤仅作用于你选择的应用。")
    note("无障碍服务可读取和点击控件。文字匹配在本机完成，可随时在系统设置关闭。")
    status=button("无障碍服务"){
      runCatching{PhoneActions.openAccessibility(this)}.onFailure{toast("设备未提供无障碍设置")}
    }
    section("目标应用")
    selected=button("选择应用  ›"){
      chooseApp{
        if(!ClickService.permitted(it.packageId))toast("不支持对该应用自动操作")
        else choose(it)
      }
    }
    section("点击步骤 · 每行一个按钮名，最多六步")
    input=field("例如在时钟中依次点击\n计时器\n秒表","",false).apply{minLines=3;maxLines=6}
    val first=intent.getStringExtra("application")
    val draft=intent.getStringExtra("draft").orEmpty()
    val parts=draft.replace(Regex("^(?:请|帮我)?(?:打开|启动)"),"").split(Regex("(?:然后|并|再)?(?:点击|点按)"))
    val target=launchers().firstOrNull{it.packageId==first || it.title.equals(parts[0].trim(' ','，',','),true)}
    if(target!=null)choose(target)
    if(parts.size>1)input.setText(parts.drop(1).joinToString("\n"){it.trim(' ','，',',','。','「','」','“','”')})
    button("核对并执行",true){review()}
    button("停止当前任务"){ClickService.live.get()?.stop("已手动停止");report.text=ClickService.lastResult}
    report=note(ClickService.lastResult)
    note("应用切换、锁屏、无匹配或匹配不唯一会停止。不能处理支付、授权、登录等敏感操作。")
  }
  private fun choose(item:TargetApp){app=item;selected.text=item.title+"  ›"}
  override fun onResume(){
    super.onResume()
    status.text=if(ClickService.live.get()!=null)"无障碍服务  ·  已连接" else "启用无障碍服务  ›"
    report.text=ClickService.lastResult
  }
  private fun review(){
    ClickService.live.get()?:return toast("请先在系统中启用 Kivio 跨应用点击")
    val item=app?:return toast("请选择应用")
    val steps=input.text.lines().map{it.trim()}.filter{it.isNotEmpty()}
    if(!ClickService.permitted(item.packageId)||steps.size !in 1..6 ||steps.any{!ClickService.valid(it)})return toast("请检查步骤数量、按钮名称或敏感操作")
    confirmSheet("在主屏执行？",
        item.title+"\n"+item.packageId+"\n\n"+steps.mapIndexed{i,x->"${i+1}.  $x"}.joinToString("\n")+"\n\n每步等待约 2 秒。确认后请勿切换页面。","执行") {
        val activeWorker = ClickService.live.get() ?: return@confirmSheet toast("服务已断开，请重新核对")
        if(activeWorker.schedule(0,item,steps)){
          runCatching{startActivity(checkNotNull(packageManager.getLaunchIntentForPackage(item.packageId)))}.onFailure{activeWorker.stop("无法打开应用")}
        }else toast("未启动，请检查服务状态")
      }
  }
}
