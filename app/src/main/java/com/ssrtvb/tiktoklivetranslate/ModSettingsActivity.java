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
import com.ssrtvb.tiktoklivetranslate.settings.SecureSettingsBackup;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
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
    private static final String STATE_TRANSFER_PENDING = EXTRA + ".TRANSFER_PENDING";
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
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof SettingsFileTransfer) {
            settingsFileTransfer = (SettingsFileTransfer) retained;
            if (settingsFileTransfer.state == TransferState.PICKING) {
                settingsDocumentRequest = settingsFileTransfer.action;
            }
            settingsFileTransfer.attach(this);
        } else if (saved != null && saved.getBoolean(STATE_TRANSFER_PENDING)) {
            // Never replay writes or downgrade an encrypted export after process death.
            transferToast(t("设置文件操作已中断，请重试", "Settings transfer interrupted. Please try again."));
        }
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        super.onSaveInstanceState(saved);
        saved.putBoolean(STATE_TRANSFER_PENDING, isSettingsTransferBusy());
    }

    @Override public Object onRetainNonConfigurationInstance() { return settingsFileTransfer; }

    @Override protected void onDestroy() {
        if (settingsFileTransfer != null) {
            settingsFileTransfer.detach(this);
            if (!isChangingConfigurations()) settingsFileTransfer.clearPending();
        }
        super.onDestroy();
    }

    /** Uses a document grant, so importing and exporting need no storage permission. */
    public void exportTranslationSettings() { exportTranslationSettings(false, null); }

    public void exportTranslationSettings(boolean secure, char[] password) {
        if (secure && (password == null || !SecureSettingsBackup.validPasswordLength(password.length))) {
            transferToast(t("密码需为 6 到 256 个字符", "Password must contain 6 to 256 characters"));
            return;
        }
        pickSettingsDocument(REQUEST_EXPORT_SETTINGS, secure ? password : null);
    }

    public void importTranslationSettings() { pickSettingsDocument(REQUEST_IMPORT_SETTINGS, null); }

    public boolean isSettingsTransferBusy() { return settingsFileTransfer != null; }

    @SuppressWarnings("deprecation")
    private void pickSettingsDocument(int request, char[] password) {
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
        settingsFileTransfer = new SettingsFileTransfer(getApplicationContext(), request, password);
        settingsFileTransfer.attach(this);
        try {
            startActivityForResult(intent, request);
        } catch (RuntimeException error) {
            cancelPendingTransfer();
            transferToast(t("无法打开系统文件选择器", "Could not open the system file picker."));
        }
    }

    private void cancelPendingTransfer() {
        settingsDocumentRequest = 0;
        if (settingsFileTransfer != null) {
            settingsFileTransfer.clearPending();
            settingsFileTransfer = null;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != REQUEST_EXPORT_SETTINGS && request != REQUEST_IMPORT_SETTINGS) {
            super.onActivityResult(request, result, data);
            return;
        }
        if (request != settingsDocumentRequest || settingsFileTransfer == null) return;
        settingsDocumentRequest = 0;
        if (result == RESULT_CANCELED) {
            cancelPendingTransfer();
            return;
        }
        Uri uri = data == null ? null : data.getData();
        if (result != RESULT_OK || uri == null) {
            cancelPendingTransfer();
            transferToast(t("未获得可用的设置文件", "No usable settings file was selected."));
            return;
        }
        settingsFileTransfer.start(uri);
    }

    private void finishSettingsFileTransfer(SettingsFileTransfer transfer) {
        if (settingsFileTransfer != transfer) return;
        if (transfer.awaitingPassword()) {
            askSecureBackupPassword(transfer);
            return;
        }
        settingsFileTransfer = null;
        transfer.clearPending();
        switch (transfer.state) {
            case EXPORTED:
                transferToast(transfer.secureExport
                        ? t("完整备份已加密导出", "Encrypted full backup exported")
                        : t("普通备份已导出，不包含 API Key", "Public backup exported without API keys"));
                break;
            case IMPORTED:
                transferToast(t("设置已导入，请检查模型配置", "Settings imported. Check your model configurations."));
                break;
            case INVALID:
                transferToast(t("设置文件无效或无法保存，未导入", "The settings file is invalid or could not be saved."));
                break;
            case TOO_LARGE:
                transferToast(t("设置内容超过 1 MiB 或文件超过 2 MiB", "Settings exceed 1 MiB or the file exceeds 2 MiB."));
                break;
            case ENCRYPTION_FAILED:
                transferToast(t("无法加密设置，请重试", "Could not encrypt settings. Please try again."));
                break;
            default:
                transferToast(t("无法读写设置文件，请检查文件和访问权限", "Could not read or write the settings file. Check the file and access permission."));
        }
    }

    private void askSecureBackupPassword(SettingsFileTransfer transfer) {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, t("输入备份密码", "Enter backup password"));
        TextView note = new TextView(this);
        note.setText(t("完整备份使用密码加密。密码错误时不会修改当前设置。", "The full backup is password protected. A wrong password leaves current settings unchanged."));
        note.setTextColor(palette.textSecondary);
        note.setTextSize(14);
        note.setPadding(dp(20), 0, dp(20), dp(8));
        content.addView(note);
        EditText password = ui.field(content, null, "", true, false);
        if (transfer.state == TransferState.RETRY_PASSWORD) {
            password.setError(t("密码错误或备份已损坏", "Wrong password or corrupted backup"));
        }
        ui.button(content, t("解密并导入", "Decrypt and import"), () -> {
            if (settingsFileTransfer != transfer || !transfer.awaitingPassword()) return;
            if (!SecureSettingsBackup.validPasswordLength(password.length())) {
                password.setError(t("密码需为 6 到 256 个字符", "Password must contain 6 to 256 characters"));
                return;
            }
            transfer.password = new char[password.length()];
            password.getText().getChars(0, password.length(), transfer.password, 0);
            password.getText().clear();
            transfer.start(null);
            ui.closeSheet();
        });
        ui.navigation(content, t("取消", "Cancel"), null, view -> ui.closeSheet());
        ui.openSheet(content);
    }

    private void transferToast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private enum TransferState {
        PICKING, RUNNING, PASSWORD, RETRY_PASSWORD, IMPORTED, EXPORTED, INVALID, TOO_LARGE, ENCRYPTION_FAILED, IO_ERROR
    }

    /** Only a live process retains the picker, encrypted input and worker across configuration changes. */
    private static final class SettingsFileTransfer {
        final int action;
        final boolean secureExport;
        final Context context;
        private final Handler main = new Handler(Looper.getMainLooper());
        private WeakReference<ModSettingsActivity> owner = new WeakReference<>(null);
        private TransferState state = TransferState.PICKING;
        private char[] password;
        private String envelope;

        SettingsFileTransfer(Context context, int action, char[] password) {
            this.context = context;
            this.action = action;
            secureExport = password != null;
            this.password = password == null ? null : password.clone();
        }

        void attach(ModSettingsActivity activity) {
            owner = new WeakReference<>(activity);
            deliver();
        }

        void detach(ModSettingsActivity activity) {
            if (owner.get() == activity) owner.clear();
        }

        boolean awaitingPassword() {
            return state == TransferState.PASSWORD || state == TransferState.RETRY_PASSWORD;
        }

        void clearPending() {
            if (password != null) Arrays.fill(password, '\0');
            password = null;
            envelope = null;
        }

        void start(Uri uri) {
            state = TransferState.RUNNING;
            char[] secret = password;
            password = null;
            String encrypted = envelope;
            try {
                new Thread(() -> {
                    TransferState result;
                    try {
                        if (action == REQUEST_EXPORT_SETTINGS) result = exportFile(uri, secret);
                        else if (encrypted != null) result = decryptAndImport(encrypted, secret);
                        else result = importFile(uri);
                    } catch (IOException | RuntimeException ignored) {
                        // Provider exceptions can include document paths or contents. Never log them.
                        result = TransferState.IO_ERROR;
                    } finally {
                        if (secret != null) Arrays.fill(secret, '\0');
                    }
                    TransferState completed = result;
                    main.post(() -> {
                        state = completed;
                        deliver();
                    });
                }, "translation-settings-file").start();
            } catch (RuntimeException ignored) {
                if (secret != null) Arrays.fill(secret, '\0');
                state = TransferState.IO_ERROR;
                deliver();
            }
        }

        private TransferState exportFile(Uri uri, char[] secret) throws IOException {
            String payload = secureExport ? AiTranslationSettings.exportBackup() : AiTranslationSettings.exportPublic();
            if (payload.getBytes(StandardCharsets.UTF_8).length > AiTranslationSettings.MAX_BACKUP_BYTES) {
                return TransferState.TOO_LARGE;
            }
            if (secureExport) {
                try {
                    payload = SecureSettingsBackup.encrypt(payload, secret);
                } catch (Exception ignored) {
                    return TransferState.ENCRYPTION_FAILED;
                }
            }
            byte[] contents = payload.getBytes(StandardCharsets.UTF_8);
            if (contents.length > SecureSettingsBackup.MAX_FILE_BYTES) return TransferState.TOO_LARGE;
            try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Document is unavailable");
                output.write(contents);
            }
            return TransferState.EXPORTED;
        }

        private TransferState importFile(Uri uri) throws IOException {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("Document is unavailable");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count > SecureSettingsBackup.MAX_FILE_BYTES - output.size()) return TransferState.TOO_LARGE;
                    output.write(buffer, 0, count);
                }
            }
            String payload = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString();
            if (payload.startsWith("\uFEFF")) payload = payload.substring(1);
            if (SecureSettingsBackup.isEnvelope(payload)) {
                envelope = payload;
                return TransferState.PASSWORD;
            }
            if (output.size() > AiTranslationSettings.MAX_BACKUP_BYTES) return TransferState.TOO_LARGE;
            return AiTranslationSettings.importDocument(payload) ? TransferState.IMPORTED : TransferState.INVALID;
        }

        private TransferState decryptAndImport(String encrypted, char[] secret) {
            String payload;
            try {
                payload = SecureSettingsBackup.decrypt(encrypted, secret);
            } catch (Exception ignored) {
                return TransferState.RETRY_PASSWORD;
            }
            return AiTranslationSettings.importBackup(payload) ? TransferState.IMPORTED : TransferState.INVALID;
        }

        private void deliver() {
            if (state == TransferState.PICKING || state == TransferState.RUNNING) return;
            ModSettingsActivity activity = owner.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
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
        public LinearLayout sheetColumn() { return super.sheetColumn(); }
        public void heading(LinearLayout parent, String title) { super.heading(parent, title); }
        public EditText field(LinearLayout parent, String title, String value, boolean password, boolean multiline) {
            return super.field(parent, title, value, password, multiline);
        }
        public void button(LinearLayout parent, String text, Runnable action) { super.button(parent, text, action); }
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
        if (settingsFileTransfer != null && settingsFileTransfer.awaitingPassword()) cancelPendingTransfer();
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
