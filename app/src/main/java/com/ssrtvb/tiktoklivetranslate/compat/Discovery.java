package com.ssrtvb.tiktoklivetranslate.compat;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.util.RuntimeLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Version-independent lookup of obfuscated TikTok classes by string fingerprints.
 * Results are cached per TikTok build, so the dex scan runs once after each update.
 */
public final class Discovery {
    private static final String FILE = "tlt_index";
    private static final String NONE = "-";
    private static SharedPreferences cache;
    private static final int INDEX_SCHEMA = 2;
    private static final java.util.Set<String> paths = new java.util.LinkedHashSet<>();
    private static String hostVersion;
    private static DexFinder finder;
    /** Where compressed dex files are unpacked for the startup lookups; emptied afterwards. */
    private static java.io.File scratch;

    private Discovery() { }

    public static synchronized void init(Context context) {
        if (cache != null) return;
        ApplicationInfo info = context.getApplicationInfo();
        scratch = new java.io.File(context.getCacheDir(), "tlt_dex");
        paths.add(info.sourceDir);
        if (info.splitSourceDirs != null) {
            for (String split : info.splitSourceDirs) {
                if (!split.contains("split_config.")) paths.add(split);
            }
        }
        paths.addAll(Relocated.codePaths(context.getClassLoader()));
        long version;
        try {
            android.content.pm.PackageInfo packageInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            version = android.os.Build.VERSION.SDK_INT >= 28 ? packageInfo.getLongVersionCode() : packageInfo.versionCode;
        } catch (Exception error) {
            version = 0;
        }
        hostVersion = INDEX_SCHEMA + ":" + BuildConfig.VERSION_CODE + ":" + version;
        cache = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        Relocated.init(context.getFilesDir(), scratch);
        checkBuild();
    }

    /** A separately delivered LIVE component may add code after Application.attach. */
    public static synchronized boolean include(ClassLoader loader) {
        if (cache == null || !paths.addAll(Relocated.codePaths(loader))) return false;
        release();
        checkBuild();
        return true;
    }

    private static void checkBuild() {
        StringBuilder key = new StringBuilder(hostVersion);
        for (String path : new java.util.TreeSet<>(paths)) {
            java.io.File file = new java.io.File(path);
            key.append('|').append(path).append(':').append(file.length()).append(':').append(file.lastModified());
        }
        String build = key.toString();
        if (!build.equals(cache.getString("build", null))) {
            cache.edit().clear().putString("build", build).apply();
            RuntimeLog.log("LIVE code index refreshed for " + hostVersion);
        }
        Relocated.useBuild(build, paths);
    }

    /** Classes whose code loads {@code literal}, in dex order. */
    public static synchronized List<String> classesUsing(String literal) {
        if (cache == null) return Collections.emptyList();
        String key = "c:" + literal;
        String saved = cache.getString(key, null);
        if (saved == null) {
            long start = System.currentTimeMillis();
            java.util.Set<String> found = finder().classesUsing(literal);
            saved = found.isEmpty() ? NONE : String.join(",", found);
            cache.edit().putString(key, saved).apply();
            RuntimeLog.log("indexed \"" + literal + "\" in " + (System.currentTimeMillis() - start) + " ms: " + saved);
        }
        return NONE.equals(saved) ? Collections.emptyList() : Arrays.asList(saved.split(","));
    }

    public static synchronized List<String> methodsUsing(String literal) {
        if (cache == null) return Collections.emptyList();
        String key = "m:" + literal;
        String saved = cache.getString(key, null);
        if (saved == null) {
            java.util.Set<String> found = new java.util.LinkedHashSet<>();
            for (DexFinder.Hit hit : finder().methodsUsing(literal)) {
                found.add(hit.className + "#" + hit.methodName);
            }
            saved = found.isEmpty() ? NONE : String.join(",", found);
            cache.edit().putString(key, saved).apply();
        }
        return NONE.equals(saved) ? Collections.emptyList() : Arrays.asList(saved.split(","));
    }

    /** "class#method" entries for the calls made from {@code className#methodName}. */
    public static synchronized List<String> invokedBy(String className, String methodName) {
        if (cache == null) return Collections.emptyList();
        String key = "i:" + className + "#" + methodName;
        String saved = cache.getString(key, null);
        if (saved == null) {
            java.util.Set<String> found = new java.util.LinkedHashSet<>(finder().invokedBy(className, methodName));
            saved = found.isEmpty() ? NONE : String.join(",", found);
            cache.edit().putString(key, saved).apply();
        }
        return NONE.equals(saved) ? Collections.emptyList() : Arrays.asList(saved.split(","));
    }

    /** "class#method" entries that call the supplied method (including constructors). */
    public static synchronized List<String> methodsCalling(String className, String methodName) {
        if (cache == null) return Collections.emptyList();
        String key = "r:" + className + "#" + methodName;
        String saved = cache.getString(key, null);
        if (saved == null) {
            java.util.Set<String> found = new java.util.LinkedHashSet<>();
            for (DexFinder.Hit hit : finder().methodsCalling(className, methodName)) {
                found.add(hit.className + "#" + hit.methodName);
            }
            saved = found.isEmpty() ? NONE : String.join(",", found);
            cache.edit().putString(key, saved).apply();
        }
        return NONE.equals(saved) ? Collections.emptyList() : Arrays.asList(saved.split(","));
    }

    private static DexFinder finder() {
        if (finder == null) finder = new DexFinder(new ArrayList<>(paths), scratch);
        return finder;
    }

    /** Releases the mapped dex files once startup lookups are done, and any unpacked copies. */
    public static synchronized void release() {
        finder = null;
        Relocated.release();
        java.io.File[] files = scratch == null ? null : scratch.listFiles();
        if (files != null) for (java.io.File file : files) file.delete();
    }
}
