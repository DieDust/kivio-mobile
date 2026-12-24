package app.kivio.agent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import rikka.shizuku.Shizuku
import org.json.JSONObject
import java.io.File
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

internal object ConnectionPermission {
    internal val connected:XposedService? get()=SystemDisplay.connected
    private var observing=false
    @Synchronized fun observeFramework(){
      if(!observing)observing=runCatching{XposedServiceHelper.registerListener(listener)}.isSuccess
    }
    private val listener=object:XposedServiceHelper.OnServiceListener{
      override fun onServiceBind(service:XposedService)=SystemDisplay.bind(service)
      override fun onServiceDied(service:XposedService){
        val request=current.get()
        if(SystemDisplay.unbind(service))request?.finish("disconnected")
      }
    }
  const val TASK_REQUEST=450
  private const val SETTINGS_REQUEST=451

  private fun prefs(context:Context)=context.getSharedPreferences("kivio-device",0)
  fun rootKnown(context:Context)=prefs(context).getBoolean("root-approved-before",false)
  fun rootPresent()=System.getenv("PATH").orEmpty().split(':').any {dir->
    dir.startsWith("/") && File(dir,"su").canExecute()
  }
  fun status(context:Context,profile:String):JSONObject {
    observeFramework()
    connected?.let(SystemDisplay::probe)
    return JSONObject()
      .put("displayBackend",AssistantTasks.setup(context).availableMode)
      .put("systemScope",SystemDisplay.scoped)
      .put("systemDisplay",SystemDisplay.ready)
      .put("root",when {
        rootKnown(context)->"configured"
        rootPresent()->"available"
        else->"absent"
      })
      .put("controlsLive",ClickService.live.get()!=null)
      .put("rootChecked",prefs(context).getLong("root-checked-at",0L))
      .put("lsposed",connected!=null)
      .put("moduleManager",moduleManager(context)!=null)
      .put("visibleAccess",TaskAccess(context).visible(profile) in setOf("text","image"))
      .put("visibleImages",TaskAccess(context).visible(profile)=="image")
      .put("modelAccess",profile!=OFFLINE && TaskAccess(context).text(profile))
      .put("modelImages",profile!=OFFLINE && TaskAccess(context).granted(profile))
      .put("shizuku",state(context))
  }

  // Only a user tap on Request Root can start this check. A passive refresh
  // never opens the privilege manager or runs commands.
  fun checkRoot(context:Context)=RootCheck.check(context)
  fun requestRoot(context:Context)=RootCheck.check(context)=="verified"

  // Manager state is queried only from the permissions page. The same filters
  // run in the module and again here before sending an explicit user request.
  private fun recommended(context:Context,service:XposedService?):MenuRecommendations {
    val pm=context.packageManager
    val packages=java.util.zip.ZipFile(context.applicationInfo.sourceDir).use{apk->
      val entry=apk.getEntry("META-INF/xposed/scope.list")?:error("NO_MENU_TARGETS")
      apk.getInputStream(entry).bufferedReader().useLines{lines->lines.map(String::trim).filter(String::isNotBlank).toSet()}
    }
    val names=packages.mapNotNull{id->runCatching{
      val info=pm.getApplicationInfo(id,0)
      if(!info.enabled || !MenuScope.eligible(id,info.flags,info.uid) || pm.getLaunchIntentForPackage(id)==null)null
      else id to info.loadLabel(pm).toString().lineSequence().first().take(48)
    }.getOrNull()}.toMap()
    val scope=runCatching{service?.scope?.toSet()}.getOrNull()
    return MenuRecommendations(names,scope.takeIf{service===connected})
  }

  fun menuScope(context:Context)=recommended(context,connected).toJson()

