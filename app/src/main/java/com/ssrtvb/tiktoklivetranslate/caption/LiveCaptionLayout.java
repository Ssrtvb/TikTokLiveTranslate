package com.ssrtvb.tiktoklivetranslate.caption;

import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.View.MeasureSpec;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout.LayoutParams;

import com.ssrtvb.tiktoklivetranslate.caption.LiveCaptionPanel.Mode;

/** Anchors the three surfaces in root coordinates and saves user changes per orientation. */
final class LiveCaptionLayout {
    private final ViewGroup root;
    private final View panel;
    private final CaptionLines live;
    private final SharedPreferences prefs;
    private final Runnable resized;
    private final float density;
    private final Rect bounds = new Rect();
    private final Rect viewport = new Rect();
    private final int[] location = new int[2];
    private int composerTop = Integer.MAX_VALUE;
    private int fullBottom;
    private boolean landscape;
    private int preferredWidth, preferredHeight;
    private float anchorX, anchorY;

    LiveCaptionLayout(ViewGroup root, View panel, CaptionLines live, SharedPreferences prefs, Runnable resized) {
        this.root = root;
        this.panel = panel;
        this.live = live;
        this.prefs = prefs;
        this.resized = resized;
        density = panel.getResources().getDisplayMetrics().density;
        landscape = isLandscape();
    }

