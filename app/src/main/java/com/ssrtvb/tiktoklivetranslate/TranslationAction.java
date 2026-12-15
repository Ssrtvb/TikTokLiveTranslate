package com.ssrtvb.tiktoklivetranslate;

import android.graphics.Path;
import android.graphics.Region;
import android.text.Layout;
import android.text.Spannable;
import android.text.Spanned;
import android.text.method.MovementMethod;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** One inline translation action; native links, keys and view flags keep their behavior. */
final class TranslationAction implements MovementMethod {
    private final WeakReference<TextView> view;
    private final Object target;
    private final Runnable activate;
    private final Path selectionPath = new Path();
    private final Region selectionRegion = new Region();
    private final Region lineRegion = new Region();
    private MovementMethod delegate;
    private boolean clickable, longClickable, focusable, focusableInTouchMode;
    private Spanned pressedText;
    private boolean cancelled;
    private float downX, downY;
    private long downTime;
    private int slop;

    static TranslationAction attach(TextView view, Object target, Runnable activate) {
        TranslationAction action = new TranslationAction(view, target, activate);
        action.ensureInstalled();
        return action;
    }

    private TranslationAction(TextView view, Object target, Runnable activate) {
        this.view = new WeakReference<>(view);
        this.target = target;
        this.activate = activate;
    }

    /** A native partial refresh can replace its handler while retaining our decorated text. */
    void ensureInstalled() {
        TextView text = view.get();
        if (text == null || text.getMovementMethod() == this) return;
        cancelGesture();
        delegate = text.getMovementMethod();
        clickable = text.isClickable();
        longClickable = text.isLongClickable();
        focusable = text.isFocusable();
        focusableInTouchMode = text.isFocusableInTouchMode();
        text.setMovementMethod(this);
        // TextView makes a movement method keyboard-focusable. An inline action must
        // preserve the host's focus and native click/long-press configuration.
        restoreFlags(text);
    }

    void restore() {
        cancelGesture();
        TextView text = view.get();
        if (text != null && text.getMovementMethod() == this) {
            text.setMovementMethod(delegate);
            restoreFlags(text);
        }
    }

    private void restoreFlags(TextView text) {
        text.setClickable(clickable);
        text.setLongClickable(longClickable);
        text.setFocusableInTouchMode(focusableInTouchMode);
        text.setFocusable(focusable);
    }

    void cancelGesture() { pressedText = null; }

    @Override public boolean onTouchEvent(TextView widget, Spannable text, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressedText = event.getPointerCount() == 1 && hits(widget, text, event.getX(), event.getY()) ? text : null;
            if (pressedText != null) {
                cancelled = false;
                downX = event.getX();
                downY = event.getY();
                downTime = event.getDownTime();
                slop = ViewConfiguration.get(widget.getContext()).getScaledTouchSlop();
                return true;
            }
        }
        if (pressedText == null) return delegate != null && delegate.onTouchEvent(widget, text, event);
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelGesture();
            return true;
        }
        if (!cancelled) {
            // A new buffer can retain both the same characters and the same icon span.
            cancelled = text != pressedText || event.getPointerCount() != 1 || action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_POINTER_UP || event.getDownTime() != downTime
                    || event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout()
                    || leftTapArea(widget, text, event);
        }
        if (action == MotionEvent.ACTION_UP) {
            cancelGesture();
            // TextView calls View.onTouchEvent first. Cancel its posted click so this
            // action cannot also open the native reply UI on a clickable row.
            if (widget.isClickable()) {
                widget.cancelPendingInputEvents();
                widget.setPressed(false);
            }
            if (!cancelled && widget.getMovementMethod() == this && widget.getText() == text) activate.run();
        }
        return true;
    }

    private boolean leftTapArea(TextView widget, Spanned text, MotionEvent event) {
        // Even a sub-slop trip off the icon can be hidden in a batched MOVE.
        // Retry only needs to hit its label at the two endpoints.
        boolean copy = target instanceof TranslationCopyIcon;
        for (int i = 0; i < event.getHistorySize(); i++) {
            float x = event.getHistoricalX(i), y = event.getHistoricalY(i);
            if (outsideSlop(x, y) || (copy && !hits(widget, text, x, y))) return true;
        }
        float x = event.getX(), y = event.getY();
        return outsideSlop(x, y) || ((copy || event.getActionMasked() == MotionEvent.ACTION_UP)
                && !hits(widget, text, x, y));
    }

    private boolean outsideSlop(float x, float y) {
        float dx = x - downX, dy = y - downY;
        return dx * dx + dy * dy > slop * slop;
    }

    private boolean hits(TextView view, Spanned text, float touchX, float touchY) {
        Layout layout = view.getLayout();
        int start = text.getSpanStart(target), end = text.getSpanEnd(target);
        if (layout == null || start < 0 || end <= start || end > layout.getText().length()) return false;
        float x = touchX - view.getTotalPaddingLeft() + view.getScrollX();
        float y = touchY - view.getTotalPaddingTop() + view.getScrollY();
        if (y < 0 || y >= layout.getHeight()) return false;
        int line = layout.getLineForVertical((int) y);
        if (start >= layout.getLineEnd(line) || end <= layout.getLineStart(line)
                || x < layout.getLineLeft(line) || x >= layout.getLineRight(line)) return false;
        if (layout.getEllipsisCount(line) > 0) {
            int hidden = layout.getLineStart(line) + layout.getEllipsisStart(line);
            if (start < hidden + layout.getEllipsisCount(line) && end > hidden) return false;
        }
        // Cursor offsets round the trailing half of an icon to the next character.
        // Selection geometry also handles RTL runs and wrapped labels.
        selectionPath.reset();
        layout.getSelectionPath(start, end, selectionPath);
        lineRegion.set(0, layout.getLineTop(line), layout.getWidth(), layout.getLineBottom(line));
        selectionRegion.setPath(selectionPath, lineRegion);
        return selectionRegion.contains((int) x, (int) y);
    }

    @Override public void initialize(TextView widget, Spannable text) { if (delegate != null) delegate.initialize(widget, text); }
    @Override public boolean onKeyDown(TextView widget, Spannable text, int keyCode, KeyEvent event) { return delegate != null && delegate.onKeyDown(widget, text, keyCode, event); }
    @Override public boolean onKeyUp(TextView widget, Spannable text, int keyCode, KeyEvent event) { return delegate != null && delegate.onKeyUp(widget, text, keyCode, event); }
    @Override public boolean onKeyOther(TextView widget, Spannable text, KeyEvent event) { return delegate != null && delegate.onKeyOther(widget, text, event); }
    @Override public void onTakeFocus(TextView widget, Spannable text, int direction) { if (delegate != null) delegate.onTakeFocus(widget, text, direction); }
    @Override public boolean onTrackballEvent(TextView widget, Spannable text, MotionEvent event) { return delegate != null && delegate.onTrackballEvent(widget, text, event); }
    @Override public boolean onGenericMotionEvent(TextView widget, Spannable text, MotionEvent event) { return delegate != null && delegate.onGenericMotionEvent(widget, text, event); }
    @Override public boolean canSelectArbitrarily() { return delegate != null && delegate.canSelectArbitrarily(); }
}
