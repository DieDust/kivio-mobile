package app.kivio.transport

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.WebSocket
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Authenticator
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal class Failure(val code: String, val status: Int = 0, val retryAfter: Int? = null) : Exception(code)
internal fun fail(code: String, status: Int = 0, retryAfter: Int? = null): Nothing = throw Failure(code, status, retryAfter)
internal fun parseRetryAfterSeconds(raw: String?): Int? {
  val text = raw?.trim().orEmpty()
  if (text.isEmpty() || text.length > 6 || !text.all { it.isDigit() }) return null
  val secs = text.toIntOrNull() ?: return null
  return if (secs > 0) secs.coerceAtMost(300) else null
}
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

internal fun normalizeTlsFingerprint(raw: String): String {
  val trimmed = raw.trim()
  if (trimmed.length != 71 || !trimmed.startsWith("sha256:", ignoreCase = true)) fail("INVALID")
  val hex = trimmed.substring(7)
  if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail("INVALID")
  return "sha256:" + hex.lowercase()
}

internal fun decodeTlsFingerprintBytes(raw: String): ByteArray {
  val canonical = normalizeTlsFingerprint(raw)
  val hex = canonical.substring(7)
  val out = ByteArray(32)
  for (i in 0 until 32) {
    val hi = Character.digit(hex[i * 2], 16)
    val lo = Character.digit(hex[i * 2 + 1], 16)
    if (hi < 0 || lo < 0) fail("INVALID")
    out[i] = ((hi shl 4) or lo).toByte()
  }
  return out
}

internal fun JSONObject.optTlsFingerprint(): String? {
  val raw = opt("tlsFingerprint")
  if (raw == null || raw === JSONObject.NULL) return null
  if (raw !is String) fail("INVALID")
  val trimmed = raw.trim()
  return if (trimmed.isEmpty()) null else normalizeTlsFingerprint(trimmed)
}

/** Disable implicit transport retries too (including HTTP 408/503 follow-ups). */
private class SingleUseBody(private val bytes: ByteArray) : RequestBody() {
  override fun contentType() = "application/json".toMediaType()
  override fun contentLength() = bytes.size.toLong()
  override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
  override fun isOneShot() = true
}

internal data class RawJson(val text: String)

internal data class NetworkProxyConfig(
  val mode: String = "system",
  val url: String = "",
  val bypass: String = ""
) {
  fun toJson(): JSONObject = json("mode" to mode, "url" to url, "bypass" to bypass)

  companion object {
    val SYSTEM = NetworkProxyConfig("system", "", "")

    fun from(obj: JSONObject): NetworkProxyConfig {
      val mode = (obj.opt("mode") as? String ?: "system").trim()
      if (mode !in setOf("system", "none", "custom")) fail("INVALID")
      val url = (obj.opt("url") as? String ?: "").trim()
      val bypass = (obj.opt("bypass") as? String ?: "").trim()
      if (mode == "custom" && parseProxyAddress(url) == null) fail("INVALID")
      return NetworkProxyConfig(mode, url, bypass)
    }
  }
}

internal data class ParsedProxy(
  val scheme: String,
  val host: String,
  val port: Int,
  val username: String? = null,
  val password: String? = null
)

private fun decodePercent(input: String): String? = runCatching {
  // Replace '+' so URLDecoder does not convert literal '+' in proxy passwords into space.
  URLDecoder.decode(input.replace("+", "%2B"), "UTF-8")
}.getOrNull()

private fun parseIPv4Bytes(input: String): ByteArray? {
  val parts = input.split('.')
  if (parts.size != 4) return null
  val out = ByteArray(4)
  for (i in 0 until 4) {
    val p = parts[i]
    if (p.isEmpty() || p.length > 3 || (p.length > 1 && p[0] == '0') || !p.all { it.isDigit() }) return null
    val v = p.toIntOrNull() ?: return null
    if (v !in 0..255) return null
    out[i] = v.toByte()
  }
  return out
}

