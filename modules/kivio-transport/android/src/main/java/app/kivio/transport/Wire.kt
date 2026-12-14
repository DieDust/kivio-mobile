package app.kivio.transport

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class Failure(val code: String, val status: Int = 0) : Exception(code)
internal fun fail(code: String, status: Int = 0): Nothing = throw Failure(code, status)
internal fun JSONObject.text(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() } ?: fail("INVALID")
internal fun JSONObject.records() = keys().asSequence().map { getJSONObject(it) }.toList()
internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().also { obj ->
  for ((key, value) in fields) obj.put(key, value ?: JSONObject.NULL)
}

internal fun secureBase(input: String): String {
  val raw = input.trim()
  if (!raw.startsWith("https://", true) || raw.any { it.isWhitespace() || it in "\\?#@" || it.code < 32 }) fail("HTTPS")
  val url = raw.toHttpUrlOrNull() ?: fail("HTTPS")
  if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
    url.query != null || url.fragment != null || url.encodedPath.contains("%") ||
    url.encodedPath.trimEnd('/') != raw.drop(8).substringAfter('/', "").trim('/').let { if (it.isEmpty()) "" else "/$it" }
  ) fail("HTTPS")
  return url.toString().trimEnd('/')
}

internal fun endpoint(base: String, path: String): HttpUrl =
  (base + path).toHttpUrlOrNull()?.takeIf { it.isHttps } ?: fail("HTTPS")

/** Disable implicit transport retries too (including HTTP 408/503 follow-ups). */
private class SingleUseBody(private val bytes: ByteArray) : RequestBody() {
  override fun contentType() = "application/json".toMediaType()
  override fun contentLength() = bytes.size.toLong()
  override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
  override fun isOneShot() = true
}

internal data class RawJson(val text: String)

internal fun staleRun(status: Int, error: String) =
  (status == 409 && error in setOf("Run already finished", "This request is no longer pending", "Request expired")) ||
    (status == 400 && error == "The requested automation run is no longer active")

