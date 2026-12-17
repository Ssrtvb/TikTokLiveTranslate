package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One room-local entry point; native comment click, long press and reply handling are untouched. */
final class LiveRoomControls implements ViewTreeObserver.OnPreDrawListener {
    interface Actions {
        boolean current();
        boolean paused();
        boolean automaticEnabled();
        void pause(boolean value);
        List<Comment> comments();
    }

    /** A selection keeps only the original text and weak host-binding checks, never a chat model. */
    static final class Comment {
        final String original;
        final boolean translated;
        private final BooleanSupplier current;
        private final Runnable translate;

        Comment(String original, boolean translated, BooleanSupplier current, Runnable translate) {
            this.original = original;
            this.translated = translated;
            this.current = current;
            this.translate = translate;
        }

        boolean current() { return current.getAsBoolean(); }
        void translate() { if (current()) translate.run(); }
    }

    private final WeakReference<Activity> owner;
    private final WeakReference<FrameLayout> root;
    private final Actions actions;
    private final TextView launcher;
    private final Palette palette;
    private final Rect bounds = new Rect();
    private Dialog sheet;
    private ViewTreeObserver observer;
    private boolean removed;
    private boolean paused;

    static LiveRoomControls attach(Activity activity, Actions actions) {
        Window window = activity.getWindow();
        if (window == null) return null;
        View decor = window.getDecorView();
        if (!(decor instanceof FrameLayout)) return null;
        return new LiveRoomControls(activity, (FrameLayout) decor, actions);
    }

