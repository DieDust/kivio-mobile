package app.kivio.agent;

import java.lang.reflect.InvocationTargetException;

/** A new display can exist in DisplayManager before WindowManager has cached
 * its IME policy. Never let a positive setter result stand in for verification. */
final class DisplayIsolation {
    static final int HIDDEN = 2;
    // Quick path is synchronous. Only wait if the policy has not settled.
    private static final int[] DELAYS_MS = {0, 16, 32, 64, 120, 200, 320};

    interface Window {
        boolean live();
        void hide(int id) throws Exception;
        int policy(int id) throws Exception;
    }
    interface Wait {
        void sleep(int millis) throws InterruptedException;
    }
    interface Service {
        Object lookup() throws Exception;
    }
    interface Bind {
        Window bind(Object service) throws Exception;
    }
    enum Result {
        READY("ready"), CLOSED("ended"), DENIED("ime_denied"), UNAVAILABLE("ime_api"),
        SERVICE("ime_service"), PENDING("ime_pending"), ERROR("ime_error");
        final String reason;
        Result(String reason) { this.reason = reason; }
    }

    private static Throwable root(Throwable error) {
        while (error instanceof InvocationTargetException && error.getCause() != null) {
            error = error.getCause();
        }
        return error;
    }

    // Only service discovery can use the alternative lookup. A permission
    // denial, missing policy method or failed readback must end the lease.
    static Result connect(int display, Service direct, Service cached, Bind bind, Wait wait) {
        if (display <= 0) return Result.CLOSED;
        Object service = null;
        for (Service source : new Service[]{ direct, cached }) {
            try {
                service = source.lookup();
                if (service != null) break;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Result.CLOSED;
            } catch (Exception | LinkageError error) {
                if (root(error) instanceof SecurityException) return Result.DENIED;
            }
        }
        if (service == null) return Result.SERVICE;
        try {
            return verify(display, bind.bind(service), wait);
        } catch (Exception | LinkageError error) {
            Throwable cause = root(error);
            if (cause instanceof SecurityException) return Result.DENIED;
            if (cause instanceof NoSuchMethodException || cause instanceof ClassNotFoundException ||
                    cause instanceof NoSuchMethodError || cause instanceof NoClassDefFoundError) {
                return Result.UNAVAILABLE;
            }
            return Result.ERROR;
        }
    }

    static Result verify(int display, Window window, Wait wait) {
        if (display <= 0) return Result.CLOSED;
        boolean requested = false;
        Result result = Result.PENDING;
        for (int delay : DELAYS_MS) {
            try {
                if (delay != 0) wait.sleep(delay);
                if (!window.live()) return Result.CLOSED;
                // If the cache has caught up we don't need another WM write.
                if (!requested || window.policy(display) != HIDDEN) {
                    window.hide(display);
                    requested = true;
                    if (window.policy(display) != HIDDEN) {
                        result = Result.PENDING;
                        continue;
                    }
                }
                return window.live() ? Result.READY : Result.CLOSED;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Result.CLOSED;
            } catch (Exception error) {
                Throwable cause = root(error);
                if (cause instanceof SecurityException) return Result.DENIED;
                if (cause instanceof NoSuchMethodException || cause instanceof ClassNotFoundException) return Result.UNAVAILABLE;
                if (!(cause instanceof IllegalArgumentException || cause instanceof IllegalStateException)) {
                    return Result.ERROR;
                }
                requested = false;
                result = Result.ERROR;
            }
        }
        return result;
    }
}