private fun parseIPv6Bytes(input: String): ByteArray? {
  var clean = input.trim().lowercase()
  if (clean.startsWith("[") && clean.endsWith("]")) clean = clean.substring(1, clean.length - 1)
  val zone = clean.indexOf('%')
  if (zone >= 0) clean = clean.substring(0, zone)
  if (clean.isEmpty()) return null

  if (clean.contains('.')) {
    val lastColon = clean.lastIndexOf(':')
    if (lastColon < 0) return null
    val v4 = parseIPv4Bytes(clean.substring(lastColon + 1)) ?: return null
    val hi = ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
    val lo = ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
    clean = clean.substring(0, lastColon + 1) + hi.toString(16) + ":" + lo.toString(16)
  }

  val halves = clean.split("::")
  if (halves.size > 2) return null
  val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
  val right = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
  if (halves.size == 1 && left.size != 8) return null
  if (halves.size == 2 && left.size + right.size >= 8) return null

  val out = ByteArray(16)
  fun putGroup(index: Int, token: String): Boolean {
    if (token.isEmpty() || token.length > 4 || !token.all { it in '0'..'9' || it in 'a'..'f' }) return false
    val v = token.toIntOrNull(16) ?: return false
    out[index * 2] = ((v ushr 8) and 0xff).toByte()
    out[index * 2 + 1] = (v and 0xff).toByte()
    return true
  }
  for (i in left.indices) if (!putGroup(i, left[i])) return null
  val offset = 8 - right.size
  for (i in right.indices) if (!putGroup(offset + i, right[i])) return null
  return out
}

private fun matchCidr(ip: ByteArray, base: ByteArray, prefix: Int): Boolean {
  if (ip.size != base.size || prefix !in 0..(ip.size * 8)) return false
  val full = prefix / 8
  val rem = prefix % 8
  for (i in 0 until full) if (ip[i] != base[i]) return false
  if (rem > 0) {
    val mask = (0xff shl (8 - rem)) and 0xff
    if (((ip[full].toInt() and 0xff) and mask) != ((base[full].toInt() and 0xff) and mask)) return false
  }
  return true
}

internal fun parseProxyAddress(raw: String): ParsedProxy? {
  var trimmed = raw.trim()
  if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 32 || it == '?' || it == '#' }) return null
  if (trimmed.endsWith('/')) trimmed = trimmed.dropLast(1)
  val sep = trimmed.indexOf("://")
  if (sep <= 0) return null
  val scheme = trimmed.substring(0, sep).lowercase()
  if (scheme !in setOf("http", "https", "socks5", "socks5h")) return null
  var authority = trimmed.substring(sep + 3)
  if (authority.isEmpty() || authority.contains('/')) return null

  var username: String? = null
  var password: String? = null
  val at = authority.lastIndexOf('@')
  if (at >= 0) {
    val userInfo = authority.substring(0, at)
    authority = authority.substring(at + 1)
    if (authority.isEmpty()) return null
    val colon = userInfo.indexOf(':')
    if (colon >= 0) {
      username = decodePercent(userInfo.substring(0, colon)) ?: return null
      password = decodePercent(userInfo.substring(colon + 1)) ?: return null
    } else {
      username = decodePercent(userInfo) ?: return null
    }
  }

  val host: String
  val portStr: String
  if (authority.startsWith('[')) {
    val close = authority.indexOf(']')
    if (close < 2) return null
    host = authority.substring(1, close).lowercase()
    val rest = authority.substring(close + 1)
    portStr = when {
      rest.isEmpty() -> ""
      rest.startsWith(':') -> rest.substring(1)
      else -> return null
    }
    if (parseIPv6Bytes(host) == null) return null
  } else {
    val colon = authority.lastIndexOf(':')
    if (colon >= 0) {
      host = authority.substring(0, colon).lowercase()
      portStr = authority.substring(colon + 1)
    } else {
      host = authority.lowercase()
      portStr = ""
    }
    if (host.isEmpty() || host.startsWith('.') || host.endsWith('.') || host.contains("..") ||
      !host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
    ) return null
  }

  val defaultPort = when (scheme) {
    "http" -> 80
    "https" -> 443
    else -> 1080
  }
  val port = if (portStr.isEmpty()) {
    defaultPort
  } else {
    if (portStr.length > 5 || !portStr.all { it.isDigit() }) return null
    val parsed = portStr.toIntOrNull() ?: return null
    if (parsed !in 1..65535) return null
    parsed
  }
  return ParsedProxy(scheme, host, port, username, password)
}

