package app.kivio.agent

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One preview per pointer pair. Only a release with the original PTY and
 * font may resize the host. Distances are in dp, sizes are effective cells. */
internal class GridPinch(
  private val span: Float, private val font: Int, private val epoch: Int
) {
  var scale = 1f
    private set
  val size get() = (font * scale).roundToInt()
  private var engaged = false

  fun move(distance: Float): Boolean {
    if (font !in 10..24 || epoch <= 0 || !span.isFinite() || span < 12f ||
        !distance.isFinite() || distance <= 0f) return false
    if (!engaged && abs(distance - span) < max(5f, span * .04f)) return false
    engaged = true
    val next = (distance / span).coerceIn(10f / font, 24f / font)
    if (scale == next) return false
    scale = next
    return true
  }

  fun finish(currentEpoch: Int, currentFont: Int): Int? {
    if (!engaged) return null
    engaged = false
    val commit = size.takeIf { currentEpoch == epoch && currentFont == font && it != font }
    if (commit != null) scale = commit.toFloat() / font
    return commit
  }
}
