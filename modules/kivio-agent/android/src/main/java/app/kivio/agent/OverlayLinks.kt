package app.kivio.agent

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spannable
import android.text.style.ReplacementSpan
import android.text.SpannableString
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.method.ScrollingMovementMethod
import android.text.style.ClickableSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView

/** A link inside the answer may also be where a swipe or a long press starts.
 * Let the text scroll normally and activate only a tap on that same span. */
internal class OverlayLinks : LinkMovementMethod() {
  private var target: ClickableSpan? = null
  private var startX = 0f
  private var startY = 0f

  fun cancelTap() { target = null }

  private fun hit(view: TextView, text: Spannable, e: MotionEvent): ClickableSpan? {
    val layout = view.layout ?: return null
    val x = e.x - view.totalPaddingLeft + view.scrollX
    val y = e.y - view.totalPaddingTop + view.scrollY
    if (y < 0 || y >= layout.height) return null
    val line = layout.getLineForVertical(y.toInt())
    if (x < layout.getLineLeft(line) || x >= layout.getLineRight(line)) return null
    val pos = layout.getOffsetForHorizontal(line, x)
    return text.getSpans(pos, pos, ClickableSpan::class.java).firstOrNull()
  }

  override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
    val handled = ScrollingMovementMethod.getInstance().onTouchEvent(widget, buffer, event)
    val slop = ViewConfiguration.get(widget.context).scaledTouchSlop
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        startX = event.x
        startY = event.y
        target = hit(widget, buffer, event)
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_MOVE -> {
        if (kotlin.math.abs(event.x - startX) > slop || kotlin.math.abs(event.y - startY) > slop) {
          cancelTap()
          widget.cancelLongPress()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
          val tap = target
          cancelTap()
          if (tap != null && hit(widget, buffer, event) === tap) {
            tap.onClick(widget)
            return true
          }
        }
      }
      else -> cancelTap()
    }
    return handled
  }

  // Treat the site name and the open icon as a single typographic unit.
  // A nonbreaking space alone still allows a break between CJK characters.
  private class SourceLabel(private val tint: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int,
                         fm: Paint.FontMetricsInt?): Int {
      if (fm != null) paint.getFontMetricsInt(fm)
      return kotlin.math.ceil(paint.measureText(text, start, end) + paint.textSize * .6f).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
                      top: Int, y: Int, bottom: Int, paint: Paint) {
      val old = paint.color
      val size = paint.textSize
      val width = getSize(paint, text, start, end, null)
      val mid = y + (paint.ascent() + paint.descent()) / 2f
      paint.color = (tint and 0x00FFFFFF) or 0x17000000
      canvas.drawRoundRect(x, mid - .6f * size, x + width, mid + .6f * size,
        .35f * size, .35f * size, paint)
      paint.color = tint
      canvas.drawText(text, start, end, x + .3f * size, y.toFloat(), paint)
      paint.color = old
    }
  }

  fun render(value: OverlayReply.Content, tint: Int, open: (String) -> Unit): CharSequence {
    cancelTap()
    if (value.links.isEmpty()) return value.text
    return SpannableString(value.text).apply {
      for (link in value.links) {
        setSpan(SourceLabel(tint), link.start, link.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(object : ClickableSpan() {
          override fun onClick(widget: View) = open(link.url)
          override fun updateDrawState(ds: TextPaint) {
            ds.color = tint
            ds.isUnderlineText = false
          }
        }, link.start, link.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    }
  }
}