internal class Wire {
  val client = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .connectTimeout(9, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(40, TimeUnit.SECONDS).build()

  // Construct our own client. No RN/Expo inspection hooks, cookies, HTTP cache or logging.
  fun request(
    base: String, path: String, body: JSONObject? = null,
    key: ProofKey? = null, token: String? = null, link: Boolean = false,
    binary: Boolean = false, timeoutSeconds: Long = 40, current: () -> Unit = {}
  ): RawJson {
    val url = endpoint(base, path)
    val method = if (body == null) "GET" else "POST"
    val request = Request.Builder().url(url)
      .header("X-Remote-Client", "1")
      .header("Accept", "application/json")
      .method(method, body?.let {
        val bytes = it.toString().toByteArray()
        if (bytes.size > 16 * 1024 * 1024) fail("TOO_LARGE")
        SingleUseBody(bytes)
      })
    if (token != null) request.header("Authorization", (if (link) "Bearer " else "DPoP ") + token)
    if (key != null) request.header("DPoP", key.proof(url, method, token))
    current()
    val call = client.newCall(request.build())
    if (timeoutSeconds < 40) call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
    call.execute().use { response ->
      current()
      val bodyIn = response.body ?: fail("INVALID", response.code)
      val type = bodyIn.contentType()?.let { it.type + "/" + it.subtype }
      if (response.code in 300..399) fail("REDIRECT", response.code)
      val limit = if (response.isSuccessful) 32L * 1024 * 1024 else 64L * 1024
      if (bodyIn.contentLength() > limit || bodyIn.source().request(limit + 1)) fail("TOO_LARGE", response.code)
      if (type == "application/octet-stream" && binary && response.isSuccessful) {
        return RawJson(json("__rawBase64" to bodyIn.byteString().base64()).toString())
      }
      if (type != "application/json") fail(if (response.code >= 500) "NETWORK" else "INVALID", response.code)
      val text = bodyIn.string()
      if (!response.isSuccessful) {
        val error = runCatching { JSONObject(text) }.getOrNull() ?: fail("INVALID", response.code)
        val code = error.optString("error")
        val reason = error.optString("reason")
        val status = response.code
        // Never forward arbitrary server messages, which may include request credentials.
        fail(when {
          status >= 500 || status == 408 -> "NETWORK"
          staleRun(status, code) -> "STALE_RUN"
          status == 400 && code == "Command previously rejected" -> "REQUEST_REJECTED"
          status == 409 -> "CONFLICT"
          status == 429 -> "RATE_LIMITED"
          error.optString("dpopFailureReason") == "clock_skew" -> "CLOCK"
          code == "invalid_dpop_proof" || code == "invalid_dpop" -> "PROOF"
          code == "authorization_pending" -> "PENDING"
          code == "slow_down" -> "SLOW"
          code == "approval_pending" -> "APPROVAL"
          code in listOf("invalid_credential", "already_used") -> "PAIRING"
          code == "expired_token" -> "EXPIRED"
          code == "access_denied" -> "DENIED"
          reason == "environment_link_not_found" || code == "session_revoked" -> "REVOKED"
          code in listOf("session_expired_or_revoked", "invalid_or_expired_token", "session_expired") -> "SESSION"
          link && (status == 401 || code == "invalid_grant") -> "LOGIN"
          status == 401 -> "DENIED"
          status in listOf(400, 403, 422) && error.has("error") -> "REJECTED"
          else -> "INVALID"
        }, status)
      }
      if (text.isBlank()) fail("INVALID", response.code)
      current()
      return RawJson(text)
    }
  }

  fun probe(base: String, expected: String? = null): JSONObject {
    val descriptor = JSONObject(request(base, "/api/v1/descriptor").text)
    val env = descriptor.text("environmentId")
    if (expected != null && env != expected) fail("MISMATCH")
    val version = descriptor.opt("protocolVersion")
    if (version != 1) fail("UPGRADE")
    val platform = descriptor.getJSONObject("platform")
    return json(
      "environmentId" to env, "label" to descriptor.text("label"),
      "protocolVersion" to version, "serverVersion" to descriptor.text("serverVersion"),
      "platform" to json(
        "os" to platform.text("os"), "arch" to platform.text("arch"),
        "machine" to (platform.opt("machine") as? String)
      ),
      "capabilities" to descriptor.getJSONObject("capabilities")
    )
  }

  // The public descriptor and WS hello carry only an environment ID. This
  // authenticated read returns the Host's persisted signing key even when
  // notifications are off. No subscription, endpoint or Link key is involved.
  fun hostKey(host: JSONObject, current: () -> Unit = {}): String? {
    val grant = host.getJSONObject("grant")
    val scopes = grant.getJSONArray("scopes")
    if ((0 until scopes.length()).none { scopes.getString(it) == "environment:full" }) return null
    val body = json("cmd" to "device_push_key", "args" to JSONObject())
    val result = request(host.text("base"), "/api/v1/rpc", body, host.key(), grant.text("access"), current = current)
    return hostKeyId(JSONObject(result.text).text("publicKey"))
  }

  /** Exchange a one-time grant, or renew only an independent direct pairing. */
  fun issue(base: String, key: ProofKey, grant: String, renew: Boolean = false): JSONObject {
    val request = json(
      "grant_type" to if (renew) "urn:kivio:params:oauth:grant-type:dpop-renewal" else "urn:ietf:params:oauth:grant-type:token-exchange",
      "subject_token" to grant,
      "subject_token_type" to if (renew) ACCESS_TOKEN else "urn:kivio:params:oauth:token-type:environment-bootstrap",
      "requested_token_type" to ACCESS_TOKEN,
      "client_label" to "Kivio Mobile", "client_device_type" to "phone", "client_os" to "android"
    )
    val result = JSONObject(request(base, "/oauth/token", request, key, if (renew) grant else null).text)
    if (result.text("token_type") != "DPoP") fail("INVALID")
    val ttl = result.getLong("expires_in")
    if (ttl !in 1L..86400L) fail("INVALID")
    return json(
      "access" to result.text("access_token"), "sessionId" to result.text("sessionId"),
      "scopes" to JSONArray(result.text("scope").split(" ").filter { it.isNotBlank() }),
      "expires" to System.currentTimeMillis() + ttl * 1000
    )
  }

  companion object {
    private const val ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token"
  }
}
