package com.ssrtvb.tiktoklivetranslate;

import android.text.SpannableStringBuilder;
import android.widget.EditText;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/** One native pinned chat binding. The holder can be reused without first being hidden. */
final class LivePinnedComment {
    private final WeakReference<Object> holder, pin, message;
    private final WeakReference<TextView> body;
    private final Method setOrigin, setAutoExpand;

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

    private LivePinnedComment(Object holder, Object pin, Object message, TextView body) throws NoSuchMethodException {
        this.holder = new WeakReference<>(holder);
        this.pin = new WeakReference<>(pin);
        this.message = new WeakReference<>(message);
        this.body = new WeakReference<>(body);
        setOrigin = body.getClass().getMethod("setOriginText", CharSequence.class);
        setAutoExpand = body.getClass().getMethod("setAutoExpand", boolean.class);
        setOrigin.setAccessible(true);
        setAutoExpand.setAccessible(true);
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
    void render(TextView view, CharSequence value) {
        Object suffix = Reflect.call(view, "getSuffix");
        Object expand = Reflect.call(view, "getAutoExpand");
        if (!(suffix instanceof CharSequence) || !(expand instanceof Boolean)) return;
        try {
            setOrigin.invoke(view, value);
            setAutoExpand.invoke(view, expand);
            view.setText(new SpannableStringBuilder(value).append((CharSequence) suffix), TextView.BufferType.SPANNABLE);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // A native layout change must not crash the room.
        }
    }
}
