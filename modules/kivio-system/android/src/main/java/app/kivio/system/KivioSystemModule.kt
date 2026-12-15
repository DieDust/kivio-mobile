package app.kivio.system

import android.Manifest
import android.app.*
import android.appwidget.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.speech.*
import android.view.HapticFeedbackConstants
import android.widget.RemoteViews
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

private const val channel = "kivio_activity"
private const val activityId = 6192
private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
private fun store(c: Context) = c.getSharedPreferences("activity-summary",Context.MODE_PRIVATE)
private fun allowed(c: Context) = manager(c).areNotificationsEnabled() &&
  (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
  (Build.VERSION.SDK_INT < 26 || manager(c).getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE)

class KivioWidget : AppWidgetProvider() {
  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = update(context)
  companion object {
    fun update(context: Context) {
      val prefs = store(context)
      val summary = prefs.getString("summary","") ?: ""
      val time = prefs.getString("time","") ?: ""
      val route = prefs.getString("route","") ?: ""
      val open = Intent(Intent.ACTION_VIEW, Uri.parse("kiviomobile://activity/$route")).apply {
        setPackage(context.packageName)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
      val tap = PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      val views = RemoteViews(context.packageName,R.layout.kivio_status).apply {
        setTextViewText(R.id.summary,summary)
        setTextViewText(R.id.time,time)
        setOnClickPendingIntent(R.id.panel,tap)
      }
      AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context,KivioWidget::class.java),views)
      val nm = manager(context)
      if (!prefs.getBoolean("enabled",false) || !prefs.getBoolean("active",false) || !allowed(context)) {
        nm.cancel(activityId)
        return
      }
      val builder = if (Build.VERSION.SDK_INT >= 26) {
        nm.createNotificationChannel(NotificationChannel(channel,"Kivio · Working",NotificationManager.IMPORTANCE_LOW))
        Notification.Builder(context,channel)
      } else @Suppress("DEPRECATION") Notification.Builder(context)
      builder.setSmallIcon(R.drawable.kivio_activity).setContentTitle("Kivio").setContentText("$summary · $time")
        .setOnlyAlertOnce(true).setContentIntent(tap).setOngoing(true).setShowWhen(false)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
      if(Build.VERSION.SDK_INT >= 26) builder.setTimeoutAfter(4*60*60*1000L)
      try { nm.notify(activityId,builder.build()) } catch (_:SecurityException) { nm.cancel(activityId) }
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
    AsyncFunction("haptic") { confirm:Boolean ->
      main.post {
        val view = appContext.currentActivity?.window?.decorView ?: return@post
        val effect = when {
          confirm && Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
          !confirm && Build.VERSION.SDK_INT >= 27 -> HapticFeedbackConstants.CLOCK_TICK
          else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
        // Respect the system's touch feedback setting, including in split screen.
        if (view.isShown) view.performHapticFeedback(effect)
      }
      Unit
    }
    AsyncFunction("navigationAppearance") { dark:Boolean ->
      main.post {
        val window = appContext.currentActivity?.window ?: return@post
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
          .isAppearanceLightNavigationBars = !dark
      }
    }
    AsyncFunction("notificationState") {
      val prefs = store(context)
      when {
        !prefs.getBoolean("requested",false) -> "available"
        !allowed(context) -> "denied"
        prefs.getBoolean("enabled",false) -> "granted"
        else -> "available"
      }
    }
    AsyncFunction("enable") { enabled:Boolean ->
      store(context).edit().putBoolean("requested",true).putBoolean("enabled",enabled).apply()
      KivioWidget.update(context)
    }
    AsyncFunction("publish") { summary:String, time:String, route:String, active:Boolean, _:String? ->
      require(route.isEmpty() || route.matches(Regex("[a-f0-9]{64}")))
      store(context).edit().putString("summary",summary).putString("time",time)
        .putString("route",route).putBoolean("active",active).apply()
      KivioWidget.update(context)
    }
    AsyncFunction("dictation") { promise:Promise ->
      main.post {
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
          promise.reject("UNAVAILABLE","On-device speech unavailable",null)
        } else if(waiting != null) {
          promise.reject("BUSY","Already listening",null)
        } else {
          waiting=promise
          try {
            val listener=SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer=listener
            listener.setRecognitionListener(object:RecognitionListener {
              override fun onReadyForSpeech(params:Bundle?) {}
              override fun onBeginningOfSpeech() {}
              override fun onRmsChanged(rmsdB:Float) {}
              override fun onBufferReceived(buffer:ByteArray?) {}
              override fun onEndOfSpeech() {}
              override fun onPartialResults(partialResults:Bundle?) {}
              override fun onEvent(eventType:Int,params:Bundle?) {}
              override fun onError(error:Int) { if(recognizer===listener) finish(null) }
              override fun onResults(results:Bundle?) {
                if(recognizer===listener) finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
              }
            })
            listener.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
              putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
              putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
            })
            main.postDelayed({ if(recognizer===listener) finish(null) },60000L)
          } catch (_:Exception) { finish(null) }
        }
      }
    }
    AsyncFunction("cancelDictation") { main.post { finish("") }; Unit }
    OnActivityEntersBackground { main.post { finish("") } }
    OnDestroy { main.post { finish("") } }
  }
  private fun finish(text:String?) {
    val old=recognizer
    recognizer=null
    old?.destroy()
    val promise=waiting
    waiting=null
    if(text==null) promise?.reject("FAILED","On-device recognition failed",null) else promise?.resolve(text)
  }
}
