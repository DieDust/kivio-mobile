package app.kivio.agent;

import android.content.pm.ApplicationInfo;

/** Restrict preloads to launchable search/browser apps, never system services. */
public final class MenuScope {
    private MenuScope() {}
    public static boolean eligible(String name, int flags, int uid) {
        if (uid % 100000 < 10000 || name.startsWith("app.kivio.") ||
            name.equals("com.android.systemui") || name.equals("com.android.settings") ||
            name.equals("android") || name.equals("system")) return false;
        if ((flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return true;
        return name.equals("com.google.android.googlequicksearchbox") || name.equals("com.android.chrome");
    }
}
