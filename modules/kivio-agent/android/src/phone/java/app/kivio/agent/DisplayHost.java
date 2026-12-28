package app.kivio.agent;

import android.content.Context;
import android.content.AttributionSource;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.net.Uri;
import android.os.*;
import android.os.Process;
import android.view.Display;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One session per user task. The per-lease command binder can dispatch a verified
 * launcher entry or return that task to the user. No shell or generic intent RPC.
 */
public final class DisplayHost extends Binder {
    private static final Uri LEASE = Uri.parse("content://app.kivio.mobile.local.screen");
    // AOSP DisplayManager system flags, Android 14+. Inspect the actual Display too:
    // vendors can ignore requested flags or refuse the per-display IME policy.
    // Let Android route user gestures from the explicit takeover preview here.
    private static final int SUPPORTS_TOUCH = 1 << 6;
    private static final int DESTROY_CONTENT = 1 << 8;
    private static final int TRUSTED = 1 << 10;
    private static final int OWN_FOCUS = 1 << 14;
    private static final int KEEP_PRIMARY_FOCUS = 1 << 16;
    static final int REQUIRED = (1 << 7) | (1 << 11) | (1 << 12);
    private final AtomicBoolean stopping = new AtomicBoolean();
    private String rootTicket;

    private DisplayHost(boolean inSystem) { }
    public DisplayHost() { this(null); }
    public DisplayHost(Context context) {
        new LeaseThread(this, context).start();
    }

    // Kept with DisplayHost$* in release. The standalone service must not
    // load a merged application Runnable that also references UI libraries.
    private static final class LeaseThread extends Thread {
        private final DisplayHost host;
        private final Context seed;

        LeaseThread(DisplayHost host, Context seed) {
            super("display-lease");
            this.host = host;
            this.seed = seed;
        }

        @Override public void run() {
            try { host.serve(seed); }
            catch (Throwable e) { System.err.println("Kivio display: " + e.getClass().getSimpleName()); }
            finally { if (Process.myUid() == 0 || Process.myUid() == 2000) System.exit(0); }
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == 16777115) {
            stopping.set(true);
            if (reply != null) reply.writeNoException();
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }
    // Android SDK shell / already-authorized local Root launch path.
    public static void main(String[] args) throws Exception {
        if (args.length != 0 || (Process.myUid() != 0 && Process.myUid() != 2000)) return;
        Looper.prepareMainLooper();
        Class<?> cls = Class.forName("android.app.ActivityThread");
        Object thread = cls.getMethod("systemMain").invoke(null);
        Context system = (Context) cls.getMethod("getSystemContext").invoke(thread);
        DisplayHost host = new DisplayHost(true);
        if (Process.myUid() == 0) {
            // Only the app-started worker receives a ticket on stdin. This
            // prevents a slow worker claiming a later request after timeout.
            byte[] bytes = new byte[36];
            new java.io.DataInputStream(System.in).readFully(bytes);
            host.rootTicket = new String(bytes, java.nio.charset.StandardCharsets.US_ASCII);
            if (!java.util.UUID.fromString(host.rootTicket).toString().equals(host.rootTicket)) return;
        }
        new LeaseThread(host, system).start();
        Looper.loop();
    }

    private static Context identity(Context seed) throws Exception {
        if (seed == null) {
            Class<?> cls = Class.forName("android.app.ActivityThread");
            Object thread = cls.getMethod("currentActivityThread").invoke(null);
            seed = (Context) cls.getMethod("getSystemContext").invoke(thread);
        }
        return seed.createPackageContext(Process.myUid() == 2000 ? "com.android.shell" : "android", 0);
    }

    // This host is a standalone, already-authorized display process. It has no
    // bound Application. WindowManagerGlobal can depend on application-only
    // caches on newer releases, even when the window service itself is alive.
    private static Object windowService() throws ReflectiveOperationException {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, Context.WINDOW_SERVICE);
        if (binder == null || !binder.isBinderAlive()) return null;
        return Class.forName("android.view.IWindowManager$Stub")
            .getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private static Object cachedWindowService() throws ReflectiveOperationException {
        return Class.forName("android.view.WindowManagerGlobal")
            .getMethod("getWindowManagerService").invoke(null);
    }

    static DisplayIsolation.Result isolateIme(Display display, AtomicBoolean stopping) {
        final int id = display.getDisplayId();
        return DisplayIsolation.connect(id, DisplayHost::windowService, DisplayHost::cachedWindowService,
            service -> {
                Class<?> type = Class.forName("android.view.IWindowManager");
                java.lang.reflect.Method set = type.getMethod("setDisplayImePolicy", int.class, int.class);
                java.lang.reflect.Method get = type.getMethod("getDisplayImePolicy", int.class);
                return new DisplayIsolation.Window() {
                    public boolean live() {
                        return !stopping.get() && display.isValid() && display.getDisplayId() == id
                            && (display.getFlags() & REQUIRED) == REQUIRED;
                    }
                    public void hide(int target) throws Exception {
                        set.invoke(service, target, DisplayIsolation.HIDDEN);
                    }
                    public int policy(int target) throws Exception {
                        return (int) get.invoke(service, target);
                    }
                };
            }, Thread::sleep);
    }

