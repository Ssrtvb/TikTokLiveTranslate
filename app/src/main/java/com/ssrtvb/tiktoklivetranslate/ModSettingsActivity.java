package com.ssrtvb.tiktoklivetranslate;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.core.SettingsEntry;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.settings.LiveTranslationSettingsPage;
import com.ssrtvb.tiktoklivetranslate.settings.SettingsSheet;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;
import com.ssrtvb.tiktoklivetranslate.ui.Glyph;
import com.ssrtvb.tiktoklivetranslate.ui.Palette;
import com.ssrtvb.tiktoklivetranslate.ui.Toggle;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * The standalone translation settings screen, hosted in TikTok's settings activity.
 * SettingsEntry swaps this activity in only for the module's own intent extra.
 * The controls, palette, insets and transitions are retained from the original translation UI.
 */
public final class ModSettingsActivity extends Activity {
    public static final String EXTRA = "com.ssrtvb.tiktoklivetranslate.SETTINGS";
    public static final String EXTRA_DARK = "com.ssrtvb.tiktoklivetranslate.DARK";

    private final ArrayDeque<View> pages = new ArrayDeque<>();
    private Palette palette;
    private TranslationUi ui;
    private Locale locale;
    private FrameLayout stack;
    private Object backCallback;
    private FrameLayout root;
    private FrameLayout sheet;
    private Object sheetBack;
    private int topInset;
    private int bottomInset;
    private static final int SHIFT_DP = 18;
    private static volatile boolean saving;
    private static final int R_ID_INSETS = 0x7f0b0001;
    private static final int R_ID_CONTENT = 0x7f0b0002;
    private static final int REQUEST_EXPORT_SETTINGS = 0x4c01;
    private static final int REQUEST_IMPORT_SETTINGS = 0x4c02;
    private static final String STATE_DOCUMENT_REQUEST = EXTRA + ".DOCUMENT_REQUEST";
    private static final String STATE_TRANSFER_ACTION = EXTRA + ".TRANSFER_ACTION";
    private static final String STATE_TRANSFER_URI = EXTRA + ".TRANSFER_URI";
    private int settingsDocumentRequest;
    private SettingsFileTransfer settingsFileTransfer;
    private static final android.view.animation.Interpolator EASE =
            new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final android.view.animation.Interpolator OPEN =
            new android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f);

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LiveTranslation.initialize(getApplicationContext());
        locale = getResources().getConfiguration().getLocales().get(0);
        if (BuildConfig.DEBUG && getIntent().hasExtra(EXTRA + ".LANG")) {
            locale = Locale.forLanguageTag(getIntent().getStringExtra(EXTRA + ".LANG"));
        }
        boolean dark = getIntent().hasExtra(EXTRA_DARK)
                ? getIntent().getBooleanExtra(EXTRA_DARK, true)
                : (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        palette = new Palette(dark);
        ui = new TranslationUi();
        setupWindow();

        root = new FrameLayout(this);
        root.setLayoutDirection("ar".equals(locale.getLanguage()) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.setTextDirection("ar".equals(locale.getLanguage()) ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        root.setBackgroundColor(palette.background);
        stack = new FrameLayout(this);
        root.addView(stack, new FrameLayout.LayoutParams(-1, -1));
        View statusScrim = new View(this);
        root.addView(statusScrim, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                topInset = bars.top;
                bottomInset = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                topInset = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
            }
            for (int index = 0; index < stack.getChildCount(); index++) applyInsets(stack.getChildAt(index));
            statusScrim.getLayoutParams().height = topInset;
            statusScrim.requestLayout();
            if (sheet != null) {
                View panel = sheet.getChildAt(1);
                ui.panelPadding(panel, bottomInset);
                panel.requestLayout();
            }
            return insets;
        });
        setContentView(root);
        push(liveTranslationPage(), false);
        if (saved != null) settingsDocumentRequest = saved.getInt(STATE_DOCUMENT_REQUEST);
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof SettingsFileTransfer) {
            settingsFileTransfer = (SettingsFileTransfer) retained;
            settingsFileTransfer.attach(this);
        } else if (saved != null) {
            String uri = saved.getString(STATE_TRANSFER_URI);
            int action = saved.getInt(STATE_TRANSFER_ACTION);
            if (uri != null && (action == REQUEST_IMPORT_SETTINGS || action == REQUEST_EXPORT_SETTINGS)) {
                startSettingsFileTransfer(action, Uri.parse(uri));
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        super.onSaveInstanceState(saved);
        saved.putInt(STATE_DOCUMENT_REQUEST, settingsDocumentRequest);
        if (settingsFileTransfer != null) {
            saved.putInt(STATE_TRANSFER_ACTION, settingsFileTransfer.action);
            saved.putString(STATE_TRANSFER_URI, settingsFileTransfer.uri.toString());
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return settingsFileTransfer; }

    @Override protected void onDestroy() {
        if (settingsFileTransfer != null) settingsFileTransfer.detach(this);
        super.onDestroy();
    }

    /** Uses a document grant, so importing and exporting need no storage permission. */
    public void exportTranslationSettings() { pickSettingsDocument(REQUEST_EXPORT_SETTINGS); }

    public void importTranslationSettings() { pickSettingsDocument(REQUEST_IMPORT_SETTINGS); }

    public boolean isSettingsTransferBusy() { return settingsDocumentRequest != 0 || settingsFileTransfer != null; }

    @SuppressWarnings("deprecation")
    private void pickSettingsDocument(int request) {
        if (isSettingsTransferBusy()) {
            transferToast(t("正在处理设置文件，请稍候", "A settings file is being processed. Please wait."));
            return;
        }
        Intent intent = new Intent(request == REQUEST_EXPORT_SETTINGS
                ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (request == REQUEST_EXPORT_SETTINGS) {
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "TikTokLiveTranslate-settings.json");
        } else {
            // Some providers label JSON as plain text or binary. Validate the contents instead.
            intent.setType("*/*");
        }
        settingsDocumentRequest = request;
        try {
            startActivityForResult(intent, request);
        } catch (RuntimeException error) {
            settingsDocumentRequest = 0;
            transferToast(t("无法打开系统文件选择器", "Could not open the system file picker."));
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != REQUEST_EXPORT_SETTINGS && request != REQUEST_IMPORT_SETTINGS) {
            super.onActivityResult(request, result, data);
            return;
        }
        settingsDocumentRequest = 0;
        if (result == RESULT_CANCELED) return;
        Uri uri = data == null ? null : data.getData();
        if (result != RESULT_OK || uri == null) {
            transferToast(t("未获得可用的设置文件", "No usable settings file was selected."));
            return;
        }
        startSettingsFileTransfer(request, uri);
    }

    private void startSettingsFileTransfer(int action, Uri uri) {
        try {
            byte[] contents = action == REQUEST_EXPORT_SETTINGS
                    ? AiTranslationSettings.exportBackup().getBytes(StandardCharsets.UTF_8) : null;
            if (contents != null && contents.length > AiTranslationSettings.MAX_BACKUP_BYTES) {
                transferToast(t("设置文件超过 1 MiB，无法导出", "Settings exceed the 1 MiB backup limit."));
                return;
            }
            settingsFileTransfer = new SettingsFileTransfer(getApplicationContext(), action, uri, contents);
            settingsFileTransfer.attach(this);
            settingsFileTransfer.start();
        } catch (RuntimeException error) {
            settingsFileTransfer = null;
            transferToast(t("无法准备设置文件，请重试", "Could not prepare the settings file. Please try again."));
        }
    }

    private void finishSettingsFileTransfer(SettingsFileTransfer transfer) {
        if (settingsFileTransfer != transfer) return;
        settingsFileTransfer = null;
        if (!transfer.success) {
            transferToast(transfer.tooLarge
                    ? t("设置文件超过 1 MiB，未导入", "The settings file exceeds 1 MiB and was not imported.")
                    : t("无法读写设置文件，请检查文件和访问权限", "Could not read or write the settings file. Check the file and access permission."));
        } else if (transfer.action == REQUEST_EXPORT_SETTINGS) {
            transferToast(t("设置已导出，文件包含 API Key，请妥善保管", "Settings exported with API keys. Keep the file private."));
        } else {
            // Serialize preference changes with the rest of the settings UI.
            boolean imported = AiTranslationSettings.importBackup(transfer.importedJson);
            transferToast(imported
                    ? t("设置已导入，请检查模型配置和 API Key", "Settings imported. Check your model configurations and API keys.")
                    : t("设置文件无效或版本不受支持，未导入", "The settings file is invalid or unsupported and was not imported."));
        }
        transfer.importedJson = null;
    }

    private void transferToast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    /** Keeps slow providers off the UI thread and survives a settings activity rotation. */
    private static final class SettingsFileTransfer {
        final int action;
        final Uri uri;
        private final Context context;
        private byte[] exportedBytes;
        private final Handler main = new Handler(Looper.getMainLooper());
        private WeakReference<ModSettingsActivity> owner = new WeakReference<>(null);
        private boolean complete;
        private boolean delivered;
        boolean success;
        boolean tooLarge;
        String importedJson;

        SettingsFileTransfer(Context context, int action, Uri uri, byte[] contents) {
            this.context = context;
            this.action = action;
            this.uri = uri;
            exportedBytes = contents;
        }

        void attach(ModSettingsActivity activity) {
            owner = new WeakReference<>(activity);
            deliver();
        }

        void detach(ModSettingsActivity activity) {
            if (owner.get() == activity) owner.clear();
        }

        void start() {
            new Thread(() -> {
                try {
                    if (action == REQUEST_EXPORT_SETTINGS) {
                        try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                            if (output == null) throw new IOException("Document is unavailable");
                            output.write(exportedBytes);
                        }
                    } else {
                        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                            if (input == null) throw new IOException("Document is unavailable");
                            ByteArrayOutputStream output = new ByteArrayOutputStream();
                            byte[] buffer = new byte[8192];
                            int count;
                            while ((count = input.read(buffer)) != -1) {
                                if (count > AiTranslationSettings.MAX_BACKUP_BYTES - output.size()) {
                                    tooLarge = true;
                                    throw new IOException("Backup exceeds size limit");
                                }
                                output.write(buffer, 0, count);
                            }
                            importedJson = StandardCharsets.UTF_8.newDecoder()
                                    .onMalformedInput(CodingErrorAction.REPORT)
                                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                                    .decode(ByteBuffer.wrap(output.toByteArray())).toString();
                            if (importedJson.startsWith("\uFEFF")) importedJson = importedJson.substring(1);
                        }
                    }
                    success = true;
                } catch (IOException | RuntimeException ignored) {
                    // Provider errors can contain document paths or contents; never log them.
                } finally {
                    exportedBytes = null;
                    main.post(() -> {
                        complete = true;
                        deliver();
                    });
                }
            }, "translation-settings-file").start();
        }

        private void deliver() {
            ModSettingsActivity activity = owner.get();
            if (!complete || delivered || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            delivered = true;
            activity.finishSettingsFileTransfer(this);
        }
    }

    /** Preserve TikTok's resource subclass while this activity runs inside its process. */
    @Override public Resources getResources() {
        try {
            Context app = getApplicationContext();
            if (app != null) return app.getResources();
        } catch (RuntimeException ignored) { }
        return super.getResources();
    }

    @Override protected void onStart() {
        super.onStart();
        android.os.PowerManager power = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        saving = power != null && power.isPowerSaveMode();
    }

    @Override
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("GestureBackNavigation")
    public void onBackPressed() {
        if (sheet != null) closeSheet();
        else if (pages.size() > 1) pop();
        else super.onBackPressed();
    }

    private View liveTranslationPage() {
        Page page = new Page(LiveTranslationSettingsPage.title(locale), false);
        page.content.addView(LiveTranslationSettingsPage.create(this, palette, locale));
        return page.root;
    }

    public TranslationUi translationUi() { return ui; }

    private String t(String chinese, String english) {
        return "zh".equals(locale.getLanguage()) ? chinese : english;
    }

    @SuppressWarnings("deprecation")
    private void setupWindow() {
        Window window = getWindow();
        // InsetsController requires a decor view, including the standalone debug entry.
        window.getDecorView();
        window.setBackgroundDrawable(new ColorDrawable(palette.background));
        window.setStatusBarColor(0);
        window.setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(palette.dark ? 0 : light, light);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!palette.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void push(View page, boolean animate) {
        View previous = pages.peek();
        pages.push(page);
        stack.addView(page, new FrameLayout.LayoutParams(-1, -1));
        applyInsets(page);
        if (previous == null) {
            reveal(page);
        } else if (animate && motion()) {
            axis(page, previous, true, 0f, null);
        } else {
            previous.setVisibility(View.INVISIBLE);
        }
        syncBackCallback();
    }

    private void reveal(View page) {
        if (!motion()) return;
        Object holder = page.getTag(R_ID_CONTENT);
        if (!(holder instanceof LinearLayout)) return;
        LinearLayout content = (LinearLayout) holder;
        int shown = 0;
        for (int index = 0; index < content.getChildCount() && shown < 6; index++) {
            View child = content.getChildAt(index);
            if (child.getVisibility() != View.VISIBLE) continue;
            child.setAlpha(0f);
            child.setTranslationY(dp(6));
            child.animate().alpha(1f).translationY(0).setStartDelay(20L * shown++)
                    .setDuration(200).setInterpolator(EASE).start();
        }
    }

    private void pop() {
        if (pages.size() < 2) return;
        View page = pages.pop();
        View previous = pages.peek();
        hideKeyboard(page);
        if (previous.getTag() instanceof Runnable) ((Runnable) previous.getTag()).run();
        previous.setVisibility(View.VISIBLE);
        Runnable done = () -> {
            stack.removeView(page);
            restore(previous);
        };
        if (motion()) {
            // Starts from wherever a predictive back gesture has already taken the pages.
            axis(page, previous, false, Math.abs(page.getTranslationX()) / (float) dp(SHIFT_DP), done);
        } else {
            done.run();
        }
        syncBackCallback();
    }

    private static boolean motion() {
        return ValueAnimator.areAnimatorsEnabled() && !saving;
    }

    private void axis(View page, View previous, boolean in, float startOffset, Runnable end) {
        float shift = dp(SHIFT_DP);
        float from = in ? 0f : 1f - Math.min(1f, startOffset);
        ValueAnimator animator = ValueAnimator.ofFloat(from, in ? 1f : 0f);
        animator.setDuration(150);
        animator.setInterpolator(EASE);
        animator.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            page.setTranslationX(shift * (1f - t));
            page.setAlpha(clamp(t * 1.4f - 0.2f));
            previous.setTranslationX(-shift * 0.5f * t);
            previous.setAlpha(1f - clamp(t * 1.6f));
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (in) {
                    restore(page);
                    previous.setVisibility(View.INVISIBLE);
                }
                if (end != null) end.run();
            }
        });
        animator.start();
    }

    private void restore(View page) {
        page.animate().cancel();
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setAlpha(1f);
        page.setTranslationX(0);
        page.setTranslationY(0);
        page.setVisibility(View.VISIBLE);
    }

    private static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        View top = pages.peek();
        if (hasFocus && top != null && top.getAnimation() == null) {
            top.animate().cancel();
            top.setTranslationX(0);
            top.setVisibility(View.VISIBLE);
        }
    }

    private void syncBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedDispatcher dispatcher = getOnBackInvokedDispatcher();
        if (pages.size() > 1 && backCallback == null) {
            android.window.OnBackInvokedCallback callback = Build.VERSION.SDK_INT >= 34 ? predictiveBack() : this::pop;
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallback = callback;
        } else if (pages.size() <= 1 && backCallback != null) {
            dispatcher.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
    }

    @android.annotation.TargetApi(34)
    private android.window.OnBackInvokedCallback predictiveBack() {
        return new android.window.OnBackAnimationCallback() {
            @Override public void onBackStarted(android.window.BackEvent event) {
                View previous = previousPage();
                if (previous != null) previous.setVisibility(View.VISIBLE);
            }

            @Override public void onBackProgressed(android.window.BackEvent event) {
                View page = pages.peek();
                View previous = previousPage();
                if (page == null || previous == null || !motion()) return;
                // The same shared axis as a pop, run by the finger: up to half of the way, so
                // a release still has a visible last step to finish.
                float t = 1f - 0.5f * event.getProgress();
                float shift = dp(SHIFT_DP);
                page.setTranslationX(shift * (1f - t));
                page.setAlpha(clamp(t * 1.4f - 0.2f));
                previous.setTranslationX(-shift * 0.5f * t);
                previous.setAlpha(1f - clamp(t * 1.6f));
            }

            @Override public void onBackInvoked() { pop(); }

            @Override public void onBackCancelled() {
                View page = pages.peek();
                View previous = previousPage();
                if (page != null) page.animate().translationX(0).alpha(1f).setDuration(150).setInterpolator(EASE).start();
                if (previous != null) {
                    previous.animate().translationX(-dp(SHIFT_DP) * 0.5f).alpha(0f).setDuration(150).setInterpolator(EASE)
                            .withEndAction(() -> previous.setVisibility(View.INVISIBLE)).start();
                }
            }
        };
    }

    private View previousPage() {
        if (pages.size() < 2) return null;
        java.util.Iterator<View> iterator = pages.iterator();
        iterator.next();
        return iterator.next();
    }

    private void applyInsets(View page) {
        Object holder = page.getTag(R_ID_INSETS);
        if (holder instanceof Insettable) ((Insettable) holder).apply(topInset, bottomInset);
    }

    private interface Insettable { void apply(int top, int bottom); }

    public final class TranslationUi extends SettingsSheet {
        TranslationUi() { super(ModSettingsActivity.this, ModSettingsActivity.this.palette, locale); }

        @Override protected int verticalInsets() { return topInset + bottomInset; }
        public LinearLayout card(LinearLayout parent) { return ModSettingsActivity.this.card(parent); }
        public void header(LinearLayout parent, String title) { ModSettingsActivity.this.header(parent, title); }
        public TextView navigation(LinearLayout parent, String title, String value, View.OnClickListener click) {
            return ModSettingsActivity.this.navigation(parent, title, value, click);
        }
        public EditText searchBox(LinearLayout parent) { return ModSettingsActivity.this.searchBox(parent); }
        @Override public void openSheet(View content) { ModSettingsActivity.this.openSheet(content); }
        @Override public void closeSheet() { ModSettingsActivity.this.closeSheet(); }

        public void openPage(String title, View content) {
            hideKeyboard(root);
            Page page = new Page(title, false);
            page.content.addView(content);
            push(page.root, true);
        }

        public void closePage() { pop(); }

        public Toggle toggle(LinearLayout card, String title, String description,
                java.util.function.BooleanSupplier current, java.util.function.Consumer<Boolean> save) {
            LinearLayout row = row(card);
            // Titles only; the description opens from the "i" next to the switch.
            LinearLayout texts = texts(row, title, null);
            if (description != null) texts.setContentDescription(title + ". " + description);
            if (description != null) {
                ImageView info = new ImageView(ModSettingsActivity.this);
                info.setImageDrawable(new Glyph(Glyph.Kind.INFO, palette.textSecondary, dp(20)));
                info.setPadding(dp(10), dp(10), dp(10), dp(10));
                info.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.pressed), null, null));
                info.setContentDescription(description);
                info.setOnClickListener(Safe.click("settings", view -> openSheet(infoSheet(title, description))));
                row.addView(info, new LinearLayout.LayoutParams(dp(40), dp(40)));
            }
            Toggle toggle = new Toggle(ModSettingsActivity.this, palette);
            toggle.setChecked(current.getAsBoolean(), false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMarginStart(dp(12));
            row.addView(toggle, params);
            row.setContentDescription(texts.getContentDescription());
            texts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            bindSwitch(row, toggle, save);
            return toggle;
        }

        public TextView feature(LinearLayout card, String title, Runnable open, Toggle toggle,
                         java.util.function.Consumer<Boolean> save) {
            LinearLayout group = new LinearLayout(ModSettingsActivity.this);
            group.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(group, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout left = column();
            group.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
            TextView status = navigation(left, title, null, view -> open.run());
            status.setTextSize(14);
            status.setSingleLine(false);
            status.setMaxLines(2);
            status.setGravity(Gravity.END);
            status.setMaxWidth(Math.min(dp(110), getResources().getDisplayMetrics().widthPixels / 3));
            View row = (View) status.getParent();
            row.setMinimumHeight(dp(58));
            row.setPaddingRelative(dp(18), dp(10), dp(8), dp(10));
            View divider = new View(ModSettingsActivity.this);
            divider.setBackgroundColor(palette.hairline);
            group.addView(divider, new LinearLayout.LayoutParams(Math.max(1, dp(.5f)), dp(22)));
            FrameLayout target = new FrameLayout(ModSettingsActivity.this);
            target.setContentDescription(title);
            target.setFocusable(true);
            target.addView(toggle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            group.addView(target, new LinearLayout.LayoutParams(dp(76), -1));
            bindSwitch(target, toggle, save);
            return status;
        }

        public void modelRow(LinearLayout card, String name, String uses, Runnable open) {
            LinearLayout row = row(card);
            texts(row, name, uses);
            addChevron(row);
            row.setOnClickListener(Safe.click("settings", v -> open.run()));
        }

        public void animateRows(ViewGroup page) {
            if (motion() && page.isLaidOut())
                android.transition.TransitionManager.beginDelayedTransition(page,
                        new android.transition.AutoTransition().setDuration(80));
        }

        public void showInfo(String title, String text) { openSheet(infoSheet(title, text)); }

        private void bindSwitch(View row, Toggle toggle, java.util.function.Consumer<Boolean> save) {
            // The switch reacts the moment the finger lands, not when it lifts.
            row.setOnTouchListener((view, event) -> {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        toggle.press(true);
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        toggle.press(false);
                        break;
                    default:
                        break;
                }
                return false;
            });
            row.setOnClickListener(Safe.click("settings", view -> {
                boolean value = !toggle.checked();
                toggle.setChecked(value, true);
                // The tick lands on the same frame the thumb starts to move.
                if (Build.VERSION.SDK_INT >= 34) {
                    row.performHapticFeedback(value ? android.view.HapticFeedbackConstants.TOGGLE_ON
                            : android.view.HapticFeedbackConstants.TOGGLE_OFF);
                } else {
                    row.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                }
                save.accept(value);
                row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
            }));
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.Switch");
                    setAccessibilityChecked(info, toggle.checked());
                }
            });
        }
    }

    public static void setAccessibilityChecked(AccessibilityNodeInfo info, boolean checked) {
        info.setCheckable(true);
        if (Build.VERSION.SDK_INT >= 36) {
            info.setChecked(checked ? AccessibilityNodeInfo.CHECKED_STATE_TRUE : AccessibilityNodeInfo.CHECKED_STATE_FALSE);
        } else {
            setLegacyAccessibilityChecked(info, checked);
        }
    }

    @SuppressWarnings("deprecation")
    private static void setLegacyAccessibilityChecked(AccessibilityNodeInfo info, boolean checked) {
        info.setChecked(checked);
    }

    private EditText searchBox(LinearLayout parent) {
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(12), 0, dp(12), 0);
        searchBox.setBackground(rounded(palette.field, dp(12)));
        ImageView glass = new ImageView(this);
        glass.setImageDrawable(new Glyph(Glyph.Kind.SEARCH, palette.textSecondary, dp(18)));
        searchBox.addView(glass, new LinearLayout.LayoutParams(dp(18), dp(18)));
        EditText search = new EditText(this);
        search.setBackground(null);
        search.setHint(t("搜索设置", "Search settings"));
        search.setHintTextColor(palette.textSecondary);
        search.setTextColor(palette.textPrimary);
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPaddingRelative(dp(8), 0, 0, 0);
        searchBox.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1));
        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(-1, dp(46));
        boxParams.setMargins(dp(20), dp(4), dp(20), dp(8));
        parent.addView(searchBox, boxParams);
        return search;
    }

    private void openSheet(View content) {
        boolean replacing = sheet != null;
        if (replacing) {
            root.removeView(sheet);
            sheet = null;
        }
        FrameLayout layer = new FrameLayout(this);
        View dim = new View(this);
        dim.setBackgroundColor(0x99000000);
        layer.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = ui.panel(content, bottomInset);
        layer.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        dim.setOnClickListener(Safe.click("settings", view -> closeSheet()));
        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        sheet = layer;
        if (!replacing && motion()) {
            dim.setAlpha(0f);
            dim.animate().alpha(1f).setDuration(220).setInterpolator(EASE).start();
            panel.setVisibility(View.INVISIBLE);
            panel.post(() -> {
                panel.setTranslationY(panel.getHeight());
                panel.setVisibility(View.VISIBLE);
                panel.animate().translationY(0).setDuration(280).setInterpolator(OPEN).start();
            });
        }
        if (Build.VERSION.SDK_INT >= 33 && sheetBack == null) {
            android.window.OnBackInvokedCallback callback = this::closeSheet;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
            sheetBack = callback;
        }
    }

    private void closeSheet() {
        FrameLayout layer = sheet;
        if (layer == null) return;
        sheet = null;
        hideKeyboard(layer);
        if (Build.VERSION.SDK_INT >= 33 && sheetBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) sheetBack);
            sheetBack = null;
        }
        View dim = layer.getChildAt(0);
        View panel = layer.getChildAt(1);
        if (!motion()) {
            root.removeView(layer);
            return;
        }
        dim.animate().alpha(0f).setDuration(180).setInterpolator(EASE).start();
        panel.animate().translationY(panel.getHeight()).setDuration(200).setInterpolator(EASE)
                .withEndAction(() -> root.removeView(layer)).start();
    }

    private View infoSheet(String title, String description) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(20));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(palette.textPrimary);
        heading.setTextSize(18);
        heading.setTypeface(Fonts.semibold(this));
        content.addView(heading);
        TextView body = new TextView(this);
        body.setText(description);
        body.setTextColor(palette.textSecondary);
        body.setTextSize(15);
        body.setLineSpacing(0, 1.12f);
        body.setTypeface(Fonts.regular(this));
        body.setPadding(0, dp(8), 0, 0);
        content.addView(body);
        return content;
    }

    private void header(LinearLayout parent, String title) {
        TextView header = new TextView(this);
        header.setText(title);
        header.setTextColor(palette.textTertiary);
        header.setTextSize(12.5f);
        header.setTypeface(Fonts.regular(this));
        header.setPadding(dp(34), dp(16), dp(34), dp(8));
        if (Build.VERSION.SDK_INT >= 28) header.setAccessibilityHeading(true);
        parent.addView(header);
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(palette.card, dp(16)));
        card.setClipToOutline(true);
        GradientDrawable line = new GradientDrawable();
        line.setColor(palette.hairline);
        line.setSize(0, Math.max(1, dp(0.5f)));
        card.setDividerDrawable(new android.graphics.drawable.InsetDrawable(line, dp(18), 0, 0, 0));
        card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(16), 0, dp(16), 0);
        parent.addView(card, params);
        return card;
    }

    private TextView navigation(LinearLayout card, String title, String value, View.OnClickListener click) {
        LinearLayout row = ui.row(card);
        ui.texts(row, title, null);
        TextView end = new TextView(this);
        end.setTextColor(palette.textSecondary);
        end.setTextSize(16);
        end.setTypeface(Fonts.regular(this));
        end.setSingleLine(true);
        end.setEllipsize(TextUtils.TruncateAt.END);
        end.setMaxWidth(dp(180));
        if (value != null) end.setText(value);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(-2, -2);
        valueParams.setMarginStart(dp(12));
        row.addView(end, valueParams);
        if (click != null) {
            addChevron(row);
            row.setOnClickListener(Safe.click("settings", click));
        } else {
            row.setClickable(false);
            row.setBackground(null);
        }
        return end;
    }

    private void addChevron(LinearLayout row) {
        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(new Glyph(Glyph.Kind.CHEVRON, palette.chevron, dp(20)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(20), dp(20));
        params.setMarginStart(dp(4));
        row.addView(chevron, params);
    }

    public static GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private void hideKeyboard(View view) {
        android.view.inputmethod.InputMethodManager manager = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    public int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private final class Page {
        final FrameLayout root = new FrameLayout(ModSettingsActivity.this);
        final LinearLayout content = new LinearLayout(ModSettingsActivity.this);
        private final ScrollView scroll = new ScrollView(ModSettingsActivity.this);
        private final FrameLayout toolbar = new FrameLayout(ModSettingsActivity.this);

        Page(String title, boolean root) {
            this.root.setBackgroundColor(palette.background);
            this.root.setClickable(true);
            content.setOrientation(LinearLayout.VERTICAL);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            scroll.setClipToPadding(false);
            scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
            this.root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

            // Clear while the page is at its top, so the hero glow runs under the status bar;
            // it fills in as content scrolls beneath it, instead of a hard divider line.
            ColorDrawable toolbarFill = new ColorDrawable(palette.background);
            toolbarFill.setAlpha(0);
            toolbar.setBackground(toolbarFill);
            ImageView back = new ImageView(ModSettingsActivity.this);
            back.setImageDrawable(new Glyph(Glyph.Kind.BACK, palette.textPrimary, dp(24)));
            back.setScaleType(ImageView.ScaleType.CENTER);
            back.setContentDescription(t("返回", "Back"));
            back.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.pressed), null, null));
            back.setOnClickListener(Safe.click("settings", view -> {
                if (pages.size() > 1) pop();
                else finish();
            }));
            FrameLayout.LayoutParams backParams = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.BOTTOM);
            backParams.setMarginStart(dp(4));
            backParams.bottomMargin = dp(4);
            toolbar.addView(back, backParams);
            TextView small = new TextView(ModSettingsActivity.this);
            small.setText(title);
            small.setTextColor(palette.textPrimary);
            small.setTextSize(18);
            small.setTypeface(Fonts.bold(ModSettingsActivity.this));
            small.setSingleLine(true);
            small.setEllipsize(TextUtils.TruncateAt.END);
            small.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout.LayoutParams smallParams = new FrameLayout.LayoutParams(-1, dp(56), Gravity.BOTTOM);
            smallParams.setMarginStart(dp(60));
            smallParams.setMarginEnd(dp(16));
            toolbar.addView(small, smallParams);
            this.root.addView(toolbar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

            View large = null;
            if (root) {
                TextView heading = new TextView(ModSettingsActivity.this);
                heading.setText(title);
                heading.setTextColor(palette.textPrimary);
                heading.setTextSize(32);
                // Large type reads looser than it is; a slightly negative tracking tightens it.
                heading.setLetterSpacing(-0.025f);
                heading.setTypeface(Fonts.bold(ModSettingsActivity.this));
                heading.setPadding(dp(24), dp(8), dp(24), dp(14));
                content.addView(heading);
                large = heading;
                small.setAlpha(0f);
            }
            View largeTitle = large;
            scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
                toolbarFill.setAlpha(Math.round(255 * clamp(y / (float) dp(20))));
                if (largeTitle == null) return;
                float fade = Math.max(0f, Math.min(1f, (y - largeTitle.getHeight() * 0.5f) / (largeTitle.getHeight() * 0.4f)));
                small.setAlpha(fade);
            });
            this.root.setTag(R_ID_CONTENT, content);
            this.root.setTag(R_ID_INSETS, (Insettable) (top, bottom) -> {
                toolbar.setPadding(0, top, 0, 0);
                toolbar.getLayoutParams().height = top + dp(56);
                toolbar.requestLayout();
                scroll.setPadding(0, top + dp(56), 0, bottom + dp(28));
            });
        }
    }

    public static Intent intent(Context host, boolean dark) {
        Intent intent = new Intent();
        intent.setClassName(host.getPackageName(), SettingsEntry.HOST_ACTIVITY);
        intent.putExtra(EXTRA, true);
        intent.putExtra(EXTRA_DARK, dark);
        if (!(host instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }
}
