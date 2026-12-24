package app.kivio.agent

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher

internal fun TextView.onEdit(change: (String)->Unit) {
  addTextChangedListener(object: TextWatcher {
    override fun beforeTextChanged(s:CharSequence?, start:Int, count:Int, after:Int) {}
    override fun onTextChanged(s:CharSequence?, start:Int, before:Int, count:Int) {}
    override fun afterTextChanged(s:Editable?) { change(s.toString()) }
  })
}

/** The window owns Back, focus and the keyboard. All visible controls use the workspace palette. */
internal class KivioSheet(private val activity: Activity, private val full: Boolean = false, secure: Boolean = false) {
  val ui = SheetViews(activity)
  // Keep credential drafts in the live editor only. Back may be an Android gesture.
  var hasEdits:()->Boolean = { false }
  private var asking=false
  val dialog:Dialog = object:Dialog(activity,android.R.style.Theme_Material_Light_NoActionBar) {
    override fun cancel() {
      if(asking || !isShowing)return
      if(!hasEdits() || activity.isFinishing || activity.isDestroyed){super.cancel();return}
      asking=true
      with(ui) {
        activity.confirmSheet(
          t("放弃未保存的修改？","Discard changes?"),
          accept=t("放弃","Discard"),
          cancel=t("继续编辑","Keep editing"),
          secure=secure,onCancel={asking=false},
        ) {
          asking=false
          hasEdits={false}
          cancel()
        }
      }
    }
  }
  val body = ui.column()
  private val root = FrameLayout(activity)
  init {
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val win = checkNotNull(dialog.window)
    win.setWindowAnimations(R.style.KivioSheetMotion)
    win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    if (secure) win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    @Suppress("DEPRECATION")
    win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    win.transparentSystemBars()
    @Suppress("DEPRECATION")
    root.setOnApplyWindowInsetsListener { view, insets ->
      view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop + if(full) 0 else ui.px(36),
        insets.systemWindowInsetRight, if(full) insets.systemWindowInsetBottom else 0)
      if(!full)body.setPadding(body.paddingLeft,body.paddingTop,body.paddingRight,ui.px(18)+insets.systemWindowInsetBottom)
      insets
    }
    root.setBackgroundColor(if(full) ui.bg else 0x610e131b)
    if (!full) root.setOnClickListener { dialog.cancel() }
    with(ui) {
      body.isClickable = true
      body.setPadding(px(20), if(full) px(6) else 0, px(20), px(18))
      body.background = fill(bg,0).apply {
        val r = if(full) 0f else px(Corners.SHEET).toFloat()
        cornerRadii = floatArrayOf(r,r,r,r,0f,0f,0f,0f)
      }
      if (!full) handle(body) { dialog.cancel() }
      root.addView(body, FrameLayout.LayoutParams(-1, if(full) -1 else -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
      root.addOnLayoutChangeListener { _,left,_,right,_,_,_,_,_ ->
        val size = minOf(px(if(full) 760 else 560), right-left-root.paddingLeft-root.paddingRight)
        if (size>0 && body.layoutParams.width!=size) body.layoutParams=body.layoutParams.apply { width=size }
      }
    }
    dialog.setContentView(root)
    win.setLayout(-1,-1)
    if (Build.VERSION.SDK_INT>=30) win.insetsController?.setSystemBarsAppearance(
      if(Color.luminance(ui.bg)>.45) (if(full) 24 else 16) else 0,24)
  }
  fun show() {
    dialog.show()
    if(!android.animation.ValueAnimator.areAnimatorsEnabled())return
    body.translationY=ui.px(if(full) 16 else 72).toFloat()
    body.alpha=.2f
    body.animate().translationY(0f).alpha(1f)
      .setInterpolator(android.view.animation.PathInterpolator(.21f,.75f,.21f,1f))
      .setDuration(if(full)212L else 258L).start()
  }
}

internal fun Activity.confirmSheet(
  title:String, description:String="", accept:String=uiText("确定","OK"), input:View?=null,
  cancel:String?=uiText("取消","Cancel"), onCancel:()->Unit={}, secondary:String?=null, alternate:()->Unit={},
  secure:Boolean=false, onAccept:()->Unit={}
) {
  val sheet=KivioSheet(this,secure=secure)
  val dialog=sheet.dialog
  dialog.setOnCancelListener { onCancel() }
  fun commit(action:()->Unit) {
    if (!dialog.isShowing) return
    dialog.dismiss()
    action()
  }
  with(sheet.ui) {
    val body=sheet.body
    val content=column()
    content.put(label(title,20,ink,true),top=6)
    if(description.isNotEmpty()) content.put(label(description,15,faint).apply {
      setLineSpacing(px(5).toFloat(),1f)
      setTextIsSelectable(true)
    },top=12)
    if(input!=null) content.put(input,top=16)
    body.put(ScrollView(context).kivioBar(sheet.ui).apply { addView(content) },weight=1f)
    if(secondary!=null) body.put(chip(secondary) { commit(alternate) }.apply { setTextColor(danger) },48,top=16)
    val actions=body.put(row(),top=if(secondary==null) 20 else 10)
    if(cancel!=null) actions.put(chip(cancel){dialog.cancel()},49,0,1f)
    actions.put(chip(accept,true){commit(onAccept)},49,0,1f,start=if(cancel==null) 0 else 10)
  }
  sheet.show()
}

internal fun Activity.choiceSheet(
  title:String, names:List<String>, enabledCount:Int=names.size, extra:String?=null,
  extraAction:()->Unit={}, choose:(Int)->Unit
) {
  val sheet=KivioSheet(this)
  val dialog=sheet.dialog
  with(sheet.ui) {
    val body=sheet.body
    body.put(label(title,20,ink,true),top=6)
    val rows=column()
    val query=if(names.size>7) body.put(field(t("搜索应用","Search apps")).apply { setSingleLine(true) },top=14) else null
    val scroll=body.put(ScrollView(context).kivioBar(sheet.ui).apply { addView(rows) },weight=1f,top=10)
    fun render(value:String) {
      rows.removeAllViews()
      scroll.scrollTo(0,0)
      names.forEachIndexed { index, item ->
        if (!item.contains(value,ignoreCase=true)) return@forEachIndexed
        val button=rows.put(label(item,16).apply {
          minHeight=px(52)
          setPadding(0,px(10),0,px(10))
          isFocusable=index<enabledCount
        })
        if(index<enabledCount) button.setKivioClickListener {
          if(dialog.isShowing){dialog.dismiss();choose(index)}
        } else {button.isEnabled=false; button.alpha=.46f}
        rows.put(View(context).apply {setBackgroundColor(line)},1)
      }
      if(rows.childCount==0) rows.put(label(t("没有找到匹配的应用","No matching apps"),14,faint),62)
    }
    query?.onEdit { render(it.trim()) }
    render("")
    val actions=body.put(row(),top=14)
    actions.put(chip(t("取消","Cancel")){dialog.cancel()},48,0,1f)
    if(extra!=null) actions.put(chip(extra,true){dialog.dismiss();extraAction()},48,0,1.6f,start=10)
  }
  sheet.show()
}

internal fun Activity.kivioNotice(message:String) {
  if (isFinishing || isDestroyed) return
  val host=findViewById<ViewGroup>(android.R.id.content) ?: return
  val tag="kivio-inline-notice"
  host.findViewWithTag<TextView>(tag)?.let { host.removeView(it) }
  with(SheetViews(this)) {
    val view=label(message,14,bg,true).apply {
      this.tag=tag
      background=fill(ink,Corners.PILL)
      accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
      setPadding(px(18),px(12),px(18),px(12))
      gravity=Gravity.CENTER
      alpha=0f
    }
    host.addView(view,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
      topMargin=host.getChildAt(0).paddingTop+px(10)
      marginStart=px(18);marginEnd=px(18)
    })
    view.animate().alpha(1f).setDuration(145).start()
    view.postDelayed({ view.animate().alpha(0f).setDuration(150).withEndAction { host.removeView(view) }.start() },2500)
  }
}

