package com.ssrtvb.tiktoklivetranslate;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the production settings activity in the debug app's private data directory. */
final class LiveTranslationSettingsChecks {
    private static final long WAIT_MS = 8000;
    private static final String TITLE = "直播翻译";
    static final String PROVIDER_ERROR_MESSAGE = "dummy-view-test-key；虚构私密评论：仅供回归测试";
    private final Instrumentation instrumentation;
    private final boolean dark;
    private final AiTranslationSettings.Profile mockProfile;
    private ModSettingsActivity activity;
    private String aiBackup;
    private boolean originalSaving;
    private boolean animationStateCaptured;

    private LiveTranslationSettingsChecks(Instrumentation instrumentation, boolean dark, AiTranslationSettings.Profile mockProfile) {
        this.instrumentation = instrumentation;
        this.dark = dark;
        this.mockProfile = mockProfile;
    }

    static void run(Instrumentation instrumentation, boolean dark, AiTranslationSettings.Profile mockProfile) throws Exception {
        new LiveTranslationSettingsChecks(instrumentation, dark, mockProfile).run();
    }

    /** A fast real-touch seam; no model fixture, HTTP server or host process is involved. */
    static void runColorTouch(Instrumentation instrumentation) throws Exception {
        new LiveTranslationSettingsChecks(instrumentation, false, null).colorTouch();
    }

