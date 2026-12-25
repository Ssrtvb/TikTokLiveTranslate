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
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.check;

/** English compact controls, purpose-only info sheets and larger-text layout without API calls. */
final class LiveTranslationSimpleSettingsChecks {
    private final Instrumentation instrumentation;
    private ModSettingsActivity activity;
    private Resources fontResources;
    private Configuration originalConfiguration;
    private final DisplayMetrics originalMetrics = new DisplayMetrics();
    private boolean originalSaving;
    private boolean savingCaptured;

    private LiveTranslationSimpleSettingsChecks(Instrumentation instrumentation) { this.instrumentation = instrumentation; }

    static void run(Instrumentation instrumentation) throws Exception {
        new LiveTranslationSimpleSettingsChecks(instrumentation).run();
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
                TextView historyLabel = text(page(), "Comment appearance");
                check(historyLabel.getTextSize() > 16 * activity.getResources().getDisplayMetrics().density * 1.15f,
                        "larger font increases actual production label pixels");
                for (String group : new String[]{"Translation", "Display and interaction", "Models and services", "Other"})
                    text(page(), group);
                for (String control : new String[]{"Comments", "Composer", "LIVE captions", "Translation models",
                        "Speech models", "Comment appearance", "Quick actions", "Advanced settings", "Backup and restore", "About"})
                    text(page(), control);
                check(first(clickable(text(page(), "Quick actions")), Toggle.class) == null,
                        "English quick actions use a navigation entry");
                check(clickable(text(page(), "Quick actions")).getParent()
                                == clickable(text(page(), "Comment appearance")).getParent(),
                        "English quick actions belong to display and interaction");
                for (String label : new String[]{"Manual translation", "Manual retry", "Retranslate",
                        "Copy translations", "Quick language switching"})
                    check(find(page(), label) == null, "English action switch belongs only to its submenu: " + label);
                noHelp(page());
                return null;
            });
            screenshot("main");
            quickActionControls();
            click("Comments");
            purposeInfo("Translate my own comments");
            ui(() -> {
                text(page(), "Record limit");
                text(page(), AiTranslationSettings.displayRecordLimit() + " records");
                text(page(), "When to clear");
                text(page(), AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit()
                        ? "Clear when leaving the live room" : "Keep until the TikTok process ends");
                noHelp(page());
                check(!visibleText(page()).contains("memory") && !visibleText(page()).contains("cleanup."),
                        "history controls have no storage implementation paragraph");
                layouts(page(), false);
                return null;
            });
            screenshot("history");
            click("Record limit");
            ui(() -> {
                int limit = AiTranslationSettings.displayRecordLimit();
                String selected = limit == 1000 ? "1000 (default)"
                        : Arrays.asList(100, 200, 500).contains(limit) ? Integer.toString(limit) : "Custom";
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
            back();
            click("Translation animation");
            ui(() -> { noHelp(page()); layouts(page(), false); return null; });
            purposeInfo("Enable gradual reveal");
            back();
            click("Advanced settings");
            click("Translation prompt");
            String savedPrompt = ui(AiTranslationSettings::promptTemplate);
            EditText editor = ui(() -> first(page(), EditText.class));
            String draft = "Use natural conversational wording.";
            ui(() -> {
                check(editor != null, "prompt editor is present");
                check(!visibleLabels(page()).contains("{targetLanguage}"), "prompt editor no longer advertises a target variable");
                noHelp(page());
                editor.setText(draft);
                editor.setSelection(2, 9);
                check(first(page(), EditText.class) == editor && draft.contentEquals(editor.getText()),
                        "ordinary prompt editing retains the editor and unsaved draft");
                check(editor.getSelectionStart() == 2 && editor.getSelectionEnd() == 9, "prompt keeps its real selection");
                return null;
            });
            screenshot("prompt");
            back();
            ui(() -> { check(savedPrompt.equals(AiTranslationSettings.promptTemplate()), "Back does not save a prompt draft"); return null; });
            back();
            click("Comments");
            click("Languages to skip");
            ui(() -> { noHelp(sheet()); layouts(sheet(), false); activity.onBackPressed(); return null; });
            retryControls();
            back();
            click("Comment appearance");
            textSizeControls();
            back();
            separateModels();
            click("About");
            ui(() -> { text(page(), "Version"); text(page(), "Project GitHub"); return null; });
            back();
            click("Backup and restore");
            ui(() -> {
                for (String group : new String[]{"Backup and restore", "Settings backup", "Reset"})
                    text(page(), group);
                noHelp(page());
                layouts(page(), true);
                return null;
            });
            screenshot("more");
        } finally {
            ui(() -> {
                application.unregisterActivityLifecycleCallbacks(largeText);
                if (activity != null) activity.finish();
                if (savingCaptured) field("saving").setBoolean(null, originalSaving);
                if (fontResources != null) fontResources.updateConfiguration(originalConfiguration, originalMetrics);
                check(AiTranslationSettings.importPublic(before), "English controls restore their saved settings");
                check(before.equals(AiTranslationSettings.exportPublic()), "English controls leave saved settings unchanged after cleanup");
                return null;
            });
        }
    }

    private void quickActionControls() throws Exception {
        String[] labels = {"Manual translation", "Manual retry", "Retranslate",
                "Copy translations", "Quick language switching"};
        String[] keys = {"manual_translation_enabled", "manual_retry_enabled", "retranslation_enabled",
                "copy_translation_enabled", "composer_language_shortcut_enabled"};
        boolean[] before = ui(this::actionSettings);
        boolean[] expected = before.clone();
        click("Quick actions");
        ui(() -> {
            check(((ArrayDeque<?>) field("pages").get(activity)).size() == 2,
                    "English quick actions use the existing detail-page navigation");
            for (String label : labels)
                check(first(clickable(text(page(), label)), Toggle.class) != null, "English quick action has a switch: " + label);
            noHelp(page());
            layouts(page(), true);
            return null;
        });
        screenshot("quick-actions");
        for (String label : labels) purposeInfo(label);
        for (int selected = 0; selected < labels.length; selected++) {
            expected[selected] = !expected[selected];
            click(labels[selected]);
            ui(() -> {
                check(actionSwitchesMatch(labels, expected), "English quick actions save independently");
                for (int index = 0; index < keys.length; index++)
                    check(instrumentation.getTargetContext().getSharedPreferences("tlt_live_translation", 0)
                                    .getBoolean(keys[index], true) == expected[index],
                            "English quick action is persisted: " + labels[index]);
                return null;
            });
        }
        back();
        ui(() -> {
            text(page(), "Quick actions");
            for (String label : labels) check(find(page(), label) == null, "Back restores the compact English root");
            return null;
        });
        click("Quick actions");
        ui(() -> {
            check(actionSwitchesMatch(labels, expected), "English submenu reopening preserves all five choices");
            setActionSettings(before);
            return null;
        });
        await(() -> actionSwitchesMatch(labels, before));
        back();
    }

    private boolean[] actionSettings() {
        return new boolean[]{AiTranslationSettings.manualTranslationEnabled(), AiTranslationSettings.manualRetryEnabled(),
                AiTranslationSettings.retranslationEnabled(), AiTranslationSettings.copyTranslationEnabled(),
                AiTranslationSettings.composerLanguageShortcutEnabled()};
    }

    private void setActionSettings(boolean[] states) {
        AiTranslationSettings.setManualTranslationEnabled(states[0]);
        AiTranslationSettings.setManualRetryEnabled(states[1]);
        AiTranslationSettings.setRetranslationEnabled(states[2]);
        AiTranslationSettings.setCopyTranslationEnabled(states[3]);
        AiTranslationSettings.setComposerLanguageShortcutEnabled(states[4]);
    }

    private boolean actionSwitchesMatch(String[] labels, boolean[] expected) throws Exception {
        boolean[] actual = actionSettings();
        for (int index = 0; index < labels.length; index++) {
            Toggle toggle = first(clickable(text(page(), labels[index])), Toggle.class);
            if (toggle == null || toggle.checked() != expected[index] || actual[index] != expected[index]) return false;
        }
        return true;
    }

    private void purposeInfo(String label) throws Exception {
        String before = ui(AiTranslationSettings::exportPublic);
        Toggle toggle = ui(() -> first(clickable(text(page(), label)), Toggle.class));
        check(toggle != null, "purpose info belongs to a real switch: " + label);
        boolean checked = ui(toggle::checked);
        String description = ui(() -> {
            ImageView info = first(clickable(text(page(), label)), ImageView.class);
            check(info != null && info.getContentDescription() != null, "English purpose info is available: " + label);
            String value = info.getContentDescription().toString();
            check(!value.isEmpty() && !value.contains("\n") && value.length() <= 160,
                    "info contains one short purpose statement: " + label);
            String normalized = value.toLowerCase(java.util.Locale.ROOT);
            for (String detail : new String[]{"cache", "process", "binding", "protocol", "bcp 47", "memory"})
                check(!normalized.contains(detail), "purpose info excludes implementation details: " + label);
            check(info.performClick(), "English info control opens: " + label);
            return value;
        });
        instrumentation.waitForIdleSync();
        ui(() -> {
            text(sheet(), description);
            layouts(sheet(), true);
            check(toggle.checked() == checked, "reading info does not change the switch");
            check(before.equals(AiTranslationSettings.exportPublic()), "reading info does not change any setting");
            return null;
        });
        if ("Enable gradual reveal".equals(label)) screenshot("help");
        back();
    }

    private void retryControls() throws Exception {
        ui(() -> { AiTranslationSettings.setAutoRetryEnabled(true); AiTranslationSettings.setAutoRetryCount(1); return null; });
        instrumentation.waitForIdleSync();
        click("Retry count");
        ui(() -> {
            check(first(sheet(), Toggle.class) == null, "retry count uses the existing radio selector");
            for (int count = 1; count <= 5; count++) {
                String label = count + (count == 1 ? " retry" : " retries");
                text(sheet(), label);
            }
            check(clickable(text(sheet(), "1 retry")).isSelected(), "one auto retry is initially selected");
            check(find(sheet(), "0") == null && find(sheet(), "6") == null, "retry count only offers one to five attempts");
            clickSheet("5 retries");
            check(AiTranslationSettings.autoRetryCount() == 5, "five auto retries can be selected through the UI");
            return null;
        });
        instrumentation.waitForIdleSync();
        click("Auto retry");
        ui(() -> {
            check(!AiTranslationSettings.autoRetryEnabled(), "auto retry can be disabled");
            TextView count = find(page(), "Retry count");
            check(count == null || !count.isShown(), "disabled auto retry hides its count selector");
            return null;
        });
        click("Auto retry");
        ui(() -> { check(AiTranslationSettings.autoRetryEnabled(), "auto retry can be enabled again"); return null; });
        click("Retry count");
        ui(() -> {
            check(clickable(text(sheet(), "5 retries")).isSelected(), "auto retry retains the selected count when reenabled");
            clickSheet("1 retry");
            check(AiTranslationSettings.autoRetryCount() == 1, "one extra attempt remains the default choice");
            return null;
        });
        instrumentation.waitForIdleSync();
    }

    private void textSizeControls() throws Exception {
        ui(() -> { AiTranslationSettings.setTranslationTextSizePercent(90); return null; });
        instrumentation.waitForIdleSync();
        click("Translation text size");
        ui(() -> {
            check(clickable(text(sheet(), "90% (default)")).isSelected(), "text size selector marks the current default");
            clickSheet("125%");
            check(AiTranslationSettings.translationTextSizePercent() == 125, "translation text size is saved through its selector");
            return null;
        });
        instrumentation.waitForIdleSync();
        click("Translation text size");
        ui(() -> {
            check(clickable(text(sheet(), "125%")).isSelected(), "selected text size reopens checked");
            noHelp(sheet());
            layouts(sheet(), false);
            activity.onBackPressed();
            return null;
        });
        screenshot("text-size");
    }

    private void separateModels() throws Exception {
        final String incoming = "UI incoming model", outgoing = "UI outgoing model";
        ui(() -> {
            AiTranslationSettings.save(new AiTranslationSettings.Profile("compact-ui-incoming", incoming,
                    AiTranslationSettings.OPENAI, "http://127.0.0.1:1/v1", "ui-incoming", ""));
            AiTranslationSettings.save(new AiTranslationSettings.Profile("compact-ui-outgoing", outgoing,
                    AiTranslationSettings.OPENAI, "http://127.0.0.1:1/v1", "ui-outgoing", ""));
            return null;
        });
        instrumentation.waitForIdleSync();
        click("Comments");
        click("Translation model");
        ui(() -> { clickSheet(incoming); return null; });
        instrumentation.waitForIdleSync();
        back();
        click("Composer");
        click("Translation model");
        ui(() -> {
            clickSheet(outgoing);
            check(AiTranslationSettings.active(false).id.equals("compact-ui-incoming"), "incoming choice remains independent");
            check(AiTranslationSettings.active(true).id.equals("compact-ui-outgoing"), "composer uses its own selected model");
            return null;
        });
        instrumentation.waitForIdleSync();
        back();
        click("Comments");
        click("Translation model");
        ui(() -> {
            check(clickable(text(sheet(), incoming)).isSelected(), "incoming model selector preserves its selection");
            clickSheet(outgoing);
            check(AiTranslationSettings.active(false).id.equals(AiTranslationSettings.active(true).id),
                    "both directions may intentionally use the same model");
            return null;
        });
        back();
    }

    private View sheet() throws Exception {
        View value = (View) field("sheet").get(activity);
        check(value != null && value.isShown(), "English settings sheet is present");
        return value;
    }

    private void clickSheet(String label) throws Exception {
        View target = clickable(text(sheet(), label));
        target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), true);
        check(target.performClick(), "English selector option is clickable: " + label);
    }

    private static void noHelp(View root) {
        String value = visibleText(root);
        for (String label : new String[]{"Usage help", "About history retention", "About display and streaming",
                "Using prompts", "Services and models help", "About language detection", "使用帮助"})
            check(!value.contains(label), "removed help entry remains absent: " + label);
    }

    private static String visibleText(View view) {
        if (view == null || !view.isShown()) return "";
        StringBuilder value = new StringBuilder();
        if (view instanceof TextView) value.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            value.append(visibleText(((ViewGroup) view).getChildAt(i)));
        return value.toString();
    }

    private static String visibleLabels(View view) {
        if (view == null || !view.isShown() || view instanceof EditText) return "";
        StringBuilder value = new StringBuilder();
        if (view instanceof TextView) value.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            value.append(visibleLabels(((ViewGroup) view).getChildAt(i)));
        return value.toString();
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
    private static void layouts(View view, boolean purposeOnly) {
        if (view instanceof TextView && view.isShown() && ((TextView) view).length() > 0) {
            TextView text = (TextView) view;
            check(text.getLayout() != null && text.getLayout().getLineCount() > 0, "larger English text has a layout");
            check(text.getLayout().getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1,
                    "larger English text is not clipped vertically: " + text.getText());
            if (purposeOnly) {
                String value = text.getText().toString();
                check(!value.matches("(?s).*[\u4e00-\u9fff].*"), "English controls have no untranslated Chinese");
                String normalized = value.replace(" ", "").toLowerCase(java.util.Locale.ROOT);
                check(!normalized.contains("32mib") && !normalized.contains("lru"), "controls contain no storage internals");
                if (text.getEllipsize() == null) for (int i = 0; i < text.getLayout().getLineCount(); i++)
                    check(text.getLayout().getEllipsisCount(i) == 0, "English control text remains complete at larger fonts");
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            layouts(((ViewGroup) view).getChildAt(i), purposeOnly);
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