internal fun isLoopbackHost(rawHost: String): Boolean {
  var host = rawHost.trim().lowercase()
  if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length - 1)
  if (host.isEmpty()) return false
  if (host == "localhost" || host.endsWith(".localhost")) return true
  parseIPv4Bytes(host)?.let { return (it[0].toInt() and 0xff) == 127 }
  parseIPv6Bytes(host)?.let { v6 ->
    val isV6Loop = (0 until 15).all { v6[it].toInt() == 0 } && v6[15].toInt() == 1
    if (isV6Loop) return true
    val isMappedLoop = (0 until 10).all { v6[it].toInt() == 0 } &&
      (v6[10].toInt() and 0xff) == 0xff && (v6[11].toInt() and 0xff) == 0xff &&
      (v6[12].toInt() and 0xff) == 127
    if (isMappedLoop) return true
  }
  return false
}

internal fun shouldBypassProxy(rawHost: String?, bypass: String): Boolean {
  if (rawHost == null) return false
  var host = rawHost.trim().lowercase()
  if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length - 1)
  if (host.isEmpty()) return false
  if (isLoopbackHost(host)) return true

  val rules = bypass.split(Regex("[\\s,;]+")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
  if (rules.isEmpty()) return false

  val hostV4 = parseIPv4Bytes(host)
  val hostV6 = if (hostV4 == null) parseIPv6Bytes(host) else null

  for (rawRule in rules) {
    if (rawRule == "*") return true
    val slash = rawRule.indexOf('/')
    if (slash > 0) {
      val addr = rawRule.substring(0, slash)
      val prefix = rawRule.substring(slash + 1).toIntOrNull() ?: continue
      if (hostV4 != null) {
        val base = parseIPv4Bytes(addr)
        if (base != null && matchCidr(hostV4, base, prefix)) return true
      } else if (hostV6 != null) {
        val base = parseIPv6Bytes(addr)
        if (base != null && matchCidr(hostV6, base, prefix)) return true
      }
      continue
    }
    var rule = rawRule
    if (rule.startsWith("[") && rule.endsWith("]")) {
      rule = rule.substring(1, rule.length - 1)
    } else if (!rule.contains("::")) {
      val colon = rule.indexOf(':')
      if (colon > 0 && rule.substring(colon + 1).all { it.isDigit() }) rule = rule.substring(0, colon)
    }
    when {
      rule.startsWith("*.") -> {
        val suffix = rule.substring(1)
        if (suffix.length > 1 && host.endsWith(suffix)) return true
      }
      rule.startsWith(".") -> {
        val bare = rule.substring(1)
        if (bare.isNotEmpty() && (host == bare || host.endsWith(rule))) return true
      }
      host == rule -> return true
    }
  }
  return false
}