    private void colorTouch() throws Exception {
        check(BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.equals(instrumentation.getTargetContext().getPackageName()),
                "color touch checks must run in the independent debug sandbox");
        try {
            ui(() -> {
                AiTranslationSettings.init(instrumentation.getTargetContext());
                aiBackup = AiTranslationSettings.exportPublic();
            });
            Intent intent = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "zh")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, false);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(intent);
            await("color settings window receives focus", () -> activity.hasWindowFocus());
            ui(() -> {
                Field saving = field("saving");
                originalSaving = saving.getBoolean(null);
                animationStateCaptured = true;
                saving.setBoolean(null, true);
                click(page(), "评论外观");
                input(page(), "自定义 HEX 颜色").clearFocus();
                activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                        activity.getWindow().getDecorView().getWindowToken(), 0);
            });
            await("color sliders receive their layout", () -> colorChannel(page(), "蓝色 B").getWidth() > 0);
            if (Build.VERSION.SDK_INT >= 30) {
                await("color drag keyboard is closed", () -> !activity.getWindow().getDecorView()
                        .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
            }
            ScrollView scroll = uiValue(() -> first(page(), ScrollView.class));
            check(scroll != null, "color sliders are inside the production scrolling page");
            for (int pass = 0; pass < 2; pass++) {
                final boolean scrolled = pass == 1;
                ui(() -> {
                    scroll.scrollTo(0, 0);
                    if (scrolled) {
                        // Also exercise the actual parent ScrollView at a nonzero offset on
                        // large screens where this short settings page otherwise fits.
                        int contentHeight = scroll.getChildAt(0).getHeight() + scroll.getPaddingTop() + scroll.getPaddingBottom();
                        if (contentHeight <= scroll.getHeight()) {
                            ViewGroup.LayoutParams params = scroll.getLayoutParams();
                            params.height = Math.max(dp(400), contentHeight - dp(96));
                            scroll.setLayoutParams(params);
                        }
                    }
                });
                instrumentation.waitForIdleSync();
                if (scrolled) {
                    ui(() -> scroll.scrollTo(0, dp(48)));
                    await("color page has a real scrolled offset", () -> scroll.getScrollY() > 0);
                }
                for (int pace : new int[]{18, 0}) {
                    ui(() -> input(page(), "自定义 HEX 颜色").setText("#406080"));
                    instrumentation.waitForIdleSync();
                    dragColorChannel("红色 R", scroll, pace, false);
                }
                if (scrolled) {
                    ui(() -> input(page(), "自定义 HEX 颜色").setText("#406080"));
                    instrumentation.waitForIdleSync();
                    dragColorChannel("红色 R", scroll, 0, true);
                }
            }
            screenshot("color-touch");
        } finally {
            ui(() -> {
                if (activity != null) activity.finish();
                if (animationStateCaptured) field("saving").setBoolean(null, originalSaving);
                if (aiBackup != null) check(AiTranslationSettings.importPublic(aiBackup), "color touch fixture restores its settings");
            });
        }
    }

    private void dragColorChannel(String description, ScrollView scroll, int pauseMillis, boolean awayFromThumb) throws Exception {
        SeekBar slider = uiValue(() -> colorChannel(page(), description));
        awaitColorFrame(slider);
        int[] geometry = uiValue(() -> colorTouchGeometry(slider, scroll));
        ui(() -> {
            Rect bounds = new Rect();
            check(slider.getGlobalVisibleRect(bounds) && bounds.height() == slider.getHeight(),
                    "entire color touch target is visible: " + description);
        });
        check(geometry[2] > dp(80), "color slider has enough touch travel");
        int channelIndex = "红色 R".equals(description) ? 0 : "绿色 G".equals(description) ? 1 : 2;
        int[] original = uiValue(() -> colorTouchSample(scroll));
        float[] positions = awayFromThumb ? new float[]{.20f, .36f, .52f, .68f, .84f, 1f, .80f, .60f, .40f, .20f, 0f, .30f, .60f, .90f}
                : new float[]{.36f, .52f, .68f, .84f, 1f, .88f, .72f, .56f, .40f, .24f, .08f, 0f, .18f, .42f, .66f, .90f};
        long down = SystemClock.uptimeMillis();
        float previousPosition = awayFromThumb ? .04f : (geometry[10] - geometry[0]) / (float) geometry[2];
        float previousDeliveredPosition = Float.NaN;
        int previousProgress = -1;
        AtomicReference<DeliveredColorTouch> delivered = new AtomicReference<>();
        ui(() -> slider.setOnTouchListener((view, event) -> {
            delivered.set(new DeliveredColorTouch(event));
            return false;
        }));
        touchTrace("START " + description + " pace=" + pauseMillis + "ms away=" + awayFromThumb
                + " geometry=" + Arrays.toString(geometry) + " down=" + previousPosition);
        sendColorTouch(down, MotionEvent.ACTION_DOWN, geometry[0] + geometry[2] * previousPosition, geometry[1]);
        touchTrace("DOWN sample=" + Arrays.toString(uiValue(() -> colorTouchSample(scroll)))
                + " geometry=" + Arrays.toString(uiValue(() -> colorTouchGeometry(slider, scroll))));
        try {
            for (int index = 0; index < positions.length; index++) {
                float position = positions[index];
                if (pauseMillis > 0) SystemClock.sleep(pauseMillis);
                sendColorTouch(down, MotionEvent.ACTION_MOVE, geometry[0] + geometry[2] * position,
                        geometry[1] + (index % 2 == 0 ? dp(2) : -dp(2)));
                int[] sample = uiValue(() -> colorTouchSample(scroll));
                int[] immediate = uiValue(() -> colorTouchGeometry(slider, scroll));
                touchTrace(description + " pace=" + pauseMillis + "ms x=" + Math.round(position * 100)
                        + "% rgb=" + sample[0] + "," + sample[1] + "," + sample[2]
                        + " scroll=" + sample[3] + " hex=" + String.format(java.util.Locale.ROOT, "#%06X", sample[4] & 0xffffff)
                        + " immediate=" + Arrays.toString(immediate));
                // First locate a synchronous mismatch, then allow one presented frame;
                // asserting only before drawing could confuse a normal pending frame
                // with a thumb that jumps away from the user's actual finger.
                awaitColorFrame(slider);
                ColorTouchSnapshot frame = uiValue(() -> new ColorTouchSnapshot(
                        colorTouchSample(scroll), colorTouchGeometry(slider, scroll), delivered.get()));
                sample = frame.sample;
                int[] drawn = frame.geometry;
                DeliveredColorTouch actual = frame.delivered;
                check(actual != null && actual.action == MotionEvent.ACTION_MOVE,
                        "the native slider receives the real MOVE event");
                float deliveredPosition = Math.max(0f, Math.min(1f, (actual.rawX - geometry[0]) / geometry[2]));
                float deliveredTrackX = geometry[0] + geometry[2] * deliveredPosition;
                touchTrace("FRAME geometry=" + Arrays.toString(drawn)
                        + " requestedX=" + (geometry[0] + geometry[2] * position)
                        + " delivered=" + actual + " rgb=" + Arrays.toString(sample)
                        + " thumbDelta=" + (drawn[10] - deliveredTrackX));
                int trackHeight = drawn[18] - drawn[16];
                check(trackHeight > 0 && trackHeight <= dp(8),
                        "color gradient remains a thin six-dp track after real dragging: " + description
                                + " bounds=" + Arrays.toString(Arrays.copyOfRange(drawn, 15, 19))
                                + " height=" + trackHeight + " max=" + dp(8));
                int value = sample[channelIndex];
                equal(geometry[0], drawn[0], "track screen origin stays stable during drag");
                equal(geometry[1], drawn[1], "track screen height stays stable during drag");
                equal(geometry[2], drawn[2], "track travel stays stable during drag");
                equal(geometry[3], sample[3], "horizontal color dragging must not scroll the page");
                if (previousProgress >= 0) {
                    check(deliveredPosition > previousDeliveredPosition ? value >= previousProgress - 1 : value <= previousProgress + 1,
                            "color progress follows each drag direction without jumping backward: " + description);
                }
                if (!awayFromThumb) {
                    check(Math.abs(value - Math.round(deliveredPosition * 255)) <= 12,
                            "color progress tracks the delivered touch position: " + description
                                    + " requested=" + position + " delivered=" + deliveredPosition + " value=" + value);
                    check(Math.abs(drawn[10] - deliveredTrackX) <= dp(12),
                            "drawn color thumb follows the delivered touch after a frame: " + description);
                }
                for (int other = 0; other < 3; other++) {
                    if (other != channelIndex) equal(original[other], sample[other], "dragging one channel preserves the others");
                }
                int rgb = 0xff000000 | sample[0] << 16 | sample[1] << 8 | sample[2];
                equal(rgb, sample[4], "dragged RGB channels match HEX");
                equal(rgb, sample[5], "dragged RGB channels match preview");
                previousPosition = position;
                previousDeliveredPosition = deliveredPosition;
                previousProgress = value;
            }
        } finally {
            try { sendColorTouch(down, MotionEvent.ACTION_UP, geometry[0] + geometry[2] * previousPosition, geometry[1]); }
            finally { ui(() -> slider.setOnTouchListener(null)); }
        }
        instrumentation.waitForIdleSync();
        int[] finalSample = uiValue(() -> colorTouchSample(scroll));
        if (!awayFromThumb) check(finalSample[channelIndex] >= 218 && finalSample[channelIndex] <= 242,
                "color drag ends near ninety percent after both directions and boundaries");
        equal(geometry[3], finalSample[3], "releasing color drag preserves the page offset");
        equal(finalSample[4], TranslationAppearance.resolveColor(AiTranslationSettings.translationColor()),
                "release commits the last slider position");
    }

    private static final class ColorTouchSnapshot {
        final int[] sample;
        final int[] geometry;
        final DeliveredColorTouch delivered;

        ColorTouchSnapshot(int[] sample, int[] geometry, DeliveredColorTouch delivered) {
            this.sample = sample;
            this.geometry = geometry;
            this.delivered = delivered;
        }
    }

    /** Copies numeric event data before Android recycles the dispatched event. */
    private static final class DeliveredColorTouch {
        final int action;
        final float x;
        final float rawX;
        final long time;
        final int historySize;
        final float lastHistoryX;

        DeliveredColorTouch(MotionEvent event) {
            action = event.getActionMasked();
            x = event.getX();
            rawX = event.getRawX();
            time = event.getEventTime();
            historySize = event.getHistorySize();
            lastHistoryX = historySize == 0 ? Float.NaN : event.getHistoricalX(historySize - 1);
        }

        @Override public String toString() {
            return "{action=" + action + ",x=" + x + ",rawX=" + rawX + ",time=" + time
                    + ",history=" + historySize + ",lastHistoryX=" + lastHistoryX + "}";
        }
    }

    /** TrackX, centerY, travel, scrollY, viewX, width, paddings, thumb offset/width/center, thumb bounds, track bounds. */
    private int[] colorTouchGeometry(SeekBar slider, ScrollView scroll) {
        int[] location = new int[2];
        slider.getLocationOnScreen(location);
        Rect thumb = slider.getThumb().getBounds();
        Rect track = slider.getProgressDrawable().getBounds();
        return new int[]{location[0] + slider.getPaddingLeft(), location[1] + slider.getHeight() / 2,
                slider.getWidth() - slider.getPaddingLeft() - slider.getPaddingRight(), scroll.getScrollY(),
                location[0], slider.getWidth(), slider.getPaddingLeft(), slider.getPaddingRight(),
                slider.getThumbOffset(), thumb.width(),
                location[0] + slider.getPaddingLeft() - slider.getThumbOffset() + thumb.centerX(),
                thumb.left, thumb.top, thumb.right, thumb.bottom,
                track.left, track.top, track.right, track.bottom};
    }

    private void awaitColorFrame(View slider) throws Exception {
        CountDownLatch frame = new CountDownLatch(1);
        ui(() -> {
            slider.invalidate();
            slider.postOnAnimation(() -> slider.post(frame::countDown));
        });
        check(frame.await(2, TimeUnit.SECONDS), "a color slider draw frame completes");
    }

    private int[] colorTouchSample(ScrollView scroll) throws Exception {
        return new int[]{colorChannel(page(), "红色 R").getProgress(), colorChannel(page(), "绿色 G").getProgress(),
                colorChannel(page(), "蓝色 B").getProgress(), scroll.getScrollY(),
                TranslationAppearance.resolveColor(input(page(), "自定义 HEX 颜色").getText().toString()),
                commentPreviewColor(page())};
    }

    private void sendColorTouch(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { instrumentation.sendPointerSync(event); }
        finally { event.recycle(); }
    }

    private void touchTrace(String message) {
        Bundle status = new Bundle();
        status.putString("stream", "[color-touch] " + message + "\n");
        instrumentation.sendStatus(0, status);
    }

    private int dp(int value) {
        return Math.round(value * instrumentation.getTargetContext().getResources().getDisplayMetrics().density);
    }

    private void run() throws Exception {
        check(BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.equals(instrumentation.getTargetContext().getPackageName()),
                "settings checks must run against the debug module, never TikTok");
        check(BuildConfig.APPLICATION_ID.equals("com.ssrtvb.tiktoklivetranslate")
                        || BuildConfig.APPLICATION_ID.startsWith("com.ssrtvb.tiktoklivetranslate."),
                "settings are owned by the independent translation application");
        try {
            ui(() -> aiBackup = AiTranslationSettings.exportPublic());
            Intent intent = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "zh")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, dark);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(intent);
            await("settings activity receives focus", () -> activity.hasWindowFocus());
            ui(() -> {
                // Keep the real production view path deterministic without changing global
                // animator settings or relying on a frame between every programmatic click.
                // Activity startup reads PowerManager, so override it only after startup.
                Field saving = field("saving");
                originalSaving = saving.getBoolean(null);
                animationStateCaptured = true;
                saving.setBoolean(null, true);
            });
            directSettingsRoot();
            actionSwitchControls();
            revealTogglePersistence();
            animationControls();
            historyControls();
            screenshot("page");
            retryAndTextSizeControls();
            separateModelControls();
            excludedLanguageSelection();
            promptTimeoutAndColorSettings();
            translationFailureGuidance();
            modelFailureAndSheetInteractions();
            configurationSaveAndCancel();
        } finally {
            ui(() -> {
                if (activity != null) activity.finish();
                if (animationStateCaptured) field("saving").setBoolean(null, originalSaving);
                if (aiBackup != null) {
                    check(AiTranslationSettings.importPublic(aiBackup), "AI settings restored after UI checks");
                }
            });
        }
    }

    private void directSettingsRoot() throws Exception {
        await("translation settings open directly", () -> !textViews(page(), "评论翻译", true).isEmpty());
        ui(() -> {
            equal(1, ((ArrayDeque<?>) field("pages").get(activity)).size(), "translation settings are the root page");
            onlyText(page(), TITLE);
            for (String label : new String[]{"翻译功能", "评论翻译", "输入框翻译", "直播音频字幕",
                    "显示与交互", "评论外观", "翻译动画", "快捷功能", "模型与服务", "翻译模型",
                    "语音识别模型", "高级设置", "其他", "备份与恢复", "关于"}) onlyText(page(), label);
            for (String label : new String[]{"翻译自己的评论", "翻译提示词", "添加模型配置", "保留数量",
                    "手动翻译", "手动重试", "重新翻译", "复制译文", "快捷切换目标语言", "更多", "复制评论"})
                equal(0, textViews(page(), label, false).size(), "root excludes detail rows: " + label);
            for (String label : new String[]{"评论翻译", "输入框翻译", "直播音频字幕"}) {
                View link = clickable(onlyText(page(), label));
                Toggle toggle = first((View) link.getParent().getParent(), Toggle.class);
                check(toggle != null && first(link, Toggle.class) == null, "independent switch and navigation");
                boolean enabled = toggle.checked();
                View target = clickable(toggle);
                target.performClick();
                check(toggle.checked() != enabled && textViews(link, "已关闭", true).isEmpty() == toggle.checked(),
                        "home switch changes summary without navigating");
                equal(1, ((ArrayDeque<?>) field("pages").get(activity)).size(), "switch does not open details");
                target.performClick();
                String before = AiTranslationSettings.exportPublic();
                link.performClick();
                equal(2, ((ArrayDeque<?>) field("pages").get(activity)).size(), "title opens details");
                check(before.equals(AiTranslationSettings.exportPublic()), "navigation does not toggle a feature");
                activity.onBackPressed();
            }
            check(first(page(), Spinner.class) == null, "translation settings contain no framework spinners");
            click(page(), "高级设置");
            click(page(), "翻译并发数");
            View sheet = nativeSheet();
            for (int number = 1; number <= 10; number++) {
                equal(1, textViews(sheet, Integer.toString(number), true).size(), "concurrency choice " + number);
            }
            activity.translationUi().closeSheet();
            activity.onBackPressed();
        });
    }

    private void actionSwitchControls() throws Exception {
        boolean[] before = uiValue(this::actionSettings);
        boolean receiving = uiValue(AiTranslationSettings::receiveEnabled);
        boolean sending = uiValue(AiTranslationSettings::sendEnabled);
        String outgoingLanguage = uiValue(AiTranslationSettings::sendLanguage);
        int rootListeners = uiValue(this::settingsListenerCount);
        String[] labels = {"手动翻译", "手动重试", "重新翻译", "复制译文", "快捷切换目标语言"};
        String[] keys = {"manual_translation_enabled", "manual_retry_enabled", "retranslation_enabled",
                "copy_translation_enabled", "composer_language_shortcut_enabled"};
        try {
            ui(() -> {
                setActionSettings(new boolean[]{true, true, true, true, true});
                click(page(), "快捷功能");
                equal(2, ((ArrayDeque<?>) field("pages").get(activity)).size(),
                        "quick actions open in the existing full-page navigation stack");
                equal(rootListeners, settingsListenerCount(), "quick actions share the settings page listener");
                onlyText(page(), "快捷功能");
            });
            await("all action rows show their enabled default",
                    () -> actionSwitchesMatch(labels, new boolean[]{true, true, true, true, true}));
            screenshot("quick-actions");
            for (int selected = 0; selected < labels.length; selected++) {
                int index = selected;
                ui(() -> {
                    click(page(), labels[index]);
                    boolean[] states = actionSettings();
                    for (int other = 0; other < labels.length; other++) {
                        equal(other != index, states[other], "action switches are independent: " + labels[other]);
                        equal(other != index, instrumentation.getTargetContext()
                                .getSharedPreferences("tlt_live_translation", 0).getBoolean(keys[other], true),
                                "action choice is persisted immediately: " + labels[other]);
                    }
                    equal(receiving, AiTranslationSettings.receiveEnabled(), "action controls preserve automatic translation");
                    equal(sending, AiTranslationSettings.sendEnabled(), "action controls preserve composer translation");
                    equal(outgoingLanguage, AiTranslationSettings.sendLanguage(), "action controls preserve the target language");
                    click(page(), labels[index]);
                });
            }
            ui(() -> {
                click(page(), labels[0]);
                click(page(), labels[3]);
                activity.onBackPressed();
                equal(1, ((ArrayDeque<?>) field("pages").get(activity)).size(),
                        "Back returns from quick actions to translation settings");
                equal(rootListeners, settingsListenerCount(), "Back preserves the shared settings listener");
                for (String label : labels)
                    equal(0, textViews(page(), label, false).size(), "root keeps action switches in their submenu");
                click(page(), "快捷功能");
                check(actionSwitchesMatch(labels, new boolean[]{false, true, true, false, true}),
                        "reopening quick actions keeps every saved switch");
                activity.finish();
            });
            instrumentation.waitForIdleSync();
            Intent reopen = new Intent(instrumentation.getTargetContext(), ModSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ModSettingsActivity.EXTRA + ".LANG", "zh")
                    .putExtra(ModSettingsActivity.EXTRA_DARK, dark);
            activity = (ModSettingsActivity) instrumentation.startActivitySync(reopen);
            await("translation settings reopen at the root",
                    () -> activity.hasWindowFocus() && !textViews(page(), "快捷功能", true).isEmpty());
            ui(() -> {
                field("saving").setBoolean(null, true);
                click(page(), "快捷功能");
                check(actionSwitchesMatch(labels, new boolean[]{false, true, true, false, true}),
                        "activity reopening preserves independent quick actions");
                setActionSettings(new boolean[]{true, false, true, false, true});
            });
            await("visible action switches follow external settings changes",
                    () -> actionSwitchesMatch(labels, new boolean[]{true, false, true, false, true}));
            ui(() -> {
                activity.onBackPressed();
                setActionSettings(new boolean[]{false, true, false, true, false});
                click(page(), "快捷功能");
                check(actionSwitchesMatch(labels, new boolean[]{false, true, false, true, false}),
                        "recreated quick actions read settings changed while the submenu was closed");
                activity.onBackPressed();
                equal(rootListeners, settingsListenerCount(), "repeated navigation does not retain submenu listeners");
            });
        } finally {
            ui(() -> setActionSettings(before));
            instrumentation.waitForIdleSync();
        }
    }

    private int settingsListenerCount() throws Exception {
        Field listeners = AiTranslationSettings.class.getDeclaredField("LISTENERS");
        listeners.setAccessible(true);
        return ((List<?>) listeners.get(null)).size();
    }

    private boolean[] actionSettings() {
        return new boolean[]{AiTranslationSettings.manualTranslationEnabled(), AiTranslationSettings.manualRetryEnabled(),
                AiTranslationSettings.retranslationEnabled(),
                AiTranslationSettings.copyTranslationEnabled(), AiTranslationSettings.composerLanguageShortcutEnabled()};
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
            List<TextView> found = textViews(page(), labels[index], true);
            if (found.size() != 1) return false;
            Toggle toggle = first(clickable(found.get(0)), Toggle.class);
            if (toggle == null || toggle.checked() != expected[index] || actual[index] != expected[index]) return false;
        }
        return true;
    }

    private void retryAndTextSizeControls() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        try {
            ui(() -> {
                AiTranslationSettings.setAutoRetryEnabled(true);
                AiTranslationSettings.setAutoRetryCount(1);
                AiTranslationSettings.setTranslationTextSizePercent(90);
            });
            instrumentation.waitForIdleSync();
            ui(() -> {
                click(page(), "评论翻译");
                onlyText(page(), "翻译模型");
                click(page(), "重试次数");
                View selector = nativeSheet();
                for (int count = 1; count <= 5; count++) onlyText(selector, count + " 次");
                check(clickable(onlyText(selector, "1 次")).isSelected(), "automatic retry defaults to one extra attempt");
                equal(0, textViews(selector, "0 次", false).size(), "retry choices start at one");
                equal(0, textViews(selector, "6 次", false).size(), "retry choices end at five");
                click(selector, "5 次");
                equal(5, AiTranslationSettings.autoRetryCount(), "automatic retry saves the selected count");
            });
            instrumentation.waitForIdleSync();
            ui(() -> click(page(), "自动重试"));
            instrumentation.waitForIdleSync();
            ui(() -> {
                check(!AiTranslationSettings.autoRetryEnabled(), "automatic retry can be turned off");
                equal(0, textViews(page(), "重试次数", true).size(), "disabled automatic retry hides its count");
                click(page(), "自动重试");
            });
            instrumentation.waitForIdleSync();
            ui(() -> {
                click(page(), "重试次数");
                check(clickable(onlyText(nativeSheet(), "5 次")).isSelected(), "reenabling automatic retry retains its chosen count");
                activity.translationUi().closeSheet();
                activity.onBackPressed();
                click(page(), "评论外观");
                onlyText(clickable(onlyText(page(), "译文字号")), "90%");
                click(page(), "译文字号");
                check(clickable(onlyText(nativeSheet(), "90%（默认）")).isSelected(), "text size marks the default percentage");
                click(nativeSheet(), "125%");
                equal(125, AiTranslationSettings.translationTextSizePercent(), "text size preset is saved immediately");
                click(page(), "译文字号");
                check(clickable(onlyText(nativeSheet(), "125%")).isSelected(), "text size preset reopens selected");
                click(nativeSheet(), "自定义");
                EditText custom = first(nativeSheet(), EditText.class);
                check(custom != null, "custom text size opens an editable value");
                custom.setText("151");
                click(nativeSheet(), "保存");
                check(custom.getError() != null, "out-of-range text size is rejected without saving");
                equal(125, AiTranslationSettings.translationTextSizePercent(), "invalid text size keeps the prior setting");
                custom.setText("105");
                click(nativeSheet(), "保存");
                equal(105, AiTranslationSettings.translationTextSizePercent(), "custom text size saves within the supported range");
                onlyText(clickable(onlyText(page(), "译文字号")), "105%");
                TextView sample = first(page(), TextView.class);
                check(sample.getText() instanceof android.text.Spanned, "comment sample uses styled text");
                android.text.Spanned rich = (android.text.Spanned) sample.getText();
                int source = rich.toString().indexOf("How are you today?");
                check(source >= 0, "sample contains the original comment");
                android.text.style.ForegroundColorSpan[] colors = rich.getSpans(source, source + 1,
                        android.text.style.ForegroundColorSpan.class);
                equal(0xffffffff, colors.length == 0 ? sample.getCurrentTextColor() : colors[0].getForegroundColor(),
                        "sample original comment text is white");
                android.text.style.RelativeSizeSpan[] size = rich.getSpans(0, rich.length(), android.text.style.RelativeSizeSpan.class);
                check(size.length == 1 && Math.abs(size[0].getSizeChange() - 1.05f) < .001f,
                        "preview follows the saved comment size");
                AiTranslationSettings.setCopyTranslationEnabled(false);
            });
            instrumentation.waitForIdleSync();
            ui(() -> {
                android.text.Spanned rich = (android.text.Spanned) first(page(), TextView.class).getText();
                equal(0, rich.getSpans(0, rich.length(), TranslationCopyIcon.class).length,
                        "preview hides the disabled copy icon");
                AiTranslationSettings.setCopyTranslationEnabled(true);
            });
            screenshot("comment-preview");
            ui(() -> {
                TextView sizeLabel = onlyText(page(), "译文字号");
                View sizeCard = (View) clickable(sizeLabel).getParent();
                TextView heading = onlyText(page(), "译文颜色");
                View colorCard = (View) onlyText(page(), "自定义 HEX 颜色").getParent().getParent();
                check(sizeCard.getParent() == heading.getParent() && heading.getParent() == colorCard.getParent()
                                && heading.getHeight() > 0 && sizeCard.getBottom() <= heading.getTop()
                                && heading.getBottom() <= colorCard.getTop(),
                        "the visible color heading separates the size and color cards");
                int[] labelPos = new int[2], headingPos = new int[2];
                sizeLabel.getLocationOnScreen(labelPos);
                heading.getLocationOnScreen(headingPos);
                check(Math.abs(labelPos[0] + sizeLabel.getPaddingLeft() - headingPos[0] - heading.getPaddingLeft()) <= 1,
                        "color heading aligns with the size label");
                click(page(), "恢复默认样式");
                equal(90, AiTranslationSettings.translationTextSizePercent(), "comment appearance resets font size");
                equal("", AiTranslationSettings.translationColor(), "comment appearance resets color");
                equal(5, AiTranslationSettings.autoRetryCount(), "appearance reset keeps retry settings");
                activity.onBackPressed();
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                check(AiTranslationSettings.importPublic(before), "retry and text size checks restore settings");
            });
            instrumentation.waitForIdleSync();
        }
    }

    private void separateModelControls() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        String incoming = "UI 接收模型", outgoing = "UI 发送模型";
        try {
            ui(() -> {
                AiTranslationSettings.save(new AiTranslationSettings.Profile("ui-incoming-choice", incoming,
                        AiTranslationSettings.OPENAI, "http://127.0.0.1:1/v1", "ui-incoming", ""));
                AiTranslationSettings.save(new AiTranslationSettings.Profile("ui-outgoing-choice", outgoing,
                        AiTranslationSettings.OPENAI, "http://127.0.0.1:1/v1", "ui-outgoing", ""));
            });
            instrumentation.waitForIdleSync();
            ui(() -> { click(page(), "评论翻译"); click(page(), "翻译模型"); click(nativeSheet(), incoming); });
            instrumentation.waitForIdleSync();
            ui(() -> {
                onlyText(clickable(onlyText(page(), "翻译模型")), incoming);
                activity.onBackPressed();
                click(page(), "输入框翻译");
                click(page(), "翻译模型");
                click(nativeSheet(), outgoing);
            });
            instrumentation.waitForIdleSync();
            ui(() -> {
                equal("ui-incoming-choice", AiTranslationSettings.active(false).id, "incoming model has its own choice");
                equal("ui-outgoing-choice", AiTranslationSettings.active(true).id, "composer model has its own choice");
                onlyText(clickable(onlyText(page(), "翻译模型")), outgoing);
                activity.onBackPressed();
                click(page(), "直播音频字幕");
                check(textViews(page(), "目标语言", false).isEmpty(), "captions share comment language");
                click(page(), "字幕操作说明");
                check(visibleText(nativeSheet()).contains("跟随评论翻译"), "caption help explains shared language");
                activity.translationUi().closeSheet();
                click(page(), "显示模式");
            });
            screenshot("display-mode-sheet");
            ui(() -> {
                TextView heading = onlyText(nativeSheet(), "显示模式");
                TextView firstChoice = onlyText(nativeSheet(), "双语字幕");
                int[] top = new int[2], next = new int[2];
                heading.getLocationOnScreen(top);
                firstChoice.getLocationOnScreen(next);
                int space = next[1] - top[1] - heading.getHeight() + heading.getPaddingBottom();
                check(space > 0 && space <= dp(24), "first option sits close to its title");
                check(clickable(firstChoice).getHeight() >= dp(48), "compact choices keep a usable touch target");
                click(nativeSheet(), "双语字幕");
                click(page(), "字幕翻译模型");
                click(nativeSheet(), outgoing);
                equal("ui-outgoing-choice", AiTranslationSettings.activeCaption().id, "caption choice is independent");
                click(page(), "显示模式");
                click(nativeSheet(), "仅显示原文");
                check(!AiTranslationSettings.translateCaptions() && textViews(page(), "字幕翻译模型", true).isEmpty(),
                        "transcript mode hides the translation selection");
                AiTranslationSettings.resetCaptionStyle();
                click(page(), "字幕外观");
                onlyText(page(), "字幕字号");
                check(textViews(page(), "译文字号", true).isEmpty(), "transcript mode only offers the main style");
                float initialSize = onlyText(page(), "Welcome to my stream!").getTextSize();
                click(page(), "字幕字号");
                click(nativeSheet(), "20 sp");
                check(onlyText(page(), "Welcome to my stream!").getTextSize() > initialSize,
                        "main transcript uses the larger style");
                activity.translationUi().closePage();
                click(page(), "显示模式");
                click(nativeSheet(), "仅显示译文");
                check(AiTranslationSettings.translateCaptions(), "translation only uses the selected model");
                click(page(), "字幕外观");
                onlyText(page(), "译文字号");
                check(textViews(page(), "原文字号", true).isEmpty(), "translation only hides the transcript style");
                activity.translationUi().closePage();
                click(page(), "显示模式");
                click(nativeSheet(), "双语字幕");
                AiTranslationSettings.resetCaptionStyle();
                click(page(), "字幕外观");
            });
            screenshot("caption-appearance");
            ui(() -> {
                check(onlyText(page(), "实时字幕").isSelected(), "live style is selected first");
                onlyText(page(), "字幕消失时间");
                check(textViews(page(), "历史字幕数量", true).isEmpty(), "history limit stays on the history tab");
                click(page(), "原文颜色");
                check(onlyText(page(), "默认").isSelected(), "live transcript default color stays selected when reopened");
                activity.translationUi().closePage();
                click(page(), "译文颜色");
                check(onlyText(page(), "默认").isSelected(), "live translation default color stays selected when reopened");
                activity.translationUi().closePage();
                click(page(), "背景不透明度");
                click(nativeSheet(), "30%");
                click(page(), "译文加粗");
                check(!AiTranslationSettings.captions().live.medium, "live weight is saved");
                click(page(), "历史记录");
                onlyText(page(), "Emma");
                onlyText(page(), "历史字幕数量");
                onlyText(page(), "78%");
                check(textViews(page(), "字幕消失时间", true).isEmpty(), "history has no hide timer");
                check(first(clickable(onlyText(page(), "译文加粗")), Toggle.class).checked(), "history keeps its weight");
                click(page(), "译文字号");
                click(nativeSheet(), "20 sp");
                click(page(), "译文颜色");
                click(page(), "薄荷绿");
                click(page(), "保存");
                click(page(), "文字阴影");
                click(page(), "背景不透明度");
                click(nativeSheet(), "85%");
                TextView older = onlyText(page(), "大家好！");
                TextView latest = onlyText(page(), "欢迎来到我的直播间！");
                equal(0xff76e4bc, older.getCurrentTextColor(), "older row uses history color");
                equal(0xff76e4bc, latest.getCurrentTextColor(), "latest expanded row uses history color");
                check(older.getTextSize() == latest.getTextSize(), "history rows use the same size");
            });
            screenshot("caption-history-preview");
            ScrollView appearance = uiValue(() -> first(page(), ScrollView.class));
            ui(() -> appearance.scrollTo(0, dp(64)));
            screenshot("caption-history-scrolled");
            ui(() -> {
                appearance.scrollTo(0, 0);
                float expandedSize = onlyText(page(), "欢迎来到我的直播间！").getTextSize();
                click(page(), "实时字幕");
                onlyText(page(), "30%");
                onlyText(page(), "15 sp");
                TextView translated = onlyText(page(), "欢迎来到我的直播间！");
                check(translated.getTextSize() < expandedSize, "live size is independent");
                equal(0xffffffff, translated.getCurrentTextColor(), "live color is independent");
                check(AiTranslationSettings.captions().live.shadow && !AiTranslationSettings.captions().history.shadow,
                        "shadow is independent");
                activity.translationUi().closePage();
                click(page(), "字幕外观");
                onlyText(page(), "30%");
                click(page(), "历史记录");
                onlyText(page(), "85%");
                onlyText(page(), "20 sp");
                click(page(), "恢复默认样式");
                onlyText(page(), "78%");
                onlyText(page(), "15 sp");
                check(onlyText(page(), "历史记录").isSelected(), "reset stays on the history tab");
                click(page(), "原文颜色");
                check(onlyText(page(), "默认").isSelected(), "history transcript default color stays selected when reopened");
                activity.translationUi().closePage();
                click(page(), "译文颜色");
                check(onlyText(page(), "默认").isSelected(), "history translation default color stays selected when reopened");
                activity.translationUi().closePage();
                click(page(), "实时字幕");
                onlyText(page(), "30%");
                check(!AiTranslationSettings.captions().live.medium, "history reset keeps live weight");
                click(page(), "恢复默认样式");
                onlyText(page(), "55%");
                check(AiTranslationSettings.captions().live.medium, "live reset restores live weight");
            });
            ui(() -> {
                activity.translationUi().closePage();
                equal("ui-outgoing-choice", AiTranslationSettings.activeCaption().id, "returning to bilingual keeps choice");
                activity.onBackPressed();
                click(page(), "语音识别模型");
                click(page(), "添加模型配置");
                equal("https://api.openai.com/v1", input(page(), "API 地址").getText().toString(), "speech defaults to OpenAI");
                input(page(), "配置名称").setText("Speech fixture");
                input(page(), "API 地址").setText(mockProfile.baseUrl + "/audio/transcriptions");
                input(page(), "API Key").setText("dummy-view-test-key");
                check(textViews(page(), "模型", true).isEmpty(), "speech profile has no model discovery picker");
                input(page(), "语音识别模型 ID").setText("test-asr");
                click(page(), "保存");
                click(page(), "Speech fixture");
                click(nativeSheet(), "测试语音识别");
            });
            await("speech probe shows the loopback transcript and timing", () -> {
                String message = visibleText(nativeSheet());
                return message.contains("识别结果  hello from mock") && message.contains("响应耗时");
            });
            screenshot("speech-test");
            ui(() -> {
                activity.translationUi().closeSheet();
                activity.onBackPressed();
                click(page(), "直播音频字幕");
                click(page(), "语音识别模型");
                click(nativeSheet(), "Speech fixture");
                equal("test-asr", AiTranslationSettings.activeSpeech().model, "speech model entered directly");
                equal(mockProfile.baseUrl, AiTranslationSettings.activeSpeech().baseUrl, "single endpoint suffix");
                equal("ui-incoming-choice", AiTranslationSettings.active().id, "speech settings preserve incoming model");
                equal("ui-outgoing-choice", AiTranslationSettings.active(true).id, "speech settings preserve outgoing model");
            });
            screenshot("captions");
            ui(() -> {
                activity.translationUi().closePage();
                click(page(), "翻译模型");
                onlyText(page(), "输入框翻译 · 字幕翻译");
                click(page(), incoming);
                onlyText(nativeSheet(), "用于评论翻译");
                click(nativeSheet(), "用于输入框翻译");
                equal("ui-incoming-choice", AiTranslationSettings.active(false).id, "profile menu preserves the other direction");
                equal("ui-incoming-choice", AiTranslationSettings.active(true).id, "profile menu can select the composer model");
            });
            instrumentation.waitForIdleSync();
            ui(() -> {
                activity.onBackPressed();
                click(page(), "评论翻译");
                click(page(), "翻译模型");
                check(clickable(onlyText(nativeSheet(), incoming)).isSelected(), "incoming selector reopens at its saved choice");
                click(nativeSheet(), outgoing);
                equal("ui-outgoing-choice", AiTranslationSettings.active(false).id, "incoming direction may change independently");
                equal("ui-incoming-choice", AiTranslationSettings.active(true).id, "changing incoming leaves composer selection unchanged");
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                activity.onBackPressed();
                check(AiTranslationSettings.importPublic(before), "separate-model checks restore settings");
            });
            instrumentation.waitForIdleSync();
        }
    }

    private void animationControls() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        boolean originalOwn = uiValue(AiTranslationSettings::translateOwnCommentsEnabled);
        try {
            ui(() -> {
                click(page(), "评论翻译");
                Toggle own = first(clickable(onlyText(page(), "翻译自己的评论")), Toggle.class);
                check(own != null && own.checked() == originalOwn, "own-comment switch reflects its stored value");
                click(page(), "翻译自己的评论");
                equal(!originalOwn, AiTranslationSettings.translateOwnCommentsEnabled(), "own-comment switch persists immediately");
                activity.onBackPressed();
                click(page(), "翻译动画");
            });
            await("gradual reveal child page opens", () -> !textViews(page(), "启用翻译动画", true).isEmpty());
            ui(() -> {
                onlyText(page(), "翻译动画");
                if (!AiTranslationSettings.animatedTranslationEnabled()) click(page(), "启用翻译动画");
            });
            await("animation settings page opens", () -> !textViews(page(), "显示时机", true).isEmpty());
            ui(() -> {
                onlyText(page(), "播放时长");
                onlyText(page(), "显示方式");
                equal(0, textViews(page(), "保留数量", false).size(), "animation page keeps history controls separate");
                equal(0, textViews(page(), "清理方式", false).size(), "animation page keeps retention controls separate");
                check(!visibleText(page()).contains("新评论可播放一次，已展示过的同一评论直接显示完整译文"),
                        "animation settings omit implementation rules");
                equal(0, textViews(page(), "了解显示与流式传输", false).size(), "animation has no help navigation");
                equal(0, textViews(page(), "控制收到评论的译文显示效果。", false).size(), "animation omits the redundant introduction");
                Toggle reveal = first(clickable(onlyText(page(), "启用翻译动画")), Toggle.class);
                ImageView info = first(clickable(onlyText(page(), "启用翻译动画")), ImageView.class);
                check(info != null && info.performClick(), "animation retains its purpose info control");
                onlyText(nativeSheet(), "让评论和字幕译文逐字或逐段出现。");
                check(reveal.checked(), "opening purpose info does not toggle gradual reveal");
                activity.translationUi().closeSheet();
                click(page(), "显示时机");
                onlyText(nativeSheet(), "边接收边显示");
                click(nativeSheet(), "完整返回后播放");
                check(AiTranslationSettings.revealAfterComplete(), "buffered display timing saves");
                onlyText(clickable(onlyText(page(), "显示时机")), "完整返回后播放");
                click(page(), "显示方式");
                onlyText(nativeSheet(), "小段（默认）");
                click(nativeSheet(), "逐字");
                check(AiTranslationSettings.revealByCharacter(), "character reveal style saves");
                click(page(), "播放时长");
                onlyText(nativeSheet(), "300 毫秒");
                onlyText(nativeSheet(), "600 毫秒（默认）");
                click(nativeSheet(), "1200 毫秒");
                equal(1200, AiTranslationSettings.revealDurationMillis(), "duration preset saves");
                click(page(), "播放时长");
                click(nativeSheet(), "自定义");
                EditText custom = first(nativeSheet(), EditText.class);
                check(custom != null, "custom playback duration has a number field");
                equal("1200", custom.getText().toString(), "custom duration starts with the current value");
                for (String invalid : new String[]{"99", "5001", "999999999999999999"}) {
                    custom.setText(invalid);
                    click(nativeSheet(), "保存");
                    check(custom.getError() != null, "invalid duration stays in its editor: " + invalid);
                    equal(1200, AiTranslationSettings.revealDurationMillis(), "invalid duration cannot overwrite its saved value");
                }
                custom.setText("5000");
                click(nativeSheet(), "保存");
                equal(5000, AiTranslationSettings.revealDurationMillis(), "maximum duration is accepted");
                click(page(), "播放时长");
                check(clickable(onlyText(nativeSheet(), "自定义")).isSelected(), "custom playback duration reopens selected");
                click(nativeSheet(), "自定义");
                first(nativeSheet(), EditText.class).setText("100");
                click(nativeSheet(), "保存");
                equal(100, AiTranslationSettings.revealDurationMillis(), "minimum duration is accepted");
                onlyText(clickable(onlyText(page(), "播放时长")), "100 毫秒");
            });
            screenshot("animation-settings");
            ui(() -> {
                activity.onBackPressed();
                onlyText(clickable(onlyText(page(), "翻译动画")), "逐字");
                click(page(), "翻译动画");
            });
            await("animation settings reopen with saved values", () -> !textViews(page(), "显示时机", true).isEmpty());
            ui(() -> {
                onlyText(clickable(onlyText(page(), "显示时机")), "完整返回后播放");
                onlyText(clickable(onlyText(page(), "播放时长")), "100 毫秒");
                onlyText(clickable(onlyText(page(), "显示方式")), "逐字");
                click(page(), "启用翻译动画");
                check(!AiTranslationSettings.animatedTranslationEnabled(), "child-page master switch disables reveal");
                equal(0, textViews(page(), "显示时机", true).size(), "disabled reveal hides timing controls");
                equal(0, textViews(page(), "播放时长", true).size(), "disabled reveal hides duration controls");
                equal(0, textViews(page(), "显示方式", true).size(), "disabled reveal hides style controls");
                check(!visibleText(page()).contains("播放时长和显示方式用于"), "disabled reveal hides animation details");
                activity.onBackPressed();
                onlyText(clickable(onlyText(page(), "翻译动画")), "已关闭");
                click(page(), "翻译动画");
                click(page(), "启用翻译动画");
                onlyText(clickable(onlyText(page(), "显示时机")), "完整返回后播放");
                onlyText(clickable(onlyText(page(), "播放时长")), "100 毫秒");
                onlyText(clickable(onlyText(page(), "显示方式")), "逐字");
                activity.onBackPressed();
                click(page(), "评论翻译");
                check(first(clickable(onlyText(page(), "翻译自己的评论")), Toggle.class).checked() != originalOwn,
                        "own-comment preference survives child-page navigation");
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                while (((ArrayDeque<?>) field("pages").get(activity)).size() > 1) activity.translationUi().closePage();
                check(AiTranslationSettings.importPublic(before), "animation UI checks restore the fixture's previous preferences");
            });
        }
    }

    private void historyControls() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        try {
            ui(() -> {
                click(page(), "翻译动画");
                if (AiTranslationSettings.animatedTranslationEnabled()) click(page(), "启用翻译动画");
                activity.onBackPressed();
                onlyText(clickable(onlyText(page(), "翻译动画")), "已关闭");
                AiTranslationSettings.setDisplayRecordLimit(20000);
                click(page(), "评论翻译");
            });
            await("history opens with animation disabled", () -> !textViews(page(), "保留数量", true).isEmpty());
            ui(() -> {
                onlyText(page(), "翻译记录");
                onlyText(page(), "清理方式");
                check(!AiTranslationSettings.animatedTranslationEnabled(), "history controls do not enable animation");
                String rendered = visibleText(page());
                check(!rendered.contains("内存") && !rendered.contains("提前清理") && !rendered.contains("32 MiB"),
                        "history settings omit storage implementation explanations");
                equal(0, textViews(page(), "了解记录保留规则", false).size(), "history has no help navigation");
                click(page(), "保留数量");
                for (String label : new String[]{"100", "200", "500", "1000（默认）", "自定义"}) {
                    onlyText(nativeSheet(), label);
                }
                check(clickable(onlyText(nativeSheet(), "自定义")).isSelected(), "a saved former preset is now custom");
                equal(20000, AiTranslationSettings.displayRecordLimit(), "opening the picker preserves the old limit");
                click(nativeSheet(), "500");
                equal(500, AiTranslationSettings.displayRecordLimit(), "history record preset saves");
                onlyText(clickable(onlyText(page(), "保留数量")), "500 条");
                click(page(), "保留数量");
                check(clickable(onlyText(nativeSheet(), "500")).isSelected(), "history record preset reopens selected");
                click(nativeSheet(), "自定义");
                EditText limit = first(nativeSheet(), EditText.class);
                check(limit != null, "custom history record limit has a number field");
                equal("500", limit.getText().toString(), "custom record limit starts with the current value");
                for (String invalid : new String[]{"99", "50001", "999999999999999999"}) {
                    limit.setText(invalid);
                    click(nativeSheet(), "保存");
                    check(limit.getError() != null, "invalid record limit stays in its editor: " + invalid);
                    equal(500, AiTranslationSettings.displayRecordLimit(), "invalid record limit cannot overwrite its saved value");
                }
                limit.setText("12345");
                click(nativeSheet(), "保存");
                equal(12345, AiTranslationSettings.displayRecordLimit(), "custom record limit saves");
                click(page(), "保留数量");
                check(clickable(onlyText(nativeSheet(), "自定义")).isSelected(), "custom history record limit reopens selected");
                activity.translationUi().closeSheet();
                click(page(), "清理方式");
                onlyText(nativeSheet(), "退出直播间时清空（默认）");
                click(nativeSheet(), "保留到 TikTok 进程结束");
                equal(AiTranslationSettings.DISPLAY_RETENTION_PROCESS, AiTranslationSettings.displayRetentionMode(),
                        "process lifetime retention saves");
                check(!AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit(), "process retention keeps records across live rooms");
                onlyText(clickable(onlyText(page(), "清理方式")), "保留到 TikTok 进程结束");
                click(page(), "清理方式");
                check(clickable(onlyText(nativeSheet(), "保留到 TikTok 进程结束")).isSelected(),
                        "process retention reopens selected");
                click(nativeSheet(), "退出直播间时清空（默认）");
                check(AiTranslationSettings.shouldClearDisplayRecordsOnRoomExit(), "default room exit clearing can be restored");
                click(page(), "清理方式");
                click(nativeSheet(), "保留到 TikTok 进程结束");
            });
            screenshot("translation-history");
            ui(() -> {
                activity.onBackPressed();
                onlyText(page(), "评论翻译");
                click(page(), "评论翻译");
            });
            await("history reopens with saved values", () -> !textViews(page(), "保留数量", true).isEmpty());
            ui(() -> {
                onlyText(clickable(onlyText(page(), "保留数量")), "12345 条");
                onlyText(clickable(onlyText(page(), "清理方式")), "保留到 TikTok 进程结束");
                check(!AiTranslationSettings.animatedTranslationEnabled(), "history navigation keeps animation disabled");
                activity.onBackPressed();
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                while (((ArrayDeque<?>) field("pages").get(activity)).size() > 1) activity.translationUi().closePage();
                check(AiTranslationSettings.importPublic(before), "history UI restores its previous preferences");
            });
        }
    }

    private void revealTogglePersistence() throws Exception {
        boolean before = uiValue(AiTranslationSettings::animatedTranslationEnabled);
        try {
            ui(() -> click(page(), "翻译动画"));
            await("reveal child page opens for its master switch", () -> !textViews(page(), "启用翻译动画", true).isEmpty());
            ui(() -> {
                Toggle reveal = first(clickable(onlyText(page(), "启用翻译动画")), Toggle.class);
                check(reveal != null && reveal.checked() == before, "reveal toggle reflects its saved setting");
                click(page(), "启用翻译动画");
                equal(!before, AiTranslationSettings.animatedTranslationEnabled(), "reveal toggle saves immediately");
            });
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            await("returning restores the translation root", () -> !textViews(page(), "翻译动画", true).isEmpty());
            ui(() -> click(page(), "翻译动画"));
            await("reveal child page can be opened even when disabled", () -> !textViews(page(), "启用翻译动画", true).isEmpty());
            ui(() -> {
                Toggle reveal = first(clickable(onlyText(page(), "启用翻译动画")), Toggle.class);
                check(reveal != null && reveal.checked() != before, "returning to settings restores the saved reveal selection");
                click(page(), "启用翻译动画");
                equal(before, AiTranslationSettings.animatedTranslationEnabled(), "reveal selection can be restored");
                activity.onBackPressed();
            });
        } finally {
            ui(() -> {
                while (((ArrayDeque<?>) field("pages").get(activity)).size() > 1) activity.translationUi().closePage();
                AiTranslationSettings.setAnimatedTranslationEnabled(before);
            });
        }
    }

    private void translationFailureGuidance() throws Exception {
        ui(() -> {
            click(page(), "翻译模型");
            click(page(), mockProfile.name);
            click(nativeSheet(), "测试翻译");
        });
        await("test translation shows protocol migration guidance", () -> {
            String text = visibleText(nativeSheet());
            return text.contains("HTTP 400") && text.contains("OpenAI Responses");
        });
        ui(() -> {
            String text = visibleText(nativeSheet());
            check(text.contains("重新填写 API Key"), "protocol change explains credential re-entry");
            check(!text.contains("dummy-view-test-key") && !text.contains("虚构私密评论")
                    && !text.contains(PROVIDER_ERROR_MESSAGE), "provider error content is never displayed");
        });
        screenshot("translation-error");
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("error sheet closes without leaving translation settings", () -> field("sheet").get(activity) == null
                && !textViews(page(), "添加模型配置", true).isEmpty());
    }

    private void excludedLanguageSelection() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        try {
            languageMenuConsistency();
            ui(() -> click(page(), "不翻译语言"));
            await("skip-language sheet completes layout", () -> field("sheet").get(activity) instanceof View
                    && ((View) field("sheet").get(activity)).getHeight() > 0);
            ui(() -> {
                View sheet = nativeSheet();
                check(!visibleText(sheet).contains("混合语言、简繁混用或无法确定的评论仍会翻译"),
                        "language choices omit detection implementation details");
                equal(0, textViews(sheet, "了解语言识别", false).size(), "skip languages has no help navigation");
                equal(0, textViews(sheet, "恢复默认（跟随接收目标语言）", false).size(),
                        "skip-language sheet has no restore-default shortcut");
                equal(0, textViews(sheet, "清空（所有语言均可翻译）", false).size(),
                        "skip-language sheet has no clear-all shortcut");
                onlyText(sheet, "简体中文");
                onlyText(sheet, "繁体中文");
                equal(11, countLanguageToggles(sheet), "skip-language list keeps the eleven target-language choices");
                onlyText(sheet, "自定义语言");
                String codeHint = input(sheet, "自定义语言").getHint().toString();
                check(codeHint.contains("th, it") && codeHint.contains("逗号或空格"),
                        "custom skip languages explain the code and separator format nearby");
                equal(0, textViews(sheet, "语言代码", false).size(),
                        "custom skip languages do not repeat a second field label");
                check(!visibleText(sheet).contains("th、el、he、it、vi、tr、id、ms、tl、hi、uk、fa、bn"),
                        "custom skip languages omit the long supported-code note");
                View save = clickable(onlyText(sheet, "保存"));
                Rect saveBounds = new Rect();
                check(save.getGlobalVisibleRect(saveBounds), "skip-language Save is visible");
                equal(save.getHeight(), saveBounds.height(), "skip-language Save is not clipped by the language list");
            });
            screenshot("skip-languages-sheet");
            ui(() -> {
                String preferences = AiTranslationSettings.exportPublic();
                View sheet = nativeSheet();
                Toggle selected = first(clickable(onlyText(sheet, "日本語")), Toggle.class);
                boolean previous = selected.checked();
                click(sheet, "日本語");
                EditText custom = input(sheet, "自定义语言");
                String oldCustom = custom.getText().toString();
                custom.setText("th, it");
                custom.setSelection(1, 4);
                equal(preferences, AiTranslationSettings.exportPublic(), "language draft edits wait for Save");
                equal(!previous, first(clickable(onlyText(sheet, "日本語")), Toggle.class).checked(),
                        "language selection can be edited without saving it");
                click(sheet, "日本語");
                custom.setText(oldCustom);
            });
            ui(() -> {
                List<String> saved = AiTranslationSettings.excludedReceiveLanguages();
                clearLanguageSelections(nativeSheet());
                equal(saved, AiTranslationSettings.excludedReceiveLanguages(), "unchecking all languages still waits for Save");
                click(nativeSheet(), "保存");
            });
            await("saving no skip languages returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                check(!AiTranslationSettings.excludedReceiveLanguagesDefault(), "an empty saved selection is explicit");
                check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "manually unchecking all allows every incoming language");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "无");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                click(sheet, "简体中文");
                click(sheet, "日本語");
                check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "multi-select changes wait for Save");
                click(sheet, "保存");
            });
            await("saving skip languages returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "multiple skip languages are saved through production controls");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "已选 2");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", false);
                check(first(clickable(onlyText(sheet, "日本語")), Toggle.class).checked(),
                        "saved Japanese choice reopens selected");
                click(sheet, "简体中文");
                click(sheet, "繁体中文");
                click(sheet, "保存");
            });
            await("saving Traditional Chinese returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Traditional Chinese saves independently of Simplified Chinese");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", false);
                languageSelected(sheet, "繁体中文", true);
                click(sheet, "简体中文");
                click(sheet, "保存");
            });
            await("saving both Chinese scripts returns to settings", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "both Chinese scripts can be saved together");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "已选 3");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", true);
                click(sheet, "简体中文");
                click(sheet, "繁体中文");
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "editing both Chinese choices does not save before confirmation");
            });
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            await("Back cancels skip-language edits", () -> field("sheet").get(activity) == null);
            ui(() -> {
                equal(Arrays.asList("zh-Hans", "zh-Hant", "ja"), AiTranslationSettings.excludedReceiveLanguages(),
                        "closing without Save preserves both Chinese choices");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", true);
                clearLanguageSelections(sheet);
                click(sheet, "保存");
            });
            await("manual empty selection saves from a multi-language state", () -> field("sheet").get(activity) == null);
            ui(() -> {
                check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "all saved languages can be individually unchecked");
                click(page(), "不翻译语言");
                View sheet = nativeSheet();
                languageSelected(sheet, "简体中文", false);
                languageSelected(sheet, "繁体中文", false);
                languageSelected(sheet, "日本語", false);
                activity.translationUi().closeSheet();
            });
            customExcludedLanguageSelection();
            ui(() -> {
                // Default-follow remains supported for fresh settings and imported backups;
                // seed that fixture directly because it is no longer a user-facing action.
                AiTranslationSettings.setReceiveLanguage("zh-Hans");
                AiTranslationSettings.setExcludedReceiveLanguages(null);
            });
            await("fresh-settings default is reflected on the root", () ->
                    !textViews(clickable(onlyText(page(), "不翻译语言")), "简体中文", true).isEmpty());
            ui(() -> {
                check(AiTranslationSettings.excludedReceiveLanguagesDefault(), "default follows incoming target language");
                equal(LiveTranslationLanguagePolicy.defaultsForTarget(AiTranslationSettings.receiveLanguage()),
                        AiTranslationSettings.excludedReceiveLanguages(), "default resolves the selected incoming target");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "简体中文");
                check(!visibleText(clickable(onlyText(page(), "不翻译语言"))).contains("默认："),
                        "settings row shows the language without a default prefix");
                click(page(), "目标语言");
                View sheet = nativeSheet();
                onlyText(sheet, "简体中文");
                onlyText(sheet, "繁体中文");
                click(sheet, "简体中文");
                equal("zh-Hans", AiTranslationSettings.receiveLanguage(), "Simplified Chinese target shortcut saves");
                equal(Arrays.asList("zh-Hans"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Simplified Chinese default excludes only its own script");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "简体中文");
                click(page(), "不翻译语言");
                sheet = nativeSheet();
                languageSelected(sheet, "简体中文", true);
                languageSelected(sheet, "繁体中文", false);
                activity.translationUi().closeSheet();
                click(page(), "目标语言");
                click(nativeSheet(), "繁体中文");
                equal("zh-Hant", AiTranslationSettings.receiveLanguage(), "Traditional Chinese target shortcut saves");
                check(AiTranslationSettings.excludedReceiveLanguagesDefault(), "changing target retains default mode");
                equal(Arrays.asList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages(),
                        "Traditional Chinese default excludes only its own script");
                onlyText(clickable(onlyText(page(), "不翻译语言")), "繁体中文");
                click(page(), "不翻译语言");
                sheet = nativeSheet();
                languageSelected(sheet, "简体中文", false);
                languageSelected(sheet, "繁体中文", true);
                activity.translationUi().closeSheet();
                activity.onBackPressed();
                click(page(), "输入框翻译");
                click(page(), "目标语言");
                sheet = nativeSheet();
                onlyText(sheet, "简体中文");
                click(sheet, "繁体中文");
                equal("zh-Hant", AiTranslationSettings.sendLanguage(), "outgoing target also offers Traditional Chinese");
                equal(Arrays.asList("zh-Hant"), AiTranslationSettings.excludedReceiveLanguages(),
                        "changing outgoing target does not change incoming exclusions");
            });
            screenshot("skip-languages");
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                activity.onBackPressed();
                check(AiTranslationSettings.importPublic(before), "skip-language checks restore their original configuration");
            });
        }
    }

    private void languageMenuConsistency() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        List<String> expected = Arrays.asList("简体中文", "繁体中文", "English", "日本語", "한국어",
                "Español", "Français", "Deutsch", "Português", "Русский", "العربية");
        ui(() -> {
            click(page(), "评论翻译");
            click(page(), "目标语言");
            List<String> incoming = languageMenuLabels(nativeSheet(), false);
            activity.translationUi().closeSheet();
            activity.onBackPressed();
            click(page(), "输入框翻译");
            click(page(), "目标语言");
            onlyText(nativeSheet(), "目标语言");
            List<String> outgoing = languageMenuLabels(nativeSheet(), false);
            activity.translationUi().closeSheet();
            activity.onBackPressed();
            click(page(), "评论翻译");
            click(page(), "不翻译语言");
            List<String> excluded = languageMenuLabels(nativeSheet(), true);
            activity.translationUi().closeSheet();
            equal(expected, incoming, "incoming target menu has the expected language labels and order");
            equal(incoming, outgoing, "incoming and outgoing menus expose the same language labels and order");
            equal(incoming, excluded, "skip-language toggles exactly match the target-language labels and order");
            equal(before, AiTranslationSettings.exportPublic(), "inspecting all three language menus saves no setting");
        });
    }

    private static List<String> languageMenuLabels(View sheet, boolean togglesOnly) {
        ScrollView scroll = first(sheet, ScrollView.class);
        check(scroll != null && scroll.getChildAt(0) instanceof ViewGroup, "language menu has a scrolling list");
        ViewGroup list = (ViewGroup) scroll.getChildAt(0);
        List<String> labels = new ArrayList<>();
        for (int index = 0; index < list.getChildCount(); index++) {
            View row = list.getChildAt(index);
            if (!row.isClickable() || (togglesOnly && first(row, Toggle.class) == null)) continue;
            TextView label = first(row, TextView.class);
            check(label != null, "language choice has a text label");
            if (!"自定义".contentEquals(label.getText())) labels.add(label.getText().toString());
        }
        return labels;
    }

    private void customExcludedLanguageSelection() throws Exception {
        List<String> combined = Arrays.asList("ja", "th", "el", "he", "it");
        ui(() -> {
            check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(), "custom-language fixture starts empty");
            AiTranslationSettings.setExcludedReceiveLanguages(Arrays.asList("th", "el", "he"));
            click(page(), "不翻译语言");
            equal("th, el, he", input(nativeSheet(), "自定义语言").getText().toString(),
                    "previously saved Thai, Greek and Hebrew selections reopen as custom codes");
            equal(11, countLanguageToggles(nativeSheet()), "moved custom languages do not add preset toggles");
            click(nativeSheet(), "保存");
            equal(Arrays.asList("th", "el", "he"), AiTranslationSettings.excludedReceiveLanguages(),
                    "saving the prefilled custom field preserves languages moved out of the preset list");
            AiTranslationSettings.setExcludedReceiveLanguages(new ArrayList<>());
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            EditText codes = input(sheet, "自定义语言");
            equal("", codes.getText().toString(), "empty custom selections open with an empty field");
            ScrollView list = first(sheet, ScrollView.class);
            check(list != null, "presets and custom language input share the capped scrolling list");
            list.fullScroll(View.FOCUS_DOWN);
            click(sheet, "日本語");
            codes.setText("TH-th， el he it, th, el, ja-JP");
            check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(),
                    "pending preset and custom-code edits wait for Save");
            codes.setText("TH-th, zz-ZZ, el");
            click(sheet, "保存");
            check(codes.getError() != null, "unsupported custom language displays a field error");
            check(field("sheet").get(activity) == sheet, "invalid custom input keeps the editor open");
            check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(),
                    "invalid custom input cannot partially save valid codes or the pending preset");
            codes.setText("TH-th， el he it, th, el, ja-JP");
            codes.clearFocus();
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                    activity.getWindow().getDecorView().getWindowToken(), 0);
        });
        instrumentation.waitForIdleSync();
        if (Build.VERSION.SDK_INT >= 30) {
            await("custom-language Back check closes the keyboard first", () -> !activity.getWindow().getDecorView()
                    .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("Back discards custom and preset edits", () -> field("sheet").get(activity) == null);
        ui(() -> {
            check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(),
                    "Back preserves the previous language selection");
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            languageSelected(sheet, "日本語", false);
            equal("", input(sheet, "自定义语言").getText().toString(), "discarded custom codes do not reopen");
            click(sheet, "日本語");
            input(sheet, "自定义语言").setText("TH-th， el he it, th, el, ja-JP");
            click(sheet, "保存");
        });
        await("valid custom languages save together with the preset", () -> field("sheet").get(activity) == null);
        ui(() -> {
            equal(combined, AiTranslationSettings.excludedReceiveLanguages(),
                    "custom codes canonicalize, deduplicate and combine with pending presets");
            onlyText(clickable(onlyText(page(), "不翻译语言")), "已选 5");
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            languageSelected(sheet, "日本語", true);
            equal("th, el, he, it", input(sheet, "自定义语言").getText().toString(),
                    "saved custom codes reopen canonically without duplicating the preset");
        });
        await("custom-language input receives its layout", () -> input(nativeSheet(), "自定义语言").getHeight() > 0);
        ui(() -> first(nativeSheet(), ScrollView.class).fullScroll(View.FOCUS_DOWN));
        await("custom-language input is reachable at the bottom of the list", () -> {
            EditText codes = input(nativeSheet(), "自定义语言");
            Rect bounds = new Rect();
            return codes.getGlobalVisibleRect(bounds) && bounds.height() == codes.getHeight();
        });
        screenshot("skip-languages-custom");
        ui(() -> {
            View sheet = nativeSheet();
            input(sheet, "自定义语言").setText("");
            equal(combined, AiTranslationSettings.excludedReceiveLanguages(),
                    "clearing custom codes still waits for Save");
            click(sheet, "保存");
        });
        await("deleting custom codes saves", () -> field("sheet").get(activity) == null);
        ui(() -> {
            equal(Arrays.asList("ja"), AiTranslationSettings.excludedReceiveLanguages(),
                    "deleting custom codes preserves checked presets");
            onlyText(clickable(onlyText(page(), "不翻译语言")), "日本語");
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            languageSelected(sheet, "日本語", true);
            equal("", input(sheet, "自定义语言").getText().toString(), "deleted custom codes reopen empty");
            clearLanguageSelections(sheet);
            click(sheet, "保存");
        });
        await("custom-language fixture returns to an explicit empty selection", () -> field("sheet").get(activity) == null);
        ui(() -> {
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            click(sheet, "Русский");
            click(sheet, "العربية");
            check(AiTranslationSettings.excludedReceiveLanguages().isEmpty(),
                    "Russian and Arabic preset edits still wait for Save");
            click(sheet, "保存");
        });
        await("Russian and Arabic save as preset choices", () -> field("sheet").get(activity) == null);
        ui(() -> {
            equal(Arrays.asList("ru", "ar"), AiTranslationSettings.excludedReceiveLanguages(),
                    "Russian and Arabic are saved through their preset toggles");
            click(page(), "不翻译语言");
            View sheet = nativeSheet();
            languageSelected(sheet, "Русский", true);
            languageSelected(sheet, "العربية", true);
            equal("", input(sheet, "自定义语言").getText().toString(),
                    "Russian and Arabic reopen as toggles instead of custom codes");
            clearLanguageSelections(sheet);
            click(sheet, "保存");
        });
        await("preset checks return to an explicit empty selection", () -> field("sheet").get(activity) == null);
    }

    private static void languageSelected(View sheet, String label, boolean expected) {
        Toggle toggle = first(clickable(onlyText(sheet, label)), Toggle.class);
        check(toggle != null, "skip language has its native toggle: " + label);
        equal(expected, toggle.checked(), "skip language reopens with the saved selection: " + label);
    }

    private static int countLanguageToggles(View root) {
        int count = root instanceof Toggle ? 1 : 0;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) count += countLanguageToggles(group.getChildAt(index));
        }
        return count;
    }

    private static void clearLanguageSelections(View root) {
        if (root instanceof Toggle && ((Toggle) root).checked()) {
            check(clickable(root).performClick(), "selected language can be unchecked individually");
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) clearLanguageSelections(group.getChildAt(index));
        }
    }

    private void promptTimeoutAndColorSettings() throws Exception {
        String before = uiValue(AiTranslationSettings::exportPublic);
        String originalPrompt = uiValue(AiTranslationSettings::promptTemplate);
        int originalTimeout = uiValue(AiTranslationSettings::timeoutSeconds);
        String originalColor = uiValue(AiTranslationSettings::translationColor);
        String customPrompt = "Translate naturally.\nKeep the speaker's casual tone.";
        try {
            ui(() -> { click(page(), "高级设置"); click(page(), "翻译提示词"); });
            await("prompt editor opens", () -> !textViews(page(), "提示词内容", true).isEmpty());
            ui(() -> {
                check(!visibleText(page()).contains("{targetLanguage}"), "prompt editor has no target placeholder explanation");
                equal(0, textViews(page(), "提示词用法", false).size(), "prompt editor has no help navigation");
                equal(originalPrompt, input(page(), "提示词内容").getText().toString(), "prompt editor loads the saved prompt");
                input(page(), "提示词内容").setText(customPrompt);
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "editing a prompt does not save before confirmation");
                EditText editor = input(page(), "提示词内容");
                editor.setSelection(3, 15);
                equal(customPrompt, editor.getText().toString(), "prompt editor retains pending multiline text");
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "prompt selection does not save pending edits");
                activity.onBackPressed();
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "Back discards prompt edits");
                click(page(), "翻译提示词");
                input(page(), "提示词内容").setText(customPrompt);
            });
            screenshot("prompt");
            ui(() -> {
                click(page(), "保存");
                equal(customPrompt, AiTranslationSettings.promptTemplate(), "multiline custom prompt saves through production controls");
                onlyText(clickable(onlyText(page(), "翻译提示词")), "自定义");
                click(page(), "翻译提示词");
                equal(customPrompt, input(page(), "提示词内容").getText().toString(), "saved custom prompt reopens unchanged");
                click(page(), "恢复默认提示词");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, input(page(), "提示词内容").getText().toString(),
                        "restore default fills the prompt editor");
                equal(customPrompt, AiTranslationSettings.promptTemplate(), "restoring default waits for Save");
                click(page(), "保存");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate(), "default prompt saves");
                onlyText(clickable(onlyText(page(), "翻译提示词")), "默认");
                click(page(), "翻译提示词");
                input(page(), "提示词内容").setText("   \n");
                click(page(), "保存");
                equal(AiTranslationSettings.DEFAULT_PROMPT_TEMPLATE, AiTranslationSettings.promptTemplate(), "blank prompt restores the default");
                click(page(), "翻译超时");
                View sheet = nativeSheet();
                onlyText(sheet, "15 秒（默认）");
                onlyText(sheet, "5 秒");
                onlyText(sheet, "120 秒");
            });
            screenshot("timeout");
            ui(() -> {
                click(nativeSheet(), "30 秒");
                equal(30, AiTranslationSettings.timeoutSeconds(), "timeout preset saves");
                onlyText(clickable(onlyText(page(), "翻译超时")), "30 秒");
                click(page(), "翻译超时");
                click(nativeSheet(), "自定义");
                EditText input = first(nativeSheet(), EditText.class);
                equal("30", input.getText().toString(), "custom timeout opens the current value");
                input.setText("4");
                click(nativeSheet(), "保存");
                check(input.getError() != null, "timeout below the range shows a field error");
                equal(30, AiTranslationSettings.timeoutSeconds(), "invalid timeout leaves the saved value unchanged");
                input.setText("121");
                click(nativeSheet(), "保存");
                check(input.getError() != null, "timeout above the range shows a field error");
                equal(30, AiTranslationSettings.timeoutSeconds(), "too-long timeout is not saved");
                input.setText("23");
                click(nativeSheet(), "保存");
                equal(23, AiTranslationSettings.timeoutSeconds(), "valid custom timeout saves");
                onlyText(clickable(onlyText(page(), "翻译超时")), "23 秒");
                click(page(), "翻译超时");
                check(clickable(onlyText(nativeSheet(), "自定义")).isSelected(), "custom timeout reopens with its radio selected");
                activity.translationUi().closeSheet();
                activity.onBackPressed();
                click(page(), "评论外观");
            });
            await("translation color editor opens", () -> !textViews(page(), "自定义 HEX 颜色", true).isEmpty());
            ui(() -> {
                onlyText(page(), "译文颜色");
                check(!visibleText(page()).contains("仅调整评论译文颜色"), "color editor omits the redundant explanation");
                for (String preset : new String[]{"默认（浅蓝）", "薄荷绿", "暖黄", "粉色", "白色", "淡紫"}) {
                    check(onlyText(page(), preset).isClickable(), "all six color presets are selectable: " + preset);
                }
                check(textViews(page(), "浅蓝", false).isEmpty(), "default is the only light-blue preset");
                EditText hex = input(page(), "自定义 HEX 颜色");
                equal(originalColor, hex.getText().toString(), "color editor opens the stored value");
                colorSlidersMatch(page(), TranslationAppearance.resolveColor(originalColor));
                hex.setText("#12abef");
                equal(0xff12abef, commentPreviewColor(page()), "custom color previews immediately");
                colorSlidersMatch(page(), 0xff12abef);
                equal("#12ABEF", AiTranslationSettings.translationColor(), "valid HEX saves immediately in canonical form");
                setColorChannel(page(), "红色 R", 52);
                setColorChannel(page(), "绿色 G", 86);
                setColorChannel(page(), "蓝色 B", 120);
                equal("#345678", hex.getText().toString(), "RGB picker updates the HEX editor through real user actions");
                equal(0xff345678, commentPreviewColor(page()), "RGB picker updates the preview immediately");
                colorSlidersMatch(page(), 0xff345678);
                equal("#345678", AiTranslationSettings.translationColor(), "accessible RGB changes save immediately");
                activity.onBackPressed();
                click(page(), "评论外观");
                hex = input(page(), "自定义 HEX 颜色");
                equal("#345678", hex.getText().toString(), "reopening retains the chosen RGB value");
                colorSlidersMatch(page(), 0xff345678);
                for (String invalid : new String[]{"#GGGGGG", "#8012ABEF", "#12"}) {
                    hex.setText(invalid);
                    check(hex.getError() != null, "invalid HEX shows an error");
                    equal("#345678", AiTranslationSettings.translationColor(), "invalid input keeps the last valid color");
                    equal(0xff345678, commentPreviewColor(page()), "invalid input preserves the preview");
                }
                click(page(), "暖黄");
                equal("#FFD166", hex.getText().toString(), "preset fills the HEX editor");
                equal(0xffffd166, commentPreviewColor(page()),
                        "preset previews immediately");
                colorSlidersMatch(page(), 0xffffd166);
                check(clickable(onlyText(page(), "暖黄")).isSelected(), "chosen color preset has its selected state");
                equal("#FFD166", AiTranslationSettings.translationColor(), "preset saves without an extra tap");
                click(page(), "译文字号");
                click(nativeSheet(), "110%");
                equal(0xffffd166, commentPreviewColor(page()), "changing size preserves the new color");
                android.text.Spanned sample = (android.text.Spanned) first(page(), TextView.class).getText();
                TranslationIcon[] icons = sample.getSpans(sample.toString().indexOf('\n'), sample.length(), TranslationIcon.class);
                equal(2, icons.length, "preview includes both result icons");
                for (TranslationIcon icon : icons) {
                    android.graphics.Paint ink = (android.graphics.Paint) Reflect.get(icon, "ink");
                    equal(0xffffd166, ink.getColor(), "result icon follows the preset after changing size");
                }
                click(page(), "译文字号");
                click(nativeSheet(), "90%（默认）");
            });
            screenshot("translation-color");
            ui(() -> {
                input(page(), "自定义 HEX 颜色").setText("#FF9FC9");
                colorSlidersMatch(page(), 0xffff9fc9);
                activity.onBackPressed();
                equal("#FF9FC9", AiTranslationSettings.translationColor(), "Back keeps the valid color");
                click(page(), "评论外观");
                click(page(), "淡紫");
                equal("#C4B5FD", input(page(), "自定义 HEX 颜色").getText().toString(), "lavender preset fills HEX");
                colorSlidersMatch(page(), 0xffc4b5fd);
                equal(0xffc4b5fd, commentPreviewColor(page()),
                        "lavender preset updates the preview");
                check(onlyText(page(), "淡紫").isSelected(), "lavender preset is selected");
                equal("#C4B5FD", AiTranslationSettings.translationColor(), "lavender preset saves");
                check(onlyText(page(), "淡紫").isSelected(), "saved lavender preset reopens selected");
                click(page(), "默认（浅蓝）");
                equal("", input(page(), "自定义 HEX 颜色").getText().toString(), "default preset keeps the empty override");
                colorSlidersMatch(page(), TranslationAppearance.resolveColor(""));
                equal("", AiTranslationSettings.translationColor(), "default color clears the custom override");
            });
        } finally {
            ui(() -> {
                if (field("sheet").get(activity) != null) activity.translationUi().closeSheet();
                while (((ArrayDeque<?>) field("pages").get(activity)).size() > 1) activity.translationUi().closePage();
                check(AiTranslationSettings.importPublic(before), "prompt, timeout and color checks restore their original configuration");
                equal(originalPrompt, AiTranslationSettings.promptTemplate(), "original prompt restored after checks");
                equal(originalTimeout, AiTranslationSettings.timeoutSeconds(), "original timeout restored after checks");
                equal(originalColor, AiTranslationSettings.translationColor(), "original color restored after checks");
            });
        }
    }

    private static int commentPreviewColor(View root) {
        if (root instanceof TextView && !(root instanceof EditText)) {
            TextView preview = (TextView) root;
            CharSequence value = preview.getText();
            if (value instanceof android.text.Spanned && value.toString().contains("Alex")) {
                android.text.Spanned text = (android.text.Spanned) value;
                android.text.style.ForegroundColorSpan[] spans = text.getSpans(0, text.length(),
                        android.text.style.ForegroundColorSpan.class);
                int translationStart = text.toString().lastIndexOf('\n');
                int latestStart = translationStart - 1;
                int color = 0;
                for (android.text.style.ForegroundColorSpan span : spans) {
                    int start = text.getSpanStart(span);
                    if (start >= translationStart && start > latestStart) {
                        latestStart = start;
                        color = span.getForegroundColor();
                    }
                }
                check(latestStart >= translationStart, "comment preview exposes its translation color: " + value);
                return color;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                if (child instanceof TextView && !(child instanceof EditText)
                        && ((TextView) child).getText().toString().contains("Alex")) {
                    return commentPreviewColor(child);
                }
                if (child instanceof ViewGroup) {
                    try { return commentPreviewColor(child); }
                    catch (AssertionError ignored) { }
                }
            }
        }
        throw new AssertionError("comment preview text is present");
    }

    private static void colorSlidersMatch(View root, int color) {
        String[] channels = {"红色 R", "绿色 G", "蓝色 B"};
        for (int index = 0; index < channels.length; index++) {
            SeekBar slider = colorChannel(root, channels[index]);
            equal(255, slider.getMax(), "color slider exposes the full channel range: " + channels[index]);
            equal((color >> (16 - index * 8)) & 255, slider.getProgress(), "color slider follows the current color: " + channels[index]);
        }
    }

    private static void setColorChannel(View root, String description, int value) {
        SeekBar slider = colorChannel(root, description);
        Bundle arguments = new Bundle();
        arguments.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value);
        check(slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), arguments),
                "color slider accepts a user accessibility action: " + description);
        equal(value, slider.getProgress(), "color slider changes to the selected value: " + description);
    }

    private static SeekBar colorChannel(View root, String description) {
        SeekBar slider = findColorChannel(root, description);
        check(slider != null, "color slider has an accessible channel name: " + description);
        return slider;
    }

    private static SeekBar findColorChannel(View root, String description) {
        if (root instanceof SeekBar && root.getContentDescription() != null
                && description.contentEquals(root.getContentDescription())) return (SeekBar) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                SeekBar slider = findColorChannel(group.getChildAt(index), description);
                if (slider != null) return slider;
            }
        }
        return null;
    }

    private static String visibleText(View root) {
        StringBuilder text = new StringBuilder();
        if (root instanceof TextView && root.isShown()) text.append(((TextView) root).getText()).append('\n');
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) text.append(visibleText(group.getChildAt(i)));
        }
        return text.toString();
    }

    private void modelFailureAndSheetInteractions() throws Exception {
        ui(() -> click(page(), "添加模型配置"));
        await("configuration editor opens", () -> !textViews(page(), "配置名称", true).isEmpty());
        screenshot("streaming-off");
        ui(() -> {
            input(page(), "API 地址").setText("http://127.0.0.1:1/v1");
            EditText address = input(page(), "API 地址");
            address.setSelection(7, 16);
            String preferences = AiTranslationSettings.exportPublic();
            equal(0, textViews(page(), "接口与模型帮助", false).size(), "configuration editor has no help navigation");
            equal("http://127.0.0.1:1/v1", address.getText().toString(), "configuration keeps the unsaved endpoint");
            equal(preferences, AiTranslationSettings.exportPublic(), "editing a configuration draft waits for Save");
            click(page(), "模型");
        });
        String failure = "无法获取模型，请检查地址、密钥和网络，也可自定义模型 ID";
        await("model list failure remains actionable", () -> !textViews(nativeSheet(), failure, true).isEmpty());
        ui(() -> {
            onlyText(nativeSheet(), "自定义模型 ID");
            onlyText(nativeSheet(), "重新获取");
        });
        screenshot("models-error");
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        await("system Back dismisses the model sheet", () -> field("sheet").get(activity) == null);
        ui(() -> {
            check(!textViews(page(), "配置名称", true).isEmpty(), "Back preserves the editor");
            click(page(), "接口协议");
            ((ViewGroup) nativeSheet()).getChildAt(0).performClick();
            check(field("sheet").get(activity) == null, "tapping the dim dismisses the sheet");
            click(page(), "模型");
            click(nativeSheet(), "自定义模型 ID");
            EditText input = first(nativeSheet(), EditText.class);
            input.setText("keyboard-check-model");
            input.requestFocus();
            activity.getSystemService(InputMethodManager.class).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        if (Build.VERSION.SDK_INT >= 30) {
            await("custom model keyboard is visible", () -> activity.getWindow().getDecorView()
                    .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
            instrumentation.waitForIdleSync();
            ui(() -> {
                View save = clickable(onlyText(nativeSheet(), "保存"));
                Rect visible = new Rect();
                check(save.getGlobalVisibleRect(visible), "Save is visible while typing");
                equal(save.getHeight(), visible.height(), "Save is not clipped by the sheet");
                View root = activity.getWindow().getDecorView();
                int keyboard = root.getRootWindowInsets().getInsets(WindowInsets.Type.ime()).bottom;
                check(visible.bottom <= root.getHeight() - keyboard, "Save stays above the keyboard");
                check(visible.top >= root.getRootWindowInsets().getInsets(WindowInsets.Type.systemBars()).top,
                        "Save stays below the status bar");
            });
            screenshot("keyboard");
        }
        ui(() -> click(nativeSheet(), "保存"));
        await("saving dismisses the input sheet", () -> field("sheet").get(activity) == null);
        if (Build.VERSION.SDK_INT >= 30) {
            await("saving dismisses the keyboard", () -> !activity.getWindow().getDecorView()
                    .getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
        }
        ui(() -> {
            onlyText(page(), "keyboard-check-model");
            activity.onBackPressed();
        });
        await("canceling returns to translation settings", () -> !textViews(page(), "添加模型配置", true).isEmpty());
    }

    private void screenshot(String state) throws Exception {
        instrumentation.waitForIdleSync();
        // Insets and text can update before SurfaceFlinger presents the new frame.
        // Allow the system keyboard animation to finish for reviewable screenshots.
        SystemClock.sleep(400);
        ((LiveTranslationInstrumentation) instrumentation).captureScreenshot(
                "live-settings-" + (dark ? "dark-" : "light-") + state + ".png");
    }

    private void configurationSaveAndCancel() throws Exception {
        String name = "UI check " + UUID.randomUUID();
        String model = "ui-responses-model";
        String customEffort = "custom.low-1";
        ui(() -> click(page(), "添加模型配置"));
        await("configuration editor opens", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            input(page(), "配置名称").setText(name);
            Toggle streaming = first(clickable(onlyText(page(), "流式传输")), Toggle.class);
            check(streaming != null && !streaming.checked(), "new configurations start with streaming disabled");
            ImageView info = first(clickable(onlyText(page(), "流式传输")), ImageView.class);
            check(info != null && "配合“边接收边显示”，更早看到译文。".contentEquals(info.getContentDescription()),
                    "streaming explanation is available from the info control");
            check(info.performClick(), "streaming info control opens its explanation");
            onlyText(nativeSheet(), "配合“边接收边显示”，更早看到译文。");
            check(!streaming.checked(), "reading the explanation does not change streaming");
            activity.translationUi().closeSheet();
            click(page(), "流式传输");
            check(streaming.checked(), "streaming can be enabled in the configuration draft");
            // Model discovery may start when opening its sheet. Never contact a real service.
            input(page(), "API 地址").setText("http://127.0.0.1:1/v1");
            click(page(), "接口协议");
            View sheet = nativeSheet();
            for (String label : new String[]{"OpenAI Chat Completions", "OpenAI Responses", "Claude (Anthropic)", "Gemini (Google)"}) {
                equal(1, textViews(sheet, label, true).size(), "protocol is selectable: " + label);
            }
            click(sheet, "OpenAI Responses");
            check(streaming.checked(), "protocol change retains the chosen streaming mode");
            equal(name, input(page(), "配置名称").getText().toString(), "protocol change retains the editor name");
            equal("http://127.0.0.1:1/v1", input(page(), "API 地址").getText().toString(), "protocol change retains a custom URL");
            click(page(), "模型");
            click(nativeSheet(), "自定义模型 ID");
            EditText custom = first(nativeSheet(), EditText.class);
            check(custom != null, "custom model uses the module input sheet");
            custom.setText(model);
            click(nativeSheet(), "保存");
            equal(1, textViews(page(), model, true).size(), "custom model is applied to the draft");

            TextView effort = onlyText(page(), "思考强度", false);
            check(!effort.isShown(), "new configurations start with thinking disabled");
            click(page(), "思考模式");
            check(effort.isShown(), "enabling thinking reveals its effort control");
            click(page(), "思考强度");
            View efforts = nativeSheet();
            for (String label : new String[]{"自动", "低", "中", "高", "超高", "极高", "自定义"}) {
                equal(1, textViews(efforts, label, true).size(), "thinking effort is selectable: " + label);
            }
            click(efforts, "超高");
            click(page(), "思考模式");
            check(!effort.isShown(), "disabling thinking hides the effort control");
            click(page(), "思考模式");
            check(effort.isShown(), "reenabling thinking restores its effort control");
            equal(1, textViews(page(), "超高", true).size(), "reenabling thinking preserves the selected effort");
            click(page(), "思考强度");
            click(nativeSheet(), "自定义");
            EditText customThinking = first(nativeSheet(), EditText.class);
            check(customThinking != null, "custom thinking uses the module input sheet");
            customThinking.setText(customEffort);
            click(nativeSheet(), "保存");
            equal(1, textViews(page(), customEffort, true).size(), "custom effort is applied to the draft");
            click(page(), "保存");
        });
        await("saving returns to translation settings", () -> !textViews(page(), "添加模型配置", true).isEmpty());
        ui(() -> {
            AiTranslationSettings.Profile saved = profile(name);
            equal("openai_responses", saved.protocol, "Responses protocol is saved");
            check(saved.streamingEnabled, "streaming mode is saved with the configuration");
            equal(model, saved.model, "custom model is saved");
            check(saved.thinkingEnabled, "thinking enabled state is saved");
            equal("custom", saved.thinking, "custom effort mode is saved");
            equal(customEffort, saved.customThinking, "custom effort value is saved");
            click(page(), name);
            click(nativeSheet(), "编辑");
        });
        await("saved configuration can be edited", () -> !textViews(page(), "配置名称", true).isEmpty());
        screenshot("streaming-on");
        ui(() -> {
            equal(model, onlyText(page(), model).getText().toString(), "saved model is restored in the editor");
            check(first(clickable(onlyText(page(), "流式传输")), Toggle.class).checked(),
                    "saved streaming mode is restored in the editor");
            equal(1, textViews(page(), customEffort, true).size(), "saved custom effort is restored");
            click(page(), "思考参数格式");
            click(nativeSheet(), "自定义 JSON");
            EditText enabledJson = input(page(), "启用参数 JSON");
            EditText disabledJson = input(page(), "关闭参数 JSON");
            enabledJson.setText("{");
            disabledJson.setText("{}");
            click(page(), "思考参数格式");
            click(nativeSheet(), "自动");
            check(!enabledJson.isShown(), "switching formats hides the custom JSON controls");
            View editor = page();
            click(editor, "保存");
            check(page() == editor, "invalid hidden JSON keeps the draft editor open");
            check(enabledJson.isShown(), "invalid hidden JSON is revealed for correction");
            check(enabledJson.getError() != null, "invalid JSON identifies its input error");
            check(enabledJson.hasFocus(), "invalid JSON receives input focus");
            equal(1, textViews(page(), "自定义 JSON", true).size(), "format control points to the invalid custom JSON");
            equal("auto", profile(name).thinkingFormat, "invalid JSON does not change the saved configuration");

            enabledJson.setText("   ");
            disabledJson.setText(" \n ");
            click(page(), "流式传输");
            check(profile(name).streamingEnabled, "changing streaming waits for Save");
            click(page(), "保存");
            AiTranslationSettings.Profile normalized = profile(name);
            check(!normalized.streamingEnabled, "disabling streaming is saved with the existing configuration");
            equal("{}", normalized.thinkingEnabledJson, "blank enabled JSON is normalized to an object");
            equal("{}", normalized.thinkingDisabledJson, "blank disabled JSON is normalized to an object");
            equal("custom_json", normalized.thinkingFormat, "corrected custom JSON configuration saves");
            click(page(), name);
            click(nativeSheet(), "编辑");
        });
        await("normalized configuration reopens", () -> !textViews(page(), "配置名称", true).isEmpty());
        ui(() -> {
            equal("{}", input(page(), "启用参数 JSON").getText().toString(), "normalized enabled JSON is restored");
            equal("{}", input(page(), "关闭参数 JSON").getText().toString(), "normalized disabled JSON is restored");
            check(!first(clickable(onlyText(page(), "流式传输")), Toggle.class).checked(),
                    "disabled streaming mode is restored in the editor");
            input(page(), "配置名称").setText(name + " discarded");
            click(page(), "思考模式");
            click(page(), "流式传输");
            activity.onBackPressed();
            AiTranslationSettings.Profile unchanged = profile(name);
            check(unchanged.thinkingEnabled, "canceling does not save the thinking toggle");
            check(!unchanged.streamingEnabled, "canceling does not save the streaming toggle");
            equal(customEffort, unchanged.customThinking, "canceling retains the saved effort");
            equal(0L, AiTranslationSettings.profiles().stream().filter(p -> p.name.equals(name + " discarded")).count(), "canceling discards the edited name");
        });
    }

    private AiTranslationSettings.Profile profile(String name) {
        for (AiTranslationSettings.Profile value : AiTranslationSettings.profiles()) if (name.equals(value.name)) return value;
        throw new AssertionError("saved configuration missing: " + name);
    }

    private View nativeSheet() throws Exception {
        View sheet = (View) field("sheet").get(activity);
        check(sheet != null && sheet.isAttachedToWindow(), "module bottom sheet is attached");
        check(sheet.getParent() == field("root").get(activity), "sheet belongs to the existing settings window");
        check(activity.hasWindowFocus(), "no separate dialog window takes settings focus");
        check(first(sheet, Spinner.class) == null, "module sheet contains no framework spinners");
        return sheet;
    }

    @SuppressWarnings("unchecked")
    private View page() throws Exception {
        return ((ArrayDeque<View>) field("pages").get(activity)).peek();
    }

    private static Field field(String name) throws Exception {
        Field field = ModSettingsActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static EditText input(View root, String label) {
        TextView title = onlyText(root, label);
        EditText input = first((View) title.getParent(), EditText.class);
        check(input != null, "input is present for " + label);
        return input;
    }

    private static void click(View root, String label) {
        View view = clickable(onlyText(root, label));
        check(view.isEnabled(), "control is enabled: " + label);
        check(view.performClick(), "control handles click: " + label);
    }

    private static View clickable(View view) {
        while (!view.isClickable() && view.getParent() instanceof View) view = (View) view.getParent();
        check(view.isClickable(), "text belongs to a clickable row");
        return view;
    }

    private static TextView onlyText(View root, String text) { return onlyText(root, text, true); }

    private static TextView onlyText(View root, String text, boolean visible) {
        List<TextView> matches = textViews(root, text, visible);
        equal(1, matches.size(), "one label is present: " + text);
        return matches.get(0);
    }

    private static List<TextView> textViews(View root, String text, boolean visible) {
        List<TextView> found = new ArrayList<>();
        collect(root, text, visible, found);
        return found;
    }

    private static void collect(View view, String text, boolean visible, List<TextView> found) {
        if (view instanceof TextView && !(view instanceof EditText) && (!visible || view.isShown())
                && text.contentEquals(((TextView) view).getText())) found.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) collect(group.getChildAt(index), text, visible, found);
        }
    }

    private static <T extends View> T first(View root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                T match = first(group.getChildAt(index), type);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void await(String description, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            if (uiValue(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out: " + description);
    }

    private void ui(CheckedRunnable action) throws Exception { uiValue(() -> { action.run(); return null; }); }

    private <T> T uiValue(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try { result.set(action.call()); }
            catch (Throwable error) { failure.set(error); }
        });
        Throwable error = failure.get();
        if (error instanceof Exception) throw (Exception) error;
        if (error != null) throw new AssertionError(error);
        return result.get();
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + "; expected=" + expected + ", actual=" + actual);
    }
    private interface CheckedRunnable { void run() throws Exception; }
}
