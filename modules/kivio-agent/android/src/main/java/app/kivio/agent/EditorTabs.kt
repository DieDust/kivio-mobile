package app.kivio.agent

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Shared by the provider, dictation and read-aloud editors. Only the indicator
 * follows a finger. The forms stay mounted and the page changes on release. */
internal class EditorTabs(private val ui: SheetViews, left: String, right: String) : LinearLayout(ui.context) {
  var change: (Boolean) -> Unit = {}
  private val indicator = ui.fill(ui.bg, Corners.PILL, ui.line)
  private val ease = PathInterpolator(.2f, .8f, .24f, 1f)
  private val slop = ViewConfiguration.get(context).scaledTouchSlop
  private val scroll = intArrayOf(0, 0)
  private var active = -1
  private var generation = 0
  private var position = 0f
  private var settling: ValueAnimator? = null
  private var dragging = false
  private var startX = 0f
  private var startY = 0f
  private var pointer = -1
  private var offset = 0f

  private fun tab(title:String, index:Int) = ui.label(title,15,ui.ink,true).apply {
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = android.text.TextUtils.TruncateAt.END
    minHeight = ui.px(44)
    isFocusable = true
    setKivioClickListener { choose(index) }
  }
  private val first = tab(left, 0)
  val second = tab(right, 1)

  init {
    val pad=ui.px(4)
    setPadding(pad,pad,pad,pad)
    background=ui.fill(ui.soft,Corners.PILL)
    addView(first,LayoutParams(0,LayoutParams.WRAP_CONTENT,1f))
    addView(second,LayoutParams(0,LayoutParams.WRAP_CONTENT,1f))
    gravity = Gravity.CENTER_VERTICAL
  }

  override fun dispatchDraw(canvas:Canvas) {
    val x = first.left + ((second.left - first.left) * position).roundToInt()
    indicator.setBounds(x,paddingTop,x+first.width,height-paddingBottom)
    indicator.draw(canvas)
    super.dispatchDraw(canvas)
  }

  private fun choose(index:Int) {
    if (index != active) {
      performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
      change(index == 1)
    } else settle(active.toFloat())
  }

  private fun settle(target:Float) {
    settling?.cancel()
    if (!isLaidOut || position == target || !ValueAnimator.areAnimatorsEnabled()) {
      position = target
      invalidate()
      return
    }
    settling = ValueAnimator.ofFloat(position,target).apply {
      interpolator = ease
      duration = 116L + (abs(target-position)*110).toLong()
      addUpdateListener { position=it.animatedValue as Float; invalidate() }
      start()
    }
  }

  fun show(right:Boolean, viewport:ScrollView, config:View, models:View) {
    val index = if (right) 1 else 0
    if (active == index) { settle(index.toFloat()); return }
    val move = active >= 0 && isLaidOut && ValueAnimator.areAnimatorsEnabled()
    if (active >= 0) scroll[active] = viewport.scrollY
    active = index
    generation++
    settle(index.toFloat())
    for (button in listOf(first,second)) {
      button.isSelected = (button === second) == right
      button.setTextColor(if (button.isSelected) ui.ink else ui.faint)
    }
    val incoming = if (right) models else config
    val outgoing = if (right) config else models
    outgoing.clearFocus()
    outgoing.animate().cancel()
    outgoing.visibility = GONE
    incoming.visibility = VISIBLE
    incoming.animate().cancel()
    incoming.alpha = if (move) .64f else 1f
    incoming.translationX = if (move) ui.px(12) * (if (right) 1f else -1f) else 0f
    if (move) incoming.animate().alpha(1f).translationX(0f).setInterpolator(ease).setDuration(190).start()
    val token = generation
    // Wait for the incoming list's measured height before clamping its scroll.
    incoming.addOnLayoutChangeListener(object: OnLayoutChangeListener {
      override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,or:Int,ob:Int) {
        v.removeOnLayoutChangeListener(this)
        if (generation == token) viewport.scrollTo(0,scroll[index])
      }
    })
  }

  override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        pointer=event.getPointerId(0)
        startX=event.x
        startY=event.y
        offset=position
        dragging=false
      }
      MotionEvent.ACTION_MOVE -> {
        if (pointer < 0 || event.pointerCount != 1 || active < 0) return false
        val dx=abs(event.x-startX)
        val dy=abs(event.y-startY)
        if (dy > slop && dy > dx) pointer=-1
        if (dx > slop && dx > dy) {
          parent?.requestDisallowInterceptTouchEvent(true)
          settling?.cancel()
          dragging=true
          slide(event.x)
          return true
        }
      }
      MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> pointer=-1
    }
    return false
  }

  private fun slide(x:Float) {
    val span = (second.left-first.left).toFloat()
    if (span == 0f) return
    position = (offset + (x-startX)/span).coerceIn(0f,1f)
    invalidate()
  }

  override fun onTouchEvent(event:MotionEvent):Boolean {
    if (!dragging) return super.onTouchEvent(event)
    val index=event.findPointerIndex(pointer)
    if (index<0 || event.pointerCount>1 || event.actionMasked==MotionEvent.ACTION_CANCEL) {
      dragging=false
      settle(active.coerceAtLeast(0).toFloat())
    } else {
      slide(event.getX(index))
      if (event.actionMasked==MotionEvent.ACTION_UP) {
        dragging=false
        choose(if(position>=.5f)1 else 0)
      }
    }
    return true
  }

  override fun onDetachedFromWindow() {
    settling?.cancel()
    dragging=false
    position=active.coerceAtLeast(0).toFloat()
    super.onDetachedFromWindow()
  }
}