/** Wraps TCP connections to an HTTPS CONNECT proxy in verified TLS before OkHttp tunnels over it. */
private class TlsProxySocketFactory(
  private val proxyHost: String,
  private val proxyPort: Int
) : SocketFactory() {
  private val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
  private val verifier = HttpsURLConnection.getDefaultHostnameVerifier()

  private fun upgrade(plain: Socket): SSLSocket {
    val ssl = sslFactory.createSocket(plain, proxyHost, proxyPort, true) as SSLSocket
    ssl.startHandshake()
    if (!verifier.verify(proxyHost, ssl.session)) {
      runCatching { ssl.close() }
      throw SSLHandshakeException("Proxy TLS hostname mismatch")
    }
    return ssl
  }

  /** OkHttp creates an unconnected socket via createSocket() then calls connect(endpoint, timeout). */
  private inner class DeferredTlsSocket : Socket() {
    @Volatile private var active: Socket = Socket()

    override fun connect(endpoint: java.net.SocketAddress?) = connect(endpoint, 0)
    override fun connect(endpoint: java.net.SocketAddress?, timeout: Int) {
      val plain = active
      plain.connect(endpoint, timeout)
      active = upgrade(plain)
    }

    override fun bind(bindpoint: java.net.SocketAddress?) = active.bind(bindpoint)
    override fun getInetAddress(): InetAddress? = active.inetAddress
    override fun getLocalAddress(): InetAddress = active.localAddress
    override fun getPort(): Int = active.port
    override fun getLocalPort(): Int = active.localPort
    override fun getRemoteSocketAddress(): java.net.SocketAddress? = active.remoteSocketAddress
    override fun getLocalSocketAddress(): java.net.SocketAddress? = active.localSocketAddress
    override fun getInputStream() = active.getInputStream()
    override fun getOutputStream() = active.getOutputStream()
    override fun setTcpNoDelay(on: Boolean) { active.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = active.tcpNoDelay
    override fun setSoLinger(on: Boolean, linger: Int) = active.setSoLinger(on, linger)
    override fun getSoLinger(): Int = active.soLinger
    override fun sendUrgentData(data: Int) = active.sendUrgentData(data)
    override fun setOOBInline(on: Boolean) { active.oobInline = on }
    override fun getOOBInline(): Boolean = active.oobInline
    override fun setSoTimeout(timeout: Int) { active.soTimeout = timeout }
    override fun getSoTimeout(): Int = active.soTimeout
    override fun setSendBufferSize(size: Int) { active.sendBufferSize = size }
    override fun getSendBufferSize(): Int = active.sendBufferSize
    override fun setReceiveBufferSize(size: Int) { active.receiveBufferSize = size }
    override fun getReceiveBufferSize(): Int = active.receiveBufferSize
    override fun setKeepAlive(on: Boolean) { active.keepAlive = on }
    override fun getKeepAlive(): Boolean = active.keepAlive
    override fun setTrafficClass(tc: Int) { active.trafficClass = tc }
    override fun getTrafficClass(): Int = active.trafficClass
    override fun setReuseAddress(on: Boolean) { active.reuseAddress = on }
    override fun getReuseAddress(): Boolean = active.reuseAddress
    override fun close() = active.close()
    override fun shutdownInput() = active.shutdownInput()
    override fun shutdownOutput() = active.shutdownOutput()
    override fun isConnected(): Boolean = active.isConnected
    override fun isBound(): Boolean = active.isBound
    override fun isClosed(): Boolean = active.isClosed
    override fun isInputShutdown(): Boolean = active.isInputShutdown
    override fun isOutputShutdown(): Boolean = active.isOutputShutdown
  }

  override fun createSocket(): Socket = DeferredTlsSocket()
  override fun createSocket(host: String, port: Int): Socket = upgrade(Socket(host, port))
  override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
    upgrade(Socket(host, port, localHost, localPort))
  override fun createSocket(host: InetAddress, port: Int): Socket = upgrade(Socket(host, port))
  override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
    upgrade(Socket(address, port, localAddress, localPort))
}

/** Canonicalizes hostnames and compressed/expanded IPv6 literals for proxy credential lookup. */
internal fun canonicalProxyHost(rawHost: String): String {
  var clean = rawHost.trim().lowercase()
  if (clean.startsWith("[") && clean.endsWith("]")) clean = clean.substring(1, clean.length - 1)
  val zone = clean.indexOf('%')
  if (zone >= 0) clean = clean.substring(0, zone)
  parseIPv6Bytes(clean)?.let { bytes ->
    return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
  }
  return clean
}

/** Scoped SOCKS5 proxy authenticator keyed by (host, port) so multiple clients / tests stay isolated. */
private object SocksProxyAuth {
  private data class Key(val host: String, val port: Int)
  private data class Entry(val id: Long, val auth: PasswordAuthentication)

  private val entries = ConcurrentHashMap<Key, MutableList<Entry>>()
  private val installed = AtomicBoolean(false)
  private var nextId = 1L

  private fun ensureInstalled() {
    if (installed.compareAndSet(false, true)) {
      Authenticator.setDefault(object : Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? {
          // Java/Android SocksSocketImpl invokes the 6-arg Authenticator overload,
          // which leaves requestorType == SERVER and sets requestingProtocol == "SOCKS5".
          val isSocks = requestingProtocol?.startsWith("SOCKS", ignoreCase = true) == true
          if (requestorType != RequestorType.PROXY && !isSocks) return null
          val candidates = buildList {
            requestingHost?.takeIf { it.isNotBlank() }?.let { add(canonicalProxyHost(it)) }
            requestingSite?.hostAddress?.takeIf { it.isNotBlank() }?.let { add(canonicalProxyHost(it)) }
            requestingSite?.hostName?.takeIf { it.isNotBlank() }?.let { add(canonicalProxyHost(it)) }
          }.distinct()
          for (candidate in candidates) {
            val list = entries[Key(candidate, requestingPort)] ?: continue
            val found = synchronized(list) { list.lastOrNull()?.auth }
            if (found != null) return found
          }
          return null
        }
      })
    }
  }

  fun register(host: String, port: Int, user: String, pass: String): () -> Unit {
    ensureInstalled()
    val key = Key(canonicalProxyHost(host), port)
    val id = synchronized(this) { nextId++ }
    val entry = Entry(id, PasswordAuthentication(user, pass.toCharArray()))
    val list = entries.computeIfAbsent(key) { mutableListOf() }
    synchronized(list) { list.add(entry) }
    return {
      synchronized(list) {
        list.removeAll { it.id == id }
        if (list.isEmpty()) entries.remove(key, list)
      }
    }
  }
}

