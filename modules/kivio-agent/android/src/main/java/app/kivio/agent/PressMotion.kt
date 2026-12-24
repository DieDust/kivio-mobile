package app.kivio.agent

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/** Keep the bounds, scroll cancellation and accessibility click on the actual view.
 * Only the drawn surface moves. No extra timers, click delays or vibration. */
internal fun View.setKivioClickListener(listener: View.OnClickListener) {
  setOnClickListener(listener)
  if (stateListAnimator != null || !ValueAnimator.areAnimatorsEnabled()) return
  fun install() {
    if (stateListAnimator != null || width == 0) return
    val amount = (4.2f * resources.displayMetrics.density / width).coerceIn(.012f, .09f)
    val surface = this
    fun transition(to: Float, ms: Long) = AnimatorSet().apply {
      playTogether(ObjectAnimator.ofFloat(surface, View.SCALE_X, to),
        ObjectAnimator.ofFloat(surface, View.SCALE_Y, to))
      duration = ms
      interpolator = PathInterpolator(.22f, .78f, .22f, 1f)
    }
    stateListAnimator = StateListAnimator().apply {
      addState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed), transition(1f-amount, 84L))
      addState(intArrayOf(), transition(1f, 172L))
    }
    jumpDrawablesToCurrentState()
  }
  if (isLaidOut) install() else addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
    override fun onLayoutChange(view: View, l:Int, t:Int, r:Int, b:Int, ol:Int, ot:Int, oldRight:Int, ob:Int) {
      if (r <= l) return
      view.removeOnLayoutChangeListener(this)
      install()
    }
  })
}
