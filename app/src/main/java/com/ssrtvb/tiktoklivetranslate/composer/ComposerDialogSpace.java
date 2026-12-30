package com.ssrtvb.tiktoklivetranslate.composer;

import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/** Lets a wrap-content reply dialog grow just enough to fit the toolbar above its quote. */
final class ComposerDialogSpace {
    private WeakReference<View> content = new WeakReference<>(null);
    private int originalMargin;
    private int reservedMargin;

    void reserve(FrameLayout host, View input, int missing) {
        if (content.get() != null || !host.isLaidOut() || !input.isLaidOut()
                || !(host.getLayoutParams() instanceof WindowManager.LayoutParams)
                || host.getLayoutParams().height != ViewGroup.LayoutParams.WRAP_CONTENT) return;
        // DecorView owns its direct child's margins and rewrites them when applying insets.
        View frame = host.findViewById(android.R.id.content);
        if (!(frame instanceof FrameLayout)) return;
        View child = input;
        while (child.getParent() instanceof View && child.getParent() != frame) {
            child = (View) child.getParent();
        }
        if (child.getParent() != frame || !(child.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) child.getLayoutParams();
        content = new WeakReference<>(child);
        originalMargin = params.topMargin;
        reservedMargin = originalMargin + missing;
        params.topMargin = reservedMargin;
        child.requestLayout();
    }

    void release() {
        View child = content.get();
        content.clear();
        if (child == null || !(child.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) child.getLayoutParams();
        // A later host layout adjustment owns the margin if it changed while we were attached.
        if (params.topMargin == reservedMargin) {
            params.topMargin = originalMargin;
            child.requestLayout();
        }
    }
}