  private val current=java.util.concurrent.atomic.AtomicReference<ScopeRequest?>()
  private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
  private class ScopeRequest(resolve:(String)->Unit):XposedService.OnScopeEventListener,Runnable {
    // Release the JS promise even if a manager drops its callback. Never keep an
    // Activity here, since a manager can stay open beyond an Activity recreation.
    private val callback=java.util.concurrent.atomic.AtomicReference<((String)->Unit)?>(resolve)
    fun finish(reason:String){
      val resolve=callback.getAndSet(null)?:return
      main.removeCallbacks(this)
      current.compareAndSet(this,null)
      resolve(reason)
    }
    override fun onScopeRequestApproved(approved:List<String>)=finish("review")
    override fun onScopeRequestFailed(message:String)=finish("failed")
    override fun run()=finish("timeout")
  }

  fun requestMenuScope(activity:Activity,expected:List<String>,resolve:(String)->Unit){
    val service=connected?:return resolve("disconnected")
    // The system scope is a separate explicit user choice. Never add it to menu grants.
    val system=expected==listOf("system") && android.os.Build.VERSION.SDK_INT>=34
    val recommendation=if(system)null else runCatching{recommended(activity,service)}.getOrNull()
    if((if(system)SystemDisplay.scoped else recommendation?.matches(expected)!=true) || service!==connected ||
        activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus())return resolve("stale")
    val request=ScopeRequest(resolve)
    if(!current.compareAndSet(null,request))return resolve("pending")
    main.postDelayed(request,60000)
    try {
      service.requestScope(if(system)listOf("system") else checkNotNull(recommendation).missing,request)
    } catch (_:RuntimeException) { request.finish("failed") }
  }

  private fun moduleManager(context:Context)=context.packageManager.getLaunchIntentForPackage("org.lsposed.manager")
  fun manageModule(activity:Activity){
    val manager=moduleManager(activity)?:error("LSPOSED_NO_LAUNCHER")
    activity.startActivity(manager)
  }

  fun control(activity:Activity,kind:String,id:String) {
    if(kind in setOf("visibleText","visibleImage","visibleOff")){
      val current=PhoneHost.get(activity).decisionConfiguration().getString("id")
      require(id==current && id.isNotBlank() && id!=OFFLINE)
      TaskAccess(activity).visible(id,kind!="visibleOff",kind=="visibleImage")
      ClickService.live.get()?.changedAccess(id)
      return
    }
    if(kind=="allowElements" || kind=="allowImages"){
      val current=PhoneHost.get(activity).decisionConfiguration().getString("id")
      require(id==current && current.isNotBlank() && current!=OFFLINE)
      val access=TaskAccess(activity)
      access.revoke(id)
      access.allow(id,true,kind=="allowImages")
      if(kind=="allowElements") BackgroundService.live?.onRevoked(id)
      return
    }
    if(kind=="forgetAccess"){
      TaskAccess(activity).revoke(id)
      BackgroundService.live?.onRevoked(id)
      return
    }
    val task=BackgroundService.live ?: return
    if(id.isBlank()||id!=PhoneActions.taskKey)return
    when(kind){
      "pauseTask"->if(!task.isPaused)task.toggle()
      "resumeTask"->if(task.isPaused)task.toggle()
      "stopTask"->task.closeByUser()
      "allowTask"->task.authorize(false)
      "rememberTask"->if(activity.hasWindowFocus() && task.needsAccess)task.authorize(true)
    }
  }

  private fun manager(context:Context)=context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
  fun running()=runCatching{Shizuku.pingBinder()}.getOrDefault(false)
  fun authorized()=running() && runCatching{Shizuku.checkSelfPermission()==0}.getOrDefault(false)
  fun state(context:Context)=when {
    authorized()->"authorized"
    running()->"ready"
    manager(context)!=null->"stopped"
    else->"absent"
  }

  fun open(activity:Activity, request:Int=SETTINGS_REQUEST) {
    when(state(activity)) {
      "ready" -> Shizuku.requestPermission(request)
      "absent" -> activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://shizuku.rikka.app/zh-hans/download/")))
      else -> activity.startActivity(checkNotNull(manager(activity)))
    }
  }
}
