package app.kivio.transport

import okhttp3.HttpUrl
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.ECFieldFp
import java.security.spec.ECParameterSpec
import java.util.UUID

internal fun ByteArray.url64() = toByteString().base64Url().trimEnd('=')
internal fun String.sha256() = toByteArray().toByteString().sha256().toByteArray().url64()
internal fun id() = UUID.randomUUID().toString()

/** Canonical uncompressed P-256 point from the authenticated Host. */
internal fun hostKeyId(encoded: String): String {
  if (encoded.length != 87) fail("MISMATCH")
  val raw = encoded.decodeBase64()?.toByteArray() ?: fail("MISMATCH")
  if (raw.size != 65 || raw[0].toInt() != 4 || raw.url64() != encoded) fail("MISMATCH")
  val curve = AlgorithmParameters.getInstance("EC").apply {
    init(ECGenParameterSpec("secp256r1"))
  }.getParameterSpec(ECParameterSpec::class.java).curve
  val p = (curve.field as ECFieldFp).p
  val x = BigInteger(1, raw.copyOfRange(1, 33))
  val y = BigInteger(1, raw.copyOfRange(33, 65))
  if (x >= p || y >= p || (y * y).mod(p) != (x.pow(3) + curve.a * x + curve.b).mod(p)) fail("MISMATCH")
  return "p256:" + encoded.sha256()
}

/** Key material never crosses the native module boundary. */
internal class ProofKey(private val record: JSONObject) {
  private val jwk = record.getJSONObject("public")
  val thumbprint = """{"crv":"P-256","kty":"EC","x":"${jwk.getString("x")}","y":"${jwk.getString("y")}"}""".sha256()
  val verificationCode = thumbprint.take(8).map {
    val index = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".indexOf(it)
    "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"[index % 32]
  }.joinToString("").chunked(4).joinToString("-")

  fun proof(url: HttpUrl, method: String, token: String? = null): String {
    val header = JSONObject().put("typ", "dpop+jwt").put("alg", "ES256").put("jwk", jwk)
    val payload = JSONObject().put("htm", method)
      .put("htu", url.newBuilder().query(null).fragment(null).build().toString())
      .put("iat", System.currentTimeMillis() / 1000).put("jti", id())
    if (token != null) payload.put("ath", token.sha256())
    val content = header.toString().toByteArray().url64() + "." + payload.toString().toByteArray().url64()
    val privateBytes = checkNotNull(record.getString("private").decodeBase64()).toByteArray()
    val signature = Signature.getInstance("SHA256withECDSA")
    try {
      signature.initSign(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateBytes)))
    } finally {
      privateBytes.fill(0)
    }
    signature.update(content.toByteArray())
    // P-256's DER pair always fits the single-byte length form. JOSE expects r||s.
    val der = signature.sign()
    var offset = 2
    fun scalar(): ByteArray {
      check(der[offset++].toInt() == 2)
      val n = der[offset++].toInt()
      check(n in 1..33 && offset + n <= der.size)
      val value = BigInteger(der.copyOfRange(offset, offset + n))
      offset += n
      return pad(value)
    }
    val raw = scalar() + scalar()
    check(offset == der.size)
    return content + "." + raw.url64()
  }

  companion object {
    private fun pad(value: BigInteger): ByteArray {
      check(value.signum() >= 0 && value.bitLength() <= 256)
      return value.toString(16).padStart(64, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    fun create(): JSONObject {
      val pair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
      }.generateKeyPair()
      val point = (pair.public as ECPublicKey).w
      val jwk = JSONObject().put("kty", "EC").put("crv", "P-256")
        .put("x", pad(point.affineX).url64()).put("y", pad(point.affineY).url64())
      return JSONObject().put("private", pair.private.encoded.url64()).put("public", jwk)
    }
  }
}
