package app.kivio.transport

import android.app.Activity
import android.app.Instrumentation
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import okio.ByteString.Companion.decodeBase64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val LAB = "app.kivio.transport.lab"
private const val FAKE = "app.kivio.transport.distributor"
private const val UP = "org.unifiedpush.android."
private const val ENDPOINT = "https://push.example.invalid:18457/lab/"

class LabActivity : Activity()

/** Test-only distributor installed under a distinct UID without INTERNET permission. */
class TestDistributor : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val token = intent.getStringExtra("token") ?: return
    val action = when (intent.action) {
      UP + "distributor.REGISTER" -> {
        if (intent.getStringExtra("vapid")?.length != 87) return
        "NEW_ENDPOINT"
      }
      UP + "distributor.UNREGISTER" -> "UNREGISTERED"
      UP + "distributor.MESSAGE_ACK" -> {
        context.sendBroadcast(Intent("ack").setComponent(ComponentName(LAB, TestAck::class.java.name)))
        return
      }
      else -> intent.getStringExtra("reply") ?: return
    }
    val reply = Intent(UP + "connector." + action).setPackage(LAB).putExtra("token", token)
    if (action == "NEW_ENDPOINT") reply.putExtra("endpoint", ENDPOINT + id())
    if (action == "MESSAGE") reply.putExtra("bytesMessage", intent.getByteArrayExtra("bytesMessage"))
    if (action == "MESSAGE" || action == "NEW_ENDPOINT") reply.putExtra("id", id())
    context.sendBroadcast(reply)
  }
}

class TestAck : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) { count.incrementAndGet() }
  companion object { val count = AtomicInteger() }
}

// Independent sender. Only the public subscription and authentication salt are supplied.
private fun encrypt(subscription: JSONObject, payload: JSONObject): ByteArray {
  val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
  val server = (key.public as ECPublicKey)
  val public = server.encoded.takeLast(65).toByteArray()
  val recipient = subscription.text("p256dh").decodeBase64()!!.toByteArray()
  val auth = subscription.text("auth").decodeBase64()!!.toByteArray()
  val point = ECPoint(BigInteger(1, recipient.sliceArray(1..32)), BigInteger(1, recipient.sliceArray(33..64)))
  val shared = KeyAgreement.getInstance("ECDH").run {
    init(key.private)
    doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, server.params)), true)
    generateSecret()
  }
  fun hmac(secret: ByteArray, value: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(secret, "HmacSHA256"))
    doFinal(value)
  }
  val salt = ByteArray(16).apply { SecureRandom().nextBytes(this) }
  val info = "WebPush: info".toByteArray() + byteArrayOf(0) + recipient + public + byteArrayOf(1)
  val prk = hmac(salt, hmac(hmac(auth, shared), info))
  fun expand(name: String, size: Int) = hmac(prk, "Content-Encoding: $name".toByteArray() + byteArrayOf(0, 1)).copyOf(size)
  val cipher = Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(expand("aes128gcm", 16), "AES"), GCMParameterSpec(128, expand("nonce", 12)))
  val sealed = cipher.doFinal(payload.toString().toByteArray() + byteArrayOf(2))
  return ByteBuffer.allocate(86 + sealed.size).put(salt).putInt(4096).put(65).put(public).put(sealed).array()
}

class Fixture : Instrumentation() {
  private lateinit var phase: String
  private val wire = Wire()
  private val streams = mutableListOf<Stream>()

  override fun onCreate(arguments: Bundle?) {
    phase = arguments?.getString("phase") ?: ""
    start()
  }

  override fun onStart() {
    val result = try {
      if (phase == "activate") "PASS" else verify()
    } catch (error: Throwable) {
      // Report only local line numbers and closed error codes, never a network response.
      val trace = error.stackTrace.filter { it.className.startsWith("app.kivio.transport.") }
        .take(5).joinToString(" ") { it.methodName + "@" + it.lineNumber }
      "FAIL ${error.javaClass.simpleName} ${(error as? Failure)?.code.orEmpty()} $trace"
    } finally {
      streams.forEach { it.stop() }
      wire.client.dispatcher.cancelAll()
      wire.client.connectionPool.evictAll()
    }
    finish(Activity.RESULT_OK, Bundle().apply { putString("result", result) })
  }

