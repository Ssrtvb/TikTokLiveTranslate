package com.ssrtvb.tiktoklivetranslate.comment;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.ui.LiveTheme;

@android.annotation.SuppressLint("ViewConstructor")
public final class TranslationBubble extends TextView {
    private static final int HOLD_MS = 1500;
    final TranslationIcon icon;
    private final ViewGroup root;
    private final Runnable remove;
    private final Runnable fade = this::fadeOut;
    private final int[] location = new int[2];
    private final Rect visible = new Rect();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final int tip, radius, inset, shadow;
    private int pointer;
    private boolean below;

    TranslationBubble(TextView anchor, TranslationIcon icon, String message, Runnable remove) {
        super(anchor.getContext());
        this.icon = icon;
        root = (ViewGroup) anchor.getRootView();
        this.remove = remove;
        tip = dp(5);
        radius = dp(10);
        inset = dp(8);
        shadow = dp(6);
        LiveTheme theme = LiveTheme.forHost(anchor.getContext());
        setText(message);
        setTextColor(theme.primary);
        setTextSize(13);
        setGravity(Gravity.CENTER);
        setIncludeFontPadding(false);
        int horizontal = dp(12) + shadow;
        int vertical = dp(7) + tip + shadow;
        setPadding(horizontal, vertical, horizontal, vertical);
        fill.setColor(theme.background);
        fill.setShadowLayer(dp(4), 0, dp(1), 0x55000000);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeJoin(Paint.Join.ROUND);
        border.setStrokeWidth(Math.max(1, dp(1) / 2));
        border.setColor(theme.border);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        LiveTranslation.MAIN.postDelayed(remove, HOLD_MS);
    }

    private int dp(int value) { return LiveTranslation.dp(getContext(), value); }

    boolean position(TextView anchor, Rect icon, int line) {
        if (!anchor.getLocalVisibleRect(visible) || !visible.contains(icon.centerX(), icon.centerY())) return false;
        anchor.getLocationOnScreen(location);
        int textLeft = location[0] + anchor.getTotalPaddingLeft() - anchor.getScrollX();
        icon.offset(location[0], location[1]);
        root.getWindowVisibleDisplayFrame(visible);
        root.getLocationOnScreen(location);
        textLeft -= location[0];
        visible.offset(-location[0], -location[1]);
        icon.offset(-location[0], -location[1]);
        if (!visible.intersect(0, 0, root.getWidth(), root.getHeight())) return false;
        visible.inset(inset - shadow, inset - shadow);
        if (visible.isEmpty()) return false;
        if (getParent() == null || getWidth() > visible.width()) {
            measure(MeasureSpec.makeMeasureSpec(visible.width(), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }
        int width = getMeasuredWidth(), height = getMeasuredHeight();
        int left = Math.max(visible.left, Math.min(icon.centerX() - dp(18) - shadow, visible.right - width));
        int above = icon.top - height + shadow;
        int under = icon.bottom - shadow;
        boolean overlaps = line > 0 && left + shadow < textLeft + anchor.getLayout().getLineRight(line - 1)
                && left + width - shadow > textLeft + anchor.getLayout().getLineLeft(line - 1);
        boolean flip = above < visible.top || (overlaps && under + height <= visible.bottom);
        int top = flip ? under : above;
        if (top + height > visible.bottom) return false;
        int margin = radius + tip + shadow;
        int offset = Math.max(margin, Math.min(icon.centerX() - left, width - margin));
        if (offset != pointer || flip != below || getWidth() != width || getHeight() != height) {
            pointer = offset;
            below = flip;
            updateShape(width, height);
            invalidate();
        }
        if (getParent() == null) {
            root.getOverlay().add(this);
            anchor.announceForAccessibility(getText());
            LiveTranslation.MAIN.removeCallbacks(remove);
            LiveTranslation.MAIN.postDelayed(fade, HOLD_MS);
            if (ValueAnimator.areAnimatorsEnabled()) {
                setAlpha(0);
                setTranslationY(below ? -tip : tip);
                animate().alpha(1).translationY(0).setDuration(160).start();
            }
        }
        if (getLeft() != left || getTop() != top || getWidth() != width || getHeight() != height) {
            layout(left, top, left + width, top + height);
        }
        return true;
    }

    private void updateShape(int width, int height) {
        int top = shadow + tip;
        int bottom = height - top;
        // One outline keeps the border continuous around the pointer.
        shape.reset();
        shape.addRoundRect(shadow, top, width - shadow, bottom, radius, radius, Path.Direction.CW);
        Path arrow = new Path();
        int edge = below ? top : bottom;
        arrow.moveTo(pointer - tip, edge);
        arrow.lineTo(pointer, below ? shadow : height - shadow);
        arrow.lineTo(pointer + tip, edge);
        arrow.close();
        shape.op(arrow, Path.Op.UNION);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawPath(shape, fill);
        canvas.drawPath(shape, border);
        super.onDraw(canvas);
    }

    private void fadeOut() {
        if (ValueAnimator.areAnimatorsEnabled()) animate().alpha(0).setDuration(160).withEndAction(remove).start();
        else remove.run();
    }

    void dismiss() {
        LiveTranslation.MAIN.removeCallbacks(fade);
        LiveTranslation.MAIN.removeCallbacks(remove);
        animate().cancel();
        root.getOverlay().remove(this);
    }
}
