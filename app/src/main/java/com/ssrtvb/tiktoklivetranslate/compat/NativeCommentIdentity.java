package com.ssrtvb.tiktoklivetranslate.compat;

import com.ssrtvb.tiktoklivetranslate.util.Reflect;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Explicit LIVE model properties. Reflect caches accessors, never per-room or per-user values. */
public final class NativeCommentIdentity {
    private static final Object MISSING = new Object();

    private NativeCommentIdentity() { }

    public static long senderId(Object message) {
        if (message == null) return -1;
        try {
            // ChatMessage (including a pin's original message), then LiveIntroMessage.
            Object sender = property(message, "userInfo", "getUserInfo");
            if (sender == MISSING) sender = property(message, "user", "getUser");
            if (sender != MISSING) return userId(sender);
            // Older message models exposed only a direct user getter. A message id is never a user id.
            Method direct = Reflect.method(message.getClass(), "getUserId");
            return direct == null || Modifier.isStatic(direct.getModifiers()) ? -1 : positiveId(direct.invoke(message));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return -1;
        }
    }

    public static long roomOwnerId(Object room, long expectedRoomId) {
        if (room == null || expectedRoomId <= 0) return -1;
        try {
            if (positiveId(property(room, "id", "getId")) != expectedRoomId) return -1;
            long direct = positiveId(property(room, "ownerUserId", "getOwnerUserId"));
            long nested = userId(property(room, "owner", "getOwner"));
            return consistentId(direct, nested);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return -1;
        }
    }

    public static boolean addressedTo(Object message, long accountId) {
        if (message == null || accountId <= 0) return false;
        try {
            if (userId(property(message, "atUser", "getAtUser")) == accountId) return true;
            Object ids = property(message, "mentionUserList", "getMentionUserList");
            if (ids instanceof List<?>) {
                for (Object id : (List<?>) ids) if (positiveId(id) == accountId) return true;
            }
            Object users = property(message, "mentionUsers", "getMentionUsers");
            if (users instanceof List<?>) {
                for (Object user : (List<?>) users) if (userId(user) == accountId) return true;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
        return false;
    }

    private static long userId(Object user) throws ReflectiveOperationException {
        if (user == null || user == MISSING) return -1;
        long numeric = positiveId(property(user, "id", "getId"));
        long text = positiveId(property(user, "idStr", "getIdStr"));
        return consistentId(numeric, text);
    }

    private static long consistentId(long first, long second) {
        if (first > 0 && second > 0 && first != second) return -1;
        return first > 0 ? first : second;
    }

    /** Only absent properties may fall through to a legacy author accessor. */
    private static Object property(Object owner, String fieldName, String getterName) throws ReflectiveOperationException {
        Class<?> type = owner.getClass();
        Method getter = Reflect.method(type, getterName);
        if (getter != null) return Modifier.isStatic(getter.getModifiers()) ? null : getter.invoke(owner);
        Field field = Reflect.field(type, fieldName);
        if (field == null) return MISSING;
        return Modifier.isStatic(field.getModifiers()) ? null : field.get(owner);
    }

    public static long positiveId(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            long id = ((Number) value).longValue();
            return id > 0 ? id : -1;
        }
        if (!(value instanceof String)) return -1;
        String text = (String) value;
        if (text.isEmpty() || text.length() > 19) return -1;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character < '0' || character > '9') return -1;
        }
        try {
            long id = Long.parseLong(text);
            return id > 0 ? id : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
