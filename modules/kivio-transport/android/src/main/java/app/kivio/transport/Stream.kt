package app.kivio.transport

import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Support both current Rust shell_chunk and the older multipart frame dialect. */
internal class Parts {
  private val buffers = mutableMapOf<String, StringBuilder>()
  private var bytes = 0
  private var shellId = ""
  private var shellIndex = 0
  private var shellCount = 0

  fun decode(text: String): JSONObject? {
    val frame = JSONObject(text)
    val shell = frame.optString("type") == "shell_chunk"
    val multipart = frame.optString("_tag") == "FramePart"
    if (!shell && !multipart) return frame
    val key: String
    val chunk: String
    val final: Boolean
    if (shell) {
      key = frame.text("chunkId")
      chunk = frame.getString("data")
      if (shellIndex == 0) {
        shellId = key
        shellCount = frame.getInt("total")
        if (shellCount !in 1..4096) fail("INVALID")
      }
      if (key != shellId || frame.getInt("index") != shellIndex || frame.getInt("total") != shellCount) fail("INVALID")
      final = ++shellIndex == shellCount
      if (final) shellIndex = 0
    } else {
      key = frame.text("partId")
      chunk = frame.getString("chunk")
      final = frame.getBoolean("final")
    }
    val buffer = buffers.getOrPut(key) { StringBuilder() }
    bytes += chunk.length
    if (bytes > 24 * 1024 * 1024 || buffers.size > 8) fail("TOO_LARGE")
    buffer.append(chunk)
    if (!final) return null
    buffers.remove(key)
    bytes -= buffer.length
    return JSONObject(buffer.toString())
  }
}

