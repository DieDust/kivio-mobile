package app.kivio.agent

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** A short envelope on top of admitted speech only. No timer or audio storage
 * is needed at rest. Units match the 64 × 64 Kivio face in botMotion. */
internal class VoiceMouth {
  private var frame = -1L
  private var level = 0f
  var open = 0f
    private set

  fun reset() {
    frame = -1L
    open = 0f
    level = 0f
  }

  /** True schedules another redraw. A disabled animation holds one quiet,
   * static mark until the mic falls silent. */
  fun advance(now: Long, voice: Boolean, volume: Float, animate: Boolean): Boolean {
    val dt = if (frame < 0) 16f else (now - frame).coerceAtLeast(0L).toFloat()
    frame = now
    val v = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 0f
    if (!animate) {
      open = if (voice) 1f else 0f
      level = if (voice) .52f else 0f
      return false
    }
    open = if (voice) min(1f, open + dt / 90f) else (open - dt / 140f).coerceAtLeast(0f)
    if (open == 0f) {
      reset()
      return false
    }
    val target = if (voice) v else 0f
    level += (target - level) * min(1f, dt / if (target > level) 48f else 88f)
    return true
  }

  /** Half height of each of the five round strokes. The largest stroke
   * fits below both eyes, including their resting tilt and blink. */
  fun height(i: Int, now: Long, animate: Boolean): Float {
    val peak = when (abs(i)) { 0 -> 5.35f; 1 -> 3.85f; else -> 1.25f }
    // Some recognizers publish text boundaries without RMS. Keep a distinct
    // silhouette for those short utterances, with the strongest motion inside.
    val phase = (now % 1000L) * (Math.PI * 2.0 / 1000.0)
    val motion = if (animate) {
      val amplitude = if (i == 0) .32f else .59f
      1f - amplitude * (.5f + .5f * sin(phase * 3 + i * 1.67).toFloat())
    } else 1f
    return open * (.28f + (.62f + .38f * level) * motion * peak)
  }
}
