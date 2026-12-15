package app.kivio.transport

import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal interface AuthorizationStore {
  fun vault(): JSONObject
  fun <T> update(block: (JSONObject) -> T): T
}

/** No storage keys from JS are ever interpreted as filenames or credentials. */
internal class PrivateFiles private constructor(noBackup: File) : AuthorizationStore {
  companion object {
    private val instances = mutableMapOf<File, PrivateFiles>()
    @Synchronized fun shared(noBackup: File) = instances.getOrPut(noBackup) { PrivateFiles(noBackup) }
  }

  private val credentials = File(noBackup, "kivio-auth")
  private val data = File(noBackup, "kivio-data")
  private val auth = File(credentials, "authorizations.json")
  private val proxy = File(credentials, "network-proxy.json")
  private val fileLock = Any()

  private fun ensure(dir: File) {
    if (!dir.isDirectory && !dir.mkdir()) check(dir.isDirectory)
    Os.chmod(dir.path, 448) // 0700
    check(Os.stat(dir.path).st_mode and 511 == 448)
  }

  private fun read(file: File): String? {
    ensure(file.parentFile!!)
    if (!file.exists()) return null
    Os.chmod(file.path, 384) // 0600
    check(Os.stat(file.path).st_mode and 511 == 384)
    return file.readText()
  }

  private fun replace(file: File, value: String?) {
    val dir = file.parentFile!!
    ensure(dir)
    if (value == null) {
      if (file.exists()) check(file.delete())
    } else {
      val tmp = File(dir, file.name + ".new")
      try {
        if (tmp.exists()) check(tmp.delete())
        check(tmp.createNewFile())
        Os.chmod(tmp.path, 384)
        FileOutputStream(tmp).use {
          it.write(value.toByteArray())
          it.fd.sync()
        }
        Os.rename(tmp.path, file.path)
        check(Os.stat(file.path).st_mode and 511 == 384)
      } finally {
        if (tmp.exists()) check(tmp.delete())
      }
    }
    val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
    try { Os.fsync(fd) } finally { Os.close(fd) }
  }

  @Synchronized override fun vault(): JSONObject = read(auth)?.let { raw ->
    JSONObject(raw).apply {
      check(getInt("schema") == 1)
      getJSONObject("hosts")
    }
  } ?: JSONObject().put("schema", 1).put("hosts", JSONObject())

  @Synchronized override fun <T> update(block: (JSONObject) -> T): T {
    val snapshot = vault()
    val result = block(snapshot)
    replace(auth, snapshot.toString())
    return result
  }

  @Synchronized fun loadProxy(): String? = read(proxy)
  @Synchronized fun saveProxy(value: String?) = replace(proxy, value)

  private fun business(key: String) = File(data, key.sha256() + ".json")
  fun load(key: String) = synchronized(fileLock) { read(business(key)) }
  fun save(key: String, value: String?) = synchronized(fileLock) { replace(business(key), value) }
}
