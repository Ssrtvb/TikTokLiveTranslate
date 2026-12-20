package com.ssrtvb.tiktoklivetranslate;

import android.os.Handler;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** One native pinned chat binding. The holder can be reused without first being hidden. */
final class LivePinnedComment {
    private final WeakReference<Object> holder, pin, message;
    private final WeakReference<TextView> body;
    private final Method setOrigin, setAutoExpand, setSuffix;
    private CharSequence nativeSuffix, actionSuffix;
    private TranslationIcon manualIcon;
    private final Field initializeFold, foldedState, modelFolded, expandedLimit;
    private final Method setMeasureListener;
    private CharSequence decoratedOrigin, checkedText;
    private Object measureListener;
    private boolean decorating, temporaryExpand, savedInitialize;
    private Boolean savedModelFold;
    private boolean awaitingMeasure;
    private int originalLimit, appliedLimit;
    private final Runnable afterMeasure = this::finishNativeUpdate;

    static LivePinnedComment from(Object holder, Object pin, Class<?>... chatTypes) {
        if (holder == null || pin == null || Reflect.get(holder, "LLJJJ") != pin) return null;
        Object message = Reflect.get(holder, "LLJLIL");
        Object view = Reflect.call(holder, "V5");
        if (!supportsMessage(message, chatTypes) || !(view instanceof TextView) || view instanceof EditText
                || !(Reflect.call(view, "getOriginText") instanceof CharSequence)
                || !(Reflect.call(view, "getSuffix") instanceof CharSequence)
                || !(Reflect.call(view, "getAutoExpand") instanceof Boolean)) return null;
        try {
            LivePinnedComment result = new LivePinnedComment(holder, pin, message, (TextView) view);
            return result.current() ? result : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return null;
        }
    }

    private static boolean supportsMessage(Object message, Class<?>... chatTypes) {
        if (message == null || chatTypes == null) return false;
        for (Class<?> chatType : chatTypes) {
            if (chatType != null && chatType.isInstance(message)) return true;
        }
        return false;
    }

    private LivePinnedComment(Object holder, Object pin, Object message, TextView body) throws ReflectiveOperationException {
        this.holder = new WeakReference<>(holder);
        this.pin = new WeakReference<>(pin);
        this.message = new WeakReference<>(message);
        this.body = new WeakReference<>(body);
        setOrigin = body.getClass().getMethod("setOriginText", CharSequence.class);
        setAutoExpand = body.getClass().getMethod("setAutoExpand", boolean.class);
        setSuffix = setter(body, "setSuffix", CharSequence.class);
        initializeFold = body.getClass().getField("LLLL");
        if (initializeFold.getType() != boolean.class) throw new NoSuchFieldException("LLLL is not a boolean");
        foldedState = Reflect.field(body.getClass(), "LLLLLLL");
        expandedLimit = Reflect.field(body.getClass(), "LLLLLILLIL");
        modelFolded = Reflect.field(pin.getClass(), "LIZJ");
        setOrigin.setAccessible(true);
        setAutoExpand.setAccessible(true);
        initializeFold.setAccessible(true);
        Method getter = Reflect.method(body.getClass(), "getMeasureListener");
        setMeasureListener = getter == null ? null : setter(body, "setMeasureListener", getter.getReturnType());
        measureListener = Reflect.call(body, "getMeasureListener");
    }

