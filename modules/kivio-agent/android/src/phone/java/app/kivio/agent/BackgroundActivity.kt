package app.kivio.agent

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.os.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import rikka.shizuku.Shizuku

/** A transient task card. The service, never this card, owns an active run. */
class BackgroundActivity : Activity() {
  private val ui by lazy { SheetViews(this) }
  private val prefs by lazy { getSharedPreferences("kivio-device",0) }
  private val apps by lazy { launchers().filter{ClickService.permitted(it.packageId)}.sortedBy{it.title} }
  private val service get()=BackgroundService.live
  private val shizuku get()=ConnectionPermission.running()
  private val authorized get()=ConnectionPermission.authorized()
  private var requestingRoot=false
  private var submitted=false
  private val model get()=PhoneHost.get(this).decisionConfiguration()
  private var source:String?=null
  private enum class Waiting { MANAGER, AUTHORIZATION, ACCESSIBILITY, NOTIFICATIONS }
  private var pending:Waiting?=null
  private var setupTurn:String?=null
  private var visibleTask=false
  private var goal=""
  private var error=""
  private var auto=false
  private var active=false
  private var retiring:BackgroundService?=null
  private var starting=false
  private var preview:TaskPreview?=null
  private var previewState:Bundle?=null
  private var closing=false
  private lateinit var panel:LinearLayout
  private lateinit var shade:View
  private var previewKey:String?=null
  private lateinit var content:LinearLayout
  private lateinit var host:ScrollView
  private var editor:EditText?=null
  private val permission=Shizuku.OnRequestPermissionResultListener{code,result->
    if(code==ConnectionPermission.TASK_REQUEST && !isDestroyed)runOnUiThread{
      if(pending!=Waiting.AUTHORIZATION)render()
      else if(result==PackageManager.PERMISSION_GRANTED)resumeSetup()
      else fail("未获授权，可点下方重试")
    }
  }

