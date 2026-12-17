package app.kivio.system

import android.Manifest
import android.app.*
import android.appwidget.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.*
import android.speech.*
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import org.json.JSONObject

private const val channel = "kivio_activity"
private const val activityId = 6192
private const val dismissRequestCode = 6193

private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
private fun store(c: Context) = c.getSharedPreferences("activity-summary", Context.MODE_PRIVATE)
private fun allowed(c: Context) = manager(c).areNotificationsEnabled() &&
  (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
  (Build.VERSION.SDK_INT < 26 || manager(c).getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE)

private data class ActivityRow(
  val title: String,
  val context: String,
  val phase: String,
  val status: String,
)

private data class ParsedPayload(
  val summary: String,
  val attention: String,
  val compactLabel: String,
  val activeCount: Int,
  val startedAtSec: Long?,
  val rows: List<ActivityRow>,
)

private fun parsePayload(raw: String?, fallbackSummary: String, active: Boolean): ParsedPayload {
  if (raw.isNullOrBlank()) {
    return ParsedPayload(
      summary = fallbackSummary.ifBlank { "Kivio" },
      attention = "",
      compactLabel = "",
      activeCount = if (active) 1 else 0,
      startedAtSec = null,
      rows = emptyList(),
    )
  }
  return try {
    val obj = JSONObject(raw)
    val rowsJson = obj.optJSONArray("rows")
    val rows = buildList {
      if (rowsJson != null) {
        val max = minOf(rowsJson.length(), 5)
        for (i in 0 until max) {
          val item = rowsJson.optJSONObject(i) ?: continue
          val title = item.optString("title").trim()
          if (title.isEmpty()) continue
          add(
            ActivityRow(
              title = title.take(64),
              context = item.optString("context").trim().take(32),
              phase = item.optString("phase", "running").trim(),
              status = item.optString("status").trim().take(24),
            ),
          )
        }
      }
    }
    val startedAt = if (obj.has("startedAt") && !obj.isNull("startedAt")) {
      val v = obj.optDouble("startedAt", 0.0)
      if (v > 0.0) v.toLong() else null
    } else {
      null
    }
    ParsedPayload(
      summary = obj.optString("summary").ifBlank { fallbackSummary.ifBlank { "Kivio" } },
      attention = obj.optString("attention").trim(),
      compactLabel = obj.optString("compactLabel").trim(),
      activeCount = obj.optInt("activeCount", if (active) maxOf(1, rows.size) else 0),
      startedAtSec = startedAt,
      rows = rows,
    )
  } catch (_: Exception) {
    ParsedPayload(
      summary = fallbackSummary.ifBlank { "Kivio" },
      attention = "",
      compactLabel = "",
      activeCount = if (active) 1 else 0,
      startedAtSec = null,
      rows = emptyList(),
    )
  }
}

private fun phaseColorRes(phase: String?): Int = when (phase) {
  "waiting_for_approval" -> R.color.kivio_phase_approval
  "waiting_for_input" -> R.color.kivio_phase_input
  "failed" -> R.color.kivio_phase_failed
  "completed" -> R.color.kivio_phase_done
  "stale" -> R.color.kivio_phase_muted
  else -> R.color.kivio_phase_working
}

private fun isChineseLocale(context: Context): Boolean {
  val lang = context.resources.configuration.locales[0]?.language ?: return false
  return lang.equals("zh", ignoreCase = true)
}

class KivioActivityDismissReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    store(context).edit().putBoolean("dismissed", true).apply()
    manager(context).cancel(activityId)
  }
}

class KivioWidget : AppWidgetProvider() {
  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = update(context)

  companion object {
    fun update(context: Context) {
      val prefs = store(context)
      val fallbackSummary = prefs.getString("summary", "") ?: ""
      val time = prefs.getString("time", "") ?: ""
      val route = prefs.getString("route", "") ?: ""
      val active = prefs.getBoolean("active", false)
      val payload = parsePayload(prefs.getString("payload", null), fallbackSummary, active)

      val open = Intent(Intent.ACTION_VIEW, Uri.parse("kiviomobile://activity/$route")).apply {
        setPackage(context.packageName)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
      val tap = PendingIntent.getActivity(
        context,
        0,
        open,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

      val hero = payload.rows.firstOrNull()
      val heroColor = ContextCompat.getColor(
        context,
        if (active) phaseColorRes(hero?.phase) else R.color.kivio_widget_title,
      )

      val views = RemoteViews(context.packageName, R.layout.kivio_status).apply {
        setTextViewText(R.id.summary, payload.summary)
        setTextViewText(R.id.time, time)
        setInt(R.id.mark, "setColorFilter", heroColor)
        setOnClickPendingIntent(R.id.panel, tap)

        val rowSlots = listOf(
          Triple(R.id.row0, R.id.row0_title, R.id.row0_status),
          Triple(R.id.row1, R.id.row1_title, R.id.row1_status),
          Triple(R.id.row2, R.id.row2_title, R.id.row2_status),
        )
        rowSlots.forEachIndexed { index, (rowId, titleId, statusId) ->
          val row = payload.rows.getOrNull(index)
          if (row != null) {
            setViewVisibility(rowId, View.VISIBLE)
            setTextViewText(titleId, row.title)
            setTextViewText(statusId, row.status)
            setTextColor(statusId, ContextCompat.getColor(context, phaseColorRes(row.phase)))
          } else {
            setViewVisibility(rowId, View.GONE)
          }
        }
        if (payload.rows.isEmpty()) {
          setViewVisibility(R.id.empty_hint, View.VISIBLE)
          setTextViewText(R.id.empty_hint, time.ifBlank { "Kivio" })
        } else {
          setViewVisibility(R.id.empty_hint, View.GONE)
        }
      }
      AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, KivioWidget::class.java), views)

      val nm = manager(context)
      if (!prefs.getBoolean("enabled", false) || !active || prefs.getBoolean("dismissed", false) || !allowed(context)) {
        nm.cancel(activityId)
        return
      }

      val zh = isChineseLocale(context)
      val builder = if (Build.VERSION.SDK_INT >= 26) {
        nm.createNotificationChannel(
          NotificationChannel(channel, if (zh) "Kivio · 实时状态" else "Kivio · Working", NotificationManager.IMPORTANCE_LOW),
        )
        Notification.Builder(context, channel)
      } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context)
      }

