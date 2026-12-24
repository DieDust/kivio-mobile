package app.kivio.agent;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Resolve desktop entries in both processes. Interpret only platform status
 * lines locally. No command output or task identifiers cross the lease. */
final class DisplayLaunch {
    interface LockProbe { int read() throws Exception; }
    interface Session {
        boolean display();
        boolean primaryUser();
        int lockState() throws Exception;
        boolean owner() throws Exception;
    }

    /** These checks also run before a move and on late task observations.
     * An unavailable service must never stand in for an unlocked device. */
    static int check(Session session) {
        int stage = DisplayTasks.DISPLAY_CHECK;
        try {
            if (!session.display()) return DisplayTasks.STALE;
            stage = DisplayTasks.USER_CHECK;
            if (!session.primaryUser()) return DisplayTasks.INACTIVE_USER;
            stage = DisplayTasks.LOCK_CHECK;
            int lock = session.lockState();
            if (lock == DisplayTasks.LOCKED || lock == DisplayTasks.STALE) return lock;
            // A missing, old or malformed reply must not turn into a dispatch
            // result (including a status that allows a fallback launch).
            if (lock != DisplayTasks.OK) return DisplayTasks.LOCK_CHECK;
            stage = DisplayTasks.CLIENT_CHECK;
            return session.owner() ? DisplayTasks.OK : DisplayTasks.STALE;
        } catch (Exception | LinkageError error) {
            return failure(stage, error);
        }
    }

    static int failure(int stage, Throwable error) {
        // Do not return exception messages, activity names or command output.
        for (int depth = 0; error != null && depth < 6; depth++, error = error.getCause()) {
            if (error instanceof SecurityException) return DisplayTasks.DENIED;
        }
        return stage;
    }

    static boolean enabled(boolean declared, int setting) {
        return setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && declared;
    }

    // Before dispatch, protect a visible task even when another package
    // covers its launcher. After a move, only the original task on top counts.
    static boolean primaryMatch(String pkg, String top, String base, int taskId, Integer moved) {
        if (moved == null) return pkg.equals(top) || pkg.equals(base);
        return moved > 0 && taskId == moved && pkg.equals(top);
    }

    /** One fixed, display-scoped navigation action. Only the host sees task
     * identities. Top/base prove the immediate predecessor only at depth two. */
    static final class Back {
        static final String APP = "com.twitter.android";
        static final class Stack {
            final int display, id, user, depth;
            final boolean visible;
            final int[] children;
            final String top, base;

            Stack(int display, int id, int user, int depth, boolean visible, int[] children,
                  String top, String base) {
                this.display = display;
                this.id = id;
                this.user = user;
                this.depth = depth;
                this.visible = visible;
                this.children = children;
                this.top = top;
                this.base = base;
            }
        }
        interface Read { List<Stack> current() throws Exception; }
        interface Send { int once(int display) throws Exception; }
        private final String entry, base, previousTop;
        private final int display, task;
        private boolean spent;

        private Back(String entry, Stack first) {
            this.entry = entry;
            base = first.base;
            previousTop = first.top;
            display = first.display;
            task = first.id;
        }
        private static boolean ours(String component) {
            return component != null && component.startsWith(APP + "/") && component.length() > APP.length() + 1;
        }
        static Set<Integer> before(int display, List<Stack> all) {
            if (display <= 0 || all == null || all.isEmpty()) return null;
            Set<Integer> ids = new HashSet<>();
            for (Stack s : all) {
                if (s.display == display || s.id <= 0 || s.children == null ||
                        ours(s.top) || ours(s.base)) return null;
                ids.add(s.id);
                for (int child : s.children) ids.add(child);
            }
            return ids;
        }
        private static Stack single(int display, List<Stack> all) {
            if (display <= 0 || all == null) return null;
            Stack found = null;
            for (Stack s : all) {
                if (s.display != display) {
                    if (ours(s.top) || ours(s.base)) return null;
                    continue;
                }
                if (found != null || !ours(s.top) || !ours(s.base) || s.id <= 0 || s.user != 0 ||
                        s.children == null || s.children.length != 1 || s.children[0] != s.id) return null;
                found = s;
            }
            return found;
        }
        static Back bind(int display, String entry, String resolved, Set<Integer> previous, List<Stack> all) {
            if (!ours(entry) || !ours(resolved) || previous == null || previous.isEmpty()) return null;
            Stack first = single(display, all);
            if (first == null || first.depth != 1 || previous.contains(first.id) ||
                    !(entry.equals(first.base) || resolved.equals(first.base)) ||
                    !(entry.equals(first.top) || resolved.equals(first.top))) return null;
            return new Back(entry, first);
        }
        private boolean child(Stack s) {
            return s != null && s.id == task && s.visible && s.depth == 2 && base.equals(s.base)
                    && !s.top.equals(base) && !s.top.equals(entry) && !s.top.equals(previousTop);
        }
        synchronized int run(int current, String launched, String target, Session session, Read read, Send send)
                throws Exception {
            if (spent) return DisplayTasks.STALE;
            spent = true;
            if (current != display || !APP.equals(launched) || !entry.equals(target)) return DisplayTasks.STALE;
            Stack first = single(display, read.current());
            if (!child(first)) return DisplayTasks.STALE;
            int valid = check(session);
            if (valid != DisplayTasks.OK) return valid;
            Stack last = single(display, read.current());
            if (!child(last) || !first.top.equals(last.top)) return DisplayTasks.STALE;
            // Reading task history itself crosses Binder. A pause, takeover
            // or lock in that interval must still invalidate this attempt.
            valid = check(session);
            if (valid != DisplayTasks.OK) return valid;
            // Acceptance is not evidence of the resulting page. The app must
            // observe the new window; no timeout or lost reply can resend.
            return send.once(display);
        }