    private LiveRoomControls(Activity activity, FrameLayout root, Actions actions) {
        owner = new WeakReference<>(activity);
        this.root = new WeakReference<>(root);
        this.actions = actions;
        boolean dark = (activity.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        palette = Palette.settings(dark, false, 0);
        launcher = new TextView(activity);
        launcher.setTextSize(12);
        launcher.setTypeface(Fonts.semibold(activity));
        launcher.setTextColor(palette.textPrimary);
        launcher.setGravity(Gravity.CENTER);
        launcher.setMinWidth(dp(52));
        launcher.setMinHeight(dp(44));
        launcher.setPadding(dp(12), 0, dp(12), 0);
        launcher.setSingleLine(true);
        launcher.setFocusable(true);
        GradientDrawable fill = rounded(palette.card, 22);
        fill.setStroke(dp(1), palette.hairline);
        launcher.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.pressed), fill, null));
        launcher.setElevation(dp(2));
        launcher.setOnClickListener(Safe.click("room translation controls", view -> openMenu()));
        launcher.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, dp(44), Gravity.END | Gravity.BOTTOM);
        params.setMarginEnd(dp(12));
        params.bottomMargin = dp(112);
        root.addView(launcher, params);
        observer = root.getViewTreeObserver();
        observer.addOnPreDrawListener(this);
        onPreDraw();
    }

    @Override public boolean onPreDraw() {
        FrameLayout host = root.get();
        Activity activity = owner.get();
        if (removed || host == null || activity == null || activity.isFinishing()
                || activity.isDestroyed() || !actions.current()) {
            dismissSheet();
            launcher.setVisibility(View.GONE);
            return true;
        }
        boolean nextPaused = actions.paused();
        if (launcher.length() == 0 || paused != nextPaused) {
            paused = nextPaused;
            launcher.setText(label(paused ? "已暂停" : "翻译", paused ? "Paused" : "Translate"));
            launcher.setContentDescription(label(paused ? "直播翻译已暂停，打开控制" : "打开直播翻译控制",
                    paused ? "Translation paused. Open LIVE translation controls" : "Open LIVE translation controls"));
        }
        View focused = host.findFocus();
        boolean editing = focused instanceof EditText && focused.isShown();
        boolean visible = host.isAttachedToWindow() && host.hasWindowFocus() && host.isShown()
                && !editing && host.getGlobalVisibleRect(bounds);
        launcher.setVisibility(visible ? View.VISIBLE : View.GONE);
        return true;
    }

    private void openMenu() {
        Activity activity = owner.get();
        if (!available(activity)) return;
        LinearLayout content = sheet(activity, label("直播翻译", "LIVE translation"));
        if (actions.automaticEnabled()) {
            row(content, actions.paused() ? label("恢复自动翻译", "Resume automatic translation")
                    : label("暂停自动翻译", "Pause automatic translation"), null, () -> {
                if (actions.current()) actions.pause(!actions.paused());
                dismissSheet();
                onPreDraw();
            });
        }
        row(content, label("翻译单条评论", "Translate a comment"), null, this::openComments);
        cancel(content);
        showSheet(activity, content);
    }

    private void openComments() {
        Activity activity = owner.get();
        if (!available(activity)) return;
        List<Comment> comments = actions.comments();
        LinearLayout content = sheet(activity, label("选择评论", "Choose a comment"));
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int count = 0;
        for (Comment comment : comments) {
            if (!comment.current()) continue;
            row(list, comment.original, comment.translated ? label("重新翻译", "Retranslate")
                    : label("翻译", "Translate"), () -> {
                if (!actions.current() || !comment.current()) {
                    toast(label("这条评论已离开当前画面", "This comment is no longer visible"));
                    dismissSheet();
                    return;
                }
                dismissSheet();
                comment.translate();
            });
            count++;
        }
        if (count == 0) {
            TextView empty = text(activity, label("当前没有可翻译的评论", "No comments available to translate"), 14);
            empty.setTextColor(palette.textSecondary);
            empty.setPadding(dp(18), dp(18), dp(18), dp(18));
            content.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            ScrollView scroll = new ScrollView(activity);
            scroll.setFillViewport(false);
            scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
            FrameLayout host = root.get();
            int limit = Math.max(dp(112), (host == null ? activity.getResources().getDisplayMetrics().heightPixels
                    : host.getHeight()) / 2);
            list.measure(View.MeasureSpec.makeMeasureSpec(Math.max(dp(240),
                    activity.getResources().getDisplayMetrics().widthPixels - dp(36)), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            content.addView(scroll, new LinearLayout.LayoutParams(-1, Math.min(limit, list.getMeasuredHeight())));
        }
        cancel(content);
        showSheet(activity, content);
    }

    private boolean available(Activity activity) {
        return !removed && activity != null && !activity.isFinishing() && !activity.isDestroyed()
                && actions.current();
    }

    private LinearLayout sheet(Activity activity, String heading) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(10), dp(8), dp(10), dp(16));
        content.setBackground(rounded(palette.card, 22));
        TextView title = text(activity, heading, 19);
        title.setTypeface(Fonts.semibold(activity));
        title.setPadding(dp(18), dp(14), dp(18), dp(14));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        content.addView(title, new LinearLayout.LayoutParams(-1, -2));
        return content;
    }

    private void row(LinearLayout content, String title, String action, Runnable run) {
        Activity activity = owner.get();
        if (activity == null) return;
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        row.setMinimumHeight(dp(56));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.pressed),
                rounded(palette.card, 12), null));
        TextView main = text(activity, title, 15);
        main.setMaxLines(3);
        main.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(main, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) {
            TextView end = text(activity, action, 13);
            end.setTextColor(palette.textSecondary);
            end.setSingleLine(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMarginStart(dp(14));
            row.addView(end, params);
        }
        row.setContentDescription(action == null ? title : title + ". " + action);
        row.setFocusable(true);
        row.setOnClickListener(Safe.click("room comment translation", view -> run.run()));
        content.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView text(Activity activity, String value, int size) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(palette.textPrimary);
        text.setTypeface(Fonts.regular(activity));
        return text;
    }

    private void cancel(LinearLayout content) {
        row(content, label("取消", "Cancel"), null, this::dismissSheet);
    }

    private void showSheet(Activity activity, LinearLayout content) {
        dismissSheet();
        if (!available(activity)) return;
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.42f);
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        sheet = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (sheet == dialog) sheet = null;
            FrameLayout host = root.get();
            if (host != null) host.post(Safe.run("room controls visibility", () -> onPreDraw()));
        });
        dialog.show();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void dismissSheet() {
        Dialog current = sheet;
        sheet = null;
        if (current != null) current.dismiss();
    }

    void remove() {
        if (removed) return;
        removed = true;
        dismissSheet();
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
        observer = null;
        if (launcher.getParent() instanceof ViewGroup) ((ViewGroup) launcher.getParent()).removeView(launcher);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private String label(String chinese, String english) {
        Activity activity = owner.get();
        return activity == null ? english : LiveTranslation.label(activity, chinese, english);
    }

    private int dp(int value) {
        Activity activity = owner.get();
        return activity == null ? value : Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void toast(String value) {
        Activity activity = owner.get();
        if (activity != null) Toast.makeText(activity, value, Toast.LENGTH_SHORT).show();
    }
}
