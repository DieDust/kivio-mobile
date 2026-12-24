package app.kivio.agent

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView

/**
 * Swap the sheet inside the existing assistant window. Going to a new
 * activity briefly exposes the app behind it and drops the in-progress
 * turn, editing state and audio owner. Back never creates a new wake.
 */
internal class AssistantPreview(
  private val wake:AssistantPanel,
  private val task:BackgroundService,
  private val key:String,
  private val closed:()->Unit,
):WakePreview {
  private val root=wake.root
  private val ui=SheetViews(root.context)
  private val layer=FrameLayout(root.context)
  private val panel=ui.column()
  private val previous=wake.sheet
  private val access=previous.importantForAccessibility
  private val ease=DecelerateInterpolator(1.7f)
  private var preview:TaskPreview?=null
  private var leaving=false
  private var detached=false

  fun open()=with(ui){
    if(!root.hasWindowFocus() || task!==BackgroundService.live || key!=PhoneActions.taskKey || task.isComplete)return@with false
    previous.animate().cancel()
    previous.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    layer.elevation=px(8).toFloat()
    layer.setOnClickListener{hide()}
    panel.background=fill(bg,Corners.SHEET)
    panel.elevation=px(5).toFloat()
    panel.isClickable=true
    panel.isFocusableInTouchMode=true
    panel.setPadding(px(16),0,px(16),px(14))
    previewGrip(panel,null,{preview},{leaving || detached},::hide)
    val host=panel.put(ScrollView(context).apply{isVerticalScrollBarEnabled=false})
    val content=column()
    host.addView(content)
    layer.addView(panel,FrameLayout.LayoutParams(
      if(context.resources.displayMetrics.widthPixels>px(600))px(520) else -1,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
    ).apply{setMargins(px(12),0,px(12),px(12))})
    // A half turn can move the cutout from the side to the top without
    // recreating the assistant session. Pin the sheet below the live pill.
    layer.setOnApplyWindowInsetsListener { view,insets ->
      @Suppress("DEPRECATION")
      val top=insets.systemWindowInsetTop+wake.liveDisplayClearance
      val box=view.layoutParams as FrameLayout.LayoutParams
      if(top!=box.topMargin)view.layoutParams=box.apply{topMargin=top}
      insets
    }
    root.addView(layer,FrameLayout.LayoutParams(-1,-1,Gravity.BOTTOM).apply{
      @Suppress("DEPRECATION")
      topMargin=(root.rootWindowInsets?.systemWindowInsetTop?:0)+wake.liveDisplayClearance
    })
    panel.requestFocus()
    preview=TaskPreview(ui,panel,host,content,task,key,null,::hide)
    preview?.start()
    if(!leaving && ValueAnimator.areAnimatorsEnabled()){
      previous.animate().alpha(0f).translationY(px(26).toFloat()).scaleX(.96f).scaleY(.96f)
        .setDuration(170).setInterpolator(ease).start()
      panel.alpha=.25f
      panel.scaleX=.94f;panel.scaleY=.94f
      panel.translationY=px(66).toFloat()
      panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(278).setInterpolator(ease).start()
    }else if(!leaving)previous.alpha=0f
    true
  }
  override fun back(){if(!leaving)preview?.back()}
  override fun collapse(){if(!leaving)preview?.collapse()}

  private fun hide(){
    if(leaving || detached)return
    leaving=true
    preview?.let{task.unwatch(it)}
    panel.isEnabled=false
    layer.isClickable=true
    android.transition.TransitionManager.endTransitions(panel)
    if(panel.findFocus() is android.widget.EditText){
      panel.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        .hideSoftInputFromWindow(panel.windowToken,0)
    }
    previous.animate().cancel()
    panel.animate().cancel()
    if(!root.isShown || !ValueAnimator.areAnimatorsEnabled())return release()
    previous.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
      .setDuration(235).setInterpolator(ease).start()
    panel.animate().alpha(0f).translationY(panel.translationY+ui.px(62)).scaleX(.95f).scaleY(.95f)
      .setInterpolator(ease).setDuration(190).withEndAction{release()}.start()
  }
  override fun release(){
    if(detached)return
    leaving=true
    detached=true
    previous.animate().cancel()
    panel.animate().cancel()
    preview?.release()
    preview=null
    root.removeView(layer)
    previous.importantForAccessibility=access
    previous.alpha=1f
    previous.translationY=0f
    previous.scaleX=1f;previous.scaleY=1f
    if(root.isShown)previous.requestFocus()
    closed()
  }
}