internal fun staleRun(status: Int, error: String) =
  (status == 409 && error in setOf("Run already finished", "This request is no longer pending", "Request expired")) ||
    (status == 400 && error == "The requested automation run is no longer active")

internal class Wire(initial: NetworkProxyConfig = NetworkProxyConfig.SYSTEM) {
  private data class PinnedKey(val fingerprint: String, val direct: Boolean)

  private val proxyLock = Any()
  @Volatile private var proxyConfig: NetworkProxyConfig = NetworkProxyConfig.SYSTEM
  @Volatile private var activeClient: OkHttpClient = buildClient(NetworkProxyConfig.SYSTEM)
  @Volatile private var directClient: OkHttpClient = buildClient(NetworkProxyConfig("none", "", ""))
  private val pinnedClients = LinkedHashMap<PinnedKey, OkHttpClient>(16, 0.75f, true)
  val client: OkHttpClient get() = activeClient
  private var socksCleanup: (() -> Unit)? = null

  init {
    if (initial != NetworkProxyConfig.SYSTEM) configureProxy(initial)
  }

  fun currentProxy(): NetworkProxyConfig = proxyConfig

  fun configureProxy(next: NetworkProxyConfig) {
    if (next.mode == "custom" && parseProxyAddress(next.url) == null) fail("INVALID")
    val parsed = if (next.mode == "custom") parseProxyAddress(next.url) else null
    val nextSocksCleanup = if (parsed != null && (parsed.scheme == "socks5" || parsed.scheme == "socks5h") &&
      !parsed.username.isNullOrEmpty()
    ) {
      SocksProxyAuth.register(parsed.host, parsed.port, parsed.username, parsed.password ?: "")
    } else null
    val built = buildClient(next, parsed)
    val oldClient: OkHttpClient
    val oldPinned: List<OkHttpClient>
    val oldCleanup: (() -> Unit)?
    synchronized(proxyLock) {
      oldClient = activeClient
      oldPinned = pinnedClients.values.toList()
      pinnedClients.clear()
      oldCleanup = socksCleanup
      proxyConfig = next
      activeClient = built
      socksCleanup = nextSocksCleanup
    }
    oldCleanup?.invoke()
    runCatching { oldClient.connectionPool.evictAll() }
    for (pinned in oldPinned) runCatching { pinned.connectionPool.evictAll() }
  }

