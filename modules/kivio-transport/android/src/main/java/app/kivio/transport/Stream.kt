package app.kivio.transport

import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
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
  private val deliver: (String, String, String) -> Unit
) : WebSocketListener() {
  private val ready = CountDownLatch(1)
  private val parts = Parts()
  private val ended = AtomicBoolean(false)
  private lateinit var environment: String
  private lateinit var session: String
  @Volatile private var socket: WebSocket? = null
  @Volatile private var handshakeFailure = "NETWORK"
  @Volatile private var receivedAt = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
  @Volatile private var pingAt = 0L
  @Volatile var active = false
    private set

  fun checkCurrent() {
    if (ended.get() || !current(this)) fail("STALE")
  }

  fun open(wire: Wire, host: JSONObject, ticket: String) {
    checkCurrent()
    environment = host.text("environmentId")
    session = host.getJSONObject("grant").text("sessionId")
    val target = endpoint(host.text("base"), "/ws/v1")
    val proof = host.key().proof(target, "GET", ticket)
    val request = Request.Builder().url(target.newBuilder()
      .addQueryParameter("ticket", ticket).addQueryParameter("dpop", proof)
      .addQueryParameter("ackWindow", "16").addQueryParameter("frameParts", "1").build()).build()
    socket = wire.client.newWebSocket(request, this)
    if (ended.get()) socket?.cancel()
    if (!ready.await(14, TimeUnit.SECONDS) || !active) fail(handshakeFailure)
    checkCurrent()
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

  private fun send(frame: JSONObject) {
    checkCurrent()
    if (!active || socket?.send(frame.toString()) != true) {
      stop()
      fail("NETWORK")
    }
  }

  fun tick() {
    if (!active || ended.get()) return
    val now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
    val sent = pingAt
    // Never declare a timeout just because Android suspended timers.
    if (sent != 0L && now - sent in 18000L..40000L) stop()
    else if (now - receivedAt >= 20000 && (sent == 0L || now - sent > 40000)) {
      pingAt = now
      send(json("_tag" to "Ping"))
    }
  }

  override fun onMessage(webSocket: WebSocket, text: String) {
    try {
      checkCurrent()
      receivedAt = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
      pingAt = 0
      val frame = parts.decode(text) ?: return
      val type = frame.optString("type")
      val data = if (text.contains("\"shell_chunk\"") || text.contains("\"FramePart\"")) frame.toString() else text
      if (!active) {
        if (type != "hello" || frame.text("environmentId") != environment ||
          frame.text("sessionId") != session) fail("MISMATCH")
        if (frame.opt("protocolVersion") != 1) fail("UPGRADE")
        for (name in EVENTS) {
          if (!webSocket.send(json("type" to "listen", "event" to name).toString())) fail("NETWORK")
        }
        active = true
        ready.countDown()
        return
      }
      when (type) {
        "session_revoked" -> stop(revoked = frame.optString("reason") != "session_expired")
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
    ready.countDown()
    socket?.cancel()
    if (notify && active) closed(this, revoked)
  }

  companion object {
    private val EVENTS = listOf("device-notifications-changed", "bots-changed", "scheduled-tasks-changed",
      "automation-run", "automation-changed", "bot-peer-changed", "bot-direct-message-changed")
  }
}
