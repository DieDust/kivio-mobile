package app.kivio.agent

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Disposable offline planner accelerator. No chat text, response, tool result,
 * grammar or model weights belong here. The native producer starts with an empty
 * context and stops at the static prefix boundary, before processing user input.
 * A cache miss, storage pressure or a locked Keystore just means normal inference.
 */
internal class PlanFile(
  private val directory: File,
  engine: String,
  examples: ByteArray,
  private val authenticate: (ByteArray) -> ByteArray
) {
  private val identity = sha256().apply {
    update(engine.toByteArray())
    update(0.toByte())
  }.digest(examples)

  private fun file(count: Int): File {
    require(count in 1..896)
    val name = identity.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    return File(directory, "$name-$count.kv")
  }

  private fun tag(count: Int, bytes: ByteArray): ByteArray {
    val hash = sha256().apply {
      update(identity)
      update((count ushr 8).toByte())
      update(count.toByte())
    }.digest(bytes)
    return authenticate(hash).also { check(it.size == TAG) }
  }

  // Called on the same background inference thread as the memory cache.
  fun load(count: Int): ByteArray? = runCatching {
    val src = file(count)
    val size = src.length() - TAG
    if (size !in 1L..LIMIT.toLong()) return null
    val signature = ByteArray(TAG)
    val body = ByteArray(size.toInt())
    DataInputStream(src.inputStream()).use {
      it.readFully(signature)
      it.readFully(body)
      check(it.read() == -1)
    }
    // Never give the native sequence decoder unverified or foreign bytes.
    if (!MessageDigest.isEqual(tag(count, body), signature)) return null
    src.setLastModified(System.currentTimeMillis())
    body
  }.getOrNull()

  fun save(count: Int, bytes: ByteArray) {
    runCatching {
      if (bytes.size !in 1..LIMIT) return
      val dst = file(count)
      if (!directory.isDirectory && !directory.mkdirs()) return
      if (directory.usableSpace < 96L * 1024 * 1024) return
      val signature = tag(count, bytes)
      val tmp = File.createTempFile("public-", ".part", directory)
      try {
        tmp.outputStream().use { it.write(signature); it.write(bytes) }
        // One planner owns the cache. Keep up to four public entries and
        // leave less than 24 MiB behind, even when several contexts are used.
        var room = BUDGET - tmp.length()
        var kept = 1
        directory.listFiles()?.filter { it.isFile && it != tmp && it != dst }
          ?.sortedByDescending { it.lastModified() }?.forEach { f ->
            val length = f.length()
            if (f.extension == "kv" && kept < 4 && length <= room) {
              kept++
              room -= length
            } else if (f.extension in setOf("kv", "part") && !f.delete()) return
          }
        Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      } finally { tmp.delete() }
    }
  }

  companion object {
    private const val LIMIT = 11 * 1024 * 1024
    private const val BUDGET = 24L * 1024 * 1024
    private const val TAG = 32
    private const val ALIAS = "kivio.public.plan.v1"
    private fun sha256() = MessageDigest.getInstance("SHA-256")

    private val key: SecretKey by lazy {
      val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
      ks.getKey(ALIAS, null) as? SecretKey ?:
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
          init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setDigests(KeyProperties.DIGEST_SHA256).build())
          generateKey()
        }
    }

    // A UI-only update shouldn't make the first offline question re-evaluate
    // hundreds of fixed examples. Bind stored states to the *actual* static
    // inference runtime, weights, ABI, Android API and exact examples. An
    // installed native library is immutable within this process.
    @Volatile private var runtimeId: String? = null
    internal fun runtime(library: File, abi: String, sdk: Int): String {
      val length = library.length()
      require(library.isFile && length in 1L..64L*1024*1024 && abi.isNotBlank())
      val hash = sha256()
      var consumed = 0L
      library.inputStream().use { input ->
        val block = ByteArray(64 * 1024)
        while (true) {
          val count = input.read(block)
          if (count < 0) break
          consumed += count
          check(consumed <= length)
          hash.update(block, 0, count)
        }
      }
      check(consumed == length)
      val runtime = hash.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
      return "plan-v2:${LocalAssets.MODEL}:$abi:$sdk:$runtime"
    }

    fun publicExamples(context: Context, examples: ByteArray): PlanFile? = runCatching {
      val info = context.applicationInfo
      // Android Local extracts libkivio_local.so. On a different packaging
      // layout use an install-specific namespace, never a guessed engine ID.
      val engine = runtimeId ?: run {
        val library = File(checkNotNull(info.nativeLibraryDir), "libkivio_local.so")
        val abi = Build.SUPPORTED_ABIS.first()
        if (library.isFile) runtime(library, abi, Build.VERSION.SDK_INT)
        else {
          val apk = File(info.sourceDir)
          "install-only:${LocalAssets.MODEL}:$abi:${info.sourceDir}:${apk.length()}:${apk.lastModified()}"
        }
      }.also { runtimeId = it }
      // cacheDir is evictable and excluded from backups. codeCacheDir is
      // discarded on application updates even if the engine is identical.
      PlanFile(File(context.cacheDir, "kivio-public-planner"), engine, examples) { digest ->
        Mac.getInstance("HmacSHA256").run { init(key); doFinal(digest) }
      }
    }.getOrNull()
  }
}
