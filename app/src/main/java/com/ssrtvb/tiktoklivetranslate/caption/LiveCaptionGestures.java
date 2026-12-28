package com.ssrtvb.tiktoklivetranslate.caption;

import android.graphics.Rect;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;

import java.util.function.BooleanSupplier;

/** One independent touch sequence per caption surface, handle or resize grip. */
final class LiveCaptionGestures implements View.OnTouchListener {
    private final LiveCaptionPanel panel;
    private final LiveCaptionLayout layout;
    private final boolean resize;
    private final int slop;
    private final Rect start = new Rect();
    private float downX, downY;
    private boolean moving, movedBeforeHold;

    LiveCaptionGestures(LiveCaptionPanel panel, LiveCaptionLayout layout, boolean resize) {
        this.panel = panel;
        this.layout = layout;
        this.resize = resize;
        slop = ViewConfiguration.get(panel.getContext()).getScaledTouchSlop();
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    static void watchOutside(View outside, ViewGroup root, BooleanSupplier historyOpen, Runnable close) {
        int[] location = new int[2];
        outside.setOnTouchListener((v, event) -> {
            // This pass-through view only sees DOWN. Android may claim the swipe later.
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && historyOpen.getAsBoolean()
                    && !isBackGestureEdge(event, root, outside, location)) {
                v.post(() -> {
                    if (historyOpen.getAsBoolean() && v.getParent() == root) close.run();
                });
            }
            return false;
        });
    }

    @SuppressWarnings("deprecation")
    private static boolean isBackGestureEdge(MotionEvent event, ViewGroup root, View outside, int[] location) {
        if (Build.VERSION.SDK_INT < 29) return false;
        WindowInsets insets = root.getRootWindowInsets();
        if (insets == null) return false;
        android.graphics.Insets gestures = Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(WindowInsets.Type.systemGestures()) : insets.getSystemGestureInsets();
        outside.getLocationInWindow(location);
        float x = location[0] + event.getX();
        return x < gestures.left || x >= root.getRootView().getWidth() - gestures.right;
    }

    @Override public boolean onTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                panel.beginTouch();
                view.getParent().requestDisallowInterceptTouchEvent(true);
                downX = event.getRawX();
                downY = event.getRawY();
                int x = Math.round(panel.getTranslationX());
                int y = Math.round(panel.getTranslationY());
                start.set(x, y, x + panel.getWidth(), y + panel.getHeight());
                moving = movedBeforeHold = false;
                if (resize) view.animate().alpha(1f).setDuration(100).start();
                break;
            case MotionEvent.ACTION_MOVE:
                move(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                finish(view, event.getActionMasked() == MotionEvent.ACTION_CANCEL);
                break;
        }
        return true;
    }

    private void move(MotionEvent event) {
        int dx = Math.round(event.getRawX() - downX);
        int dy = Math.round(event.getRawY() - downY);
        if (!moving && Math.abs(dx) < slop && Math.abs(dy) < slop) return;
        if (panel.isLive() && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
            movedBeforeHold = true;
            return;
        }
        if (!moving) panel.beginDrag();
        moving = true;
        layout.drag(start, dx, dy, resize);
    }

    private void finish(View view, boolean cancelled) {
        panel.endTouch(moving);
        if (resize) view.animate().alpha(.22f).setDuration(280).start();
        if (cancelled) {
            panel.place();
            return;
        }
        if (!moving && !resize && !movedBeforeHold) {
            view.performClick();
            return;
        }
        if (moving) layout.saveGeometry(start, resize);
        if (panel.isLive()) panel.refreshLiveLine();
    }
}
