package app.kivio.transport

import java.util.concurrent.atomic.AtomicBoolean

/**
 * A cached app or an interrupted network can leave dead idle sockets. On the
 * first new dial, drop stale idle HTTP connections before concurrent hosts can
 * pick them up. A short app switch that just probes a healthy socket does not
 * trigger cleanup. Writes, in-flight RPCs and live web sockets are not replayed.
 */
internal class ResumePool(private val discardIdle: () -> Unit) {
  private val dirty = AtomicBoolean(false)

  fun onBackground() { dirty.set(true) }

  // An abrupt loss of a live socket also invalidates idle connections on
  // that path. One dead TLS connection per retry can otherwise consume every
  // backoff interval even after the network has already recovered.
  fun onTransportLoss() { dirty.set(true) }

  // A second dial must wait for the first cleanup to finish, including on a
  // two-host resume. Do no socket I/O inside the Activity lifecycle hook.
  @Synchronized fun beforeDial() {
    if (dirty.getAndSet(false)) discardIdle()
  }
}
