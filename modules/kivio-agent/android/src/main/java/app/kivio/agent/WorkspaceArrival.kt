package app.kivio.agent

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * A cold voice session can resolve a computer before the React activity exists.
 * Keep the transition inside that activity, never above other apps. The intro
 * is strictly visual: it cannot issue, inspect or consume a computer ticket.
 */
internal object WorkspaceArrival {
  private val main = Handler(Looper.getMainLooper())
  private var current: Arrival? = null

  fun begin(app: Application, target: ComponentName) {
    current?.close()
    current = Arrival(app, target).also { it.watch() }
  }

  fun ready() {
    main.post {
      val active = current ?: return@post
      // Give the workspace or the manual destination picker a frame to mount.
      main.postDelayed({ active.dismiss() }, 125)
    }
  }

  private class Arrival(
    val app: Application,
    val target: ComponentName,
  ) : Application.ActivityLifecycleCallbacks {
    private var sheet: LinearLayout? = null
    private val timeout = Runnable { dismiss() }

    fun watch() {
      app.registerActivityLifecycleCallbacks(this)
      main.postDelayed(timeout, 5100)
    }

    override fun onActivityStarted(activity: Activity) {
      if (activity.componentName != target || sheet != null || current !== this) return
      val ui = SheetViews(activity)
      val panel = with(ui) {
        column().apply {
          gravity = Gravity.CENTER
          setBackgroundColor(bg)
          isClickable = true
          val badge = icon(VoiceIcon("computer", px(30), blue)).apply {
            background = fill(soft, Corners.DIALOG)
            setPadding(px(15), px(15), px(15), px(15))
          }
          put(badge, 60, 60)
          put(label(t("正在打开电脑工作区…","Opening your workspace…"), 15, ink, true), w = -2, top = 15)
          if (ValueAnimator.areAnimatorsEnabled()) {
            badge.scaleX = .86f
            badge.scaleY = .86f
            badge.animate().scaleX(1f).scaleY(1f).setDuration(270).start()
          }
        }
      }
      sheet = panel
      activity.window.addContentView(panel, ViewGroup.LayoutParams(-1, -1))
    }

    fun dismiss() {
      val panel = sheet
      if (panel == null || !panel.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) close()
      else panel.animate().alpha(0f).setDuration(155).withEndAction { close() }.start()
    }

    fun close() {
      if (current !== this) return
      current = null
      main.removeCallbacks(timeout)
      app.unregisterActivityLifecycleCallbacks(this)
      sheet?.let {
        it.animate().cancel()
        (it.parent as? ViewGroup)?.removeView(it)
      }
      sheet = null
    }

    override fun onActivityStopped(activity: Activity) {
      if (sheet?.context === activity) close()
    }
    override fun onActivityDestroyed(activity: Activity) = onActivityStopped(activity)
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
  }
}
