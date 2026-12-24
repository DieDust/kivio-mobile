package app.kivio.agent

import android.os.*
import android.widget.TextView
import android.widget.FrameLayout
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class DeviceActivity:WorkspaceActivity(){
  override val titleText get()="Root 工具"
  private lateinit var panel:KivioSheet
  private lateinit var connection:TextView
  private lateinit var access:TextView
  private var busy=false
  override fun onCreate(state:Bundle?){
    super.onCreate(state)
    // Reuse the workspace controls in a content-sized sheet over the permission row.
    frame.removeView(scroller)
    setContentView(FrameLayout(this))
    panel=KivioSheet(this)
    panel.dialog.setOnDismissListener{if(!isFinishing)finish()}
    page.setPadding(0,0,0,0)
    with(panel.ui) {
      val header=panel.body.put(row(),44)
      header.put(label(titleText,20,ink,true),44,0,1f)
      connection=header.put(label("",13,blue,true),34,-2)
      header.put(VoiceButton(this@DeviceActivity,"close",this).apply{
        contentDescription="关闭"
        setKivioClickListener{panel.dialog.dismiss()}
      },44,44,start=4)
      panel.body.put(scroller)
    }
    panel.show()
    access=note("仅在本机显示检测结果")
    button("系统信息"){admin("系统信息","uname -sr; wm size; wm density")}
    button("查看电池与温度"){admin("读取电池电量、温度和充电状态","dumpsys battery | head -n 26")}
    button("查看应用内存  ›"){ chooseApp{app->
      if(valid(app))admin("读取 "+app.title+" 的内存摘要","dumpsys meminfo "+app.packageId+" | head -n 42")
    }}
    button("开关 Wi-Fi  ›"){
      choiceSheet("无线网络",listOf("打开","关闭")) { i ->
        val enable=i==0
        admin(if(enable)"打开 Wi-Fi" else "关闭 Wi-Fi，可能中断网络连接",
          "svc wifi "+(if(enable)"enable" else "disable")+" && sleep 2 && cmd wifi status | head -n 1")
      }
    }
  }
  override fun onDestroy(){
    if(::panel.isInitialized){panel.dialog.setOnDismissListener(null);panel.dialog.dismiss()}
    super.onDestroy()
  }
  private fun valid(app:TargetApp)=Regex("[a-zA-Z0-9_.]+").matches(app.packageId) && launchers().any{it.packageId==app.packageId}
  private fun admin(description:String,command:String){
    if(Build.VERSION.SDK_INT<26)return toast("需要 Android 8.0 或以上")
    if(busy)return toast("上一项操作尚未结束")
    confirmSheet("允许本次 Root 操作？",
        description+"。结果只在本机显示。请在管理器中仅允许本次操作。","继续") {
        busy=true;access.text="等待 Root 管理器授权…"
        thread(name="kivio-user-action"){
          val result=runCatching{
            val p=ProcessBuilder("su","-c",RootCheck.command+"; "+command).redirectErrorStream(true).start()
            val out=StringBuffer()
            val pump=thread{runCatching{p.inputStream.bufferedReader().useLines{lines->lines.forEach{if(out.length<9000)out.append(it).append('\n')}}}}
            if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly();error("timeout")}
            pump.join(1000)
            val content=checkNotNull(RootCheck.payload(out.toString()))
            RootCheck.remember(applicationContext)
            content.ifEmpty{"没有返回数据"}
          }.getOrNull()
          runOnUiThread{
            busy=false
            if(!isDestroyed){
              access.text=if(result==null)"Root 不可用、请求超时或没有获得授权" else "本次已授权 · UID 0"
              if(result!=null)confirmSheet(description,result,"关闭",cancel=null)
            }
          }
        }
      }
  }
}
