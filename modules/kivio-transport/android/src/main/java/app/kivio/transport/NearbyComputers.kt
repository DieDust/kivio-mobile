package app.kivio.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Browse the two Kivio services only, upon a user gesture. No address ranges are probed. */
internal object NearbyComputers {
  private const val DIRECT = "_kivio-direct._tcp."
  private const val DESKTOP = "_kivio._tcp."

  private fun local(context: Context): (LanAddress) -> Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val active = cm.activeNetwork ?: fail("LAN_WIFI")
    val caps = cm.getNetworkCapabilities(active) ?: fail("LAN_WIFI")
    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) fail("LAN_WIFI")
    val links = cm.getLinkProperties(active)?.linkAddresses ?: fail("LAN_WIFI")
    return { host -> links.any { host.sameSubnet(it.address, it.prefixLength) } }
  }

  @Suppress("DEPRECATION")
  fun browse(context: Context): JSONArray {
    val accepts = local(context)
    val nsd = context.getSystemService(NsdManager::class.java) ?: fail("LAN_DISCOVERY")
    val found = ArrayBlockingQueue<NsdServiceInfo>(24)
    val failed = AtomicInteger()
    val services = listOf(DIRECT, DESKTOP)
    val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    val rows = JSONArray()
    val seen = mutableSetOf<Pair<String, String>>()
    val deadline = SystemClock.elapsedRealtime() + 2700
    try {
      for (service in services) {
        val listener = object : NsdManager.DiscoveryListener {
          override fun onDiscoveryStarted(type: String) = Unit
          override fun onDiscoveryStopped(type: String) = Unit
          override fun onStartDiscoveryFailed(type: String, code: Int) { failed.incrementAndGet() }
          override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
          override fun onServiceFound(info: NsdServiceInfo) {
            if (info.serviceType.trim('.').equals(service.trim('.'), ignoreCase = true)) found.offer(info)
          }
          override fun onServiceLost(info: NsdServiceInfo) { found.remove(info) }
        }
        try {
          nsd.discoverServices(service, NsdManager.PROTOCOL_DNS_SD, listener)
          listeners.add(listener)
        } catch (_: RuntimeException) {
          failed.incrementAndGet()
        }
      }
      // Some Android versions allow only one active resolve, even for different services.
      while (rows.length() < 12 && failed.get() < services.size) {
        val left = deadline - SystemClock.elapsedRealtime()
        if (left <= 0) break
        val item = found.poll(minOf(150L, left), TimeUnit.MILLISECONDS) ?: continue
        if (!seen.add(item.serviceType to item.serviceName)) continue
        val latch = CountDownLatch(1)
        val result = AtomicReference<NsdServiceInfo>()
        val resolver = object : NsdManager.ResolveListener {
          override fun onResolveFailed(info: NsdServiceInfo, code: Int) { latch.countDown() }
          override fun onServiceResolved(info: NsdServiceInfo) { result.set(info); latch.countDown() }
        }
        try {
          nsd.resolveService(item, resolver)
        } catch (_: RuntimeException) { continue }
        if (!latch.await((deadline - SystemClock.elapsedRealtime()).coerceIn(0, 1150), TimeUnit.MILLISECONDS)) {
          if (Build.VERSION.SDK_INT >= 34) runCatching { nsd.stopServiceResolution(resolver) }
          continue
        }
        val info = result.get() ?: continue
        val ips = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        val target = ips.mapNotNull { LanAddress.of(it, info.port) }.firstOrNull(accepts) ?: continue
        fun txt(key: String) = info.attributes[key]?.toString(Charsets.UTF_8).orEmpty()
        val direct = item.serviceType.trim('.').equals(DIRECT.trim('.'), ignoreCase = true)
        rows.put(json("address" to target.address, "environmentId" to txt("env_id"),
          "label" to txt("label"), "platform" to txt("os"),
          "nativePairing" to (direct && txt("mobile_tls") == "1")))
      }
      if (failed.get() == services.size) fail("LAN_DISCOVERY")
      return rows
    } catch (e: InterruptedException) {
      Thread.currentThread().interrupt()
      fail("LAN_DISCOVERY")
    } catch (e: RuntimeException) {
      fail("LAN_DISCOVERY")
    } finally {
      listeners.forEach { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
    }
  }

  fun checkLocal(context: Context, target: LanAddress) {
    if (!local(context)(target)) fail("LAN_SUBNET")
  }
}