    // An SDK shell process is not a registered Application. Use the platform's
    // external provider client with the actual calling UID, like the Android
    // content command. Only Kivio's own signed-in, one-job lease is addressed.
    private static final class Client implements AutoCloseable {
        private final Object manager;
        private final IBinder token = new Binder();
        private final Object provider;
        private final AttributionSource source;
        private final Class<?> am = Class.forName("android.app.IActivityManager");
        private final Class<?> api = Class.forName("android.content.IContentProvider");
        Client() throws Exception {
            int uid = Process.myUid();
            source = new AttributionSource.Builder(uid)
                .setPackageName(uid == 2000 ? "com.android.shell" : "android").build();
            manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            Object holder = am.getMethod("getContentProviderExternal",String.class,int.class,IBinder.class,String.class)
                .invoke(manager,LEASE.getAuthority(),0,token,"kivio-display");
            provider = holder.getClass().getField("provider").get(holder);
        }
        Bundle call(Uri uri,String method,String arg,Bundle extras) throws Exception {
            return (Bundle) api.getMethod("call",AttributionSource.class,String.class,String.class,
                String.class,Bundle.class).invoke(provider,source,uri.getAuthority(),method,arg,extras);
        }
        public void close() throws Exception {
            am.getMethod("removeContentProviderExternal",String.class,IBinder.class)
                .invoke(manager,LEASE.getAuthority(),token);
        }
    }

    static void inSystem(Context system, String expected) throws Exception {
        if (Process.myUid() != Process.SYSTEM_UID || expected == null || expected.isEmpty()) return;
        DisplayHost host = new DisplayHost(true);
        Bundle claim = system.getContentResolver().call(LEASE, "open", expected, null);
        if (claim == null) return;
        host.runDisplay(system, claim, (method,key,extras) ->
                system.getContentResolver().call(LEASE, method, key, extras));
    }

    private interface LeaseClient {
        Bundle call(String method, String key, Bundle extras) throws Exception;
    }

    // A system host survives the lease. Even if the platform rejects one
    // release, drop the other handle and tell the owner the session ended.
    interface Release {
        void run() throws Exception;

        static void finish(Release display, Release surface, Release end) throws Exception {
            try {
                if (display != null) display.run();
            } finally {
                try {
                    if (surface != null) surface.run();
                } finally {
                    if (end != null) end.run();
                }
            }
        }

        static void confirm(Release display, Release surface, java.util.function.Consumer<Boolean> callback)
                throws Exception {
            boolean released = false;
            try {
                finish(display, surface, null);
                released = true;
            } finally {
                callback.accept(released);
            }
        }
    }

    private void serve(Context seed) throws Exception {
        if (Build.VERSION.SDK_INT < 34 || (Process.myUid() != 2000 && Process.myUid() != 0)) return;
        Context context = identity(seed);
        try (Client resolver = new Client()) {
        Bundle claim = resolver.call(LEASE, "open", rootTicket, null);
        if (claim == null) return;
        runDisplay(context, claim, (name,key,extras) -> resolver.call(LEASE, name, key, extras));
        }
    }

    private void runDisplay(Context context, Bundle claim, LeaseClient callback) throws Exception {
        String token = claim.getString("lease");
        Surface sink = null;
        VirtualDisplay vd = null;
        String reason = "display";
        try {
            sink = claim.getParcelable("surface", Surface.class);
            if (sink == null || !sink.isValid() || token == null) return;
            reason = "client";
            int appUid = context.getPackageManager().getPackageUid(DisplayTasks.CLIENT, 0);
            if (appUid < 10000 || appUid >= 100000) return;
            reason = "display";
            DisplayManager manager = context.getSystemService(DisplayManager.class);
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | DESTROY_CONTENT
                | TRUSTED | OWN_FOCUS | KEEP_PRIMARY_FOCUS | SUPPORTS_TOUCH;
            int width = claim.getInt("width");
            int height = claim.getInt("height");
            int density = claim.getInt("density");
            if (width < 1 || height < 1 || width > 8192 || height > 8192
                    || (long) width * height > 5000000L || density < 72 || density > 1000) return;
            vd = manager.createVirtualDisplay("Kivio Agent " + token, width, height, density, sink, flags);
            if (vd == null) return;
            Display actual = vd.getDisplay();
            int id = actual.getDisplayId();
            reason = "focus";
            if (id <= 0 || (actual.getFlags() & REQUIRED) != REQUIRED) return;
            reason = "ime_error";
            DisplayIsolation.Result isolation = isolateIme(actual, stopping);
            if (isolation != DisplayIsolation.Result.READY) {
                reason = isolation.reason;
                return;
            }
            reason = "ended";
            Bundle identity = new Bundle();
            identity.putInt("id", id);
            // Ask the existing authenticated lease for a fresh answer on every
            // check. Its periodic "active" heartbeat is never a lock grant.
            DisplayLaunch.LockProbe lock = new DisplayLaunch.LockProbe() {
                @Override public int read() throws Exception {
                    Bundle query = new Bundle();
                    query.putInt("id", id);
                    Bundle reply = callback.call("lock", token, query);
                    if (reply == null || reply.getInt("id", -1) != id) return DisplayTasks.STALE;
                    return reply.getInt("state", DisplayTasks.LOCK_CHECK);
                }
            };
            identity.putBinder("owner", new DisplayTasks(context, actual, token, appUid, stopping, lock));
            Bundle result = callback.call("ready", token, identity);
            long deadline = SystemClock.elapsedRealtime() + 910000;
            while (!stopping.get() && result != null && result.getBoolean("ok")
                    && actual.isValid() && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(400);
                result = callback.call("active", token, null);
            }
        } finally {
            stopping.set(true);
            Bundle end = new Bundle();
            end.putString("reason", reason);
            Release.confirm(vd == null ? null : vd::release, sink == null ? null : sink::release, released -> {
                end.putBoolean("released", released);
                if (token != null) {
                    try { callback.call("end", token, end); }
                    catch (Exception ignored) { /* The owner will leave the slot pending. */ }
                }
            });
        }
    }
}
