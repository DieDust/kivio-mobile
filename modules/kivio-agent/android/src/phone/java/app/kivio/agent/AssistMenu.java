package app.kivio.agent;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.view.Menu;
import android.view.ActionMode;
import android.view.MenuItem;
import android.view.Window;

import io.github.libxposed.api.XposedModule;

/**
 * Optional, user-scoped shortcut for Android's classic overflow menu.
 * Only eligible user apps get menus. The optional system scope uses a separate listener. Never read content
 * or forward data from the foreground app, even when the shortcut is tapped.
 */
public final class AssistMenu extends XposedModule {
    private SystemDisplayModule display;
    @Override public void onSystemServerStarting(SystemServerStartingParam param) {
        if (android.os.Build.VERSION.SDK_INT < 34 || display != null) return;
        try {
            ApplicationInfo info = getModuleApplicationInfo();
            if (!DisplayTasks.CLIENT.equals(info.packageName)) return;
            display = new SystemDisplayModule(getRemotePreferences(SystemDisplayModule.GROUP), info.uid, info.sourceDir);
            display.observe();
        } catch (Throwable unsupported) { /* menu-only on frameworks without remote preferences */ }
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage() || param.getPackageName().startsWith("app.kivio.")) return;
        ApplicationInfo app = param.getApplicationInfo();
        if (!MenuScope.eligible(param.getPackageName(), app.flags, app.uid)) return;
        // Text toolbars use an ActionMode instead of the classic options panel.
        // Only attach a menu item. The module never retrieves the text or selection.
        try {
            hook(Activity.class.getMethod("onActionModeStarted", ActionMode.class)).intercept(chain -> {
                Object result = chain.proceed();
                Activity screen = (Activity) chain.getThisObject();
                ActionMode mode = (ActionMode) chain.getArg(0);
                if (mode != null && mode.getType() == ActionMode.TYPE_FLOATING &&
                        param.getPackageName().equals(screen.getPackageName())) {
                    try {
                        Menu menu = mode.getMenu();
                        if (menu != null) shortcut(screen, menu, 0x4b564f32, "交给 Kivio", "BACKGROUND");
                    } catch (RuntimeException unsupported) { /* custom toolbar */ }
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException unavailable) { /* classic menu can still work */ }
        try {
            hook(Activity.class.getMethod("onCreatePanelMenu",int.class,Menu.class)).intercept(chain -> {
                Object result = chain.proceed();
                if (!Boolean.TRUE.equals(result) || (int)chain.getArg(0) != Window.FEATURE_OPTIONS_PANEL) return result;
                Activity screen = (Activity) chain.getThisObject();
                if (!param.getPackageName().equals(screen.getPackageName())) return result;
                Menu menu = (Menu)chain.getArg(1);
                final int id = 0x4b564f32;
                if (menu != null && menu.findItem(id) == null) {
                    shortcut(screen, menu, id, "交给 Kivio", "BACKGROUND");
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            // Leave an unsupported menu unchanged.
        }
    }
    private static void shortcut(Activity screen, Menu menu, int id, String title, String action) {
        if (menu.findItem(id) != null) return;
        MenuItem item = menu.add(Menu.NONE, id, Menu.NONE, title);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        item.setOnMenuItemClickListener(ignored -> {
            try {
                // Android provides the caller identity. No extras or screen contents are sent.
                Intent launch = new Intent("app.kivio.mobile.local." + action)
                    .setClassName("app.kivio.mobile.local", "app.kivio.agent.ScopedActionActivity");
                screen.startActivityForResult(launch, 0x4b56);
                return true;
            } catch (RuntimeException unavailable) { return false; }
        });
    }
}