    private boolean isLandscape() {
        return panel.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private String orientationKey() { return landscape ? "land_" : ""; }

    void loadGeometry() {
        String key = orientationKey();
        // A previous installation may only have a saved live or CC position.
        String position = key;
        if (!prefs.contains(key + "vertical")) {
            position = key + (prefs.contains(key + "live_vertical") ? "live_" : "cc_");
        }
        anchorX = prefs.getFloat(position + "horizontal", .5f);
        anchorY = prefs.getFloat(position + "vertical", .59f);
        preferredWidth = dp(prefs.getInt(key + "width", 0));
        preferredHeight = dp(prefs.getInt(key + "height", 196));
    }

    boolean setComposerTop(int screenY) {
        if (composerTop == screenY) return false;
        composerTop = screenY;
        return true;
    }

    // Read the visible frame even when a fullscreen host keeps its root at the same size.
    boolean readViewport() {
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return false;
        boolean rotated = landscape != isLandscape();
        if (rotated) {
            landscape = isLandscape();
            fullBottom = 0;
            loadGeometry();
        }
        root.getLocationOnScreen(location);
        root.getWindowVisibleDisplayFrame(viewport);
        viewport.offset(-location[0], -location[1]);
        if (!viewport.intersect(0, 0, root.getWidth(), root.getHeight())) {
            viewport.set(0, 0, root.getWidth(), root.getHeight());
        }
        int rootTop = location[1];
        int rootLeft = location[0];
        WindowInsets insets = root.getRootWindowInsets();
        boolean keyboard = false;
        if (Build.VERSION.SDK_INT >= 30 && insets != null) {
            View window = root.getRootView();
            window.getLocationOnScreen(location);
            int x = location[0] - rootLeft, y = location[1] - rootTop;
            // Back gestures start at the sides, but do not obscure a caption dragged there.
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            android.graphics.Insets gestures = insets.getInsets(WindowInsets.Type.systemGestures());
            keyboard = insets.isVisible(WindowInsets.Type.ime());
            int top = y + Math.max(safe.top, gestures.top);
            int bottom = y + window.getHeight() - Math.max(safe.bottom, gestures.bottom);
            if (!viewport.intersect(x + safe.left, top, x + window.getWidth() - safe.right, bottom)) return false;
        }
        viewport.inset(dp(2), dp(6));
        int previousBottom = fullBottom;
        if (fullBottom == 0 || (!keyboard && composerTop == Integer.MAX_VALUE)) fullBottom = viewport.bottom;
        if (composerTop != Integer.MAX_VALUE && composerTop - rootTop >= viewport.top + dp(46)) {
            viewport.bottom = Math.min(viewport.bottom, composerTop - rootTop - dp(6));
        }
        if (viewport.width() < dp(80) || viewport.height() < dp(40)) return false;
        if (!rotated && viewport.equals(bounds) && previousBottom == fullBottom) return false;
        bounds.set(viewport);
        return true;
    }

    void placeInBounds(Mode mode) {
        if (bounds.isEmpty()) return;
        int width, height;
        // Reserve room to drag even long lines, without narrowing a user-sized history card.
        int defaultWidth = Math.min(bounds.width(), Math.max(dp(224), bounds.width() - dp(80)));
        if (mode == Mode.HISTORY) {
            int expandedWidth = preferredWidth > 0 ? preferredWidth : Math.min(dp(560), defaultWidth);
            width = Math.min(bounds.width(), Math.max(dp(224), expandedWidth));
            height = Math.min(bounds.height(), Math.max(dp(120), preferredHeight));
        } else if (mode == Mode.LIVE) {
            live.measure(MeasureSpec.makeMeasureSpec(Math.min(dp(600), defaultWidth), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(bounds.height(), MeasureSpec.AT_MOST));
            width = live.getMeasuredWidth();
            height = live.getMeasuredHeight();
        } else {
            width = dp(60);
            height = dp(36);
        }
        // All surfaces grow from one bottom center. Clamping for a wide card or the IME
        // must not move that point when the smaller surface returns.
        int left = bounds.left + Math.round(bounds.width() * anchorX - width / 2f);
        int top = bounds.top + Math.round((fullBottom - bounds.top) * anchorY) - height;
        position(left, top, width, height);
    }

    private void position(int left, int top, int width, int height) {
        width = Math.min(bounds.width(), Math.max(1, width));
        height = Math.min(bounds.height(), Math.max(1, height));
        left = Math.max(bounds.left, Math.min(bounds.right - width, left));
        top = Math.max(bounds.top, Math.min(bounds.bottom - height, top));
        LayoutParams params = (LayoutParams) panel.getLayoutParams();
        if (params.width != width || params.height != height) {
            params.width = width;
            params.height = height;
            panel.setLayoutParams(params);
            resized.run();
        }
        panel.setTranslationX(left);
        panel.setTranslationY(top);
    }

    void drag(Rect start, int dx, int dy, boolean resize) {
        if (resize) {
            int width = Math.min(bounds.right - start.left, Math.max(dp(224), start.width() + dx));
            int height = Math.min(bounds.bottom - start.top, Math.max(dp(120), start.height() + dy));
            position(start.left, start.top, width, height);
        } else {
            position(start.left + dx, start.top + dy, start.width(), start.height());
        }
    }

    void saveGeometry(Rect start, boolean resize) {
        LayoutParams params = (LayoutParams) panel.getLayoutParams();
        int x = Math.round(panel.getTranslationX()), y = Math.round(panel.getTranslationY());
        // Preserve docked edges across size changes, and leave a temporarily
        // clamped axis alone when dragging along the other one.
        if (x != start.left || start.width() != params.width) {
            if (x == bounds.left) anchorX = 0f;
            else if (x + params.width == bounds.right) anchorX = 1f;
            else anchorX = (x - bounds.left + params.width / 2f) / bounds.width();
        }
        if (y != start.top || start.height() != params.height) {
            anchorY = y == bounds.top ? 0f : (float) (y - bounds.top + params.height) / (fullBottom - bounds.top);
        }
        String key = orientationKey();
        SharedPreferences.Editor edit = prefs.edit().putFloat(key + "horizontal", anchorX)
                .putFloat(key + "vertical", anchorY);
        if (resize) {
            preferredWidth = params.width;
            preferredHeight = params.height;
            edit.putInt(key + "width", Math.round(preferredWidth / density))
                    .putInt(key + "height", Math.round(preferredHeight / density));
        }
        edit.apply();
    }

    private int dp(int value) { return Math.round(density * value); }
}
