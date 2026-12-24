package app.kivio.agent

/** Pure timing for a speech indicator. A connected mic, a single pop or
 * silence never advertises speech. No PCM or recognized words are retained. */
internal class SpeechPulse {
  private var above: Long? = null
  var until = 0L
    private set
  var energy = 0f
    private set

  fun sample(rms: Float, now: Long, recognized: Boolean = false): Boolean {
    val level = if (rms.isFinite()) rms.coerceIn(0f, 10f) else 0f
    val live = now < until
    val hit = level >= if (live) 1.6f else 2.6f
    val prior = above
    above = if (hit) now else null
    if (recognized || (hit && (live || (prior != null && now - prior in 1L..230L)))) {
      until = now + 380L
    }
    val value = if (recognized) maxOf(.41f, energy) else level / 10f
    energy += (value - energy) * (if (value > energy) .68f else .36f)
    return now < until
  }

  fun reset() {
    above = null
    until = 0L
    energy = 0f
  }
}
