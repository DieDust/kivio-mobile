package app.kivio.agent;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * LSPosed's explicit "system" scope. Remote preferences only carry a random
 * rendezvous string. No framework methods or permission checks are replaced.
 * This class runs inside system_server. Never exit the process or block its looper.
 */
final class SystemDisplayModule extends Binder implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String GROUP = "kivio_display_1", KEY = "probe";
    static final String INTERFACE = "app.kivio.mobile.local.display.connect.1";
    static final int ACCEPTED = 1, BUSY = 2;
    private final int appUid;
    private final String source;
    private final SharedPreferences preferences;
    private final AtomicBoolean serving = new AtomicBoolean();
    private final Probes probes = new Probes();
    private volatile Context context;

    // One reader drains the newest value. A notification during a slow
    // provider call must survive even when the original service disconnects.
    static final class Probes {
        private boolean running, pending;
        synchronized boolean offer() {
            pending = true;
            if (running) return false;
            running = true;
            return true;
        }
        synchronized boolean next() {
            running = pending;
            pending = false;
            return running;
        }
    }

    SystemDisplayModule(SharedPreferences prefs, int owner, String path) {
        appUid = owner;
        source = path;
        preferences = prefs;
    }

    void observe() {
        if (Build.VERSION.SDK_INT >= 34 && Process.myUid() == Process.SYSTEM_UID)
            preferences.registerOnSharedPreferenceChangeListener(this);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (!KEY.equals(key) || !probes.offer()) return;
        new Thread("KivioDisplayProbe") {
          @Override public void run() {
            while (probes.next()) try {
                String probe = preferences.getString(KEY, null);
                if (probe == null || probe.length() != 36) continue;
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getMethod("currentActivityThread").invoke(null);
                Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
                if (!isOwner(system)) continue;
                context = system;
                Bundle reply = new Bundle();
                reply.putBinder("host", SystemDisplayModule.this);
                system.getContentResolver().call(android.net.Uri.parse("content://" + DisplayTasks.CLIENT + ".screen"),
                        "system_host", probe, reply);
            } catch (Throwable unsupported) {
                // A probe must never disrupt boot. The app retains its other backends.
            }
          }
        }.start();
    }

    private boolean isOwner(Context system) throws Exception {
        android.content.pm.ApplicationInfo info = system.getPackageManager().getApplicationInfo(DisplayTasks.CLIENT, 0);
        return appUid == info.uid && appUid >= 10000 && appUid < 100000 && source != null
                && source.equals(info.sourceDir) && info.enabled;
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
        Context system = context;
        if (system == null || getCallingUid() != appUid || reply == null) return false;
        data.enforceInterface(INTERFACE);
        String ticket = data.readString();
        if (ticket == null || ticket.length() != 36 || data.dataAvail() != 0) return false;
        if (!serving.compareAndSet(false, true)) {
            // No worker was started. This is the only retryable response.
            reply.writeNoException();
            reply.writeInt(BUSY);
            return true;
        }
        new Thread("KivioDisplayLease") {
          @Override public void run() {
            try {
                if (isOwner(system)) DisplayHost.inSystem(system, ticket);
            } catch (Throwable unavailable) {
                // A dead app, unsupported ROM or expired ticket ends only this session.
            } finally { serving.set(false); }
          }
        }.start();
        reply.writeNoException();
        reply.writeInt(ACCEPTED);
        return true;
    }
}
