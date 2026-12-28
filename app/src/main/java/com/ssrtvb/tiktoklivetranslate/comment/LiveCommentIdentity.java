package com.ssrtvb.tiktoklivetranslate.comment;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Matches LIVE comments to the current account by positive numeric user IDs only. */
final class LiveCommentIdentity {
    private static final String USER_SERVICE = "com.bytedance.android.livesdk.userservice.UserService";
    private static final Access MISSING = new Access(null, null);
    private static final Map<Class<?>, Sender> SENDERS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Access> USER_IDS = new ConcurrentHashMap<>();
    private static final Map<ClassLoader, CurrentAccount> ACCOUNTS = new ConcurrentHashMap<>();

    private LiveCommentIdentity() { }

    static boolean isOwn(Object message) {
        if (message == null) return false;
        try {
            long sender = senderId(message);
            ClassLoader loader = message.getClass().getClassLoader();
            if (sender <= 0 || loader == null) return false;
            CurrentAccount account = ACCOUNTS.get(loader);
            if (account == null) {
                account = CurrentAccount.find(loader);
                if (account == null) return false;
                ACCOUNTS.put(loader, account);
            }
            // Cache methods, never account instances or IDs: login/account changes apply immediately.
            return sender == positiveId(account.id());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    /** Pure comparison seam for tests and adapters with an independently resolved current ID. */
    static boolean isOwn(Object message, String currentUserId) {
        long current = positiveId(currentUserId);
        if (message == null || current <= 0) return false;
        try {
            return senderId(message) == current;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private static long senderId(Object message) throws ReflectiveOperationException {
        Sender sender = SENDERS.computeIfAbsent(message.getClass(), Sender::find);
        Object value = sender.access.read(message);
        if (!sender.direct && value != null) {
            value = USER_IDS.computeIfAbsent(value.getClass(), type -> {
                Access id = method(type, "getId", false);
                return id == MISSING ? method(type, "getIdStr", false) : id;
            }).read(value);
        }
        return positiveId(value);
    }

    private static long positiveId(Object value) {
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

    private static Access method(Class<?> type, String name, boolean isStatic) {
        try {
            Method found = type.getMethod(name);
            if (Modifier.isStatic(found.getModifiers()) != isStatic) return MISSING;
            found.setAccessible(true);
            return new Access(null, found);
        } catch (NoSuchMethodException ignored) { }
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method found = current.getDeclaredMethod(name);
                if (Modifier.isStatic(found.getModifiers()) != isStatic) return MISSING;
                found.setAccessible(true);
                return new Access(null, found);
            } catch (NoSuchMethodException ignored) { }
        }
        return MISSING;
    }

    private static final class Sender {
        final Access access;
        final boolean direct;

        Sender(Access access, boolean direct) {
            this.access = access;
            this.direct = direct;
        }

        static Sender find(Class<?> type) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                try {
                    Field field = current.getDeclaredField("userInfo");
                    if (!Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        return new Sender(new Access(field, null), false);
                    }
                } catch (NoSuchFieldException ignored) { }
            }
            Access user = method(type, "getUser", false);
            return user == MISSING ? new Sender(method(type, "getUserId", false), true) : new Sender(user, false);
        }
    }

    private static final class Access {
        final Field field;
        final Method method;

        Access(Field field, Method method) {
            this.field = field;
            this.method = method;
        }

        Object read(Object owner) throws ReflectiveOperationException {
            return field != null ? field.get(owner) : method != null ? method.invoke(owner) : null;
        }
    }

    private static final class CurrentAccount {
        final Access instance, user, id;

        CurrentAccount(Access instance, Access user, Access id) {
            this.instance = instance;
            this.user = user;
            this.id = id;
        }

        static CurrentAccount find(ClassLoader loader) throws ClassNotFoundException {
            // TikTok 48.3.3: UserService.getInstance().user() exposes getCurrentUserId().
            Class<?> service = Class.forName(USER_SERVICE, false, loader);
            Access instance = method(service, "getInstance", true);
            Access user = method(service, "user", false);
            if (instance == MISSING || user == MISSING) return null;
            Access id = method(user.method.getReturnType(), "getCurrentUserId", false);
            return id == MISSING ? null : new CurrentAccount(instance, user, id);
        }

        Object id() throws ReflectiveOperationException {
            Object service = instance.read(null);
            if (service == null) return null;
            Object current = user.read(service);
            return current == null ? null : id.read(current);
        }
    }
}