      val dismissIntent = PendingIntent.getBroadcast(
        context,
        dismissRequestCode,
        Intent(context, KivioActivityDismissReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

      val needsUser = hero?.phase == "waiting_for_approval" || hero?.phase == "waiting_for_input"
      val contentTitle = when {
        payload.rows.size == 1 && hero != null -> hero.title
        payload.attention.isNotEmpty() -> "${payload.summary} · ${payload.attention}"
        else -> payload.summary
      }
      val body = buildNotificationBody(context, payload, time)
      val firstLine = body.toString().substringBefore('\n')

      builder
        .setSmallIcon(R.drawable.kivio_activity)
        .setColor(heroColor)
        .setContentTitle(contentTitle)
        .setContentText(firstLine)
        .setStyle(Notification.BigTextStyle().bigText(body))
        .setOnlyAlertOnce(true)
        .setContentIntent(tap)
        .setDeleteIntent(dismissIntent)
        .setOngoing(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)

      if (payload.rows.size > 1 && hero != null) {
        builder.setSubText(hero.context.ifBlank { payload.summary })
      } else if (hero != null && hero.context.isNotBlank()) {
        builder.setSubText(hero.context)
      }

      val startedMs = payload.startedAtSec?.times(1000L)
      if (startedMs != null && startedMs > 0 && !needsUser) {
        builder.setShowWhen(true).setWhen(startedMs).setUsesChronometer(true)
      } else {
        builder.setShowWhen(false).setUsesChronometer(false)
      }

      if (Build.VERSION.SDK_INT >= 26) {
        builder.setColorized(false)
        builder.setTimeoutAfter(4 * 60 * 60 * 1000L)
      }

      // Android 16 (API 36) Live Updates status-bar pill promotion (T3 Code parity).
      if (Build.VERSION.SDK_INT >= 36) {
        val chip = buildShortChip(payload, hero, zh)
        builder.setRequestPromotedOngoing(true)
        if (chip.isNotEmpty()) builder.setShortCriticalText(chip)
      }

      val primaryAction = when (hero?.phase) {
        "waiting_for_approval" -> if (zh) "审批" else "Approve"
        "waiting_for_input" -> if (zh) "回答" else "Answer"
        else -> if (zh) "打开" else "Open"
      }
      val dismissAction = if (zh) "关闭" else "Dismiss"
      builder.addAction(Notification.Action.Builder(null, primaryAction, tap).build())
      builder.addAction(Notification.Action.Builder(null, dismissAction, dismissIntent).build())

      try {
        nm.notify(activityId, builder.build())
      } catch (_: SecurityException) {
        nm.cancel(activityId)
      }
    }

    private fun buildShortChip(payload: ParsedPayload, hero: ActivityRow?, zh: Boolean): String {
      val raw = when {
        hero?.phase == "waiting_for_approval" -> if (zh) "待审批" else "Approve"
        hero?.phase == "waiting_for_input" -> if (zh) "待回答" else "Answer"
        hero?.phase == "failed" -> if (zh) "失败" else "Failed"
        payload.compactLabel.isNotEmpty() && payload.activeCount > 1 ->
          if (zh) "${payload.activeCount}进行中" else "${payload.activeCount} live"
        else -> if (zh) "工作中" else "Working"
      }
      return raw.take(7)
    }

    private fun buildNotificationBody(context: Context, payload: ParsedPayload, time: String): CharSequence {
      if (payload.rows.isEmpty()) {
        return listOf(payload.summary, time).filter { it.isNotBlank() }.joinToString(" · ")
      }
      val mutedColor = ContextCompat.getColor(context, R.color.kivio_phase_muted)
      val sb = SpannableStringBuilder()
      val singleRow = payload.rows.size == 1
      payload.rows.forEachIndexed { index, row ->
        if (index > 0) sb.append("\n")
        val statusStart = sb.length
        sb.append(row.status)
        val phaseColor = ContextCompat.getColor(context, phaseColorRes(row.phase))
        sb.setSpan(ForegroundColorSpan(phaseColor), statusStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), statusStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val detail = if (singleRow) row.context else row.title
        if (detail.isNotBlank()) {
          sb.append("  ").append(detail)
        }
        if (!singleRow && row.context.isNotBlank()) {
          val ctxStart = sb.length
          sb.append(" · ").append(row.context)
          sb.setSpan(ForegroundColorSpan(mutedColor), ctxStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
      }
      return sb
    }
  }
}

class KivioSystemModule : Module() {
  private val main = Handler(Looper.getMainLooper())
  private var recognizer: SpeechRecognizer? = null
  private var waiting: Promise? = null
  private val context get() = checkNotNull(appContext.reactContext)

  override fun definition() = ModuleDefinition {
    Name("KivioSystem")
    AsyncFunction("haptic") { confirm: Boolean ->
      main.post {
        val view = appContext.currentActivity?.window?.decorView ?: return@post
        val effect = when {
          confirm && Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
          !confirm && Build.VERSION.SDK_INT >= 34 -> HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
          !confirm && Build.VERSION.SDK_INT >= 27 -> HapticFeedbackConstants.CLOCK_TICK
          else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
        // Respect the system's touch feedback setting, including in split screen.
        if (view.isShown) view.performHapticFeedback(effect)
      }
      Unit
    }
    AsyncFunction("navigationAppearance") { dark: Boolean, _: Boolean? ->
      main.post {
        val window = appContext.currentActivity?.window ?: return@post
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val bg = if (dark) 0xFF0C0C0E.toInt() else 0xFFFCFBF9.toInt()
        window.decorView.setBackgroundColor(bg)
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
      }
    }
    AsyncFunction("notificationState") {
      val prefs = store(context)
      when {
        !prefs.getBoolean("requested", false) -> "available"
        !allowed(context) -> "denied"
        prefs.getBoolean("enabled", false) -> "granted"
        else -> "available"
      }
    }
    AsyncFunction("enable") { enabled: Boolean ->
      store(context).edit()
        .putBoolean("requested", true)
        .putBoolean("enabled", enabled)
        .apply { if (enabled) putBoolean("dismissed", false) }
        .apply()
      KivioWidget.update(context)
    }
    AsyncFunction("publish") { summary: String, time: String, route: String, active: Boolean, payloadJson: String? ->
      require(route.isEmpty() || route.matches(Regex("[a-f0-9]{64}")))
      val prefs = store(context)
      val wasActive = prefs.getBoolean("active", false)
      val prevAttention = prefs.getString("attention", "") ?: ""
      val parsed = parsePayload(payloadJson, summary, active)
      val editor = prefs.edit()
        .putString("summary", summary)
        .putString("time", time)
        .putString("route", route)
        .putBoolean("active", active)
        .putString("attention", parsed.attention)
      if (payloadJson != null) editor.putString("payload", payloadJson) else editor.remove("payload")
      // Re-arm notification whenever a new active run begins or new attention arrives.
      if ((active && !wasActive) || (parsed.attention.isNotEmpty() && parsed.attention != prevAttention) || !active) {
        editor.putBoolean("dismissed", false)
      }
      editor.apply()
      KivioWidget.update(context)
    }
    AsyncFunction("dictation") { promise: Promise ->
      main.post {
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
          promise.reject("UNAVAILABLE", "On-device speech unavailable", null)
        } else if (waiting != null) {
          promise.reject("BUSY", "Already listening", null)
        } else {
          waiting = promise
          try {
            val listener = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = listener
            listener.setRecognitionListener(object : RecognitionListener {
              override fun onReadyForSpeech(params: Bundle?) {}
              override fun onBeginningOfSpeech() {}
              override fun onRmsChanged(rmsdB: Float) {}
              override fun onBufferReceived(buffer: ByteArray?) {}
              override fun onEndOfSpeech() {}
              override fun onPartialResults(partialResults: Bundle?) {}
              override fun onEvent(eventType: Int, params: Bundle?) {}
              override fun onError(error: Int) { if (recognizer === listener) finish(null) }
              override fun onResults(results: Bundle?) {
                if (recognizer === listener) finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
              }
            })
            listener.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
              putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
              putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
            main.postDelayed({ if (recognizer === listener) finish(null) }, 60000L)
          } catch (_: Exception) {
            finish(null)
          }
        }
      }
    }
    AsyncFunction("cancelDictation") { main.post { finish("") }; Unit }
    OnActivityEntersBackground { main.post { finish("") } }
    OnDestroy { main.post { finish("") } }
  }

  private fun finish(text: String?) {
    val old = recognizer
    recognizer = null
    old?.destroy()
    val promise = waiting
    waiting = null
    if (text == null) promise?.reject("FAILED", "On-device recognition failed", null) else promise?.resolve(text)
  }
}
