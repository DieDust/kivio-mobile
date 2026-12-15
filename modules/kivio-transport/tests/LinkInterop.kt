package app.kivio.transport

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private class InMemoryStore : AuthorizationStore {
  private var contents = json("schema" to 1, "hosts" to JSONObject()).toString()
  override fun vault() = JSONObject(contents)
  override fun <T> update(block: (JSONObject) -> T): T {
    val snapshot = vault()
    val result = block(snapshot)
    contents = snapshot.toString()
    return result
  }
}

// Inspect the wire size before OkHttp transparently inflates the normal response.
private fun catalogProbe(wire: Wire, origin: String, key: ProofKey, access: String): String {
  val url = endpoint(origin, "/api/v1/rpc")
  val body = json("cmd" to "get_model_database", "args" to JSONObject())
  val request = Request.Builder().url(url)
    .header("X-Remote-Client", "1").header("Accept", "application/json")
    .header("Authorization", "DPoP $access").header("DPoP", key.proof(url, "POST", access))
    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
  var compressed = 0L
  val client = wire.client.newBuilder().addNetworkInterceptor { chain ->
    val reply = chain.proceed(chain.request())
    check(reply.header("Content-Encoding") == "gzip") { "Missing model gzip response" }
    compressed = reply.peekBody(8L * 1024 * 1024).contentLength()
    reply
  }.build()
  return client.newCall(request).execute().use { response ->
    check(response.isSuccessful)
    val decoded = checkNotNull(response.body).bytes()
    val snapshot = JSONObject(decoded.decodeToString())
    check(compressed in 1L until decoded.size.toLong() && snapshot.getJSONObject("database").length() > 0)
    // The compressed catalog can fit into a single 256 KiB window. Repeat
    // without compression to exercise actual replenishment on larger reads.
    val plain = request.newBuilder().header("Accept-Encoding", "identity")
      .header("DPoP", key.proof(url, "POST", access)).build()
    wire.client.newCall(plain).execute().use { full ->
      check(full.isSuccessful && full.header("Content-Encoding") == null)
      check(checkNotNull(full.body).bytes().contentEquals(decoded))
    }
    println("PASS Link catalog gzip decoded=${decoded.size} wire=$compressed bytes, identity response matched")
    snapshot.text("snapshotId")
  }
}

