package com.ssrtvb.tiktoklivetranslate.comment;

import android.os.Handler;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.compat.HostFields;
import com.ssrtvb.tiktoklivetranslate.util.Reflect;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** The exact native row and fields observed at bind time, revalidated before every update. */
public final class LivePinnedComment {
    private final WeakReference<Object> holder;
    private final WeakReference<Object> wrapper;
    private final WeakReference<Object> model;
    private final WeakReference<Object> message;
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

    private final Method bodyGetter;
    private final Field wrapperField, modelField, chatField, messageField;

    public static Method bodyGetter(Class<?> type) {
        Method known = Reflect.method(type, "v6");
        if (known != null && TextView.class.isAssignableFrom(known.getReturnType())) return known;
        Method candidate = null;
        for (Class<?> owner = type; owner != null && owner != Object.class; owner = owner.getSuperclass()) {
            for (Method method : Reflect.methods(owner)) {
                Class<?> body = method.getReturnType();
                if (method.getParameterCount() != 0 || java.lang.reflect.Modifier.isStatic(method.getModifiers())
                        || !TextView.class.isAssignableFrom(body) || Reflect.method(body, "getOriginText") == null
                        || Reflect.method(body, "getSuffix") == null || Reflect.method(body, "getAutoExpand") == null) continue;
                if (candidate != null) return null;
                candidate = method;
            }
        }
        return candidate;
    }

    public static LivePinnedComment from(Object holder, Object wrapper, Class<?>... chatTypes) {
        return holder == null ? null : bind(holder, wrapper, bodyGetter(holder.getClass()), chatTypes);
    }

