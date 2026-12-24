package app.kivio.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * One vector mark for the conversation, assistant and preview. Nothing from
 * the app surface is read by this view. Only the launch sequence loops, a
 * verified step gets one short impulse, and an idle/live mark costs no frames.
 */
internal class DisplayMotion(private val view: View) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
  private var pigment = Color.rgb(45, 97, 209)
  private var gradient: LinearGradient? = null
  private var paused = false
  private var phase = DisplayPhase.CREATING
  private var step = -1
  private var start = 0L
  private var accentAt = 0L
  var reduced = false
    set(value) { if (field != value) { field = value; view.invalidate() } }

  fun color(value: Int) {
    if (pigment == value) return
    pigment = value
    gradient = null
    view.invalidate()
  }

  fun state(next: DisplayPhase, hold: Boolean, completed: Int) {
    if (phase == next && hold == paused && step == completed) return
    if (next == DisplayPhase.CREATING && phase != next) start = 0L
    if (!hold && next == DisplayPhase.LIVE && (step >= 0 || phase == DisplayPhase.OPENING))
      accentAt = SystemClock.uptimeMillis()
    phase = next
    paused = hold
    step = completed
    view.invalidate()
  }

  private fun shade(weight: Float, target: Int): Int {
    fun channel(value: Int) = (value + (target - value) * weight).toInt().coerceIn(0, 255)
    return Color.rgb(channel(Color.red(pigment)), channel(Color.green(pigment)), channel(Color.blue(pigment)))
  }

  private fun fill(color: Int, alpha: Int = 255) {
    paint.shader = null
    paint.style = Paint.Style.FILL
    paint.color = color
    paint.alpha = alpha.coerceIn(0, 255)
  }

  private fun stroke(color: Int, thickness: Float, alpha: Int = 255) {
    fill(color, alpha)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = thickness
  }

  fun paint(c: Canvas) {
    if (view.width < 1 || view.height < 1) return
    val now = SystemClock.uptimeMillis()
    if (start == 0L) start = now
    val motion = !reduced && !paused && ValueAnimator.areAnimatorsEnabled()
    val waiting = phase != DisplayPhase.LIVE && phase != DisplayPhase.DONE
    val age = now - start
    val u = if (motion) (age / 590f).coerceIn(0f, 1f) else 1f
    val t = 1f - u
    val spread = 1f + 2.15f * -t * t * t + 1.15f * t * t
    val arc = if (motion && waiting) ((age % 1820L) * (Math.PI * 2.0 / 1820)) else 0.0
    val drift = sin(arc).toFloat()
    val event = if (motion && !waiting && accentAt > 0L) ((now - accentAt) / 455f).coerceIn(0f,1f) else 1f
    val response = sin(Math.PI * event).toFloat() * (1f - event)

    val unit = min(view.width, view.height) / 52f
    val base = c.save()
    c.translate(view.width / 2f, view.height / 2f)
    c.scale(unit, unit)
    val back = c.save()
    c.translate(-6.6f * spread, -3.2f * spread + drift * .5f)
    c.rotate(-12f * spread)
    fill(pigment, (44 * spread).toInt())
    c.drawRoundRect(-12f, -17.4f, 12f, 17.4f, 6.3f, 6.3f, paint)
    stroke(pigment, 1.55f, (121 * spread).toInt())
    c.drawRoundRect(-12f, -17.4f, 12f, 17.4f, 6.3f, 6.3f, paint)
    c.restoreToCount(back)

    c.translate(5.6f * spread, 2.3f * spread - 1.18f * drift - 1.9f * response)
    c.rotate(4.2f * (1f - spread) + drift * 1.25f)
    val size = .80f + .20f * spread + .07f * response
    c.scale(size, size)
    if (event < 1f) {
      val r = event * 4.8f
      stroke(pigment, 1.35f, (115 * (1f - event)).toInt())
      c.drawRoundRect(-14f-r,-19f-r,14f+r,19f+r,7f+r,7f+r,paint)
    }
    fill(pigment, 25)
    c.drawRoundRect(-13.5f,-16.4f,13.5f,20.4f,7.3f,7.3f,paint)
    if (gradient == null) gradient = LinearGradient(-13f, -19f, 12f, 19f,
      intArrayOf(shade(.30f,255), pigment, shade(.14f,0)), null, Shader.TileMode.CLAMP)
    fill(pigment)
    paint.shader = gradient
    c.drawRoundRect(-13.1f,-18.6f,13.1f,18.6f,7f,7f,paint)
    stroke(Color.WHITE,.85f,90)
    c.drawRoundRect(-12.5f,-18f,12.5f,18f,6.5f,6.5f,paint)
    val y = -2f + drift * .8f
    if (paused) {
      stroke(Color.WHITE, 2.8f)
      c.drawLine(-3.1f,-5.5f,-3.1f,2.4f,paint)
      c.drawLine(3.1f,-5.5f,3.1f,2.4f,paint)
    } else if (phase == DisplayPhase.DONE) {
      stroke(Color.WHITE, 2.6f)
      c.drawLine(-5.5f,-1.5f,-1.6f,2.3f,paint)
      c.drawLine(-1.6f,2.3f,6f,-5.6f,paint)
    } else {
      fill(Color.WHITE)
      val eye = 3.2f - response * 1.1f
      val x = drift * 1.35f
      c.rotate(-7f,0f,y)
      c.drawOval(x-6f,y-eye,x-2.3f,y+eye,paint)
      c.drawOval(x+2.3f,y-eye,x+6f,y+eye,paint)
      c.rotate(7f,0f,y)
    }
    stroke(Color.WHITE,1.55f,161)
    c.drawLine(-4.1f,14.1f,4.1f,14.1f,paint)
    if (motion && waiting) {
      val scan = (.5f - .5f * cos(arc).toFloat())
      val shine = -11.5f + 22f * scan
      stroke(Color.WHITE, 1.1f, (50f * (1f - drift * drift)).toInt())
      c.drawLine(-9f,shine,9f,shine,paint)
    }
    c.restoreToCount(base)
    if (motion && (u < 1f || waiting || event < 1f) && view.isAttachedToWindow && view.isShown &&
      view.windowVisibility == View.VISIBLE) {
      if (u < 1f || event < 1f) view.postInvalidateOnAnimation() else view.postInvalidateDelayed(32L)
    }
  }
}

internal class DisplayMark(context: Context) : View(context) {
  val motion = DisplayMotion(this)
  init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
  override fun onDraw(canvas: Canvas) = motion.paint(canvas)
}

class PhoneStageView(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
  private val motion = DisplayMotion(this)
  init {
    setWillNotDraw(false)
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
  }
  fun palette(color: Int) = motion.color(color)
  fun simplify(value: Boolean) { motion.reduced = value }
  fun stage(payload: String) {
    val fields = payload.split('|', limit = 3)
    motion.state(DisplayPhase.from(fields.first()), fields.getOrNull(1) == "1", fields.getOrNull(2)?.toIntOrNull() ?: 0)
  }
  override fun onDraw(canvas: Canvas) = motion.paint(canvas)
}
