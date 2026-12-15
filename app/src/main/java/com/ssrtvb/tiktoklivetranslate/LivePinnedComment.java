package com.ssrtvb.tiktoklivetranslate;

import android.text.SpannableStringBuilder;
import android.widget.EditText;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** One native pinned chat binding. The holder can be reused without first being hidden. */
final class LivePinnedComment {
    private final WeakReference<Object> holder, pin, message;
    private final WeakReference<TextView> body;
    private final Method setOrigin, setAutoExpand;
    private final Field initializeFold;

    static LivePinnedComment from(Object holder, Object pin, Class<?> chatType) {
        if (holder == null || pin == null || Reflect.get(holder, "LLJJJ") != pin) return null;
        Object message = Reflect.get(holder, "LLJLIL");
        Object view = Reflect.call(holder, "V5");
        if (!chatType.isInstance(message) || !(view instanceof TextView) || view instanceof EditText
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

    private LivePinnedComment(Object holder, Object pin, Object message, TextView body) throws ReflectiveOperationException {
        this.holder = new WeakReference<>(holder);
        this.pin = new WeakReference<>(pin);
        this.message = new WeakReference<>(message);
        this.body = new WeakReference<>(body);
        setOrigin = body.getClass().getMethod("setOriginText", CharSequence.class);
        setAutoExpand = body.getClass().getMethod("setAutoExpand", boolean.class);
        initializeFold = body.getClass().getField("LLLL");
        if (initializeFold.getType() != boolean.class) throw new NoSuchFieldException("LLLL is not a boolean");
        setOrigin.setAccessible(true);
        setAutoExpand.setAccessible(true);
        initializeFold.setAccessible(true);
        initializeFold.getBoolean(body);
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

    // The card rebuilds its visible (sometimes truncated) text from the full origin and
    // native suffix on measurement. Never put the suffix into the stored origin itself.
    boolean render(CharSequence value) {
        TextView view = body.get();
        if (view == null) return false;
        Object suffix = Reflect.call(view, "getSuffix");
        Object expand = Reflect.call(view, "getAutoExpand");
        if (!(suffix instanceof CharSequence) || !(expand instanceof Boolean)) return false;
        try {
            boolean initialize = initializeFold.getBoolean(view);
            try {
                setOrigin.invoke(view, value);
            } finally {
                // 47.7.3 resets this flag when its origin changes. Keep a user's manual
                // fold choice when native measurement rebuilds the translated card.
                initializeFold.setBoolean(view, initialize);
                setAutoExpand.invoke(view, expand);
            }
            view.setText(new SpannableStringBuilder(value).append((CharSequence) suffix), TextView.BufferType.SPANNABLE);
            return Reflect.call(view, "getOriginText") == value;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // A native layout change must not crash the room.
            return false;
        }
    }
}
