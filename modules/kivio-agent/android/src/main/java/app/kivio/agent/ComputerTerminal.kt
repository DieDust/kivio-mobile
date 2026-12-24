package app.kivio.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.util.Base64
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.kotlin.views.ExpoView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object NativeGrid {
  init { System.loadLibrary("kivio_phone") }
  external fun draw(id: Long, rows: Int, cols: Int, visible: Int, height: Int, offset: Int, reset: Boolean, bytes: ByteArray): String?
  external fun release(id: Long)
}

/** No HTML and no terminal-side network connection. The desktop's authorized
 * PTY is owned by the existing transport, including reconnection and epochs.
 * Only the visible grid crosses JNI. A single worker preserves PTY byte order.
 */
class ComputerTerminal(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
  private val onTerminal by EventDispatcher()
  private val identity = serial.incrementAndGet()
  private val dp = resources.displayMetrics.density
  private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    typeface = Typeface.MONOSPACE
    isLinearText = true
  }
  private val background = Paint()
  private val margin = 9f*dp
  private var widthCell = 1f
  private var heightCell = 1f
  private var baseline = 1f
  private var columns = 0
  private var visibleColumns = 0
  private var visibleRows = 0
  private var lines = 0
  private var deferred = false
  private var ready = false
  private var result: GridSnapshot? = null
  private var selected: GridSnapshot? = null
  private var startLine = 0
  private var endLine = 0
  private var selecting = false
  private var scroll = 0f
  private var epoch = 0
  private var composition = ""
  private var version = 0
  private var parseFailed = false
  @Volatile private var released = false

  var font = 13
    set(value) {
      val next = value.coerceIn(10,24)
      if (field != next) { cancelZoom(); field = next; layoutGrid() }
    }
  var windows = false
    set(value) {
      if (field != value) { field = value; layoutGrid() }
    }

  init {
    setWillNotDraw(false)
    setBackgroundColor(SURFACE)
    isFocusable = true
    isFocusableInTouchMode = true
    isClickable = true
    isLongClickable = true
    importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    contentDescription = "Terminal"
  }

  private fun emit(vararg pairs: Pair<String, Any>) {
    if (!released) onTerminal(mapOf(*pairs))
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    post { if (!released) layoutGrid() }
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w,h,oldw,oldh)
    cancelZoom()
    removeCallbacks(resize)
    if (!ready) post(resize) else postDelayed(resize, 60)
  }

  private val resize = Runnable { layoutGrid() }
  private fun layoutGrid() {
    if (width < dp*40 || height < dp*32 || !isAttachedToWindow || released) return
    brush.textSize = dp*font
    brush.textScaleX = 1f
    brush.isFakeBoldText = false
    brush.textSkewX = 0f
    widthCell = GridMetrics.cell(width - margin*2, brush.measureText("0").coerceAtLeast(1f), font, windows)
    val fm = brush.fontMetrics
    heightCell = max(brush.textSize*1.33f, fm.descent - fm.ascent + dp)
    baseline = (heightCell - fm.ascent - fm.descent) / 2
    val next = ((width - margin*2)/widthCell).toInt().coerceIn(10,240)
    val wantedRows = ((height - margin*1.6f)/heightCell).toInt().coerceIn(3,125)
    // ConPTY and the line editor can disagree about the caret after a
    // wrapped prompt changes width in either direction. Keep the original
    // logical grid while it wraps. Rust adapts the visible rows locally.
    // Resizing the ConPTY buffer for IME insets can replace a contiguous
    // range in its history with the redrawn viewport. Leave the logical
    // height intact for normal shells. Full-screen applications own a grid.
    val fixed = windows && ready && epoch != 0 && result?.alternate != true
    deferred = fixed && columns != next && result?.wrapped != false
    val cols = if (deferred) columns else next
    val rows = if (fixed) lines else wantedRows
    val resizeHost = !ready || cols != columns || rows != lines
    if (resizeHost || next != visibleColumns || wantedRows != visibleRows) {
      selected = null
      columns = cols
      visibleColumns = next
      visibleRows = wantedRows
      lines = rows
      ready = true
      enqueue()
      if (resizeHost) emit("ready" to true, "cols" to cols, "rows" to rows)
    }
    invalidate()
  }

  fun release() {
    if (released) return
    released = true
    cancelZoom()
    version++
    epoch = 0
    composition = ""
    selected = null
    result = null
    removeCallbacks(resize)
    removeCallbacks(scrollUpdate)
    worker.execute { runCatching { NativeGrid.release(identity) } }
  }

  fun arm(next: Int) {
    if (epoch == next || released) return
    epoch = next
    cancelZoom()
    composition = ""
    // Invalidate any outstanding IME connection from the previous PTY.
    if (isFocused) context.getSystemService(InputMethodManager::class.java).restartInput(this)
    invalidate()
  }

  fun output(payload: String, reset: Boolean, cursor: Double) {
    if (!cursor.isFinite() || cursor < 0) return
    enqueue(payload=payload, reset=reset, cursor=cursor)
  }

  private fun enqueue(payload: String = "", reset: Boolean = false, cursor: Double? = null, offset: Int = -1) {
    if (released || parseFailed || !ready) return
    if (reset) {
      cancelZoom()
      version++
      selected = null
      result = null
      scroll = 0f
      deferred = false
      removeCallbacks(scrollUpdate)
    }
    val generation = version
    val cols = columns
    val visible = visibleColumns
    val height = visibleRows
    val rows = lines
    worker.execute {
      if (released) return@execute
      val next = runCatching {
        require(payload.length <= 6*1024*1024)
        val bytes = if (payload.isEmpty()) EMPTY else Base64.decode(payload, Base64.NO_WRAP)
        GridSnapshot(checkNotNull(NativeGrid.draw(identity, rows, cols, visible, height, offset, reset, bytes)))
      }.getOrNull()
      post {
        if (released || version != generation || parseFailed) return@post
        if (next == null) {
          parseFailed = true
          arm(0)
          emit("failed" to true)
          return@post
        }
        val wasTail = result?.offset == 0
        val modeChanged = windows && (result?.alternate == true) != next.alternate
        result = next
        if (wasTail != (next.offset == 0)) emit("tail" to (next.offset == 0))
        if (cursor != null) emit("cursor" to cursor)
        if (modeChanged || (deferred && cursor != null && !next.wrapped)) {
          removeCallbacks(resize)
          postDelayed(resize, if (modeChanged) 35L else 550L)
        }
        if (selected == null) invalidate()
      }
    }
  }

  fun command(name: String, value: String, ticket: Int) {
    if (released) return
    when (name) {
      "reset" -> enqueue(reset=true)
      "latest" -> bottom()
      "copy", "screen" -> {
        val chosen = selected.takeIf { name == "copy" }
        val value = chosen?.copy(startLine, endLine) ?: result?.copy().orEmpty()
        emit("copy" to value, "screen" to (chosen == null), "epoch" to epoch)
        selected = null
        invalidate()
      }
      "paste" -> if (ticket == epoch && epoch > 0)
        GridInput.paste(value, result?.bracketed == true)?.let(::input)
    }
  }

  private fun bottom() {
    selected = null
    scroll = 0f
    removeCallbacks(scrollUpdate)
    if (result?.offset != 0) enqueue(offset=0) else invalidate()
  }

  private fun input(value: String) {
    if (epoch <= 0 || released || value.isEmpty() || !hasWindowFocus()) return
    if (selected != null || (result?.offset ?: 0) > 0) bottom()
    emit("input" to value, "epoch" to epoch)
  }

  // One delivery path per input event. The IME may repeatedly replace its
  // composition (especially for Pinyin). Emit committed text only, never
  // mirror both a DOM key event and a text-change event.
  override fun onCheckIsTextEditor() = true
  override fun onCreateInputConnection(out: EditorInfo): InputConnection {
    out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
      InputType.TYPE_TEXT_FLAG_MULTI_LINE
    out.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
      EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
    out.initialSelStart = 0
    out.initialSelEnd = 0
    val active = epoch
    return object : BaseInputConnection(this, false) {
      fun valid() = active > 0 && active == epoch && isFocused && hasWindowFocus() && !released
      override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (!valid()) return false
        composition = text?.toString().orEmpty().take(256)
        invalidate()
        return true
      }
      override fun finishComposingText(): Boolean {
        composition = ""
        invalidate()
        return true
      }
      override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (!valid()) return false
        composition = ""
        invalidate()
        val value = text?.toString().orEmpty()
        when {
          value == "\n" || value == "\r" -> input("\r")
          GridInput.needsReview(value) -> emit("review" to value.take(16385), "epoch" to active)
          else -> input(value)
        }
        return true
      }
      override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (!valid()) return false
        if (composition.isNotEmpty()) {
          composition = composition.dropLast(beforeLength.coerceAtLeast(0))
          invalidate()
        } else input("\u007f".repeat(beforeLength.coerceIn(0,64))+"\u001b[3~".repeat(afterLength.coerceIn(0,64)))
        return true
      }
      override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
        deleteSurroundingText(beforeLength, afterLength)
      override fun performEditorAction(actionCode: Int): Boolean {
        if (!valid()) return false
        input("\r")
        return true
      }
      override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (!valid()) return false
        if (event.action == KeyEvent.ACTION_DOWN) return key(event.keyCode,event)
        return event.action == KeyEvent.ACTION_UP
      }
    }
  }

  private fun key(code: Int, event: KeyEvent): Boolean {
    if (epoch <= 0 || released) return false
    if (event.isCtrlPressed && event.isShiftPressed && code == KeyEvent.KEYCODE_V) {
      emit("paste" to true, "epoch" to epoch)
      return true
    }
    if (event.isCtrlPressed && event.isShiftPressed && code == KeyEvent.KEYCODE_C) {
      command("copy","",epoch)
      return true
    }
    val prefix = if (result?.application == true) "\u001bO" else "\u001b["
    val value = when (code) {
      KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
      KeyEvent.KEYCODE_DEL -> "\u007f"
      KeyEvent.KEYCODE_FORWARD_DEL -> "\u001b[3~"
      KeyEvent.KEYCODE_ESCAPE -> "\u001b"
      KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) "\u001b[Z" else "\t"
      KeyEvent.KEYCODE_DPAD_UP -> prefix+"A"
      KeyEvent.KEYCODE_DPAD_DOWN -> prefix+"B"
      KeyEvent.KEYCODE_DPAD_RIGHT -> prefix+"C"
      KeyEvent.KEYCODE_DPAD_LEFT -> prefix+"D"
      KeyEvent.KEYCODE_MOVE_HOME -> prefix+"H"
      KeyEvent.KEYCODE_MOVE_END -> prefix+"F"
      KeyEvent.KEYCODE_PAGE_UP -> "\u001b[5~"
      KeyEvent.KEYCODE_PAGE_DOWN -> "\u001b[6~"
      KeyEvent.KEYCODE_INSERT -> "\u001b[2~"
      in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> FUNCTION_KEYS[code-KeyEvent.KEYCODE_F1]
      else -> {
        if (event.isMetaPressed || KeyEvent.isModifierKey(code)) return false
        val state = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
        GridInput.key(event.getUnicodeChar(state),event.isCtrlPressed,event.isAltPressed) ?: return false
      }
    }
    input(value)
    return true
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent) = key(keyCode,event) || super.onKeyDown(keyCode,event)
  override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
    if (epoch > 0 && (event.isPrintingKey || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DEL))
      return true
    return super.onKeyUp(keyCode,event)
  }

  private val scrollUpdate = Runnable { enqueue(offset = scroll.roundToInt()) }
  private val gestures = GestureDetector(context,object:GestureDetector.SimpleOnGestureListener() {
    override fun onDown(e: MotionEvent): Boolean {
      selecting = false
      scroll = (result?.offset ?: 0).toFloat()
      return true
    }
    override fun onSingleTapUp(e: MotionEvent): Boolean = performClick()
    override fun onLongPress(e: MotionEvent) {
      val frame = result ?: return
      selecting = true
      selected = frame
      startLine = ((e.y-margin*.8f)/heightCell).toInt().coerceIn(0,frame.rows-1)
      endLine = startLine
      performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
      invalidate()
    }
    override fun onScroll(first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float): Boolean {
      val frame = result ?: return false
      if (frame.alternate || selecting) return false
      selected = null
      scroll = (scroll - dy / heightCell).coerceIn(0f, frame.total.toFloat())
      removeCallbacks(scrollUpdate)
      postOnAnimation(scrollUpdate)
      return true
    }
  })
  override fun performClick(): Boolean {
    super.performClick()
    if (selected != null) { selected=null; invalidate(); return true }
    if (epoch <= 0) return true
    requestFocus()
    post { if (isFocused && epoch > 0) context.getSystemService(InputMethodManager::class.java)
      .showSoftInput(this,0) }
    return true
  }
  private var paired = false
  private var pinch: GridPinch? = null
  private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.DEFAULT_BOLD
    textSize = 13f * dp
    textAlign = Paint.Align.CENTER
  }
  private val clearPreview = Runnable { cancelZoom(smooth = true) }
  private var rebound: ValueAnimator? = null

  private fun cancelZoom(smooth: Boolean = false) {
    removeCallbacks(clearPreview)
    val gesture = pinch
    if (smooth && gesture != null && gesture.scale != 1f && isAttachedToWindow &&
        !released && ValueAnimator.areAnimatorsEnabled()) {
      if (rebound != null) return
      val anim = ValueAnimator.ofFloat(1f, 0f)
      anim.duration = 140
      anim.interpolator = android.view.animation.DecelerateInterpolator(1.5f)
      anim.addUpdateListener {
        if (it.animatedFraction >= 1f) {
          rebound = null
          pinch = null
        }
        invalidate()
      }
      rebound = anim
      anim.start()
      return
    }
    rebound?.cancel()
    rebound = null
    if (pinch != null) {
      pinch = null
      invalidate()
    }
  }

  private fun MotionEvent.span() = kotlin.math.hypot(getX(0) - getX(1), getY(0) - getY(1)) / dp

  // Cancel the regular detector before its long-press timer can fire. Keep
  // consuming the last finger, so lifting it cannot focus the IME or copy.
  private fun zoom(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        paired = false
        cancelZoom()
        parent?.requestDisallowInterceptTouchEvent(true)
      }
      MotionEvent.ACTION_POINTER_DOWN -> {
        if (paired || event.pointerCount != 2) {
          cancelZoom(smooth = true)
          return true
        }
        paired = true
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        gestures.onTouchEvent(cancel)
        cancel.recycle()
        removeCallbacks(scrollUpdate)
        selecting = false
        selected = null
        if (epoch > 0 && result != null && !released && hasWindowFocus()) {
          pinch = GridPinch(event.span(), font, epoch)
        }
        invalidate()
      }
      MotionEvent.ACTION_MOVE -> if (paired && event.pointerCount == 2) {
        if (rebound == null && pinch?.move(event.span()) == true) postInvalidateOnAnimation()
      }
      MotionEvent.ACTION_POINTER_UP -> if (paired && event.pointerCount == 2) {
        if (rebound != null) return true
        pinch?.move(event.span())
        val next = pinch?.finish(epoch, font)
        if (next != null && !released && hasWindowFocus()) {
          // Retain the local preview until the prop reaches this view. No
          // resize or input traffic while fingers are still moving.
          postDelayed(clearPreview, 275)
          emit("zoom" to next, "fromFont" to font, "epoch" to epoch)
        } else cancelZoom(smooth = true)
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (paired) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancelZoom(smooth = true)
        parent?.requestDisallowInterceptTouchEvent(false)
        paired = false
        return true
      }
    }
    return paired
  }

  private fun drawZoom(canvas: Canvas, gesture: GridPinch) {
    val cx = width / 2f
    val cy = min(height / 2f, 26f * dp)
    label.color = 0xf439414e.toInt()
    canvas.drawRoundRect(cx - 34f*dp, cy - 15f*dp, cx + 34f*dp, cy + 15f*dp, 15f*dp, 15f*dp, label)
    label.color = Color.WHITE
    canvas.drawText("Aa  ${gesture.size}", cx, cy - (label.ascent() + label.descent()) / 2f, label)
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (zoom(event)) return true
    if (selecting && event.actionMasked == MotionEvent.ACTION_MOVE) {
      endLine = ((event.y-margin*.8f)/heightCell).toInt().coerceIn(0,lines-1)
      invalidate()
    }
    gestures.onTouchEvent(event)
    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
      parent?.requestDisallowInterceptTouchEvent(false)
      if (selecting && event.actionMasked == MotionEvent.ACTION_UP) command("copy","",epoch)
      selecting = false
    }
    return true
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val frame = selected ?: result ?: return
    val preview = pinch?.takeIf { it.scale != 1f }
    canvas.save()
    canvas.translate(margin,margin*.8f)
    // A PTY reflows from cell (0, 0), not from the gesture midpoint. Keep
    // this cell pinned throughout the drag, including over empty rows.
    if (preview != null) {
      val amount = rebound?.animatedValue as? Float ?: 1f
      val scale = 1f + (preview.scale - 1f) * amount
      canvas.scale(scale, scale)
    }
    canvas.clipRect(0f,0f,frame.cols*widthCell,frame.rows*heightCell)
    for (y in frame.lines.indices) {
      val top = y*heightCell
      val highlight = selected != null && y in min(startLine,endLine)..max(startLine,endLine)
      if (highlight) {
        background.color = 0xff314c72.toInt()
        canvas.drawRect(0f,top,width.toFloat(),top+heightCell,background)
      }
      for (span in frame.lines[y]) {
        val left = span.left*widthCell
        val right = span.right*widthCell
        val inverse = span.flags and 16 != 0
        val fg = color(span.foreground,INK)
        val bg = color(span.background,SURFACE)
        if (!highlight && (span.background != -1 || inverse)) {
          background.color = if (inverse) fg else bg
          canvas.drawRect(left,top,right,top+heightCell,background)
        }
        brush.color = if (inverse) bg else fg
        if (span.flags and 2 != 0) brush.alpha = 175
        brush.isFakeBoldText = span.flags and 1 != 0
        brush.isUnderlineText = span.flags and 8 != 0
        brush.textSkewX = if (span.flags and 4 != 0) -.17f else 0f
        brush.textScaleX = 1f
        // The fallback CJK face is not monospaced. Preserve the cell boundary
        // at the end of a run rather than letting the next color overlap it.
        val natural = brush.measureText(span.text)
        if (natural > 0 && abs(natural-(right-left)) > 1f)
          brush.textScaleX = ((right-left)/natural).coerceIn(.35f,1.4f)
        canvas.drawText(span.text,left,top+baseline,brush)
      }
    }
    if (frame.cursor && selected == null && epoch != 0) {
      val x = frame.x*widthCell
      val y = frame.y*heightCell
      background.color = if (isFocused) 0xb384b2ff.toInt() else 0x9984b2ff.toInt()
      val w = if (isFocused) max(dp*1.8f,widthCell*.2f) else widthCell
      canvas.drawRect(x,y,x+w,y+heightCell,background)
      if (composition.isNotEmpty()) {
        brush.textScaleX = 1f
        brush.textSkewX = 0f
        brush.isFakeBoldText = false
        brush.isUnderlineText = true
        brush.color = INK
        val end = brush.measureText(composition)+dp*2
        val left = min(x,(frame.cols*widthCell-end).coerceAtLeast(0f))
        background.color = 0xff37445a.toInt()
        canvas.drawRect(left,y,left+end,y+heightCell,background)
        canvas.drawText(composition,left,y+baseline,brush)
      }
    }
    canvas.restore()
    if (preview != null && rebound == null) drawZoom(canvas, preview)
  }

  companion object {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r,"kivio-grid").apply { isDaemon=true } }
    private val serial = AtomicLong()
    private val EMPTY = ByteArray(0)
    private val FUNCTION_KEYS = arrayOf(
      "\u001bOP","\u001bOQ","\u001bOR","\u001bOS","\u001b[15~","\u001b[17~",
      "\u001b[18~","\u001b[19~","\u001b[20~","\u001b[21~","\u001b[23~","\u001b[24~"
    )
    private val SURFACE = 0xff151618.toInt()
    private val INK = 0xffeef0f2.toInt()
    private val colors = intArrayOf(
      0x17191d,0xf97583,0x71d6a3,0xf2cf77,0x80aeff,0xc4a0ff,0x66d5e9,0xe1e4ea,
      0x858c98,0xff9b9b,0x9aedc0,0xffe99b,0xa6c3ff,0xe0bdff,0x97e9f3,0xffffff
    )
    private fun color(n:Int, fallback:Int):Int = when (n) {
      -1 -> fallback
      in 0..15 -> colors[n] or Color.BLACK
      in 16..231 -> {
        val i = n-16
        fun v(x:Int) = if (x == 0) 0 else x*40+55
        Color.rgb(v(i/36),v(i/6%6),v(i%6))
      }
      in 232..255 -> (8+(n-232)*10).let { Color.rgb(it,it,it) }
      else -> (n and 0xffffff) or Color.BLACK
    }
  }
}