        static String[] command(int id) {
            if (id <= 0) throw new IllegalArgumentException();
            return new String[]{"/system/bin/input", "-d", Integer.toString(id), "keyevent", "4"};
        }
    }

    static boolean permitted(PackageManager pm, String client, String pkg, ActivityInfo info) {
        if (info == null || !info.exported || !pkg.equals(info.packageName) ||
                info.applicationInfo == null || !info.applicationInfo.enabled ||
                info.name == null || info.name.isEmpty()) return false;
        // An app may switch launcher icons by explicitly enabling an alias
        // whose manifest default is disabled. Never launch its private target.
        ComponentName component = new ComponentName(pkg, info.name);
        return enabled(info.enabled, pm.getComponentEnabledSetting(component)) &&
                (info.permission == null || pm.checkPermission(info.permission, client) == PackageManager.PERMISSION_GRANTED);
    }

    static ComponentName entry(PackageManager pm, String client, String pkg) {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        // getLaunchIntentForPackage can prefer CATEGORY_INFO. Only use its
        // component if it is independently listed as a valid launcher entry.
        ComponentName preferred = null;
        try {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) preferred = launch.getComponent();
        } catch (RuntimeException unavailable) { /* The launcher query below remains authoritative. */ }
        ComponentName first = null;
        for (ResolveInfo match : pm.queryIntentActivities(main, 0)) {
            ActivityInfo info = match.activityInfo;
            if (!permitted(pm, client, pkg, info)) continue;
            ComponentName found = new ComponentName(pkg, info.name);
            if (found.equals(preferred)) return found;
            if (first == null) first = found;
        }
        return first;
    }

    private static final class Output implements Runnable {
        final InputStream input;
        final byte[] buffer = new byte[16384];
        int size;
        boolean complete;

        Output(InputStream input) { this.input = input; }

        @Override public void run() {
            try (InputStream in = input) {
                byte[] chunk = new byte[2048];
                boolean overflow = false;
                int count;
                while ((count = in.read(chunk)) >= 0) {
                    int keep = Math.min(count, buffer.length - size);
                    System.arraycopy(chunk, 0, buffer, size, keep);
                    size += keep;
                    if (keep < count) overflow = true;
                }
                complete = !overflow;
            } catch (IOException ignored) { complete = false; }
        }
    }

    static int await(Process process) throws InterruptedException {
        return await(process, false);
    }

    static int await(Process process, boolean back) throws InterruptedException {
        // Drain during waitFor. A verbose vendor command can fill its pipe
        // before exiting, even after Android has already launched the task.
        try {
            Output out = new Output(process.getInputStream());
            Thread reader = new Thread(out, "display-launch-status");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(back ? 1200 : 6000, TimeUnit.MILLISECONDS)) {
                if (back) process.destroyForcibly();
                return DisplayTasks.COMMAND_TIMEOUT;
            }
            reader.join(350);
            if (reader.isAlive() || !out.complete) return DisplayTasks.COMMAND_ERROR;
            if (back) return process.exitValue() == 0 && out.size == 0 ? DisplayTasks.OK : DisplayTasks.UNVERIFIED;
            return response(process.exitValue(), new String(out.buffer, 0, out.size, StandardCharsets.UTF_8));
        } finally {
            process.destroy();
        }
    }

    static int response(int exit, String output) {
        int result = exit == 0 ? DisplayTasks.OK : DisplayTasks.NO_ACK;
        for (String raw : output.split("\\n")) {
            String line = raw.trim();
            if (line.startsWith("Security exception") || line.startsWith("SecurityException") ||
                    line.startsWith("java.lang.SecurityException") || line.startsWith("Permission Denial:") ||
                    line.startsWith("Error: Activity not started, you do not have permission"))
                return DisplayTasks.DENIED;
            if (line.startsWith("Error type 3") || line.startsWith("Error: Activity class ") ||
                    line.startsWith("Error: Activity not started, unable to resolve"))
                return DisplayTasks.NO_ENTRY;
            // Delivery to a running instance / bringing its task forward are
            // acknowledgements. Keeping the previous activity is different.
            if (line.startsWith("Warning: Activity not started because") ||
                    line.startsWith("Error: Activity not started")) result = DisplayTasks.BLOCKED;
            else if (line.startsWith("Error") || line.startsWith("Exception occurred") ||
                    line.startsWith("Exception in thread")) result = DisplayTasks.COMMAND_ERROR;
            else if (exit != 0 && !line.isEmpty() && !line.startsWith("Starting: Intent") &&
                    !line.startsWith("Warning: Activity not started, intent has been delivered") &&
                    !line.startsWith("Warning: Activity not started, its current task has been brought"))
                result = DisplayTasks.COMMAND_ERROR;
        }
        return result;
    }

    interface Task { int current() throws Exception; }
    interface Pause { void briefly() throws InterruptedException; }

    /** A nonzero exit alone isn't a denial. For a fresh display only, require
     * two consecutive observations of the exact same verified task. Never
     * retry the launch or infer acceptance from an explicit denial/timeout. */
    static int confirm(int result, boolean fresh, Task task, Pause wait) throws Exception {
        if (result != DisplayTasks.NO_ACK || !fresh) return result;
        int previous = 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            if (attempt != 0) wait.briefly();
            int current = task.current();
            if (current < 0 || previous > 0 && current != previous) return result;
            if (previous > 0) return DisplayTasks.CONFIRMED;
            previous = current;
        }
        return result;
    }
}
