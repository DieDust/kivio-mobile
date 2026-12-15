package app.kivio.transport

import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// Send the probe before the shell subscription. After the snapshot arrives,
// advance a monotonic test clock to the original deadline. Without the matching
// probe_ack sent on that socket the stream must have timed out.
internal class ProbeClock {
  @Volatile private var now = 0L
  fun time() = now
  fun subscribe(stream: Stream, queue: LinkedBlockingQueue<JSONObject>, deadlineMs: Long) {
    stream.tick(checkRoute = true)
    stream.subscribe(null, true)
    check(queue.poll(12, TimeUnit.SECONDS)?.text("type") == "shell_snapshot")
    repeat(3) {
      now += deadlineMs / 3
      stream.tick()
    }
    stream.checkCurrent()
    println("PASS native ServerProbe, matching acknowledgement and shell on one socket")
  }
}

fun main() {
  val wire = Wire()
  val hosts = mutableListOf<Pair<JSONObject, Stream>>()
  try {
    repeat(2) { index ->
      val input = JSONObject(readln())
      val base = secureBase(input.text("base"))
      val descriptor = wire.probe(base, input.text("environmentId"))
      val host = json("hosts" to JSONObject()).newHost("direct", base, descriptor.text("environmentId"), descriptor.text("label"))
      val key = host.key()
      val grant = wire.issue(base, key, input.text("code"))
      var renewed = wire.issue(base, key, grant.text("access"), renew = true)
      if (index == 0) {
        println("SUSPENDED")
        check(readln() == "RESUME")
        fun failure(block: () -> Unit) = (runCatching(block).exceptionOrNull() as? Failure)?.code
        val access = renewed.text("access")
        check(failure { wire.request(base, "/api/v1/auth/ws-ticket", JSONObject(), key, access) } == "SESSION")
        check(failure { wire.issue(base, key, grant.text("access"), renew = true) } == "SESSION")
        check(failure { wire.issue(base, ProofKey(ProofKey.create()), access, renew = true) } == "PROOF")
        renewed = wire.issue(base, key, access, renew = true)
        check(renewed.text("access") != access)
        println("PASS expired direct bearer denied, only latest key-bound token renewed after simulated sleep")
      }
      check(renewed.text("sessionId") == grant.text("sessionId"))
      host.put("grant", renewed)
      val token=renewed.text("access")
      val ticket=JSONObject(wire.request(base,"/api/v1/auth/ws-ticket",JSONObject(),key,token).text).text("ticket")
      val queue=LinkedBlockingQueue<JSONObject>()
      val clock = ProbeClock()
      val ws = Stream(host.text("id"), id(), { true }, { _, _ -> }, { _, _, data -> queue.offer(JSONObject(data)) }, clock::time)
      hosts.add(host to ws)
      ws.open(wire.client,host,ticket)
      clock.subscribe(ws, queue, 18_000L)
      fun rpc(cmd: String, args: JSONObject, commandId: String? = null): String {
        val body=json("cmd" to cmd,"args" to args)
        if(commandId != null)body.put("commandId",commandId)
        return wire.request(base,"/api/v1/rpc",body,key,token).text
      }
      check(rpc("chat_get_projects",JSONObject()).contains("proj_shared"))
      val msg="msg_"+id()
      val commandId=id()
      val args=json("conversationId" to input.text("conversationId"), "content" to "LAB_SEND_ANDROID", "userMessageId" to msg,"attachments" to org.json.JSONArray())
      rpc("chat_send_message",args,commandId)
      val lookup=json("cmd" to "chat_send_message","args" to args,"commandId" to commandId)
      rpc("kivio_command_status", lookup)
      val response=JSONObject(rpc("chat_get_conversation",json("conversationId" to input.text("conversationId"))))
      val history=response.getJSONObject("conversation").getJSONArray("messages").objects()
      check(history.count { it.text("id")==msg }==1)
      check(queue.any { it.optString("type")=="chat_protocol" })
      check(queue.any { it.optString("type")=="shell_event" })
      if(index == 0) {
        check(JSONObject(wire.request(base,"/api/v1/auth/logout",JSONObject(),key,token).text).getBoolean("ok"))
        val denied=runCatching { rpc("chat_get_projects",JSONObject()) }.exceptionOrNull() as? Failure
        check(denied?.status==401)
        val revoked = runCatching { wire.issue(base, key, token, renew = true) }.exceptionOrNull() as? Failure
        check(revoked?.code == "SESSION")
      }
      println("PASS JVM host ${index+1} DPoP, rotate, WS, shell, RPC, chat, receipt lookup and delivery count")
    }
    check(hosts[0].first.text("environmentId")!=hosts[1].first.text("environmentId"))
  } finally {
    hosts.forEach { it.second.stop() }
    wire.client.dispatcher.cancelAll()
    wire.client.dispatcher.executorService.shutdownNow()
    wire.client.connectionPool.evictAll()
  }
}
