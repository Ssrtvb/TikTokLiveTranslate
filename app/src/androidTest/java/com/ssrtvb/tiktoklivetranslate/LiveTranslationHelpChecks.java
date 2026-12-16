package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.check;

/** Real English settings/help navigation with process-scoped larger text and no requests. */
final class LiveTranslationHelpChecks {
    private final Instrumentation instrumentation;
    private ModSettingsActivity activity;
    private Resources fontResources;
    private Configuration originalConfiguration;
    private final DisplayMetrics originalMetrics = new DisplayMetrics();
    private boolean originalSaving;
    private boolean savingCaptured;

    private LiveTranslationHelpChecks(Instrumentation instrumentation) { this.instrumentation = instrumentation; }

    static void run(Instrumentation instrumentation) throws Exception {
        new LiveTranslationHelpChecks(instrumentation).run();
    }

    @SuppressWarnings("deprecation")
    private void run() throws Exception {
        Application application = (Application) instrumentation.getTargetContext().getApplicationContext();
        Application.ActivityLifecycleCallbacks largeText = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity candidate, Bundle state) {
                if (!(candidate instanceof ModSettingsActivity)) return;
                fontResources = candidate.getResources();
                originalConfiguration = new Configuration(fontResources.getConfiguration());
                originalMetrics.setTo(fontResources.getDisplayMetrics());
                Configuration configuration = new Configuration(originalConfiguration);
                configuration.fontScale = 1.3f;
                fontResources.updateConfiguration(configuration, originalMetrics);
            }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityResumed(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        };
        String before = ui(() -> {
            AiTranslationSettings.init(instrumentation.getTargetContext());
            application.registerActivityLifecycleCallbacks(largeText);
            return AiTranslationSettings.exportPublic();
        });
        try {
            Intent intent = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "en")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, false);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(intent);
            await(() -> activity.hasWindowFocus());
            ui(() -> {
                Field saving = field("saving");
                originalSaving = saving.getBoolean(null);
                savingCaptured = true;
                saving.setBoolean(null, true);
                check(Math.abs(activity.getResources().getConfiguration().fontScale - 1.3f) < .01f,
                        "English settings really use the scoped larger font");
                TextView label = text(page(), "Translation history settings");
                check(label.getTextSize() > 16 * activity.getResources().getDisplayMetrics().density * 1.15f,
                        "larger font increases actual production label pixels");
                for (String group : new String[]{"Incoming comments", "Composer translation", "Display and history", "General settings"})
                    text(page(), group);
                return null;
            });
            screenshot("main");
            click("Translation history settings");
            ui(() -> {
                text(page(), "Record limit");
                text(page(), AiTranslationSettings.displayRecordLimit() + " records");
                text(page(), "When to clear");
                text(page(), AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit()
                        ? "Clear when leaving the live room" : "Keep until the TikTok process ends");
                layouts(page(), false);
                return null;
            });
            screenshot("history");
            click("Record limit");
            ui(() -> {
                int limit = AiTranslationSettings.displayRecordLimit();
                String selected = limit == 10000 ? "10000 (default)"
                        : Arrays.asList(1000, 5000, 20000, 50000).contains(limit) ? Integer.toString(limit) : "Custom";
                check(clickable(text((View) field("sheet").get(activity), selected)).isSelected(),
                        "English record selector shows the current selection");
                activity.onBackPressed();
                return null;
            });
            click("When to clear");
            ui(() -> {
                String selected = AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit()
                        ? "Clear when leaving the live room (default)" : "Keep until the TikTok process ends";
                check(clickable(text((View) field("sheet").get(activity), selected)).isSelected(),
                        "English cleanup selector shows the current selection");
                activity.onBackPressed();
                return null;
            });
            View history = ui(this::page);
            click("About history retention");
            ui(() -> {
                for (String section : new String[]{"History retention", "What is retained", "When records clear", "Count and capacity", "Memory only"})
                    text(page(), section);
                layouts(page(), true);
                return null;
            });
            screenshot("help");
            back();
            ui(() -> { check(page() == history, "history help returns to the same settings page"); return null; });
            back();
            click("Translation prompt");
            EditText editor = ui(() -> first(page(), EditText.class));
            String draft = "Unsaved prompt {targetLanguage}";
            ui(() -> { check(editor != null, "prompt editor is present"); editor.setText(draft); editor.setSelection(2, 9); return null; });
            click("Using prompts");
            ui(() -> { text(page(), "Rules that remain active"); layouts(page(), true); return null; });
            back();
            ui(() -> {
                check(first(page(), EditText.class) == editor && draft.contentEquals(editor.getText()),
                        "returning from help preserves the unsaved prompt editor and draft");
                check(editor.getSelectionStart() == 2 && editor.getSelectionEnd() == 9, "help preserves the prompt selection");
                return null;
            });
            back();
            click("More");
            click("Usage help");
            ui(() -> {
                for (String group : new String[]{"Getting started", "Comments and composer", "Display and history", "Services and troubleshooting"})
                    text(page(), group);
                layouts(page(), true);
                return null;
            });
            View index = ui(this::page);
            click("History retention");
            ui(() -> { text(page(), "Count and capacity"); layouts(page(), true); return null; });
            back();
            ui(() -> { check(page() == index, "shared history help returns to its directory"); return null; });
        } finally {
            ui(() -> {
                application.unregisterActivityLifecycleCallbacks(largeText);
                if (activity != null) activity.finish();
                if (savingCaptured) field("saving").setBoolean(null, originalSaving);
                if (fontResources != null) fontResources.updateConfiguration(originalConfiguration, originalMetrics);
                check(before.equals(AiTranslationSettings.exportPublic()), "English help navigation never changes saved settings");
                return null;
            });
        }
    }

    private void click(String label) throws Exception {
        ui(() -> {
            View target = clickable(text(page(), label));
            target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), true);
            check(target.performClick(), "English control is clickable: " + label);
            return null;
        });
        instrumentation.waitForIdleSync();
    }

    private void back() throws Exception {
        ui(() -> { activity.onBackPressed(); return null; });
        instrumentation.waitForIdleSync();
    }

    @SuppressWarnings("unchecked")
    private View page() throws Exception { return ((ArrayDeque<View>) field("pages").get(activity)).peek(); }
    private static Field field(String name) throws Exception {
        Field field = ModSettingsActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    private static View clickable(View view) {
        while (view != null && !view.isClickable()) view = view.getParent() instanceof View ? (View) view.getParent() : null;
        check(view != null && view.isShown(), "visible clickable control exists");
        return view;
    }
    private static TextView text(View root, String label) {
        TextView match = find(root, label);
        check(match != null && match.isShown(), "English text is present: " + label);
        return match;
    }
    private static TextView find(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView found = find(((ViewGroup) root).getChildAt(i), label);
            if (found != null) return found;
        }
        return null;
    }
    private static <T extends View> T first(View root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            T found = first(((ViewGroup) root).getChildAt(i), type);
            if (found != null) return found;
        }
        return null;
    }
    private static void layouts(View view, boolean help) {
        if (view instanceof TextView && view.isShown() && ((TextView) view).length() > 0) {
            TextView text = (TextView) view;
            check(text.getLayout() != null && text.getLayout().getLineCount() > 0, "larger English text has a layout");
            check(text.getLayout().getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1,
                    "larger English text is not clipped vertically: " + text.getText());
            if (help) {
                String value = text.getText().toString();
                check(!value.matches("(?s).*[\u4e00-\u9fff].*"), "English help has no untranslated Chinese");
                String normalized = value.replace(" ", "").toLowerCase(java.util.Locale.ROOT);
                check(!normalized.contains("32mib") && !normalized.contains("lru"), "help contains user guidance without storage internals");
                if (text.getEllipsize() == null) for (int i = 0; i < text.getLayout().getLineCount(); i++)
                    check(text.getLayout().getEllipsisCount(i) == 0, "English help body remains complete at larger fonts");
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            layouts(((ViewGroup) view).getChildAt(i), help);
    }
    private void screenshot(String suffix) throws Exception {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(150);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        check(bitmap != null, "English larger-font screenshot is available");
        try (FileOutputStream output = new FileOutputStream(new File(instrumentation.getTargetContext().getExternalFilesDir(null),
                "live-settings-english-large-" + suffix + ".png"))) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "English screenshot is written");
        } finally { bitmap.recycle(); }
    }
    private void await(Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (!ui(condition)) {
            check(SystemClock.uptimeMillis() < deadline, "English settings window becomes ready");
            SystemClock.sleep(30);
        }
        instrumentation.waitForIdleSync();
    }
    private <T> T ui(Callable<T> action) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try { value.set(action.call()); } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() instanceof Error) throw (Error) failure.get();
        if (failure.get() instanceof Exception) throw (Exception) failure.get();
        if (failure.get() != null) throw new AssertionError(failure.get());
        return value.get();
    }
}
