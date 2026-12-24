package app.kivio.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import org.json.JSONArray
import kotlin.math.min

/** One segment per actual goal. No clock-based or inferred task progress.
 * Only the pixels of a changed segment animate, for a single short sweep. */
private class GoalTrack(private val view: View) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private var prior = IntArray(0)
  private var colors = IntArray(0)
  private var changedAt = 0L
  var reduced = false
    set(value) { field = value; if (value) { changedAt = 0; view.invalidate() } }

  fun show(next: IntArray) {
    if (colors.contentEquals(next)) return
    prior = colors
    colors = next
    changedAt = if (next.size == prior.size && view.isShown && view.isLaidOut &&
      !reduced && ValueAnimator.areAnimatorsEnabled()) SystemClock.uptimeMillis() else 0L
    view.invalidate()
  }

  fun draw(canvas: Canvas) {
    val n = colors.size
    if (n == 0 || view.width <= 0 || view.height <= 0) return
    val r = view.height * .5f
    val gap = min(view.resources.displayMetrics.density * 3f, view.width * .25f / n)
    val step = (view.width + gap) / n
    val t = if (changedAt == 0L || reduced) 1f
      else ((SystemClock.uptimeMillis() - changedAt) / 258f).coerceIn(0f,1f)
    val ease = 1f - (1f-t)*(1f-t)*(1f-t)
    for (i in colors.indices) {
      val left = i * step
      val right = left + step - gap
      var end = right
      if (t < 1f && prior[i] != colors[i]) {
        paint.color = prior[i]
        canvas.drawRoundRect(left, 0f, right, view.height.toFloat(), r, r, paint)
        end = left + (right-left)*ease
      }
      paint.color = colors[i]
      canvas.drawRoundRect(left, 0f, end, view.height.toFloat(), r, r, paint)
    }
    if (t < 1f && view.isShown && view.windowVisibility == View.VISIBLE) view.postInvalidateOnAnimation()
  }
}

internal class GoalRail(private val ui: SheetViews) : View(ui.context) {
  private val track = GoalTrack(this)
  init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
  fun show(goals: JSONArray?, held: Boolean) {
    val n = (goals?.length() ?: 0).takeIf {it in 1..24} ?: 0
    visibility = if (n == 0) GONE else VISIBLE
    track.show(IntArray(n) { i ->
      when (goals?.optJSONObject(i)?.optString("state")) {
        "done" -> ui.success
        "active" -> if (held) ui.warning else ui.blue
        else -> ui.line
      }
    })
  }
  override fun onDraw(canvas: Canvas) = track.draw(canvas)
}

class PhoneGoalRailView(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
  private val track = GoalTrack(this)
  init {
    setWillNotDraw(false)
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
  }
  fun simplify(value: Boolean) { track.reduced = value }
  fun colors(value: List<Int>) = track.show(if (value.size in 1..24) value.toIntArray() else IntArray(0))
  override fun onDraw(canvas: Canvas) = track.draw(canvas)
}