  private fun awaitReady(condition: () -> Boolean) {
    repeat(120) {
      if (condition()) return
      Thread.sleep(50)
    }
    error("timeout")
  }

  private fun verify(): String {
    val context = targetContext
    val files = PrivateFiles.shared(context.noBackupFilesDir)
    val push = UnifiedPush(context, files, wire)
    val settings = push.state()
    check(settings.getJSONArray("distributors").toString().contains(FAKE))
    if (phase == "denied") {
      check(!settings.getBoolean("permitted"))
      val denied = runCatching { push.enable(json("id" to "x", "distributor" to FAKE)) }.exceptionOrNull()
      check((denied as? Failure)?.code == "DENIED")
      return "PASS notification permission denied"
    }
    check(settings.getBoolean("permitted"))
    val request = File(context.noBackupFilesDir, "input")
    val input = JSONObject(request.readText())
    check(request.delete())
    val owner = input.getJSONObject("account")
    val base = secureBase(input.text("base"))
    val accounts = Accounts(files, wire, { id -> streams.filter { it.hostId == id }.forEach { it.stop() } }, push::detach)
    check(accounts.status(base).getBoolean("passwordAuthEnabled"))
    accounts.login(base, owner.text("email"), owner.text("password"))
    check(accounts.discover().getJSONArray("hosts").length() == 2)
    val hosts = files.vault().hosts().records().associateBy { it.text("environmentId") }
    check(hosts.values.map { it.key().thumbprint }.toSet().size == 2)
    files.save("kivio-auth/authorizations.json", "isolated")
    check(files.load("kivio-auth/authorizations.json") == "isolated" && files.vault().has("link"))
    files.save("kivio-auth/authorizations.json", null)
    val authFile = File(context.noBackupFilesDir, "kivio-auth/authorizations.json")
    check(android.system.Os.stat(authFile.path).st_mode and 511 == 384)
    check(android.system.Os.stat(authFile.parent!!).st_mode and 511 == 448)
    var subscriptions = 0
    for (target in input.getJSONArray("hosts").objects()) {
      val env = target.text("environmentId")
      val host = checkNotNull(hosts[env])
      val origin = host.text("base")
      val descriptor = wire.probe(origin, env)
      val grant = accounts.grant(host) {}
      val hostId = host.text("id")
      host.put("grant", grant)
      files.update { it.host(hostId).put("grant", grant) }
      val direct = files.update { vault ->
        vault.newHost("direct", secureBase(target.text("direct")), env, host.text("label"))
      }
      wire.probe(direct.text("base"), env)
      direct.put("grant", wire.issue(direct.text("base"), direct.key(), target.text("code")))
      val linkedKey = checkNotNull(wire.hostKey(host))
      check(linkedKey == wire.hostKey(direct) && direct.key().thumbprint != host.key().thumbprint)
      files.update { vault ->
        vault.bindIdentity(vault.host(hostId), linkedKey)
        vault.bindIdentity(vault.host(direct.text("id")).put("grant", direct.getJSONObject("grant")), linkedKey)
      }
      push.relay.configure(host, descriptor.getJSONObject("capabilities"))
      if (input.optBoolean("requireRelay")) check(host.optBoolean("pushManaged"))
      val key = host.key()
      val access = grant.text("access")
      fun post(path: String, body: JSONObject) = wire.request(origin, path, body, key, access).text
      val ticket = JSONObject(post("/api/v1/auth/ws-ticket", JSONObject())).text("ticket")
      val queue = LinkedBlockingQueue<JSONObject>()
      val stream = Stream(hostId, id(), { true }, { _, _ -> }, { _, _, data -> queue.offer(JSONObject(data)) })
      streams.add(stream)
      stream.open(wire.client, host, ticket)
      stream.subscribe(null, true)
      check(queue.poll(12, TimeUnit.SECONDS)?.text("type") == "shell_snapshot")
      val args = json("conversationId" to target.text("conversationId"), "userMessageId" to "msg_" + id(),
        "content" to "LAB_SEND_AndroidNative", "attachments" to JSONArray())
      val command = json("cmd" to "chat_send_message", "commandId" to id(), "args" to args)
      val nonce = input.opt("nonce") as? String
      if (nonce != null) push.enable(json("id" to hostId, "distributor" to FAKE, "zh" to true, "completed" to true))
      post("/api/v1/rpc", command)
      post("/api/v1/rpc", command)
      if (nonce != null) {
        val subscription = files.vault().host(hostId).getJSONObject("push")
        var packet: String? = null
        for (n in 0..70) {
          val delivery = wire.request("https://10.0.2.2:18458", "/receive", token = nonce, link = true)
          packet = JSONObject(delivery.text).opt("message") as? String
          if (packet != null) break
          Thread.sleep(250)
        }
        val bytes = checkNotNull(packet).decodeBase64()!!.toByteArray()
        val payload = JSONObject(String(PushCrypto.open(bytes, subscription.getJSONObject("keys"))))
        check(payload.text("environmentId") == env && payload.text("kind") == "completed")
        check(payload.keys().asSequence().toSet() == setOf("id", "environmentId", "kind", "zh"))
        val message = Intent("inject").setComponent(ComponentName(FAKE, TestDistributor::class.java.name))
          .putExtra("reply", "MESSAGE").putExtra("token", subscription.text("token")).putExtra("bytesMessage", bytes)
        context.sendBroadcast(message)
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        awaitReady { manager.activeNotifications.any { push.resolve(it.tag)?.optString("notificationId") == payload.text("id") } }
        check(push.disable(hostId))
      }
      check(queue.any { it.optString("type") == "chat_protocol" })
      if (descriptor.getJSONObject("capabilities").optBoolean("unifiedPush")) {
        validatePush(push, files, host)
        subscriptions++
      } else check(!input.optBoolean("requirePush"))
    }
    accounts.logout()
    val remaining = files.vault().hosts().records()
    check(remaining.size == 2 && remaining.none { it.isLink() } && !files.vault().has("link"))
    remaining.forEach { check(wire.hostKey(it) == it.text("hostKeyId")) }
    val pushResult = if (subscriptions == 2) "UnifiedPush matrix PASS (24h lease, generic after control expiry, duplicate, rotation, expiry, removal and legacy)" else "UnifiedPush SKIPPED on legacy host"
    return "PASS Android private files, two Hosts via Link + direct, verified keys and distinct DPoP, WS shell + chat replay and logout isolation, $pushResult"
  }

