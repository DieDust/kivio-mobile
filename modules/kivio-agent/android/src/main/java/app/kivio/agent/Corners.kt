package app.kivio.agent

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View

/** Mirrors src/ui/corners.ts, also used outside the React activity. */
internal object Corners {
  const val ICON = 8
  const val INSET = 8
  const val FIELD = 12
  const val CARD = 16
  const val DIALOG = 20
  const val SHEET = 24
  const val PILL = 999
  fun inner(outer: Int, inset: Int) = (outer - inset).coerceAtLeast(0)
}

/** VoiceInteractionSession may supply its own theme. Match the app's
 * rounded, fading indicator even inside that window, using the active skin. */
internal fun <T : View> T.kivioBar(ui: SheetViews, horizontal: Boolean = false): T = apply {
  scrollBarSize = ui.px(3)
  isScrollbarFadingEnabled = true
  scrollBarFadeDuration = 210
  scrollBarDefaultDelayBeforeFade = 420
  if (Build.VERSION.SDK_INT >= 29) {
    val thumb = GradientDrawable().apply {
      setColor((ui.faint and 0xffffff) or 0x76000000)
      setSize(ui.px(3), ui.px(3))
      cornerRadius = ui.px(3).toFloat()
    }
    if (horizontal) horizontalScrollbarThumbDrawable = thumb
    else verticalScrollbarThumbDrawable = thumb
  }
}
