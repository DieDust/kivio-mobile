package app.kivio.transport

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
      val stream = Stream(host.text("id"), id(), { true }, { _, _ -> }, { _, _, data -> queue.offer(JSONObject(data)) })
      streams.add(stream)
      stream.open(wire, host, ticket)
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
      stream.subscribe(null, true)
      check(queue.poll(12, TimeUnit.SECONDS)?.text("type") == "shell_snapshot")
      check(rpc("chat_get_projects").contains("proj_shared"))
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