internal class KivioToggle(context:android.content.Context, title:String): TextView(context) {
  private val ui=SheetViews(context)
  private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  private val colors=android.animation.ArgbEvaluator()
  private var position=0f
  private var moving:android.animation.ValueAnimator?=null
  var isChecked=false
    set(value) {
      field=value
      contentDescription=text.toString()+if(value)ui.t("，已开启",", on") else ui.t("，已关闭",", off")
      moving?.cancel()
      val goal=if(value)1f else 0f
      if(!isLaidOut || position==goal || !android.animation.ValueAnimator.areAnimatorsEnabled()){
        position=goal;invalidate();return
      }
      moving=android.animation.ValueAnimator.ofFloat(position,goal).apply{
        duration=196
        interpolator=android.view.animation.PathInterpolator(.25f,.72f,.21f,1f)
        addUpdateListener{position=it.animatedValue as Float;invalidate()}
        start()
      }
    }
  override fun onDetachedFromWindow(){
    moving?.cancel()
    position=if(isChecked)1f else 0f
    super.onDetachedFromWindow()
  }
  init {
    text=title
    textSize=15f
    setTextColor(ui.ink)
    gravity=Gravity.CENTER_VERTICAL
    minHeight=ui.px(52)
    setPadding(0,0,ui.px(60),0)
    isFocusable=true
    setOnClickListener { isChecked=!isChecked }
  }
  override fun onDraw(canvas:android.graphics.Canvas) {
    super.onDraw(canvas)
    val center=height/2f
    val radius=ui.px(13).toFloat()
    val edge=width-ui.px(4).toFloat()
    val left=edge-ui.px(46)
    paint.color=colors.evaluate(position,ui.faint,ui.blue) as Int
    paint.alpha=if(!isEnabled) 60 else (145+position*110).toInt()
    canvas.drawRoundRect(left,center-radius,edge,center+radius,radius,radius,paint)
    paint.color=Color.WHITE
    canvas.drawCircle(left+radius+(edge-left-2*radius)*position,center,radius-ui.px(3),paint)
  }
  override fun onInitializeAccessibilityNodeInfo(info:android.view.accessibility.AccessibilityNodeInfo) {
    super.onInitializeAccessibilityNodeInfo(info)
    info.className="android.widget.Switch"
    info.isCheckable=true
    info.isChecked=isChecked
  }
}
