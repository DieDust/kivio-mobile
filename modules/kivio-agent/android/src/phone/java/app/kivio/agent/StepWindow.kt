package app.kivio.agent

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

/** An independent reading position within the expanded task header. Keep
 * touching and inspecting history independent of a live stream of receipts. */
internal class StepWindow(
  ui: SheetViews,
  private val limit: Int,
  private val place: Position,
) : ScrollView(ui.context) {
  class Position {
    var prior = 0
    var reading = false
    var logOpen = false
    fun follow() {
      prior = 0
      reading = false
    }
  }

  private var down = 0f
  private val slop = ViewConfiguration.get(context).scaledTouchSlop
  private var pending: View? = null
  private var animateNext = false
  private var restore = true
  private var touching = false

  init {
    isVerticalScrollBarEnabled = true
    kivioBar(ui)
    isVerticalFadingEdgeEnabled = true
    setFadingEdgeLength(ui.px(7))
    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    isFillViewport = false
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val max = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) limit
      else minOf(limit, MeasureSpec.getSize(heightMeasureSpec))
    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
  }

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        down = event.y
        touching = true
        if (canScrollVertically(1) || canScrollVertically(-1))
          parent?.requestDisallowInterceptTouchEvent(true)
      }
      MotionEvent.ACTION_MOVE -> {
        if (abs(event.y - down) > slop && (canScrollVertically(1) || canScrollVertically(-1))) pin()
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        touching = false
        if (pending != null) requestLayout()
      }
    }
    return super.dispatchTouchEvent(event)
  }

  override fun onGenericMotionEvent(event: MotionEvent): Boolean {
    if (event.actionMasked == MotionEvent.ACTION_SCROLL) pin()
    return super.onGenericMotionEvent(event)
  }

  fun pin() {
    pending = null
    place.reading = true
    place.prior = scrollY
  }

  override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
    super.onScrollChanged(x, y, oldX, oldY)
    if (place.reading && !restore) place.prior = y
  }

  fun focusStep(view: View?, animate: Boolean) {
    if (place.reading || view == null) return
    pending = view
    animateNext = animate && ValueAnimator.areAnimatorsEnabled()
    requestLayout()
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    super.onLayout(changed, l, t, r, b)
    if (childCount == 0 || height < 1) return
    if (restore) {
      restore = false
      if (place.reading) scrollTo(0, place.prior)
    }
    if (touching || place.reading) return
    val row = pending ?: return
    if (row.parent == null) return
    // Wait for the expanded height before deciding how much context fits.
    if (height < minOf(getChildAt(0).height, limit)) return
    pending = null
    val line = android.graphics.Rect()
    row.getDrawingRect(line)
    offsetDescendantRectToMyCoords(row, line)
    val desired = StepLocation.offset(scrollY, height, line.top, line.bottom,
      getChildAt(0).height, verticalFadingEdgeLength)
    if (desired == scrollY) return
    if (animateNext) smoothScrollTo(0, desired) else scrollTo(0, desired)
  }
}
