package app.kivio.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import kotlin.math.roundToInt

/** Repeat a single density-sized dot, not a window-sized bitmap. Recording
 * hundreds of round points also puts pressure on software GPU backends. */
class PhonePaperView(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
  private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
  private val paper = Paint()
  private var step = 0

  init {
    setWillNotDraw(false)
    isFocusable = false
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
  }

  fun tint(argb: Int) {
    if (brush.color == argb) return
    brush.color = argb
    paper.shader = null
    invalidate()
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val spacing = (20 * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    if (step != spacing || paper.shader == null) {
      step = spacing
      val dot = Bitmap.createBitmap(step, step, Bitmap.Config.ARGB_8888)
      Canvas(dot).drawCircle(step * .5f, step * .5f, step * .041f, brush)
      paper.shader = BitmapShader(dot, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paper)
  }
}
