package app.kivio.transport

import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.json.JSONObject

/**
 * A Kivio Direct QR conveys a per-installation TLS public key, not the Host's
 * DPoP account key. Keep both checks: the Host is STILL verified by
 * bindIdentity, independent of the route via which we reached it.
 */
internal data class LanPeer private constructor(
  val endpoint: LanAddress, val environment: String, val pin: String,
) {
  val name get() = "k" + pin.take(40) + ".kivio.invalid"
  val base get() = "https://$name:" + endpoint.port
  fun record() = json("environmentId" to environment, "address" to endpoint.address, "pin" to pin)

  /** DNS-SD may suggest a DHCP change, never an origin, key or port change. */
  fun candidate(row: JSONObject): LanPeer? {
    if (row.opt("nativePairing") != true || row.opt("environmentId") != environment) return null
    val address = LanAddress.parse(row.optString("address")) ?: return null
    if (address == endpoint || address.port != endpoint.port) return null
    return LanPeer(address, environment, pin)
  }

  fun client(builder: OkHttpClient.Builder, checkNetwork: (LanAddress) -> Unit): OkHttpClient {
    val trust = QrTrust(pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf(trust), null)
    return builder
      // This pool is created from an empty builder, never shared with Link or
      // ordinary direct HTTPS. Keep the platform hostname verifier enabled.
      .sslSocketFactory(context.socketFactory, trust)
      .protocols(listOf(Protocol.HTTP_1_1))
      .proxy(Proxy.NO_PROXY)
      .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
          if (hostname != name) throw UnknownHostException()
          try { checkNetwork(endpoint) } catch (_: Exception) { throw UnknownHostException() }
          return listOf(endpoint.ip)
        }
      })
      .connectTimeout(4, TimeUnit.SECONDS)
      .build()
  }

  companion object {
    private val pinPattern = Regex("[0-9a-f]{64}")
    private val environmentPattern = Regex("[A-Za-z0-9_-]{1,128}")

    fun read(data: JSONObject, expectedBase: String, expectedEnvironment: String? = null): LanPeer {
      val address = LanAddress.parse(data.text("address")) ?: fail("INVALID")
      val env = data.text("environmentId")
      val pin = data.text("pin")
      if (address.port < 1024 || !pinPattern.matches(pin) || !environmentPattern.matches(env)) fail("INVALID")
      val peer = LanPeer(address, env, pin)
      if (peer.base != expectedBase || (expectedEnvironment != null && expectedEnvironment != env)) fail("MISMATCH")
      return peer
    }
  }
}

/**
 * Trust exactly the QR-selected, self-signed end entity. No TOFU and no
 * fallback to the public CA store after a mismatch. Device trust is not
 * changed. The server must also prove possession of this key in TLS.
 */
internal class QrTrust(private val expected: ByteArray) : X509TrustManager {
  init { require(expected.size == 32) }

  override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
  override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
    throw CertificateException("Client authentication not supported")
  }

  override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
    val cert = chain?.singleOrNull() ?: throw CertificateException("Expected exactly one server certificate")
    if (authType.isNullOrBlank()) throw CertificateException("Missing authentication type")
    try {
      val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
      if (!MessageDigest.isEqual(expected, fingerprint)) throw CertificateException("Unexpected pairing key")
      cert.checkValidity()
      if (cert.subjectX500Principal != cert.issuerX500Principal || cert.basicConstraints >= 0 ||
          cert.keyUsage?.firstOrNull() != true ||
          cert.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.1") != true) {
        throw CertificateException("Invalid server certificate")
      }
      cert.verify(cert.publicKey)
      val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null, null)
        setCertificateEntry("kivio-direct", cert)
      }
      val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
      factory.init(anchors)
      factory.trustManagers.filterIsInstance<X509TrustManager>().single()
        .checkServerTrusted(arrayOf(cert), authType)
    } catch (e: CertificateException) {
      throw e
    } catch (e: Exception) {
      throw CertificateException("Invalid direct pairing", e)
    }
  }
}