    public static LivePinnedComment bind(Object holder, Object wrapper, Method getter, Class<?>[] chatTypes) {
        if (holder == null || wrapper == null || getter == null) return null;
        Object model = Reflect.call(wrapper, "LIZ");
        if (model == null) return null;
        Field messageField = Reflect.field(model.getClass(), "LJIL");
        if (messageField == null && chatTypes != null) {
            messageField = HostFields.typed(model.getClass(), "LJIL", type -> {
                if (type == Object.class) return false;
                for (Class<?> chat : chatTypes) if (chat != null && type.isAssignableFrom(chat)) return true;
                return false;
            });
        }
        Object message = HostFields.read(messageField, model);
        if (!supportsMessage(message, chatTypes)) return null;
        Object view = Reflect.call(holder, getter.getName());
        if (!(view instanceof TextView) || view instanceof EditText
                || !(Reflect.call(view, "getOriginText") instanceof CharSequence)
                || !(Reflect.call(view, "getSuffix") instanceof CharSequence)
                || !(Reflect.call(view, "getAutoExpand") instanceof Boolean)) return null;
        try {
            LivePinnedComment result = new LivePinnedComment(holder, wrapper, model, message, (TextView) view,
                    getter, messageField);
            return result.current() ? result : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            FeatureStatus.PIN.problem(FeatureStatus.Evidence.NO_FIELDS);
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

    private LivePinnedComment(Object holder, Object wrapper, Object model, Object message, TextView body,
            Method bodyMethod, Field messageField) throws ReflectiveOperationException {
        bodyGetter = bodyMethod;
        this.messageField = messageField;
        wrapperField = HostFields.binding(holder, "LLJJJIL", wrapper);
        modelField = HostFields.binding(holder, "LLJLIL", model);
        chatField = HostFields.binding(holder, "LLJLILLLLZIIL", message);
        this.holder = new WeakReference<>(holder);
        this.wrapper = new WeakReference<>(wrapper);
        this.model = new WeakReference<>(model);
        this.message = new WeakReference<>(message);
        this.body = new WeakReference<>(body);
        setOrigin = body.getClass().getMethod("setOriginText", CharSequence.class);
        setAutoExpand = body.getClass().getMethod("setAutoExpand", boolean.class);
        setSuffix = body.getClass().getMethod("setSuffix", CharSequence.class);
        initializeFold = body.getClass().getField("LLLLIIL");
        foldedState = body.getClass().getField("LLLLLLLZIL");
        expandedLimit = body.getClass().getField("LLLLLL");
        modelFolded = Reflect.field(wrapper.getClass(), "LIZJ");
        setOrigin.setAccessible(true);
        setAutoExpand.setAccessible(true);
        setSuffix.setAccessible(true);
        initializeFold.setAccessible(true);
        foldedState.setAccessible(true);
        expandedLimit.setAccessible(true);
        Method getter = Reflect.method(body.getClass(), "getMeasureListener");
        setMeasureListener = getter == null ? null : setter(body, "setMeasureListener", getter.getReturnType());
        measureListener = Reflect.call(body, "getMeasureListener");
    }

    private static Method setter(TextView body, String name, Class<?> argument) {
        try {
            Method method = body.getClass().getMethod(name, argument);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public TextView view() { return body.get(); }
    public Object message() { return message.get(); }
    public boolean belongsTo(Object owner) { return holder.get() == owner; }

    public boolean current() {
        Object owner = holder.get();
        Object item = wrapper.get();
        Object pinModel = model.get();
        Object chat = message.get();
        TextView view = body.get();
        return owner != null && item != null && pinModel != null && chat != null && view != null
                && Reflect.call(owner, bodyGetter.getName()) == view
                && HostFields.read(wrapperField, owner) == item
                && Reflect.call(item, "LIZ") == pinModel
                && HostFields.read(modelField, owner) == pinModel
                && HostFields.read(messageField, pinModel) == chat
                && !Reflect.getBoolean(item, "LJFF")
                && HostFields.read(chatField, owner) == chat
                && !Reflect.getBoolean(item, "LJIIL");
    }

    CharSequence origin() {
        Object value = Reflect.call(body.get(), "getOriginText");
        return value instanceof CharSequence ? (CharSequence) value : null;
    }

    boolean matches(CharSequence rendered, String original) {
        if (rendered == null || original == null) return false;
        String value = rendered.toString();
        if (value.equals(original) || original.indexOf('\ufffc') >= 0
                && value.equals(original.replace('\ufffc', ' '))) return true;
        // 1ANo binds either the current styled body or its native translation.
        // The preview can already belong to a different message on a recycled row.
        Object presentation = model.get();
        if (value.isEmpty() || !current()) return false;
        boolean alternate = !Boolean.TRUE.equals(Reflect.call(presentation, "LJIILL"))
                && Boolean.TRUE.equals(Reflect.call(presentation, "LJLLLLLL"));
        Object content = Reflect.call(presentation, alternate ? "LJLLJ" : "getContent");
        return content instanceof CharSequence && TextUtils.equals(rendered, (CharSequence) content);
    }

    // The host keeps its suffix in both the folded preview and the expanded text.
    // Put the idle action there so it never needs to open a card or stop its timer.
    boolean showAction(TextView view, TranslationIcon icon) {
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
            Reflect.call(view, "LJJLJ");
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
                Reflect.call(view, "LJJLJ");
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
            boolean folded = initialize ? !auto : foldedState.getBoolean(view);
            if (!decorating) {
                decorating = true;
                savedInitialize = initialize;
                temporaryExpand = folded;
                if (temporaryExpand && modelFolded != null) {
                    savedModelFold = modelFolded.getBoolean(wrapper.get());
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
            foldedState.setBoolean(view, folded);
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
        if (visible == checkedText) return;
        checkedText = visible;
        if (visible.length() >= displayed.length()
                && TextUtils.regionMatches(visible, 0, displayed, 0, displayed.length())) return;
        if (Reflect.getBoolean(view, "LLLLLLLZIL") || !Boolean.TRUE.equals(Reflect.call(view, "getCanFold"))) return;
        // 0GHn builds a shortened string even when expanded. TextView.maxLines
        // cannot reveal the characters it already discarded.
        try {
            int limit = expandedLimit.getInt(view);
            if (limit <= 0) return;
            // 0GHn retains the uncropped layout separately. Leave one line for its suffix.
            Object full = Reflect.get(view, "LLLLLLL");
            int needed = full instanceof Layout ? ((Layout) full).getLineCount() + 1 : limit + 3;
            if (needed <= limit || limit >= displayed.length()) return;
            if (limit != appliedLimit) originalLimit = limit;
            expandedLimit.setInt(view, needed);
            appliedLimit = needed;
            Reflect.call(view, "LJJLJ");
        } catch (IllegalAccessException | RuntimeException | LinkageError ignored) { }
    }

    private void finishNativeUpdate() {
        if (!decorating || !current() || origin() != decoratedOrigin) return;
        TextView view = body.get();
        if (view == null || Reflect.getBoolean(view, "LLLLLLLZIL")) return;
        cancelNativeFold();
        if (savedModelFold != null && Boolean.TRUE.equals(Reflect.call(view, "getAutoExpand"))) {
            try {
                modelFolded.setBoolean(wrapper.get(), savedModelFold);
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
        Object task = Reflect.call(owner, "B6");
        Object handler = Reflect.call(owner, "C6");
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
            boolean folded = restore || foldedState.getBoolean(view);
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
