package app.kivio.agent;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.view.Display;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Capability for a single live display. No caller-supplied intent, task id, user or destination. */
final class DisplayTasks extends Binder {
    static final String CLIENT = "app.kivio.mobile.local";
    private static final String DESCRIPTOR = CLIENT + ".display.commands.1";
    static final int OPEN = FIRST_CALL_TRANSACTION;
    static final int HANDOFF = OPEN + 1;
    static final int BACK = HANDOFF + 1;
    // Legacy code 3 also covered failed/denied task queries. Only a new host
    // can positively attest that the API is missing and no launch was issued.
    static final int OK = 1, STALE = 2, UNSUPPORTED = 3, ACTIVE = 4, BLOCKED = 5, UNVERIFIED = 6;
    static final int NO_ENTRY = 7, DENIED = 8, NO_COMMAND = 9, COMMAND_ERROR = 10,
            COMMAND_TIMEOUT = 11, NO_ACK = 12, TRANSPORT = 13, TASK_QUERY = 14,
            CONFIRMED = 15, HOST_ERROR = 16, MISSING_TASK_API = 17;
    static final int DISPLAY_CHECK = 18, USER_CHECK = 19, LOCK_CHECK = 20, CLIENT_CHECK = 21,
            ENTRY_QUERY = 22, DISPATCH_ERROR = 23, REPLY_ERROR = 24, VERIFY_ERROR = 25,
            APP_LAUNCH_ERROR = 26, INACTIVE_USER = 27, LOCKED = 28;
    private final Context context;
    private final Display display;
    private final String lease;
    private final int uid;
    private final AtomicBoolean stopped;
    private final DisplayLaunch.LockProbe lock;
    private final AtomicBoolean busy = new AtomicBoolean();
    private String launched;
    private DisplayLaunch.Back back;
    private int backOwner;
    private boolean firstOpen = true;

    DisplayTasks(Context context, Display display, String lease, int uid, AtomicBoolean stopped,
                 DisplayLaunch.LockProbe lock) {
        this.context = context;
        this.display = display;
        this.lease = lease;
        this.uid = uid;
        this.stopped = stopped;
        this.lock = lock;
    }