internal class Stream(
  val hostId: String, val generation: String,
  private val current: (Stream) -> Boolean,
  private val closed: (Stream, Boolean) -> Unit,
  private val deliver: (String, String, String) -> Unit,
  private val clock: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }
) : WebSocketListener() {
  private val ready = CountDownLatch(1)
  private val parts = Parts()
  private val ended = AtomicBoolean(false)
  private var renewal: ScheduledFuture<*>? = null
  private lateinit var environment: String
  private lateinit var session: String
  private var pendingScopes: String? = null
  @Volatile private var socket: WebSocket? = null
  @Volatile private var handshakeFailure = "NETWORK"
  private var receivedAt = clock()
  private var lastTick = receivedAt
  private var probeAt: Long? = null
  private var probeId = 0L
  private var replyTimeout = 18_000L
  @Volatile var workspaceWatch = false
    private set
  @Volatile var openedSessionId: String? = null
    private set
  @Volatile var openedScopes: String? = null
    private set
  @Volatile var active = false
    private set

  fun checkCurrent() {
    if (ended.get() || !current(this)) fail("STALE")
  }

  fun open(client: WebSocket.Factory, host: JSONObject, ticket: String) {
    checkCurrent()
    replyTimeout = if (host.isLink()) 30_000L else 18_000L
    environment = host.text("environmentId")
    val grant = host.getJSONObject("grant")
    session = grant.text("sessionId")
    pendingScopes = grant.optJSONArray("scopes")?.toString()
    val target = endpoint(host.text("base"), "/ws/v1")
    val proof = host.key().proof(target, "GET", ticket)
    val request = Request.Builder().url(target.newBuilder()
      .addQueryParameter("ticket", ticket).addQueryParameter("dpop", proof)
      .addQueryParameter("ackWindow", "16").addQueryParameter("frameParts", "1").build()).build()
    socket = client.newWebSocket(request, this)
    if (ended.get()) socket?.cancel()
    if (!ready.await(14, TimeUnit.SECONDS) || !active) fail(handshakeFailure)
    checkCurrent()
  }

  @Synchronized fun scheduleRenewal(timer: ScheduledExecutorService, expires: Long, renew: (Stream) -> Unit) {
    val delay = (expires - System.currentTimeMillis() - 110000L).coerceAtLeast(10000L)
    if (ended.get()) return
    renewal?.cancel(false)
    renewal = timer.schedule({ renew(this) }, delay, TimeUnit.MILLISECONDS)
  }

  fun subscribe(resume: Long?, includeAll: Boolean) {
    val frame = json("type" to "subscribe_shell", "ackWindow" to 16, "chunkBytes" to 131072)
    if (includeAll) frame.put("omitOlderSettled", false)
    if (resume != null) frame.put("resumeFrom", resume).put("afterSequence", resume)
    send(frame)
  }

  fun ack(sequence: Long) {
    send(json("type" to "shell_ack", "sequence" to sequence))
  }

  fun reportView(conversationId: String?) {
    val frame = json("type" to "report_view", "viewing" to (conversationId != null))
    frame.put("conversationId", conversationId ?: JSONObject.NULL)
    send(frame)
  }

  fun watch(params: JSONObject) {
    checkCurrent()
    if (!workspaceWatch) fail("UPGRADE")
    val id = params.opt("watchId") as? Number ?: fail("INVALID")
    if (id.toLong() !in 0..9_007_199_254_740_991L || id.toDouble() != id.toLong().toDouble()) fail("INVALID")
    if (id.toLong() == 0L) return send(json("type" to "workspace_unwatch"))
    val paths = params.optJSONArray("paths") ?: fail("INVALID")
    val dir = params.text("workdir")
    if (dir.toByteArray().size > 4096 || paths.length() > 16 ||
      (0 until paths.length()).any { (paths.opt(it) as? String)?.toByteArray()?.size !in 0..4096 }) fail("INVALID")
    send(json("type" to "workspace_watch", "id" to id.toLong(), "workdir" to dir, "paths" to paths))
  }

  private fun send(frame: JSONObject) {
    checkCurrent()
    if (!active || socket?.send(frame.toString()) != true) {
      stop()
      fail("NETWORK")
    }
  }

  @Synchronized fun tick(checkRoute: Boolean = false) {
    if (!active || ended.get()) return
    val now = clock()
    // A missed timer after suspension invalidates the old probe, not the socket.
    val resumed = now - lastTick >= 15_000L
    lastTick = now
    val pending = probeAt
    if (!resumed && pending != null) {
      if (now - pending >= replyTimeout) stop()
    } else if (resumed || checkRoute || now - receivedAt >= 5_000L) {
      probeAt = now
      val id = (++probeId).toString()
      send(json("_tag" to "ServerProbe", "type" to "probe", "probeId" to id, "id" to id))
    }
  }

  override fun onMessage(webSocket: WebSocket, text: String) {
    try {
      checkCurrent()
      val frame = parts.decode(text)
      synchronized(this) {
        receivedAt = clock()
        // A busy inbound stream can coexist with a broken uplink.
        if (probeAt != null && frame != null &&
          (frame.opt("_tag") == "ServerProbeAck" || frame.opt("type") == "probe_ack") &&
          (frame.opt("probeId") ?: frame.opt("id")) == probeId.toString()) probeAt = null
      }
      if (frame == null) return
      val type = frame.optString("type")
      val data = if (text.contains("\"shell_chunk\"") || text.contains("\"FramePart\"")) frame.toString() else text
      if (!active) {
        if (type != "hello" || frame.text("environmentId") != environment ||
          frame.text("sessionId") != session) fail("MISMATCH")
        if (frame.opt("protocolVersion") != 1) fail("UPGRADE")
        for (name in EVENTS) {
          if (!webSocket.send(json("type" to "listen", "event" to name).toString())) fail("NETWORK")
        }
        workspaceWatch = frame.opt("workspaceWatch") == true
        openedSessionId = session
        openedScopes = pendingScopes
        active = true
        ready.countDown()
        return
      }
      when (type) {
        "session_revoked" -> stop(revoked = frame.optString("reason") != "session_expired")
        "workspace_activity" -> if (workspaceWatch) deliver(hostId, generation, data)
        "tauri_event" -> if (frame.optString("event") in EVENTS) deliver(hostId, generation, data)
        "chat_protocol", "shell_snapshot", "shell_events", "shell_changes",
        "shell_ancestor_backfill", "shell_event", "shell_reset", "shell_error" ->
          deliver(hostId, generation, data)
        "hello" -> fail("MISMATCH")
      }
    } catch (e: Exception) {
      handshakeFailure = (e as? Failure)?.code ?: "INVALID"
      stop()
    }
  }

  override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = stop()
  override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = stop(revoked = code == 1008 && reason == "session_revoked")
  override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = stop()

  fun stop(revoked: Boolean = false, notify: Boolean = true) {
    if (!ended.compareAndSet(false, true)) return
    synchronized(this) { renewal?.cancel(false) }
    ready.countDown()
    socket?.cancel()
    if (notify && active) closed(this, revoked)
  }

  companion object {
    private val EVENTS = listOf("device-notifications-changed", "bots-changed", "scheduled-tasks-changed",
      "automation-run", "automation-changed", "bot-peer-changed", "bot-direct-message-changed",
      "chat-protocol-channel-reset", "subagent-irc")
  }
}

internal fun ensureStreamMatchesGrant(stream: Stream, grant: JSONObject) {
  if (stream.active && (stream.openedSessionId != grant.optString("sessionId") ||
    stream.openedScopes != grant.optJSONArray("scopes")?.toString())) {
    // Link grants are new sessions. Require another verified hello first.
    stream.stop()
    fail("STALE")
  }
}
