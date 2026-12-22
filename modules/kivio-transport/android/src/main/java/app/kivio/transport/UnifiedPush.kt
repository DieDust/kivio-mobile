package app.kivio.transport

import android.Manifest
import android.app.BroadcastOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val DISTRIBUTOR = "org.unifiedpush.android.distributor."
private const val CONNECTOR = "org.unifiedpush.android.connector."
private const val CHANNEL = "kivio-alerts"

private fun Context.manager() = checkNotNull(getSystemService(NotificationManager::class.java))
private fun Context.permitted(): Boolean =
  (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
    manager().areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
    manager().getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

@Suppress("DEPRECATION")
private fun Context.distributors(): List<String> =
  packageManager.queryBroadcastReceivers(Intent(DISTRIBUTOR + "REGISTER"), 0)
    .mapNotNull { it.activityInfo?.takeIf { info -> info.exported && info.enabled }?.packageName }.distinct()

private fun Context.signal(action: String, push: JSONObject, ack: String? = null) {
  val intent = Intent(DISTRIBUTOR + action).setPackage(push.text("distributor"))
    .putExtra("token", push.text("token"))
  if (ack != null) intent.putExtra("id", ack)
  if (action == "REGISTER") intent.putExtra("vapid", push.text("vapid")).putExtra("message", "Kivio")
  if (Build.VERSION.SDK_INT >= 34) {
    sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
  } else {
    val pi = PendingIntent.getBroadcast(this, 0, Intent().setPackage("org.unifiedpush.dummy_app"), PendingIntent.FLAG_IMMUTABLE)
    sendBroadcast(intent.putExtra("pi", pi))
  }
}

/** Explicit opt-in per Link authorization. No SDK, shared preferences, boot service or token in JS. */
internal class UnifiedPush(
  private val context: Context,
  private val files: PrivateFiles,
  private val wire: Wire,
  accounts: Accounts = Accounts(files, wire, {}, {})
) {
  val relay = PushRelay(files, wire, accounts)

  private fun rpc(host: JSONObject, cmd: String, args: JSONObject): String {
    val grant = host.getJSONObject("grant")
    if (!host.isLink() || grant.getLong("expires") <= System.currentTimeMillis() ||
      !grant.getJSONArray("scopes").let { scopes -> (0 until scopes.length()).any { scopes.getString(it) == "environment:full" } }
    ) fail("DENIED")
    val removing = cmd == "device_push_unsubscribe"
    val managed = if (removing) host.optJSONObject("push")?.optBoolean("managed") == true else host.optBoolean("pushManaged")
    if (managed) args.put("linkManaged", true)
    val payload = json("cmd" to cmd, "args" to args.put("nativeUnifiedPush", true))
    val token = grant.text("access")
    return wire.request(
      host.text("base"), "/api/v1/rpc", payload, host.key(), token,
      timeoutSeconds = 6, tlsFingerprint = host.optTlsFingerprint()
    ) {
      // Removal is bound to the old proof and route, after the local mapping was erased.
      if (removing) return@request
      val current = files.vault().host(host.text("id"))
      if (current.getJSONObject("grant").text("access") != token) fail("STALE")
      if (cmd == "device_push_subscribe" &&
        current.optJSONObject("push")?.optString("token") != host.getJSONObject("push").text("token")) fail("STALE")
    }.text
  }

  fun renewDue(online: (String) -> Boolean) {
    val now = System.currentTimeMillis()
    for (host in files.vault().hosts().records()) {
      val push = host.optJSONObject("push") ?: continue
      if (!push.optBoolean("managed") || push.text("status") != "enabled" ||
        !online(host.text("id")) || pushExpiry(host, push) > now + 60000 ||
        host.getJSONObject("grant").getLong("expires") <= now + 120000) continue
      runCatching { verify(host) }
    }
  }

  fun state(): JSONObject {
    val distributors = context.distributors()
    val hosts = JSONObject()
    val leases = JSONObject()
    val unconfirmed = JSONObject()
    val permitted = context.permitted()
    val now = System.currentTimeMillis()
    for (host in files.vault().hosts().records()) {
      val push = host.optJSONObject("push")
      if (push?.optString("status") == "enabled") leases.put(host.text("id"), pushExpiry(host, push))
      if (host.optLong("pushRemovalUntil", 0L) > now) unconfirmed.put(host.text("id"), true)
      val status = when {
        push == null -> "off"
        push.text("distributor") !in distributors || !permitted -> "unavailable"
        pushExpiry(host, push) <= now -> "unavailable"
        else -> push.text("status")
      }
      hosts.put(host.text("id"), status)
    }
    return json("distributors" to JSONArray(distributors), "permitted" to permitted,
      "hosts" to hosts, "leaseUntil" to leases, "removalUnconfirmed" to unconfirmed)
  }

  fun enable(params: JSONObject, existing: String? = null) {
    val hostId = params.text("id")
    val distributor = params.text("distributor")
    if (!context.permitted() || distributor !in context.distributors()) fail("DENIED")
    val host = files.vault().host(hostId)
    val key = JSONObject(rpc(host, "device_push_key", JSONObject()))
    if (key.opt("unifiedPush") != true) fail("UPGRADE")
    val managed = host.optBoolean("pushManaged")
    val vapid = (if (managed) relay.status(host) else key).text("publicKey")
    if (vapid.length != 87) fail("UPGRADE")
    val oldToken = host.optJSONObject("push")?.text("token")
    if (existing != null && oldToken != existing) fail("STALE")
    val token = id()
    val push = json(
      "token" to token, "distributor" to distributor, "keys" to PushCrypto.credentials(),
      "vapid" to vapid, "managed" to managed, "status" to "pending", "zh" to params.getBoolean("zh"),
      "completed" to params.getBoolean("completed"), "references" to JSONObject(),
      "session" to host.getJSONObject("grant").text("sessionId")
    )
    val latch = CountDownLatch(1)
    waiting[token] = latch
    try {
      files.update { latest ->
        val active = latest.host(hostId)
        if (active.getJSONObject("grant").text("sessionId") != push.text("session") ||
          active.optJSONObject("push")?.text("token") != oldToken) fail("STALE")
        if (existing != null) push.put("references", active.getJSONObject("push").getJSONObject("references"))
        active.put("push", push)
      }
      detach(host, clearNotices = existing == null)
      synchronized(files) {
        if (files.vault().host(hostId).optJSONObject("push")?.text("token") != token) fail("STALE")
        context.signal("REGISTER", push)
      }
      if (!latch.await(10, TimeUnit.SECONDS)) {
        setStatus(hostId, token, "failed")
        fail("NETWORK")
      }
      val current = files.vault().host(hostId).getJSONObject("push")
      if (current.text("token") != token || current.text("status") != "enabled") fail("DENIED")
    } finally {
      waiting.remove(token)
    }
  }

  private fun setStatus(hostId: String, token: String, status: String) {
    files.update { latest ->
      val active = latest.host(hostId).optJSONObject("push") ?: fail("STALE")
      if (active.text("token") != token) fail("STALE")
      active.put("status", status)
    }
  }

  fun disable(hostId: String, expected: String? = null): Boolean {
    val (host, account) = files.update { vault ->
      val current = vault.host(hostId)
      val push = current.optJSONObject("push")
      if (expected != null && push?.text("token") != expected) fail("STALE")
      val previous = JSONObject(current.toString())
      if (push != null) {
        current.put("pushRemovalUntil", pushExpiry(current, push))
        current.remove("push")
      }
      previous to vault.optJSONObject("link")
    }
    if (!host.has("push")) return host.optLong("pushRemovalUntil", 0L) <= System.currentTimeMillis()
    detach(host)
    val removed = retire(host, account)
    if (removed) files.update { vault ->
      val current = vault.hosts().optJSONObject(hostId)
      if (current != null && !current.has("push")) current.remove("pushRemovalUntil")
    }
    return removed
  }

  fun retire(host: JSONObject, account: JSONObject?): Boolean {
    val push = host.optJSONObject("push") ?: return true
    if (!push.has("endpoint")) return push.optString("status") != "pending"
    val removed = !push.optBoolean("managed") || runCatching {
      account != null && relay.revoke(host, account)
    }.getOrDefault(false)
    return runCatching {
      rpc(host, "device_push_unsubscribe", json("endpoint" to push.text("endpoint"))).trim() == "null"
    }.getOrDefault(false) && removed
  }

  fun detach(host: JSONObject, clearNotices: Boolean = true) {
    val push = host.optJSONObject("push") ?: return
    runCatching { context.signal("UNREGISTER", push) }
    waiting.remove(push.text("token"))?.countDown()
    if (clearNotices) push.getJSONObject("references").records().forEach { context.manager().cancel(it.text("ref"), 1) }
  }

  fun resolve(ref: String): JSONObject? {
    for (host in files.vault().hosts().records()) {
      val references = host.optJSONObject("push")?.getJSONObject("references") ?: continue
      for (notice in references.keys()) {
        val entry = references.getJSONObject(notice)
        if (!entry.optBoolean("dismissed") && entry.text("ref") == ref &&
          entry.getLong("time") + TimeUnit.DAYS.toMillis(7) > System.currentTimeMillis()) {
          return json("hostId" to host.text("id"), "notificationId" to notice)
        }
      }
    }
    return null
  }

  fun syncNotices(hostId: String, activeNotices: Set<String>) {
    val cancelled = synchronized(files) {
      files.update { latest ->
        val host = latest.hosts().optJSONObject(hostId) ?: return@update emptyList()
        val targets = if (host.optJSONObject("push") != null) {
          listOf(host)
        } else if (host.isCloudManaged()) {
          val env = host.text("environmentId")
          val pin = host.opt("hostKeyId") as? String
          latest.hosts().records().filter { other ->
            other.isLink() && other.text("environmentId") == env &&
              other.optJSONObject("push") != null &&
              (pin == null || (other.opt("hostKeyId") as? String).let { it == null || it == pin })
          }
        } else {
          emptyList()
        }
        val due = mutableListOf<String>()
        for (target in targets) {
          val refs = target.optJSONObject("push")?.optJSONObject("references") ?: continue
          for (notice in refs.keys().asSequence().toList()) {
            if (notice in activeNotices) continue
            val entry = refs.optJSONObject(notice) ?: continue
            if (entry.optBoolean("dismissed")) continue
            entry.put("dismissed", true)
            entry.optString("ref").takeIf { it.isNotEmpty() }?.let(due::add)
          }
        }
        due
      }
    }
    if (cancelled.isNotEmpty()) {
      val manager = context.manager()
      cancelled.forEach { manager.cancel(it, 1) }
    }
  }

  fun verify(host: JSONObject) {
    val push = host.optJSONObject("push") ?: return
    if (!context.permitted() || push.text("distributor") !in context.distributors()) {
      disable(host.text("id"), push.text("token"))
      return
    }
    val token = push.text("token")
    if (token in waiting.keys) return
    fun replace() = enable(json("id" to host.text("id"), "distributor" to push.text("distributor"),
      "zh" to push.getBoolean("zh"), "completed" to push.getBoolean("completed")), token)
    val managed = push.optBoolean("managed")
    if (managed != host.optBoolean("pushManaged") || !managed &&
      push.text("session") != host.getJSONObject("grant").text("sessionId")) {
      replace()
      return
    }
    if (!push.has("endpoint")) {
      if (push.text("status") == "pending") setStatus(host.text("id"), token, "failed")
      return
    }
    val route = push.text("endpoint")
    val status = JSONObject(rpc(host, "device_push_key", json("endpoint" to route)))
    val link = if (managed) relay.status(host, route) else null
    val independent = link != null && leaseSeconds(host.opt("pushLeaseLimit"), link.opt("maxLeaseSeconds")) != null
    val deadline = if (independent) minOf(pushExpiry(host, push), status.optLong("leaseUntil", 0L),
      link.optLong("leaseUntil", 0L)) else pushExpiry(host, push)
    if (status.opt("registered") != true || link != null && link.opt("registered") != true ||
      deadline < pushExpiry(host, push) || deadline <= System.currentTimeMillis() + 60000 ||
      independent != push.optBoolean("independent") ||
      !independent && push.text("session") != host.getJSONObject("grant").text("sessionId") ||
      push.text("status") != "enabled") {
      val endpoint = push.opt("distributorEndpoint") as? String
      if (managed && endpoint != null && link?.opt("publicKey") == push.opt("vapid")) {
        subscribe(host, push, endpoint)
      } else replace()
    }
  }

  private fun subscribe(host: JSONObject, push: JSONObject, endpoint: String) {
    val token = push.text("token")
    val grant = host.getJSONObject("grant")
    val managed = push.optBoolean("managed")
    val route = if (managed) relay.register(host, endpoint) else PushRoute(endpoint, null, grant.getLong("expires"))
    // Save a pending route so an interrupted registration can still be removed or verified.
    fun update(block: (JSONObject) -> Unit) {
      files.update { latest ->
        val current = latest.host(host.text("id")).getJSONObject("push")
        if (current.text("token") != token) fail("STALE")
        block(current)
        if (current.optString("status") == "enabled") latest.host(host.text("id")).remove("pushRemovalUntil")
      }
    }
    update { current ->
      if (managed) current.put("distributorEndpoint", endpoint)
      if (current.opt("endpoint") != route.endpoint) current.put("status", "pending")
      current.put("endpoint", route.endpoint)
    }
    // Even an unchanged Link route requires a new Host grant.
    if (rpc(host, "device_push_subscribe", route.subscribe(push)).trim() != "null") fail("INVALID")
    val status = JSONObject(rpc(host, "device_push_key", json("endpoint" to route.endpoint)))
    val deadline = route.confirm(status)
    update { current ->
      if (current.text("endpoint") != route.endpoint) fail("STALE")
      current.put("status", "enabled").put("leaseUntil", deadline)
        .put("session", grant.text("sessionId")).put("independent", route.seconds != null)
    }
  }

  fun handle(intent: Intent) {
    val token = intent.getStringExtra("token")?.takeIf { it.length == 36 } ?: return
    val host = files.vault().hosts().records().firstOrNull {
      it.isLink() && it.optJSONObject("push")?.optString("token") == token
    } ?: return
    val hostId = host.text("id")
    val push = host.getJSONObject("push")
    val ack = intent.getStringExtra("id")
    if (ack != null && ack.toByteArray().size !in 1..100) return
    when (intent.action) {
      CONNECTOR + "NEW_ENDPOINT" -> {
        val endpoint = intent.getStringExtra("endpoint") ?: return
        val url = endpoint.toHttpUrlOrNull() ?: return
        if (!url.isHttps || url.toString() != endpoint || endpoint.toByteArray().size > 1000 ||
          url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return
        if (ack != null) context.signal("MESSAGE_ACK", push, ack)
        try {
          if (!context.permitted()) fail("DENIED")
          subscribe(host, push, endpoint)
        } catch (_: Exception) {
          setStatus(hostId, token, "failed")
        } finally {
          waiting[token]?.countDown()
        }
      }
      CONNECTOR + "MESSAGE" -> {
        val bytes = intent.getByteArrayExtra("bytesMessage") ?: return
        if (bytes.size !in 103..4096) return
        if (ack != null) context.signal("MESSAGE_ACK", push, ack)
        val payload = JSONObject(String(PushCrypto.open(bytes, push.getJSONObject("keys")), Charsets.UTF_8))
        val isDismiss = payload.optString("kind") == "dismiss"
        if (!isDismiss && (foreground || !context.permitted())) return
        synchronized(files) {
          if (isDismiss) {
            val cancelledRef = files.update { latest ->
              val target = latest.host(hostId)
              val active = target.getJSONObject("push")
              val grant = target.getJSONObject("grant")
              if (active.text("token") != token || active.text("status") != "enabled" ||
                pushExpiry(target, active) <= System.currentTimeMillis()) fail("STALE")
              val control = grant.text("sessionId") == active.text("session") &&
                grant.getLong("expires") > System.currentTimeMillis()
              if (!control && !active.optBoolean("independent")) fail("STALE")
              dismissLocator(payload, target)
            } ?: return
            context.manager().cancel(cancelledRef, 1)
            return
          }
          // A notification must always have a durable route before Android can launch it.
          val (ref, kind) = files.update { latest ->
            val target = latest.host(hostId)
            val active = target.getJSONObject("push")
            val grant = target.getJSONObject("grant")
            if (active.text("token") != token || active.text("status") != "enabled" ||
              pushExpiry(target, active) <= System.currentTimeMillis()) fail("STALE")
            val control = grant.text("sessionId") == active.text("session") &&
              grant.getLong("expires") > System.currentTimeMillis()
            if (!control && !active.optBoolean("independent")) fail("STALE")
            pushLocator(payload, target)?.let { it to if (control) payload.text("kind") else "generic" }
          } ?: return
          show(ref, push.getBoolean("zh"), kind)
        }
      }
      CONNECTOR + "UNREGISTERED" -> disable(hostId, token)
      CONNECTOR + "REGISTRATION_FAILED", CONNECTOR + "TEMP_UNAVAILABLE" -> {
        if (intent.action == CONNECTOR + "REGISTRATION_FAILED" && push.has("endpoint")) return
        val unavailable = intent.action == CONNECTOR + "TEMP_UNAVAILABLE"
        setStatus(hostId, token, if (unavailable) "unavailable" else "failed")
        waiting[token]?.countDown()
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun show(ref: String, zh: Boolean, kind: String) {
    val manager = context.manager()
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    intent.action = Intent.ACTION_VIEW
    intent.data = Uri.parse("kiviomobile://notice/$ref")
    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    val target = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    val label = when (kind) {
      "generic" -> if (zh) "有新提醒，请打开 Kivio 查看" else "Open Kivio to check your inbox"
      "failed" -> if (zh) "任务失败" else "Task failed"
      "completed" -> if (zh) "任务完成" else "Task completed"
      "interrupted" -> if (zh) "任务已中断" else "Task interrupted"
      else -> if (zh) "有待处理的问题" else "Your input is needed"
    }
    val builder = if (Build.VERSION.SDK_INT >= 26) {
      manager.createNotificationChannel(NotificationChannel(CHANNEL, if (zh) "工作提醒" else "Work alerts", NotificationManager.IMPORTANCE_DEFAULT))
      Notification.Builder(context, CHANNEL)
    } else Notification.Builder(context)
    manager.notify(ref, 1, builder.setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle("Kivio").setContentText(label).setContentIntent(target)
      .setAutoCancel(true).setOnlyAlertOnce(true).build())
  }

  companion object {
    private val waiting = ConcurrentHashMap<String, CountDownLatch>()
    @Volatile var foreground = false
  }
}

class UnifiedPushReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val pending = goAsync()
    queue.execute {
      try {
        val app = context.applicationContext
        UnifiedPush(app, PrivateFiles.shared(app.noBackupFilesDir), wire).handle(intent)
      } catch (_: Exception) {
        // Malformed external input is ignored. An absent notification never resolves an inbox item.
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    private val queue = Executors.newSingleThreadExecutor()
    private val wire by lazy { Wire() }
  }
}

/** Bound only while a distributor is delivering. Never starts or retains a foreground process. */
class UnifiedDeliveryService : Service() {
  override fun onBind(intent: Intent): IBinder = Binder()
}