    private static Method setter(TextView view, String name, Class<?> argument) {
        try {
            Method method = view.getClass().getMethod(name, argument);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    TextView view() { return body.get(); }
    Object message() { return message.get(); }
    boolean belongsTo(Object owner) { return holder.get() == owner; }

    boolean current() {
        Object owner = holder.get(), item = pin.get(), chat = message.get();
        TextView view = body.get();
        return owner != null && item != null && chat != null && view != null
                && Reflect.call(owner, "V5") == view && Reflect.get(owner, "LLJJJ") == item
                && Reflect.get(owner, "LLJLIL") == chat && !Reflect.getBoolean(item, "LJFF")
                && !Reflect.getBoolean(item, "LJIIJJI");
    }

    CharSequence origin() {
        Object value = Reflect.call(body.get(), "getOriginText");
        return value instanceof CharSequence ? (CharSequence) value : null;
    }

    // TikTok 47.7.3 renders embedded objects as spaces. Compare against its complete
    // origin, never against the truncated preview or the arrow appended by the holder.
    boolean matches(CharSequence rendered, String original) {
        String value = rendered.toString();
        if (value.equals(original) || original.indexOf('\ufffc') >= 0
                && value.equals(original.replace('\ufffc', ' '))) return true;

        // The binder can use the styled or locally translated body instead of chat.content.
        // Only accept that variant from the presentation model of this exact pin and chat.
        Object model = Reflect.get(holder.get(), "LLJL");
        if (model == null || Reflect.get(pin.get(), "LJIIJ") != model || Reflect.get(model, "LJIL") != message.get()) {
            return false;
        }
        boolean alternate = !Boolean.TRUE.equals(Reflect.call(model, "LJIIZILJ"))
                && Boolean.TRUE.equals(Reflect.call(model, "LJLLL"));
        Object nativeText = Reflect.call(model, alternate ? "LJLJLJ" : "getContent");
        return nativeText instanceof CharSequence && rendered.length() > 0
                && TextUtils.equals(rendered, (CharSequence) nativeText);
    }

    // The host keeps its suffix in both the folded preview and the expanded text.
    // Put the idle action there so it never needs to open a card or stop its timer.
    boolean showAction(TextView view, TranslationIcon icon) {
        if (setSuffix == null) return false;
        Object suffix = Reflect.call(view, "getSuffix");
        if (suffix == actionSuffix && actionSuffix != null) return true;
        if (!(suffix instanceof CharSequence)) return false;
        SpannableStringBuilder decorated = new SpannableStringBuilder();
        icon.appendTo(decorated);
        decorated.append((CharSequence) suffix);
        try {
            setSuffix.invoke(view, decorated);
            nativeSuffix = (CharSequence) suffix;
            actionSuffix = decorated;
            manualIcon = icon;
            Reflect.call(view, "LJJZZIII");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private void clearAction(TextView view) {
        if (manualIcon == null) return;
        try {
            if (Reflect.call(view, "getSuffix") == actionSuffix) {
                setSuffix.invoke(view, nativeSuffix);
                Reflect.call(view, "LJJZZIII");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The native holder may already have replaced its suffix.
        }
        manualIcon = null;
        nativeSuffix = actionSuffix = null;
    }

    boolean render(CharSequence value) {
        TextView view = body.get();
        if (view == null || !current()) return false;
        clearAction(view);
        try {
            boolean initialize = initializeFold.getBoolean(view);
            boolean auto = Boolean.TRUE.equals(Reflect.call(view, "getAutoExpand"));
            // On a reused holder the measured flag still describes the previous pin.
            boolean folded = initialize || foldedState == null ? !auto : foldedState.getBoolean(view);
            if (!decorating) {
                decorating = true;
                savedInitialize = initialize;
                temporaryExpand = folded;
                if (temporaryExpand && modelFolded != null) {
                    savedModelFold = modelFolded.getBoolean(pin.get());
                }
                refreshFoldControl(view);
                awaitingMeasure = true;
                cancelNativeFold();
            } else if (!auto && !initialize) {
                // Native manual toggles clear both flags. Never undo a user's choice.
                temporaryExpand = false;
                savedModelFold = null;
            }
            if (!write(view, value, initialize, temporaryExpand || auto, !temporaryExpand && folded)) return false;
            decoratedOrigin = value;
            checkedText = null;
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private boolean write(TextView view, CharSequence value, boolean initialize, boolean auto, boolean folded)
            throws ReflectiveOperationException {
        Object suffix = Reflect.call(view, "getSuffix");
        if (!(suffix instanceof CharSequence)) return false;
        try {
            setOrigin.invoke(view, value);
        } finally {
            initializeFold.setBoolean(view, initialize);
            setAutoExpand.invoke(view, auto);
            if (foldedState != null) foldedState.setBoolean(view, folded);
        }
        view.setText(new SpannableStringBuilder(value).append((CharSequence) suffix), TextView.BufferType.SPANNABLE);
        return origin() == value;
    }

    // Keep TikTok's one-shot listener intact. It posts the arrow/model update from
    // onMeasure; a post from pre-draw runs after it without intercepting the listener.
    void afterLayout(TextView view, CharSequence displayed) {
        if (manualIcon != null) {
            // The optimized card replaces its suffix when the fold arrow changes.
            showAction(view, manualIcon);
            return;
        }
        if (!decorating) return;
        if (awaitingMeasure && Reflect.call(view, "getMeasureListener") == null) {
            awaitingMeasure = false;
            view.post(afterMeasure);
        }
        CharSequence visible = view.getText();
        if (expandedLimit == null || visible == checkedText) return;
        checkedText = visible;
        if (visible.length() >= displayed.length()
                && TextUtils.regionMatches(visible, 0, displayed, 0, displayed.length())) return;
        if (Reflect.getBoolean(view, "LLLLLLL") || !Boolean.TRUE.equals(Reflect.call(view, "getCanFold"))) return;
        // 13xV builds a shortened string even when expanded. TextView.maxLines
        // cannot reveal the characters it already discarded.
        try {
            int limit = expandedLimit.getInt(view);
            if (limit <= 0) return;
            // 13xV retains the uncropped layout separately. Leave one line for its suffix.
            Object full = Reflect.get(view, "LLLLLL");
            int needed = full instanceof Layout ? ((Layout) full).getLineCount() + 1 : limit + 3;
            if (needed <= limit || limit >= displayed.length()) return;
            if (limit != appliedLimit) originalLimit = limit;
            expandedLimit.setInt(view, needed);
            appliedLimit = needed;
            Reflect.call(view, "LJJZZIII");
        } catch (IllegalAccessException | RuntimeException | LinkageError ignored) { }
    }

    private void finishNativeUpdate() {
        if (!decorating || !current() || origin() != decoratedOrigin) return;
        TextView view = body.get();
        if (view == null || Reflect.getBoolean(view, "LLLLLLL")) return;
        cancelNativeFold();
        if (savedModelFold != null && Boolean.TRUE.equals(Reflect.call(view, "getAutoExpand"))) {
            try {
                modelFolded.setBoolean(pin.get(), savedModelFold);
            } catch (IllegalAccessException | RuntimeException | LinkageError ignored) { }
        }
        savedModelFold = null;
    }

    private void refreshFoldControl(TextView view) throws ReflectiveOperationException {
        Object listener = Reflect.call(view, "getMeasureListener");
        if (listener != null) measureListener = listener;
        else if (measureListener != null && setMeasureListener != null) {
            setMeasureListener.invoke(view, measureListener);
        }
    }

    private void cancelNativeFold() {
        Object owner = holder.get();
        Object task = Reflect.call(owner, "Y5");
        Object handler = Reflect.call(owner, "a6");
        if (task instanceof Runnable && handler instanceof Handler) {
            ((Handler) handler).removeCallbacks((Runnable) task);
        }
    }

    void clear(CharSequence original, boolean ownsText) {
        TextView view = body.get();
        if (view == null) return;
        clearAction(view);
        if (!decorating) return;
        view.removeCallbacks(afterMeasure);
        awaitingMeasure = false;
        if (appliedLimit > 0) {
            try {
                if (expandedLimit.getInt(view) == appliedLimit) expandedLimit.setInt(view, originalLimit);
            } catch (IllegalAccessException | RuntimeException | LinkageError ignored) { }
            appliedLimit = 0;
        }
        try {
            if (!ownsText) return;
            boolean auto = Boolean.TRUE.equals(Reflect.call(view, "getAutoExpand"));
            boolean restore = temporaryExpand && auto;
            boolean initialize = restore ? savedInitialize : initializeFold.getBoolean(view);
            boolean folded = restore || (foldedState != null && foldedState.getBoolean(view));
            if (current()) {
                finishNativeUpdate();
                refreshFoldControl(view);
            }
            write(view, original, initialize, !restore && auto, folded);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Never disrupt the native bind if the host changes its view implementation.
        } finally {
            decorating = temporaryExpand = false;
            decoratedOrigin = checkedText = null;
            savedModelFold = null;
        }
    }
}
