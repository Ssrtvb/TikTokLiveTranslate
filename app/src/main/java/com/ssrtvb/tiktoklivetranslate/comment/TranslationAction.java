package com.ssrtvb.tiktoklivetranslate.comment;

import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.text.Layout;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.MovementMethod;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** Routes inline taps without replacing native links, keys or view flags. */
public final class TranslationAction implements MovementMethod {
    private final WeakReference<TextView> view;
    private final LivePinnedComment pin;
    private final Object[] targets;
    private final Runnable[] activates;
    private final Path selectionPath = new Path();
    private final Region selectionRegion = new Region();
    private final Region lineRegion = new Region();
    private MovementMethod delegate;
    private TranslationBubble bubble;
    private boolean clickable, longClickable, focusable, focusableInTouchMode;
    private Spanned pressedText;
    private int pressedIndex = -1;
    private boolean cancelled;
    private float downX, downY;
    private long downTime;
    private int slop;

    static TranslationAction attach(TextView view, LivePinnedComment pin, Object[] targets, Runnable[] activates) {
        TranslationAction action = new TranslationAction(view, pin, targets, activates);
        action.ensureInstalled();
        return action;
    }

    private TranslationAction(TextView view, LivePinnedComment pin, Object[] targets, Runnable[] activates) {
        if (targets.length != activates.length) throw new IllegalArgumentException("Missing action for span");
        this.view = new WeakReference<>(view);
        this.pin = pin;
        this.targets = targets;
        this.activates = activates;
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
        dismissBubble();
        cancelGesture();
        for (Object target : targets) if (target instanceof TranslationIcon) ((TranslationIcon) target).reset();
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

    void cancelGesture() {
        press(false);
        pressedText = null;
        pressedIndex = -1;
    }

    private void press(boolean down) {
        TextView text = view.get();
        if (text != null && pressedIndex >= 0 && targets[pressedIndex] instanceof TranslationIcon) {
            ((TranslationIcon) targets[pressedIndex]).press(text, down);
        }
    }

    boolean busy(boolean waiting) {
        if (waiting) dismissBubble();
        TextView text = view.get();
        if (text == null || !(targets[0] instanceof TranslationIcon.Translate
                || targets[0] instanceof TranslationIcon.Retranslate)) return false;
        ((TranslationIcon) targets[0]).busy(text, waiting);
        return true;
    }

    void showBubble(Class<? extends TranslationIcon> iconType, String message) {
        TextView text = view.get();
        if (text == null || !(text.getRootView() instanceof ViewGroup)) return;
        for (Object target : targets) {
            if (!iconType.isInstance(target)) continue;
            dismissBubble();
            bubble = new TranslationBubble(text, iconType.cast(target), message, this::dismissBubble);
            text.invalidate();
            return;
        }
    }

    private void dismissBubble() {
        if (bubble == null) return;
        bubble.dismiss();
        bubble = null;
    }

    void positionBubble(TextView text) {
        if (bubble == null) return;
        Layout layout = text.getLayout();
        if (layout == null || !(text.getText() instanceof Spanned)) return;
        Spanned content = (Spanned) text.getText();
        int start = content.getSpanStart(bubble.icon);
        int end = content.getSpanEnd(bubble.icon);
        if (start < 0 || end <= start || end > layout.getText().length()) {
            dismissBubble();
            return;
        }
        int line = layout.getLineForOffset(start);
        if ((text.getMaxLines() > 0 && line >= text.getMaxLines()) || !select(layout, line, start, end)) {
            if (bubble.getParent() != null) dismissBubble();
            return;
        }
        Rect bounds = selectionRegion.getBounds();
        bounds.offset(text.getTotalPaddingLeft() - text.getScrollX(), text.getTotalPaddingTop() - text.getScrollY());
        if (!bubble.position(text, bounds, line)) dismissBubble();
    }

    @Override public boolean onTouchEvent(TextView widget, Spannable text, MotionEvent event) {
        return handleTouch(widget, text, event, false)
                || delegate != null && delegate.onTouchEvent(widget, text, event);
    }

    // The LIVE widget may dispatch its own text buffer and then invoke TextView again.
    // Claim only our icon gesture before either path. Native links keep normal dispatch.
    public static boolean pinnedTouch(TextView widget, MotionEvent event) {
        MovementMethod movement = widget.getMovementMethod();
        if (!(movement instanceof TranslationAction)) return false;
        TranslationAction action = (TranslationAction) movement;
        if (action.pin == null || action.view.get() != widget) return false;
        CharSequence text = widget.getText();
        if (!(text instanceof Spanned) || !action.pin.current()) {
            action.cancelGesture();
            return false;
        }
        return action.handleTouch(widget, (Spanned) text, event, true);
    }

    private boolean handleTouch(TextView widget, Spanned text, MotionEvent event, boolean beforeNative) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressedIndex = event.getPointerCount() == 1 ? hitIndex(widget, text, event.getX(), event.getY()) : -1;
            pressedText = pressedIndex < 0 ? null : text;
            if (pressedText != null) {
                press(true);
                cancelled = false;
                downX = event.getX();
                downY = event.getY();
                downTime = event.getDownTime();
                slop = ViewConfiguration.get(widget.getContext()).getScaledTouchSlop();
                return true;
            }
        }
        if (pressedText == null) return false;
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelGesture();
            return true;
        }
        if (!cancelled) {
            cancelled = !sameTarget(text) || event.getPointerCount() != 1 || action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_POINTER_UP || event.getDownTime() != downTime
                    || event.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout()
                    || leftTapArea(widget, text, event);
            if (cancelled) press(false);
        }
        if (action == MotionEvent.ACTION_UP) {
            Runnable activate = activates[pressedIndex];
            cancelGesture();
            // TextView calls View.onTouchEvent first. Cancel its posted click so this
            // action cannot also open the native reply UI on a clickable row.
            if (!beforeNative && widget.isClickable()) {
                widget.cancelPendingInputEvents();
                widget.setPressed(false);
            }
            if (!cancelled && widget.getMovementMethod() == this && widget.getText() == text) activate.run();
        }
        return true;
    }

    private boolean sameTarget(Spanned text) {
        if (text == pressedText) return true;
        // A pin rebuilds its preview when the fold arrow changes. Only the same
        // live pin, same icon object and unchanged text through that icon qualify.
        Object target = targets[pressedIndex];
        if (pin == null || !(target instanceof TranslationIcon) || !pin.current()) return false;
        int end = text.getSpanEnd(target);
        return end > 0 && end == pressedText.getSpanEnd(target)
                && text.getSpanStart(target) == pressedText.getSpanStart(target)
                && TextUtils.regionMatches(text, 0, pressedText, 0, end);
    }

    private boolean leftTapArea(TextView widget, Spanned text, MotionEvent event) {
        // Moving between adjacent icons and back can fit within touch slop in a
        // single batched MOVE. The text retry link only checks the endpoints.
        Object target = targets[pressedIndex];
        boolean icon = target instanceof TranslationIcon;
        for (int i = 0; i < event.getHistorySize(); i++) {
            float x = event.getHistoricalX(i), y = event.getHistoricalY(i);
            if (outsideSlop(x, y) || (icon && !hits(widget, text, target, x, y))) return true;
        }
        float x = event.getX(), y = event.getY();
        return outsideSlop(x, y) || ((icon || event.getActionMasked() == MotionEvent.ACTION_UP)
                && !hits(widget, text, target, x, y));
    }

    private boolean outsideSlop(float x, float y) {
        float dx = x - downX, dy = y - downY;
        return dx * dx + dy * dy > slop * slop;
    }

    private int hitIndex(TextView view, Spanned text, float touchX, float touchY) {
        for (int i = 0; i < targets.length; i++) {
            if (hits(view, text, targets[i], touchX, touchY)) return i;
        }
        return -1;
    }

    private boolean hits(TextView view, Spanned text, Object target, float touchX, float touchY) {
        Layout layout = view.getLayout();
        int start = text.getSpanStart(target), end = text.getSpanEnd(target);
        if (layout == null || start < 0 || end <= start || end > layout.getText().length()) return false;
        float x = touchX - view.getTotalPaddingLeft() + view.getScrollX();
        float y = touchY - view.getTotalPaddingTop() + view.getScrollY();
        if (y < 0 || y >= layout.getHeight()) return false;
        int line = layout.getLineForVertical((int) y);
        if (start >= layout.getLineEnd(line) || end <= layout.getLineStart(line)
                || x < layout.getLineLeft(line) || x >= layout.getLineRight(line)) return false;
        return select(layout, line, start, end) && selectionRegion.contains((int) x, (int) y);
    }

    private boolean select(Layout layout, int line, int start, int end) {
        if (layout.getEllipsisCount(line) > 0) {
            int hidden = layout.getLineStart(line) + layout.getEllipsisStart(line);
            if (start < hidden + layout.getEllipsisCount(line) && end > hidden) return false;
        }
        // Cursor offsets round the trailing half of an icon to the next character.
        // Selection geometry also handles RTL runs and wrapped labels.
        selectionPath.reset();
        layout.getSelectionPath(start, end, selectionPath);
        lineRegion.set(0, layout.getLineTop(line), layout.getWidth(), layout.getLineBottom(line));
        return selectionRegion.setPath(selectionPath, lineRegion);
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