  override fun onCreate(saved:Bundle?){
    super.onCreate(saved)
    Shizuku.addRequestPermissionResultListener(permission)
    previewKey=intent.getStringExtra("previewKey")?:saved?.getString("previewKey")
    if(previewKey!=null && previewKey!=PhoneActions.taskKey){finish();return}
    if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false)
    previewState=saved
    setupTurn=intent.getStringExtra("setupTurn")
    val continuation=setupTurn?.let{PhoneHost.get(this).setupFor(it)}
    visibleTask=continuation?.first?.visibleApps?.isNotEmpty()==true
    if(setupTurn!=null && (continuation==null || service!=null)){
      finish()
      return
    }
    goal=continuation?.second?:saved?.getString("goal")?:intent.getStringExtra("draft").orEmpty().trim()
    source=if(continuation!=null)null else intent.getStringExtra("application")
    val current=service
    if(current!=null && current.isPaused && goal.isNotBlank() && saved==null &&
        prefs.getString("approval","sensitive")!="always" && !current.needsAccess && TaskRouter.accepts(goal)){
      current.revise(goal)
      submitted=true
      finish()
      return
    }
    val replacement=current?.isComplete==true && goal.isNotBlank() && saved==null
    if(replacement){
      // The previous preview lives until its asynchronous onDestroy callback.
      // Its last status does not belong to this request.
      retiring=current
      current?.stop("副屏已关闭")
    }
    auto=goal.isNotBlank() && (current==null||replacement) && saved==null &&
      (continuation?.first?.reviewedMessage==true || continuation?.first?.contactCheck==true || prefs.getString("approval","sensitive")!="always") && TaskRouter.accepts(goal)
    if(continuation!=null)auto=auto && continuation.first.openOnTap(setup().nextStep(visibleTask).name)
    // Avoid creating a second composer, picker or preview when chat already supplied a goal.
    if(auto && ready() && current==null){
      auto=false
      launch()
      if(starting)return
    }
    window.transparentSystemBars()
    with(ui){
      val root=FrameLayout(this@BackgroundActivity).apply{
        shade=View(context).apply{setBackgroundColor(0x55131b26)}
        addView(shade,FrameLayout.LayoutParams(-1,-1))
        setOnClickListener{collapse()}
        setOnApplyWindowInsetsListener{v,i->
          @Suppress("DEPRECATION")
          v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
          i
        }
      }
      val sheet=column().apply{
        background=fill(bg,Corners.SHEET)
        setPadding(px(19),0,px(19),px(18))
        isClickable=true
      }
      panel=sheet
      previewGrip(sheet,shade,{preview},{closing},::collapse)
      host=sheet.put(ScrollView(this@BackgroundActivity).apply{isVerticalScrollBarEnabled=false})
      content=column()
      host.addView(content)
      val width=if(resources.displayMetrics.widthPixels>px(600))px(540) else -1
      root.addView(sheet,FrameLayout.LayoutParams(width,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
      setContentView(root)
      if(Build.VERSION.SDK_INT>=33)onBackInvokedDispatcher.registerOnBackInvokedCallback(
        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT){backPreview()}
      if(android.animation.ValueAnimator.areAnimatorsEnabled()){
        shade.alpha=0f
        shade.animate().alpha(1f).setDuration(210).start()
        sheet.translationY=px(98).toFloat()
        sheet.alpha=.64f
        sheet.animate().alpha(1f).translationY(0f).setInterpolator(android.view.animation.DecelerateInterpolator(1.7f)).setDuration(255).start()
      }
    }
  }
  override fun onSaveInstanceState(out:Bundle){
    super.onSaveInstanceState(out)
    out.putString("previewKey",previewKey)
    preview?.save(out)
    if(setupTurn==null)out.putString("goal",editor?.text?.toString()?:goal)
  }
  override fun onStart(){
    super.onStart()
    if(isFinishing)return
    render()
  }
  override fun onResume(){
    super.onResume()
    if(isFinishing)return
    if(service==null && !starting)render()
  }
  override fun onWindowFocusChanged(focus:Boolean) {
    super.onWindowFocusChanged(focus)
    if(focus && !isFinishing && service==null){
      if(pending!=null)resumeSetup()
      else if(auto && (if(setupTurn!=null)
          PhoneHost.get(this).setupFor(setupTurn!!)?.first?.openOnTap(setup().nextStep(visibleTask).name)==true
        else setup().nextStep(visibleTask) in setOf(SetupStep.READY,SetupStep.LINK,SetupStep.NOTIFICATIONS))){
        auto=false
        launch()
      }
    }
  }
  // Resume only the task that opened system setup and only after the requested
  // capability becomes available. Back/denial must not reopen a request.
  private fun resumeSetup(attempt:Int=0) {
    if(!hasWindowFocus() || isDestroyed || isFinishing || starting || service!=null)return
    val step=pending?:return
    val granted=when(step) {
      Waiting.MANAGER->shizuku
      Waiting.AUTHORIZATION->authorized
      Waiting.ACCESSIBILITY->ClickService.live.get()!=null
      Waiting.NOTIFICATIONS->notifications()
    }
    if(granted){
      pending=null
      launch()
    }else if(attempt<4){
      window.decorView.postDelayed({if(pending==step)resumeSetup(attempt+1)},300)
    }else{
      pending=null
      render()
    }
  }
  override fun onStop(){
    previewState=preview?.let{page->Bundle().apply{page.save(this)}}
    preview?.release()
    preview=null
    super.onStop()
  }
  override fun onDestroy(){
    if(isFinishing && !submitted && source==null && !isChangingConfigurations)
      Incoming.restoreDraft(intent.getStringExtra("draft").orEmpty())
    Shizuku.removeRequestPermissionResultListener(permission)
    super.onDestroy()
  }
  @Suppress("DEPRECATION")
  override fun onBackPressed()=backPreview()
  private fun backPreview(){
    preview?.back()?:collapse()
  }
  private fun finishPreview(){
    if(!isFinishing && !isDestroyed)finish()
  }
  private fun collapse(){
    if(closing || isFinishing)return
    if(!::panel.isInitialized || !android.animation.ValueAnimator.areAnimatorsEnabled()){finishPreview();return}
    closing=true
    android.transition.TransitionManager.endTransitions(panel)
    panel.animate().cancel()
    shade.animate().alpha(0f).setDuration(165).start()
    panel.animate().translationY(panel.height.toFloat()).alpha(.65f)
      .setInterpolator(android.view.animation.AccelerateInterpolator(1.1f)).setDuration(175)
      .withEndAction{finishPreview()}.start()
  }
  private fun closeKeyboard(){
    editor?.let{getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken,0)}
  }
  private fun fail(text:String) {
    pending=null
    error=text
    starting=false
    if(!isFinishing && !isDestroyed)render()
  }
  fun render(){
    if(!::content.isInitialized||isDestroyed||isFinishing||closing)return
    if(previewKey!=null && previewKey!=PhoneActions.taskKey){collapse();return}
    if(auto && service==null && hasWindowFocus() && ready()){
      auto=false
      launch()
      if(starting)return
    }
    goal=editor?.text?.toString()?:goal
    editor=null
    preview?.release()
    preview=null
    content.removeAllViews()
    host.scrollTo(0,0)
    val task=service?.takeUnless{it===retiring}
    if(service!==retiring)retiring=null
    if(task==null && (active||starting)){
      error=if(PhoneActions.lastTask!=null&&BackgroundService.last.startsWith("已完成"))"" else BackgroundService.last
      starting=false
    }
    active=task!=null
    if(active && previewKey==null)previewKey=PhoneActions.taskKey
    with(ui){
      if(task!=null){
        val key=previewKey?:return collapse()
        preview=TaskPreview(ui,panel,host,content,task,key,previewState,::collapse)
        previewState=null
        preview?.start()
        return
      }
      if(source==null && goal.isBlank()){collapse();return}
      val header=content.put(row(),44)
      header.put(label(if(visibleTask)"在前台操作" else if(goal.isBlank())"交给 Kivio" else "手机操控",19,ink,true),44,0,1f)
      header.put(label("×",24,faint).apply{
        gravity=Gravity.CENTER;contentDescription="收起";setKivioClickListener{finish()}
      },44,34)
      compose()
    }
  }
  private fun setup()=AssistantTasks.setup(this)