  private fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .connectTimeout(9, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(40, TimeUnit.SECONDS)

  private fun buildClient(config: NetworkProxyConfig, parsed: ParsedProxy? = null): OkHttpClient {
    val builder = baseBuilder()
    when (config.mode) {
      "none" -> builder.proxy(Proxy.NO_PROXY)
      "custom" -> {
        val p = parsed ?: parseProxyAddress(config.url) ?: fail("INVALID")
        val type = if (p.scheme == "socks5" || p.scheme == "socks5h") Proxy.Type.SOCKS else Proxy.Type.HTTP
        builder.proxy(Proxy(type, InetSocketAddress.createUnresolved(p.host, p.port)))
        if (p.scheme == "https") {
          builder.socketFactory(TlsProxySocketFactory(p.host, p.port))
        }
        if ((p.scheme == "http" || p.scheme == "https") && !p.username.isNullOrEmpty()) {
          val cred = Credentials.basic(p.username, p.password ?: "")
          builder.proxyAuthenticator { _, response ->
            if (response.request.header("Proxy-Authorization") != null) null
            else response.request.newBuilder().header("Proxy-Authorization", cred).build()
          }
        }
      }
      else -> {} // system proxy (OkHttp default)
    }
    return builder.build()
  }

  private data class LocalChannel(val peer: LanPeer, val client: OkHttpClient)
  private val channels = ConcurrentHashMap<String, LocalChannel>()

  @Synchronized
  fun bindLan(peer: LanPeer, checkNetwork: (LanAddress) -> Unit) {
    val old = channels[peer.base]
    if (old?.peer == peer) return
    if (old != null && (old.peer.pin != peer.pin || old.peer.environment != peer.environment)) fail("MISMATCH")
    val channel = LocalChannel(peer, peer.client(baseBuilder(), checkNetwork))
    channels[peer.base] = channel
    old?.client?.connectionPool?.evictAll()
  }

  @Synchronized
  fun dropLan(base: String) {
    val old = channels.remove(base) ?: return
    old.client.dispatcher.cancelAll()
    old.client.connectionPool.evictAll()
  }

  private fun buildPinnedClient(base: OkHttpClient, expectedSha256: ByteArray): OkHttpClient {
    val trustManager = object : X509TrustManager {
      override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates not supported")
      }

      override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty()) throw CertificateException("Empty certificate chain")
        val actual = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded)
        if (!MessageDigest.isEqual(actual, expectedSha256)) {
          throw CertificateException("TLS fingerprint mismatch")
        }
      }

      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val sslContext = SSLContext.getInstance("TLS").apply {
      init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
    }
    return base.newBuilder()
      .connectionPool(ConnectionPool(2, 5, TimeUnit.MINUTES))
      .sslSocketFactory(sslContext.socketFactory, trustManager)
      .hostnameVerifier { _, session ->
        runCatching {
          val leaf = session.peerCertificates.firstOrNull() ?: return@runCatching false
          val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
          MessageDigest.isEqual(actual, expectedSha256)
        }.getOrDefault(false)
      }
      .build()
  }

  private fun clientFor(url: HttpUrl, tlsFingerprint: String? = null): OkHttpClient {
    // A QR public-key pin and a Link/manual HTTPS leaf pin are different
    // routes. Never fall back to a proxy or public DNS for a QR origin.
    if (url.host.endsWith(".kivio.invalid")) {
      if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) fail("INVALID")
      if (tlsFingerprint != null) fail("LAN_IDENTITY")
      return channels["https://" + url.host + ":" + url.port]?.client ?: fail("LAN_IDENTITY")
    }
    val cfg = proxyConfig
    val direct = cfg.mode == "custom" && shouldBypassProxy(url.host, cfg.bypass)
    if (tlsFingerprint == null) {
      return if (direct) directClient else activeClient
    }
    val canonical = normalizeTlsFingerprint(tlsFingerprint)
    val expected = decodeTlsFingerprintBytes(canonical)
    val key = PinnedKey(canonical, direct)
    var evicted: OkHttpClient? = null
    val resolved = synchronized(proxyLock) {
      pinnedClients[key]?.let { return@synchronized it }
      val base = if (direct) directClient else activeClient
      val created = buildPinnedClient(base, expected)
      if (pinnedClients.size >= MAX_PINNED_CLIENTS) {
        val eldest = pinnedClients.entries.iterator().next()
        evicted = eldest.value
        pinnedClients.remove(eldest.key)
      }
      pinnedClients[key] = created
      created
    }
    evicted?.let { runCatching { it.connectionPool.evictAll() } }
    return resolved
  }

  fun webSocketFactory(base: String, tlsFingerprint: String? = null): WebSocket.Factory =
    clientFor(endpoint(base, "/ws/v1"), tlsFingerprint)

  fun sseCall(url: HttpUrl, token: String): Call {
    val sseClient = clientFor(url).newBuilder()
      .readTimeout(75, TimeUnit.SECONDS)
      .callTimeout(0, TimeUnit.SECONDS)
      .build()
    val request = Request.Builder().url(url)
      .header("X-Remote-Client", "1")
      .header("Accept", "text/event-stream")
      .header("Cache-Control", "no-cache")
      .header("Authorization", "Bearer $token")
      .get().build()
    return sseClient.newCall(request)
  }

  fun discardIdleConnections() {
    val shared = synchronized(proxyLock) { listOf(activeClient, directClient) + pinnedClients.values }
    for (client in shared + channels.values.map { it.client }) {
      runCatching { client.connectionPool.evictAll() }
    }
  }

  fun close() {
    val c1: OkHttpClient
    val c2: OkHttpClient
    val pinned: List<OkHttpClient>
    val cleanup: (() -> Unit)?
    synchronized(proxyLock) {
      c1 = activeClient
      c2 = directClient
      pinned = pinnedClients.values.toList()
      pinnedClients.clear()
      cleanup = socksCleanup
      socksCleanup = null
    }
    cleanup?.invoke()
    channels.keys.toList().forEach(::dropLan)
    for (c in listOf(c1, c2)) {
      runCatching { c.dispatcher.cancelAll() }
      runCatching { c.connectionPool.evictAll() }
    }
    for (c in pinned) {
      runCatching { c.connectionPool.evictAll() }
    }
  }

  // Construct our own client. No RN/Expo inspection hooks, cookies, HTTP cache or logging.
  fun request(
    base: String, path: String, body: JSONObject? = null,
    key: ProofKey? = null, token: String? = null, link: Boolean = false,
    binary: Boolean = false, timeoutSeconds: Long = 40, tlsFingerprint: String? = null,
    current: () -> Unit = {}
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
    val call = clientFor(url, tlsFingerprint).newCall(request.build())
    if (timeoutSeconds < 40) call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
    call.execute().use { response ->
      current()
      if (response.code == 407) fail("PROXY_AUTH", 407)
      val retryAfter = parseRetryAfterSeconds(response.header("Retry-After"))
      val bodyIn = response.body ?: fail("INVALID", response.code)
      val type = bodyIn.contentType()?.let { it.type + "/" + it.subtype }
      if (response.code in 300..399) fail("REDIRECT", response.code)
      val limit = if (response.isSuccessful) 32L * 1024 * 1024 else 64L * 1024
      if (bodyIn.contentLength() > limit || bodyIn.source().request(limit + 1)) fail("TOO_LARGE", response.code)
      if (type == "application/octet-stream" && binary && response.isSuccessful) {
        return RawJson(json("__rawBase64" to bodyIn.byteString().base64()).toString())
      }
      if (type != "application/json") {
        val nonJsonCode = when {
          response.code == 429 -> "RATE_LIMITED"
          response.code >= 500 -> "NETWORK"
          else -> "INVALID"
        }
        val hint = if (response.code == 429 || response.code == 503) retryAfter else null
        fail(nonJsonCode, response.code, hint)
      }
      val text = bodyIn.string()
      if (!response.isSuccessful) {
        val error = runCatching { JSONObject(text) }.getOrNull() ?: fail(
          when {
            response.code == 429 -> "RATE_LIMITED"
            response.code >= 500 -> "NETWORK"
            else -> "INVALID"
          },
          response.code,
          if (response.code == 429 || response.code == 503) retryAfter else null
        )
        val code = error.optString("error")
        val reason = error.optString("reason")
        val status = response.code
        val hint = if (status == 429 || status == 503) retryAfter else null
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
        }, status, hint)
      }
      if (text.isBlank()) fail("INVALID", response.code)
      current()
      return RawJson(text)
    }
  }

  fun fetchPreview(
    base: String, path: String, timeoutSeconds: Long = 30, tlsFingerprint: String? = null
  ): String {
    if (!path.startsWith("/api/v1/preview/signed/") || path.any { it.isWhitespace() || it.code < 32 }) {
      fail("INVALID")
    }
    val url = endpoint(base, path)
    val request = Request.Builder().url(url)
      .header("X-Remote-Client", "1")
      .header("Accept", "text/html, text/plain, */*")
      .get().build()
    val call = clientFor(url, tlsFingerprint).newCall(request)
    if (timeoutSeconds < 40) call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
    call.execute().use { response ->
      if (response.code == 407) fail("PROXY_AUTH", 407)
      if (response.code in 300..399) fail("REDIRECT", response.code)
      val retryAfter = parseRetryAfterSeconds(response.header("Retry-After"))
      if (response.code == 429) fail("RATE_LIMITED", 429, retryAfter)
      if (!response.isSuccessful) fail("NETWORK", response.code, if (response.code == 503) retryAfter else null)
      val bodyIn = response.body ?: fail("INVALID", response.code)
      val limit = 16L * 1024 * 1024
      if (bodyIn.contentLength() > limit || bodyIn.source().request(limit + 1)) fail("TOO_LARGE", response.code)
      return bodyIn.string()
    }
  }

  fun testProxy(candidate: NetworkProxyConfig, target: String, tlsFingerprint: String? = null): Long {
    if (candidate.mode == "custom" && parseProxyAddress(candidate.url) == null) fail("INVALID")
    val url = target.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: fail("HTTPS")
    val probeWire = Wire(candidate)
    try {
      val request = Request.Builder().url(url)
        .header("X-Remote-Client", "1")
        .get().build()
      val call = probeWire.clientFor(url, tlsFingerprint).newCall(request)
      call.timeout().timeout(15, TimeUnit.SECONDS)
      val start = System.nanoTime()
      call.execute().use { response ->
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        if (response.code == 407) fail("PROXY_AUTH", 407)
        val retryAfter = parseRetryAfterSeconds(response.header("Retry-After"))
        if (response.code == 429) fail("RATE_LIMITED", 429, retryAfter)
        if (!response.isSuccessful) fail("NETWORK", response.code, if (response.code == 503) retryAfter else null)
        return elapsedMs.coerceAtLeast(1L)
      }
    } finally {
      probeWire.close()
    }
  }

  fun probe(
    base: String, expected: String? = null, tlsFingerprint: String? = null, timeoutSeconds: Long = 40
  ): JSONObject {
    val descriptor = JSONObject(request(
      base, "/api/v1/descriptor", timeoutSeconds = timeoutSeconds, tlsFingerprint = tlsFingerprint
    ).text)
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
    val result = request(
      host.text("base"), "/api/v1/rpc", body, host.key(), grant.text("access"),
      tlsFingerprint = host.optTlsFingerprint(), current = current
    )
    return hostKeyId(JSONObject(result.text).text("publicKey"))
  }

  /** Exchange a one-time grant, or renew only an independent direct pairing. */
  fun issue(
    base: String, key: ProofKey, grant: String, renew: Boolean = false,
    tlsFingerprint: String? = null
  ): JSONObject {
    val request = json(
      "grant_type" to if (renew) "urn:kivio:params:oauth:grant-type:dpop-renewal" else "urn:ietf:params:oauth:grant-type:token-exchange",
      "subject_token" to grant,
      "subject_token_type" to if (renew) ACCESS_TOKEN else "urn:kivio:params:oauth:token-type:environment-bootstrap",
      "requested_token_type" to ACCESS_TOKEN,
      "client_label" to "Kivio Mobile", "client_device_type" to "phone", "client_os" to "android"
    )
    val result = JSONObject(
      request(
        base, "/oauth/token", request, key, if (renew) grant else null,
        tlsFingerprint = tlsFingerprint
      ).text
    )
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
    private const val MAX_PINNED_CLIENTS = 32
  }
}
