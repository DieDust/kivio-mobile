package app.kivio.transport

import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The host sends a single RFC 8291 aes128gcm record. These are separate from DPoP keys. */
internal object PushCrypto {
  fun credentials(): JSONObject {
    val key = ProofKey.create()
    val point = key.getJSONObject("public")
    val encoded = byteArrayOf(4) + decode(point.text("x")) + decode(point.text("y"))
    val auth = ByteArray(16).also { SecureRandom().nextBytes(it) }
    return json("private" to key.text("private"), "p256dh" to encoded.url64(), "auth" to auth.url64())
  }

  private fun decode(s: String): ByteArray = checkNotNull(s.decodeBase64()).toByteArray()

  private fun mac(key: ByteArray, payload: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
      init(SecretKeySpec(key, "HmacSHA256"))
      doFinal(payload)
    }

  fun open(record: ByteArray, keys: JSONObject): ByteArray {
    require(record.size in 103..4096)
    val input = ByteBuffer.wrap(record)
    val salt = ByteArray(16).also { input.get(it) }
    val size = input.int
    require(size > record.size - 86 && input.get().toInt() == 65)
    val server = ByteArray(65).also { input.get(it) }
    require(server[0].toInt() == 4)
    val factory = KeyFactory.getInstance("EC")
    val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(decode(keys.text("private")))) as ECPrivateKey
    val point = ECPoint(BigInteger(1, server.copyOfRange(1,33)), BigInteger(1,server.copyOfRange(33,65)))
    val publicKey = factory.generatePublic(ECPublicKeySpec(point, privateKey.params))
    val shared = KeyAgreement.getInstance("ECDH").run {
      init(privateKey)
      doPhase(publicKey, true)
      generateSecret()
    }
    val info = "WebPush: info\u0000".toByteArray() + decode(keys.text("p256dh")) + server + byteArrayOf(1)
    val ikm = mac(mac(decode(keys.text("auth")), shared), info)
    val prk = mac(salt, ikm)
    val key = mac(prk, "Content-Encoding: aes128gcm\u0000\u0001".toByteArray()).copyOf(16)
    val nonce = mac(prk, "Content-Encoding: nonce\u0000\u0001".toByteArray()).copyOf(12)
    val decrypted = Cipher.getInstance("AES/GCM/NoPadding").run {
      init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
      doFinal(record, input.position(), input.remaining())
    }
    val end = decrypted.indexOfLast { it.toInt() != 0 }
    require(end >= 0 && decrypted[end].toInt() == 2)
    return decrypted.copyOf(end)
  }
}

internal fun pushLocator(payload: JSONObject, host: JSONObject): String? {
  if (payload.optString("environmentId") != host.text("environmentId")) return null
  val setting = host.optJSONObject("push") ?: return null
  when (payload.optString("kind")) {
    "completed" -> if (!setting.optBoolean("completed")) return null
    "failed", "question", "approval", "interrupted" -> Unit
    else -> return null
  }
  val notice = payload.optString("id")
  if (!notice.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) return null
  val refs = setting.getJSONObject("references")
  if (refs.has(notice)) return null
  val ref = id()
  refs.put(notice, json("ref" to ref, "time" to System.currentTimeMillis()))
  if (refs.length() > 128) {
    val oldest = refs.keys().asSequence().minByOrNull { refs.getJSONObject(it).getLong("time") }
    if (oldest != null) refs.remove(oldest)
  }
  return ref
}

internal fun dismissLocator(payload: JSONObject, host: JSONObject): String? {
  if (payload.optString("environmentId") != host.text("environmentId")) return null
  if (payload.optString("kind") != "dismiss") return null
  val setting = host.optJSONObject("push") ?: return null
  val notice = payload.optString("id")
  if (!notice.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) return null
  val refs = setting.getJSONObject("references")
  val existing = refs.optJSONObject(notice)
  val activeRef = existing?.takeIf { !it.optBoolean("dismissed") }?.optString("ref")?.takeIf { it.isNotEmpty() }
  val storedRef = existing?.optString("ref")?.takeIf { it.isNotEmpty() } ?: id()
  refs.put(notice, json("ref" to storedRef, "time" to System.currentTimeMillis(), "dismissed" to true))
  if (refs.length() > 128) {
    val oldest = refs.keys().asSequence().minByOrNull { refs.getJSONObject(it).getLong("time") }
    if (oldest != null) refs.remove(oldest)
  }
  return activeRef
}