  private fun SheetViews.compose(){
    if(setupTurn!=null && PhoneHost.get(this@BackgroundActivity).setupFor(setupTurn!!)==null){
      content.put(label("原任务已失效，请从对话重新发送。",15,ink),top=10)
      content.put(chip("知道了",true){finish()},50,top=16)
      return
    }
    val origin=source?.let{pkg->apps.firstOrNull{it.packageId==pkg}}
    if(origin!=null)content.put(label("来自 "+origin.title,14,faint),top=6)
    if(goal.isNotBlank() && source==null){
      content.put(label(goal,16,ink).apply{maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END},top=10)
    }else{
      editor=content.put(field("想让 Kivio 做什么？").apply{minLines=2;maxLines=4;setText(goal);setSelection(text.length)},top=10)
    }
    val step=setup().nextStep(visibleTask)
    val (title,hint)=when(step){
      SetupStep.UNSUPPORTED->"知道了" to "此手机的系统版本低于 Android 14，暂时无法后台操作。"
      SetupStep.GET_SERVICE->"获取 Shizuku" to "可使用 Shizuku、已授权的 Root 或 LSPosed 系统框架。"
      SetupStep.START_SERVICE->"启动 Shizuku" to "启动服务后，回到 Kivio 继续。"
      SetupStep.ROOT->(if(requestingRoot)"等待授权…" else "申请 Root") to "由 Root 管理器确认，用于在后台操作应用。"
      SetupStep.LINK->"授权 Shizuku" to "授权后 Kivio 可在后台处理这项任务。"
      SetupStep.CONTROLS->"开启手机操控" to "开启 Kivio 无障碍服务，允许读取和点击控件。"
      SetupStep.RECONNECT->"重新连接手机操控" to "服务已断开。请把 Kivio 的开关关闭再打开，然后返回。"
      SetupStep.NOTIFICATIONS->"开启任务通知" to "从通知查看、暂停或停止任务。"
      SetupStep.READY->"开始执行" to ""
    }
    if(error.isNotEmpty()||hint.isNotEmpty())content.put(label(error.ifEmpty{hint},14,if(error.isEmpty())faint else danger),top=10)
    content.put(chip(title,true){
      closeKeyboard()
      if(step==SetupStep.ROOT && setup().nextStep(visibleTask)==step)askRoot() else launch()
    }.apply{isEnabled=!requestingRoot},50,top=16)
  }
  // Root is requested only by a tap on this specific action. A focus change,
  // a service disconnect or a return from another permission cannot request it.
  private fun askRoot(){
    if(requestingRoot || starting || service!=null)return
    goal=editor?.text?.toString()?.trim()?:goal
    if(setupTurn!=null && PhoneHost.get(this).setupFor(setupTurn!!)==null)return fail("原任务已失效")
    if(goal.isBlank())return fail("先说说你想完成什么")
    if(!TaskRouter.accepts(goal))return fail("请将任务控制在 8000 字以内")
    requestingRoot=true
    auto=false
    error=""
    render()
    val app=applicationContext
    Thread({
      val ok=ConnectionPermission.requestRoot(app)
      runOnUiThread{
        requestingRoot=false
        if(!isFinishing && !isDestroyed){
          if(!ok)fail("未获得 Root 授权")
          else if(hasWindowFocus())launch()
          else {auto=true;render()}
        }
      }
    },"Kivio-RootRequest").start()
  }
  private fun notifications()=Build.VERSION.SDK_INT<33 || (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==0 &&
    PhoneActions.taskNotifications(this))
  private fun ready()=setup().nextStep(visibleTask)==SetupStep.READY
  private fun launch() {
    if(service!=null||requestingRoot||starting||isFinishing||isDestroyed)return
    goal=editor?.text?.toString()?.trim()?:goal
    if(!visibleTask && Build.VERSION.SDK_INT<34)return finish()
    if(setupTurn!=null && PhoneHost.get(this).setupFor(setupTurn!!)==null)return fail("原任务已失效")
    if(goal.isBlank())return fail("先说说你想完成什么")
    if(!TaskRouter.accepts(goal))return fail("请将任务控制在 8000 字以内")
    auto=false
    error=""
    val current=setup()
    if(setupTurn==null){
      val id=model.optString("id")
      if(id.isBlank() || id==OFFLINE && !LocalAssets.model(this))return fail("请先在对话顶部添加模型")
    }
    when(current.nextStep(visibleTask)){
      SetupStep.UNSUPPORTED->return finish()
      SetupStep.GET_SERVICE,SetupStep.START_SERVICE,SetupStep.LINK->{
        pending=if(shizuku)Waiting.AUTHORIZATION else Waiting.MANAGER
        runCatching{ConnectionPermission.open(this,ConnectionPermission.TASK_REQUEST)}
          .onFailure{fail("无法启动 Shizuku，请检查安装情况。")}
        return
      }
      SetupStep.ROOT->return render()
      SetupStep.CONTROLS,SetupStep.RECONNECT->{
        pending=Waiting.ACCESSIBILITY
        runCatching{PhoneActions.openAccessibility(this)}.onFailure{fail("请在设置中开启 Kivio 无障碍服务")}
        return
      }
      SetupStep.NOTIFICATIONS->{
        pending=Waiting.NOTIFICATIONS
        if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED &&
            (!prefs.getBoolean("asked-notifications",false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))){
          prefs.edit().putBoolean("asked-notifications",true).apply()
          requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),43)
        }else runCatching {PhoneActions.openNotifications(this)}.onFailure{fail("请在系统中允许任务通知")}
        return
      }
      SetupStep.READY->Unit
    }
    setupTurn?.let { id ->
      starting=true
      pending=null
      val problem=runCatching{PhoneHost.get(this).continueAfterSetup(id,this)}.getOrElse{"任务启动失败，请重新发送。"}
      if(problem.isEmpty()){submitted=true;finish()}else fail(problem)
      return
    }
    val mode=current.mode
    val config=model
    val profile=config.getString("id").takeIf{it!=OFFLINE||LocalAssets.model(this)}.orEmpty()
    starting=true
    pending=null
    BackgroundService.last=""
    PhoneActions.lastTask=null
    PhoneActions.taskPhase="running"
    PhoneActions.background="正在理解任务…"
    runCatching{BackgroundService.request(this,source,goal,mode,profile)}
      .onSuccess{submitted=true;finish()}.onFailure{PhoneActions.background=null;PhoneActions.taskPhase=null;fail("暂时无法启动，请重试")}
  }
  override fun onRequestPermissionsResult(code:Int,p:Array<out String>,results:IntArray){
    super.onRequestPermissionsResult(code,p,results)
    if(code!=43 || pending!=Waiting.NOTIFICATIONS)return
    if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED)resumeSetup() else {
      pending=null
      render()
    }
  }
}