  private fun validatePush(push: UnifiedPush, files: PrivateFiles, host: JSONObject) {
    val hostId = host.text("id")
    val env = host.text("environmentId")
    val context = targetContext
    val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
    val config = json("id" to hostId, "distributor" to FAKE, "zh" to true, "completed" to false)
    val acksBefore = TestAck.count.get()
    push.enable(config)
    fun current() = files.vault().host(hostId).getJSONObject("push")
    val subscription = current()
    check(subscription.text("status") == "enabled")
    if (host.optBoolean("pushManaged")) {
      val route = subscription.text("endpoint")
      check(route.startsWith("urn:kivio:push:") && push.relay.status(host, route).opt("registered") == true)
      val other = files.vault().hosts().records().first { it.isLink() && it.text("id") != hostId }
      check(push.relay.status(other, route).opt("registered") == false)
    }
    awaitReady { TestAck.count.get() > acksBefore }
    val token = subscription.text("token")
    fun signal(action: String, bytes: ByteArray? = null, registration: String = token) {
      val message = Intent("inject").setComponent(ComponentName(FAKE, TestDistributor::class.java.name))
        .putExtra("reply", action).putExtra("token", registration).putExtra("bytesMessage", bytes)
      context.sendBroadcast(message)
    }
    fun packet(notice: String, kind: String = "approval", environment: String = env): ByteArray {
      val keys = subscription.getJSONObject("keys")
      return encrypt(json("p256dh" to keys.text("p256dh"), "auth" to keys.text("auth")),
        json("id" to notice, "kind" to kind, "environmentId" to environment))
    }
    fun acknowledged(bytes: ByteArray) {
      val before = TestAck.count.get()
      signal("MESSAGE", bytes)
      awaitReady { TestAck.count.get() > before }
    }
    val target = id()
    val valid = packet(target)
    signal("MESSAGE", valid, id())
    acknowledged(valid.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
    acknowledged(packet(id(), environment = id()))
    acknowledged(packet(id(), kind = "completed"))
    UnifiedPush.foreground = true
    acknowledged(packet(id()))
    UnifiedPush.foreground = false
    check(current().getJSONObject("references").length() == 0)
    acknowledged(valid)
    awaitReady { current().getJSONObject("references").has(target) }
    val ref = current().getJSONObject("references").getJSONObject(target).text("ref")
    awaitReady { manager.activeNotifications.any { it.tag == ref } }
    check(push.resolve(ref)?.text("hostId") == hostId && push.resolve(ref)?.text("notificationId") == target)
    acknowledged(valid)
    check(current().getJSONObject("references").length() == 1)
    signal("TEMP_UNAVAILABLE")
    awaitReady { current().text("status") == "unavailable" }
    signal("NEW_ENDPOINT")
    awaitReady { current().text("status") == "enabled" && current().text("endpoint") != subscription.text("endpoint") }
    push.verify(files.vault().host(hostId))
    check(current().text("status") == "enabled")
    if (host.optBoolean("pushManaged")) {
      val previous = current().text("endpoint")
      files.update { it.host(hostId).getJSONObject("push").put("leaseUntil", System.currentTimeMillis() + 1000L) }
      push.renewDue { it == hostId }
      check(current().text("endpoint") == previous)
      check(push.relay.status(host, previous).opt("registered") == true)
      check(push.resolve(ref)?.text("notificationId") == target)
      val lease = current().getLong("leaseUntil")
      check(lease - System.currentTimeMillis() in 86380000L..86400000L)
      val control = host.getJSONObject("grant").getLong("expires")
      files.update { it.host(hostId).getJSONObject("grant").put("expires", System.currentTimeMillis() - 3700000L) }
      check(push.state().getJSONObject("hosts").text(hostId) == "enabled")
      val generic = id()
      acknowledged(packet(generic))
      awaitReady { current().getJSONObject("references").has(generic) }
      val tag = current().getJSONObject("references").getJSONObject(generic).text("ref")
      awaitReady { manager.activeNotifications.any { it.tag == tag && it.notification.extras.getCharSequence("android.text")?.toString() == "有新提醒，请打开 Kivio 查看" } }
      files.update { it.host(hostId).getJSONObject("push").put("leaseUntil", System.currentTimeMillis() - 1) }
      val late = id()
      val rejected = runCatching {
        push.handle(Intent(UP + "connector.MESSAGE").putExtra("token", token).putExtra("bytesMessage", packet(late)))
      }.exceptionOrNull()
      check((rejected as? Failure)?.code == "STALE")
      check(push.state().getJSONObject("hosts").text(hostId) == "unavailable")
      files.update {
        it.host(hostId).getJSONObject("grant").put("expires", control)
        it.host(hostId).getJSONObject("push").put("leaseUntil", lease)
      }
      check(!current().getJSONObject("references").has(late))
    }
    val last = current().text("endpoint")
    check(push.disable(hostId))
    if (host.optBoolean("pushManaged")) check(push.relay.status(host, last).opt("registered") == false)
    awaitReady { manager.activeNotifications.none { it.tag == ref } }
    check(push.resolve(ref) == null)
    signal("MESSAGE", valid)
    push.verify(files.vault().host(hostId))
    check(push.state().getJSONObject("hosts").text(hostId) == "off")
    if (host.optBoolean("pushManaged")) {
      files.update { it.host(hostId).remove("pushLeaseLimit") }
      push.enable(config)
      check(!current().optBoolean("independent"))
      check(current().getLong("leaseUntil") <= host.getJSONObject("grant").getLong("expires"))
      check(current().getLong("leaseUntil") <= System.currentTimeMillis() + 3600000L)
      check(push.disable(hostId))
      check(!push.state().getJSONObject("removalUnconfirmed").optBoolean(hostId))
    }
  }
}