    static int request(IBinder control, String lease, int action, ComponentName target) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(lease);
            data.writeString(target.flattenToString());
            // A rejected caller or expired lease must never trigger a second path.
            if (!control.transact(action, data, reply, 0)) return action == OPEN ? TRANSPORT : UNVERIFIED;
            reply.readException();
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code != OPEN && code != HANDOFF && code != BACK) return super.onTransact(code, data, reply, flags);
        if (getCallingUid() != uid || reply == null) return false;
        data.enforceInterface(DESCRIPTOR);
        if (!lease.equals(data.readString())) return false;
        String flat = data.readString();
        if (flat == null || flat.length() > 640 || data.dataAvail() != 0) return false;
        ComponentName target = ComponentName.unflattenFromString(flat);
        if (target == null || !busy.compareAndSet(false, true)) return false;
        long identity = clearCallingIdentity();
        int result;
        try {
            // Any new request retires the preceding navigation grant, even
            // when the lease check fails or the Binder response is lost.
            DisplayLaunch.Back grant = back;
            back = null;
            result = DisplayLaunch.check(session);
            if (result == OK) {
                if (code == OPEN) result = launch(target);
                else if (code == BACK) result = goBack(grant, target);
                else result = move(target.getPackageName());
            }
        } catch (Throwable unavailable) {
            android.util.Log.w("KivioDisplay", "Operation " + code + " failed: "
                    + (unavailable.getCause() == null ? unavailable : unavailable.getCause()).getClass().getSimpleName());
            result = code == OPEN ? DisplayLaunch.failure(HOST_ERROR, unavailable) : UNVERIFIED;
        } finally {
            restoreCallingIdentity(identity);
            busy.set(false);
        }
        reply.writeNoException();
        reply.writeInt(result);
        return true;
    }

    // A standalone app_process has no bound Application. Keep the host's
    // foreground-user check here, but query the keyguard in the bound app.
    private final DisplayLaunch.Session session = new DisplayLaunch.Session() {
        @Override public boolean display() {
            return !stopped.get() && display.getDisplayId() > 0 && display.isValid()
                    && display.getName().equals("Kivio Agent " + lease)
                    && (display.getFlags() & DisplayHost.REQUIRED) == DisplayHost.REQUIRED;
        }
        @Override public boolean primaryUser() {
            UserManager users = context.getSystemService(UserManager.class);
            return android.os.Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0))
                    && users.isSystemUser() && users.isUserForeground();
        }
        @Override public int lockState() throws Exception { return lock.read(); }
        @Override public boolean owner() throws PackageManager.NameNotFoundException {
            return context.getPackageManager().getPackageUid(CLIENT, 0) == uid;
        }
    };

    private boolean live() { return DisplayLaunch.check(session) == OK; }

    private int launch(ComponentName entry) {
        try {
            return launchChecked(entry);
        } catch (Exception | LinkageError failure) {
            return DisplayLaunch.failure(ENTRY_QUERY, failure);
        }
    }

    private int launchChecked(ComponentName entry) throws Exception {
        boolean initial = firstOpen;
        firstOpen = false;
        String pkg = entry.getPackageName();
        if (pkg.equals(CLIENT) || pkg.equals("android")) return DENIED;
        PackageManager pm = context.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        ActivityInfo found = null;
        for (ResolveInfo match : pm.queryIntentActivities(main, 0)) {
            ActivityInfo a = match.activityInfo;
            if (a != null && entry.getClassName().equals(a.name) && DisplayLaunch.permitted(pm, CLIENT, pkg, a)
                    && a.applicationInfo.uid >= 10000 && a.applicationInfo.uid < 100000) {
                found = a;
                break;
            }
        }
        if (found == null) return NO_ENTRY;
        int displayId = display.getDisplayId();
        int owner = found.applicationInfo.uid;
        ComponentName base = found.targetActivity == null ? entry : new ComponentName(pkg, found.targetActivity);
        Tasks tasks;
        boolean fresh;
        Set<Integer> previous = null;
        try {
            tasks = new Tasks();
            fresh = launched == null && tasks.empty(displayId);
            if (initial && fresh && DisplayLaunch.Back.APP.equals(pkg)) {
                previous = DisplayLaunch.Back.before(displayId, tasks.history());
            }
            int current = DisplayLaunch.check(session);
            if (current != OK) return current;
            if (pm.getPackageUid(pkg, 0) != owner) return STALE;
            // Check the primary task after the synchronous app-side lock
            // probe. The user may have switched apps during that round trip.
            if (tasks.onPrimary(pkg, null)) return ACTIVE;
            if (stopped.get()) return STALE;
        } catch (NoSuchMethodException | ClassNotFoundException unavailable) {
            return MISSING_TASK_API;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            // Partial task metadata is not evidence that a fallback is safe.
            return DisplayLaunch.failure(TASK_QUERY, failed);
        }
        Intent launch = Intent.makeMainActivity(entry);
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        int caller = android.os.Process.myUid();
        int result = OK;
        if (caller == android.os.Process.SYSTEM_UID) {
            ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId);
            try {
                context.startActivity(launch, options.toBundle());
            } catch (android.content.ActivityNotFoundException missing) {
                return NO_ENTRY;
            } catch (RuntimeException | LinkageError uncertain) {
                return DisplayLaunch.failure(DISPATCH_ERROR, uncertain);
            }
        } else if (caller == 0 || caller == 2000) {
            // A user service is not the Android application process. Context.startActivity
            // can attribute the request to the module package under the shell uid.
            // Use the platform activity command with a fixed argument vector instead.
            Process start;
            try {
                start = new ProcessBuilder("/system/bin/cmd", "activity", "start-activity",
                        "--user", "0", "--display", Integer.toString(displayId),
                        "-a", Intent.ACTION_MAIN, "-c", Intent.CATEGORY_LAUNCHER,
                        "-f", Integer.toString(launch.getFlags()), "-n", entry.flattenToString())
                        .redirectErrorStream(true).start();
            } catch (java.io.IOException unavailable) {
                return DisplayLaunch.failure(NO_COMMAND, unavailable);
            } catch (RuntimeException | LinkageError uncertain) {
                return DisplayLaunch.failure(DISPATCH_ERROR, uncertain);
            }
            // From this point Android may already have launched the app. No
            // failure here can select another backend or issue a second start.
            try {
                result = DisplayLaunch.await(start);
            } catch (Exception | LinkageError uncertain) {
                return DisplayLaunch.failure(REPLY_ERROR, uncertain);
            }
            if (result == NO_ACK && fresh) {
                try {
                    result = DisplayLaunch.confirm(result, true, () -> {
                        if (!live() || pm.getPackageUid(pkg, 0) != owner ||
                                tasks.onPrimary(pkg, null)) return -1;
                        Integer id = tasks.visible(displayId, pkg, entry, base);
                        return id == null ? 0 : id;
                    }, () -> Thread.sleep(90));
                } catch (Exception | LinkageError uncertain) {
                    return DisplayLaunch.failure(VERIFY_ERROR, uncertain);
                }
            }
            if (result != OK && result != CONFIRMED) return result;
        } else return DENIED;
        launched = pkg;
        if (previous != null) {
            back = DisplayLaunch.Back.bind(displayId, entry.flattenToString(), base.flattenToString(),
                    previous, tasks.history());
            backOwner = owner;
        }
        return result; // The client still has to verify the window on the exact display.
    }

    private int goBack(DisplayLaunch.Back grant, ComponentName target) throws Exception {
        if (grant == null || !DisplayLaunch.Back.APP.equals(target.getPackageName())) return STALE;
        Tasks tasks = new Tasks();
        return grant.run(display.getDisplayId(), launched, target.flattenToString(), session, () -> {
            if (context.getPackageManager().getPackageUid(DisplayLaunch.Back.APP, 0) != backOwner) return null;
            return tasks.history();
        }, id -> {
            ProcessBuilder input = new ProcessBuilder(DisplayLaunch.Back.command(id)).redirectErrorStream(true);
            if (stopped.get() || !display.isValid() || display.getDisplayId() != id) return STALE;
            return DisplayLaunch.await(input.start(), true);
        });
    }

    private int move(String pkg) throws Exception {
        if (!pkg.equals(launched)) return STALE;
        Tasks tasks = new Tasks();
        int from = display.getDisplayId();
        Integer task = tasks.visible(from, pkg);
        if (task == null || !live()) return STALE;
        java.lang.reflect.Method move = tasks.api.getMethod("moveRootTaskToDisplay", int.class, int.class);
        if (!task.equals(tasks.visible(from, pkg)) || tasks.onPrimary(pkg, null) || stopped.get()) return STALE;
        // After dispatch a lost Binder reply may mean the task already moved.
        // Consume this grant once. Only the exact same task can confirm success.
        launched = null;
        try {
            move.invoke(tasks.service, task, Display.DEFAULT_DISPLAY);
            for (int i = 0; i < 10 && live(); i++) {
                if (tasks.onPrimary(pkg, task)) return OK;
                SystemClock.sleep(65);
            }
        } catch (Exception uncertain) { return UNVERIFIED; }
        return UNVERIFIED;
    }

    /** Platform task metadata stays in the host. Only a status code returns to the app. */
    private static final class Tasks {
        final Class<?> api = Class.forName("android.app.IActivityTaskManager");
        final Object service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        Tasks() throws ReflectiveOperationException {}
        private List<?> all(int displayId) throws ReflectiveOperationException {
            return (List<?>) api.getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(service, displayId);
        }
        // Optional Android metadata. Missing or incomplete history disables
        // BACK only and must never change the ordinary launch outcome.
        List<DisplayLaunch.Back.Stack> history() {
            try {
                List<?> all = (List<?>) api.getMethod("getAllRootTaskInfos").invoke(service);
                List<DisplayLaunch.Back.Stack> result = new ArrayList<>();
                for (Object info : all) {
                    Class<?> c = info.getClass();
                    ComponentName top = (ComponentName) c.getField("topActivity").get(info);
                    ComponentName base = (ComponentName) c.getField("baseActivity").get(info);
                    result.add(new DisplayLaunch.Back.Stack(c.getField("displayId").getInt(info),
                            c.getField("taskId").getInt(info), c.getField("userId").getInt(info),
                            c.getField("numActivities").getInt(info), c.getField("visible").getBoolean(info),
                            (int[]) c.getField("childTaskIds").get(info),
                            top == null ? null : top.flattenToString(), base == null ? null : base.flattenToString()));
                }
                return result;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
        boolean empty(int displayId) {
            try { return all(displayId).isEmpty(); }
            catch (ReflectiveOperationException | RuntimeException unavailable) { return false; }
        }
        boolean onPrimary(String pkg, Integer moved) throws ReflectiveOperationException {
            for (Object info : all(Display.DEFAULT_DISPLAY)) {
                Class<?> c = info.getClass();
                if (!c.getField("visible").getBoolean(info) ||
                        c.getField("displayId").getInt(info) != Display.DEFAULT_DISPLAY) continue;
                ComponentName top = (ComponentName) c.getField("topActivity").get(info);
                ComponentName base = (ComponentName) c.getField("baseActivity").get(info);
                int id = c.getField("taskId").getInt(info);
                if (moved != null && c.getField("userId").getInt(info) != 0) continue;
                if (DisplayLaunch.primaryMatch(pkg, top == null ? null : top.getPackageName(),
                        base == null ? null : base.getPackageName(), id, moved)) return true;
            }
            return false;
        }
        Integer visible(int displayId, String pkg) throws ReflectiveOperationException {
            return visible(displayId, pkg, null, null);
        }
        Integer visible(int displayId, String pkg, ComponentName entry, ComponentName resolved) throws ReflectiveOperationException {
            if (displayId <= 0) return null;
            Integer candidate = null;
            for (Object info : all(displayId)) {
                Class<?> c = info.getClass();
                if (!c.getField("visible").getBoolean(info) || c.getField("displayId").getInt(info) != displayId) continue;
                ComponentName top = (ComponentName) c.getField("topActivity").get(info);
                if (top == null || !pkg.equals(top.getPackageName())) continue;
                int id = c.getField("taskId").getInt(info);
                ComponentName base = (ComponentName) c.getField("baseActivity").get(info);
                int[] children = (int[]) c.getField("childTaskIds").get(info);
                if (candidate != null || id <= 0 || base == null || !pkg.equals(base.getPackageName())
                        || entry != null && !entry.equals(base) && !resolved.equals(base)
                        || c.getField("userId").getInt(info) != 0 || children == null || children.length != 1
                        || children[0] != id) return null;
                candidate = id;
            }
            return candidate;
        }
    }
}
