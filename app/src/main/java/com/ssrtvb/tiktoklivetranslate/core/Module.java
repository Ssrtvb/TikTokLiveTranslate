package com.ssrtvb.tiktoklivetranslate.core;

import android.app.Application;
import android.content.Context;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.compat.Discovery;
import com.ssrtvb.tiktoklivetranslate.util.RuntimeLog;

import java.util.concurrent.atomic.AtomicBoolean;

/** Starts only this module's translation and settings inside supported TikTok processes. */
public final class Module {
    private static final String[] TARGETS = {"com.zhiliaoapp.musically", "com.ss.android.ugc.trill"};
    private static final AtomicBoolean LOADED = new AtomicBoolean();
    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private Module() { }

    public static boolean targets(String packageName) {
        return TARGETS[0].equals(packageName) || TARGETS[1].equals(packageName);
    }

    public static void load(String packageName, String processName, ClassLoader loader) {
        if (!targets(packageName) || !LOADED.compareAndSet(false, true)) return;
        // A settings activity can be created in any host process. Feature hooks belong only
        // to the main process, where the LIVE activity and its dialogs actually run.
        run("settings host", SettingsEntry::installHost);
        if (!packageName.equals(processName)) return;
        Hooks.findAndHook(Application.class, "attach", Context.class, new Hooks.Hook() {
            @Override protected void after(Hooks.Call call) {
                if (STARTED.compareAndSet(false, true)) {
                    startup((Application) call.thisObject, loader);
                }
            }
        });
    }

    /** All state is owned by this module, using TikTok's application context. */
    private static void startup(Application app, ClassLoader loader) {
        run("runtime log", () -> RuntimeLog.attach(app));
        run("code index", () -> Discovery.init(app));
        // Each step remains isolated: a TikTok UI change must not prevent other hooks
        // or the framework's settings shortcut from being installed.
        run("settings entry", () -> SettingsEntry.install(app, loader));
        run("LIVE translation", () -> LiveTranslation.install(app, loader));
        run("code index release", Discovery::release);
        RuntimeLog.log(BuildConfig.VERSION_NAME + " started in " + app.getPackageName());
    }

    private static void run(String name, Runnable task) {
        try {
            task.run();
        } catch (Throwable error) {
            RuntimeLog.log(name + " unavailable: " + error);
        }
    }
}
