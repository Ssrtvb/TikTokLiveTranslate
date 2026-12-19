package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

/** A real attached-window fixture for the debug instrumentation tests, never in release APKs. */
public final class LiveTranslationTestActivity extends Activity {
    FrameLayout content;
    TextView comment;
    EditText composer;
    int commentHaptics;
    boolean denyClipboard;

    @Override public Object getSystemService(String name) {
        if (denyClipboard && CLIPBOARD_SERVICE.equals(name)) throw new SecurityException("Clipboard denied for test");
        return super.getSystemService(name);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        content = new FrameLayout(this);
        content.setBackgroundColor(Color.WHITE);
        comment = new TextView(this) {
            @Override public boolean performHapticFeedback(int effect) {
                commentHaptics++;
                return super.performHapticFeedback(effect);
            }
        };
        comment.setTextColor(Color.BLACK);
        comment.setTextSize(18);
        comment.setMaxLines(2);
        comment.setPadding(dp(12), dp(8), dp(12), dp(8));
        FrameLayout.LayoutParams commentParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        commentParams.topMargin = dp(64);
        content.addView(comment, commentParams);
        composer = new EditText(this);
        composer.setTextColor(Color.BLACK);
        composer.setTextSize(18);
        composer.setSingleLine(false);
        composer.setMaxLines(4);
        composer.setShowSoftInputOnFocus(false);
        composer.setHint("Instrumentation draft");
        content.addView(composer, composerParams());
        setContentView(content);
        composer.requestFocus();
    }

    void detachComposer() { content.removeView(composer); }

    void reattachComposer() {
        content.addView(composer, composerParams());
        composer.requestFocus();
        composer.invalidate();
    }

    FrameLayout.LayoutParams composerParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, dp(96), Gravity.TOP);
        params.leftMargin = dp(12);
        params.rightMargin = dp(12);
        params.topMargin = dp(240);
        return params;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