fun main() {
  val wire = Wire()
  val streams = mutableListOf<Stream>()
  try {
    val input = JSONObject(readln())
    val owner = input.getJSONObject("account")
    val base = secureBase(input.text("base"))
    val store = InMemoryStore()
    val accounts = Accounts(store, wire, { host -> streams.filter { it.hostId == host }.forEach { it.stop() } }, {})
    check(accounts.status(base).getBoolean("passwordAuthEnabled"))
    accounts.login(base, owner.text("email"), owner.text("password"))
    val initial = accounts.discover().getJSONArray("hosts").objects().associateBy { it.text("environmentId") }
    check(initial.size == 2)
    val pending = accounts.start(base)
    accounts.cancel(pending.text("id"))
    check((runCatching { accounts.poll(pending.text("id")) }.exceptionOrNull() as? Failure)?.code == "EXPIRED")
    val auth = accounts.start(base)
    check(accounts.poll(auth.text("id")) == "pending")
    Thread.sleep(auth.getLong("interval") * 1000 + 100)
    check(accounts.poll(auth.text("id")) == "pending")
    val session = store.vault().getJSONObject("link")
    val approve = wire.request(base, "/oauth/device/approve", json("userCode" to auth.text("userCode")),
      token = session.text("access"), link = true)
    check(JSONObject(approve.text).opt("ok") == true)
    Thread.sleep(auth.getLong("interval") * 1000 + 100)
    check(accounts.poll(auth.text("id")) == "approved")
    val refresh = store.vault().getJSONObject("link").text("refresh")
    store.update { it.getJSONObject("link").put("expires", 0) }
    val current = accounts.discover().getJSONArray("hosts").objects().associateBy { it.text("environmentId") }
    check(store.vault().getJSONObject("link").text("refresh") != refresh)
    check(initial.keys == current.keys && current.all { (env, currentHost) -> currentHost.text("id") == initial.getValue(env).text("id") })
    println("PASS Link password login, device grant cancellation, pending, approval, refresh rotation and stable discovery")
    val hosts = store.vault().hosts().records().associateBy { it.text("environmentId") }
    check(hosts.values.map { it.key().thumbprint }.toSet().size == 2)
    for ((index, target) in input.getJSONArray("hosts").objects().withIndex()) {
      val env = target.text("environmentId")
      val host = checkNotNull(hosts[env])
      val origin = host.text("base")
      val descriptor = wire.probe(origin, env)
      val grant = accounts.grant(host) {}
      host.put("grant", grant)
      val pendingPush = json("token" to id())
      host.put("push", pendingPush)
      store.update { it.host(host.text("id")).put("grant", grant).put("push", pendingPush) }
      val relay = PushRelay(store, wire)
      relay.configure(host, descriptor.getJSONObject("capabilities"))
      val managed = host.optBoolean("pushManaged")
      if (input.optBoolean("requireRelay")) check(managed)
      val access = grant.text("access")
      val key = host.key()
      fun post(path: String, body: JSONObject) = wire.request(origin, path, body, key, access).text
      fun rpc(cmd: String, args: JSONObject = JSONObject(), command: String? = null): String {
        val body = json("cmd" to cmd, "args" to args)
        if (command != null) body.put("commandId", command)
        return post("/api/v1/rpc", body)
      }
      val ticket = JSONObject(post("/api/v1/auth/ws-ticket", JSONObject())).text("ticket")
      val queue = LinkedBlockingQueue<JSONObject>()
      val clock = ProbeClock()
      val stream = Stream(host.text("id"), id(), { true }, { _, _ -> }, { _, _, data -> queue.offer(JSONObject(data)) }, clock::time)
      streams.add(stream)
      stream.open(wire.client, host, ticket)
      val direct = store.update { vault ->
        vault.newHost("direct", secureBase(target.text("direct")), env, host.text("label"))
      }
      direct.put("grant", wire.issue(direct.text("base"), direct.key(), target.text("code")))
      val directKey = checkNotNull(wire.hostKey(direct))
      val linkedKey = checkNotNull(wire.hostKey(host))
      check(directKey == linkedKey && direct.key().thumbprint != host.key().thumbprint)
      store.update { vault ->
        vault.bindIdentity(vault.host(host.text("id")), linkedKey)
        vault.bindIdentity(vault.host(direct.text("id")).put("grant", direct.getJSONObject("grant")), directKey)
      }
      println("PASS Link and direct share a pinned Host key with independent DPoP keys")
      clock.subscribe(stream, queue, 30_000L)
      check(rpc("chat_get_projects").contains("proj_shared"))
      if (System.getenv("KIVIO_LAB_WATCH") == "1") {
        check(stream.workspaceWatch)
        val project = JSONObject(rpc("chat_get_projects")).getJSONArray("projects").objects().single { it.text("id") == "proj_shared" }
        val workdir = project.text("root_path")
        val path = "src/native-watch.txt"
        fun awaitChange(state: String) {
          val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
          while (true) {
            val event = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
              ?: error("Workspace watch timed out awaiting $state")
            if (event.optString("type") != "workspace_activity") continue
            check(event.getInt("id") == 1 && event.text("state") == state)
            return
          }
        }
        stream.watch(json("watchId" to 1, "workdir" to workdir, "paths" to JSONArray(listOf("src"))))
        try {
          awaitChange("ready")
          rpc("dock_fs_create", json("workdir" to workdir, "path" to path, "kind" to "file"), id())
          awaitChange("changed")
          val entries = JSONObject(rpc("dock_fs_list", json("workdir" to workdir, "path" to "src"))).getJSONArray("entries")
          check(entries.objects().any { it.text("path") == path })
        } finally {
          stream.watch(json("watchId" to 0))
        }
        println("PASS JVM Link watch ready, live file creation, authorized listing and unwatch")
      }
      if (System.getenv("KIVIO_LINK_CATALOG_LAB") == "1") {
        val snapshot = catalogProbe(wire, origin, key, access)
        check(rpc("get_model_database", json("knownSnapshotId" to snapshot)) == "null")
        println("PASS Link matching snapshot returned null")
      }
      if (descriptor.getJSONObject("capabilities").optBoolean("unifiedPush")) {
        fun action(cmd: String, args: JSONObject) = rpc(cmd, args.put("nativeUnifiedPush", true).put("linkManaged", managed))
        val endpoint = "https://push.example.invalid:18457/lab/" + id()
        val lease = if (managed) relay.register(host, endpoint) else PushRoute(endpoint, null, grant.getLong("expires"))
        val route = lease.endpoint
        pendingPush.put("endpoint", route)
        if (managed) {
          check(relay.status(host, route).opt("registered") == true)
          check(relay.status(hosts.values.first { it.text("id") != host.text("id") }, route).opt("registered") == false)
        }
        pendingPush.put("keys", PushCrypto.credentials()).put("zh", true).put("completed", false)
        val params = lease.subscribe(pendingPush)
        val before = JSONObject(action("device_push_key", JSONObject()))
        check(before.text("publicKey").length == 87 && before.opt("registered") == false)
        check(action("device_push_subscribe", params) == "null")
        fun registered() = JSONObject(action("device_push_key", json("endpoint" to route))).opt("registered") == true
        check(registered())
        if (managed) {
          fun verifyLease(routeInfo: PushRoute) {
            check(routeInfo.seconds == 86400L)
            val key = JSONObject(action("device_push_key", json("endpoint" to route)))
            val until = routeInfo.confirm(key)
            check(until - System.currentTimeMillis() in 86380000L..86400000L)
          }
          verifyLease(lease)
          val renewed = relay.register(host, endpoint)
          check(renewed.endpoint == route)
          check(action("device_push_subscribe", renewed.subscribe(pendingPush)) == "null")
          verifyLease(renewed)
          println("PASS same-route Link and Host renewal, independent 24h notification authorization")
        }
        check(action("device_push_unsubscribe", json("endpoint" to route)) == "null")
        check(!registered())
        if (managed) {
          check(relay.revoke(host, store.vault().getJSONObject("link")))
          check(relay.status(host, route).opt("registered") == false)
        }
        println("PASS local UnifiedPush lease creation, status and removal without sending to external networks")
      } else {
        check(!input.optBoolean("requirePush"))
        println("SKIP UnifiedPush: test host does not advertise native push")
      }
      val message = "msg_" + id()
      val args = json("conversationId" to target.text("conversationId"), "userMessageId" to message,
        "content" to "LAB_SEND_AndroidLink", "attachments" to JSONArray())
      val command = id()
      rpc("chat_send_message", args, command)
      rpc("chat_send_message", args, command)
      val lookup = json("cmd" to "kivio_command_status", "args" to json(
        "cmd" to "chat_send_message", "args" to args, "commandId" to command))
      val foreign = runCatching {
        wire.request(direct.text("base"), "/api/v1/rpc", lookup, direct.key(), direct.getJSONObject("grant").text("access"))
      }.exceptionOrNull() as? Failure
      check(foreign?.code == "CONFLICT")
      val replacement = accounts.grant(host) {}
      check(replacement.text("sessionId") != grant.text("sessionId"))
      wire.request(origin, "/api/v1/rpc", lookup, key, replacement.text("access"))
      println("PASS unknown receipt is invisible to direct DPoP key and resolves on original Link subject after reissue")
      val stored = JSONObject(rpc("chat_get_conversation", json("conversationId" to target.text("conversationId"))))
      check(stored.getJSONObject("conversation").getJSONArray("messages").objects().count { it.text("id") == message } == 1)
      check(queue.any { it.optString("type") == "chat_protocol" })
      if (index == 0) {
        check(JSONObject(post("/api/v1/auth/logout", JSONObject())).opt("ok") == true)
        check((runCatching { rpc("chat_get_projects") }.exceptionOrNull() as? Failure)?.status == 401)
      }
      println("PASS Link tunnel ${index + 1} DPoP, TLS, WS, shell, chat events, idempotent replay")
    }
    accounts.logout()
    check(!store.vault().has("link") && store.vault().hosts().length() == 2 && store.vault().hosts().records().none { it.isLink() })
    println("PASS Link account and host cleanup")
  } finally {
    streams.forEach { it.stop() }
    wire.client.dispatcher.cancelAll()
    wire.client.dispatcher.executorService.shutdownNow()
    wire.client.connectionPool.evictAll()
  }
}
