package app.kivio.transport

import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.CertificateException
import okhttp3.OkHttpClient
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class LanPeerTest {
  private val pin = "ba12".repeat(16)
  private val host = "k" + pin.take(40) + ".kivio.invalid"
  private val base = "https://$host:4946"
  private fun record() = json("pin" to pin, "address" to "192.168.4.25:4946", "environmentId" to "kv_env")
  private fun read() = LanPeer.read(record(), base, "kv_env")

  @Test fun preciseLogicalOriginAndEnvironmentAreRequired() {
    assertEquals(base, read().base)
    assertEquals("192.168.4.25:4946", read().record().getString("address"))
    for (wrong in listOf(base + "/", base + "@host", base + ".net", base.replace("4946","4947"), base.replace("https:", "http:"))) {
      assertThrows(Failure::class.java) { LanPeer.read(record(), wrong) }
    }
    assertThrows(Failure::class.java) { LanPeer.read(record(), base, "other") }
    assertThrows(Failure::class.java) { LanPeer.read(record().put("pin", pin.uppercase()), base) }
    assertThrows(Failure::class.java) { LanPeer.read(record().put("pin", pin.dropLast(1)), base) }
    assertThrows(Failure::class.java) { LanPeer.read(record().put("address", "192.168.1.1:80"), base) }
  }

  @Test fun advertisementsCanOnlySuggestADifferentPrivateIpWithIdenticalPinAndPort() {
    val peer = read()
    val row = record().put("nativePairing", true).put("pin", "0".repeat(64))
    assertNull(peer.candidate(row))
    val next = peer.candidate(row.put("address","192.168.4.3:4946"))!!
    assertEquals(pin, next.pin)
    assertEquals(base, next.base)
    assertEquals(peer.environment, next.environment)
    assertEquals("192.168.4.3:4946", next.endpoint.address)
    assertNull(peer.candidate(row.put("nativePairing", "true")))
    assertNull(peer.candidate(row.put("nativePairing", true).put("environmentId", "other")))
    row.put("environmentId", "kv_env")
    for (invalid in listOf("192.168.4.3:4947", "127.0.0.1:4946", "192.168.4.3:80", "example.com:4946", "8.8.8.8:4946"))
      assertNull(peer.candidate(row.put("address", invalid)))
  }

  @Test fun dnsDoesNotLeakToOrdinaryOrProxyLookups() {
    val peer = read()
    var checks = 0
    val client = peer.client(OkHttpClient.Builder()) {
      if (++checks > 1) error("Network changed")
    }
    assertEquals(java.net.Proxy.NO_PROXY, client.proxy)
    assertEquals(listOf(peer.endpoint.ip), client.dns.lookup(host))
    assertThrows(UnknownHostException::class.java) { client.dns.lookup(host + ".attacker") }
    assertThrows(UnknownHostException::class.java) { client.dns.lookup(host) }
    assertEquals(2, checks)
  }

  @Test fun wrongKeysMissingEkuExtraCertificatesAndMissingChainsAreRejected() {
    val cert = HeldCertificate.Builder().commonName(host).addSubjectAlternativeName(host).build().certificate
    val pin = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
    val trust = QrTrust(pin)
    assertThrows(CertificateException::class.java) { trust.checkServerTrusted(null, "ECDHE_ECDSA") }
    assertThrows(CertificateException::class.java) { trust.checkServerTrusted(emptyArray(), "ECDHE_ECDSA") }
    assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(cert, cert), "ECDHE_ECDSA") }
    assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(cert), "ECDHE_ECDSA") }
    assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(cert), "") }
    assertThrows(CertificateException::class.java) { trust.checkClientTrusted(arrayOf(cert), "ECDHE_ECDSA") }
    val error = assertThrows(CertificateException::class.java) {
      QrTrust(ByteArray(32)).checkServerTrusted(arrayOf(cert), "ECDHE_ECDSA")
    }
    assertEquals("Unexpected pairing key", error.message)
  }
}
