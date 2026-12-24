package app.kivio.agent

import android.app.Activity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Coordinates are relative to the current app window, including its insets.
 * A flat crease that does not divide the window should behave like a tablet. */
internal class WindowPosture(
    private val publish: (Map<String, Any>) -> Unit,
    private val clearIme: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var subscription: Job? = null
    @Volatile var snapshot: Map<String, Any> = flat
        private set

    fun follow(activity: Activity?) {
        scope.launch {
            subscription?.cancel()
            subscription = null
            if (activity == null || activity.isDestroyed) return@launch
            // A replaced RN root can miss keyboardDidHide. Reconcile once at
            // the first real frame without taking over the window's insets.
            activity.window.decorView.doOnPreDraw { view ->
                if (!activity.isDestroyed && view.isAttachedToWindow &&
                    ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == false) {
                    scope.launch { clearIme() }
                }
            }
            subscription = launch {
                try {
                    WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
                        .map { info ->
                            val fold = info.displayFeatures.filterIsInstance<FoldingFeature>()
                                .firstOrNull { it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL }
                                ?: return@map flat
                            val rect = fold.bounds
                            val vertical = fold.orientation == FoldingFeature.Orientation.VERTICAL
                            val bounds = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(activity).bounds
                            val density = activity.resources.displayMetrics.density.coerceAtLeast(0.1f)
                            mapOf(
                                "axis" to if (vertical) "x" else "y",
                                "start" to (if (vertical) rect.left else rect.top) / density,
                                "end" to (if (vertical) rect.right else rect.bottom) / density,
                                "extent" to (if (vertical) bounds.width() else bounds.height()) / density,
                            )
                        }
                        .distinctUntilChanged()
                        .collect { update(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A missing/broken vendor extension must not take down the chat.
                    update(flat)
                } catch (_: LinkageError) {
                    update(flat)
                }
            }
        }
    }

    private fun update(value: Map<String, Any>) {
        if (value == snapshot) return
        snapshot = value
        publish(value)
    }

    fun close() = scope.cancel()

    companion object {
        private val flat: Map<String, Any> = mapOf("axis" to "none")
    }
}
