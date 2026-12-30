package com.ssrtvb.tiktoklivetranslate.comment;

import com.ssrtvb.tiktoklivetranslate.compat.NativeCommentIdentity;
import com.ssrtvb.tiktoklivetranslate.util.Reflect;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Account lookups must use the split that supplied this comment. */
final class LiveCommentIdentity {
    private static final String USER_SERVICE = "com.bytedance.android.livesdk.userservice.UserService";
    private static final Map<ClassLoader, CurrentAccount> ACCOUNTS = new ConcurrentHashMap<>();

    private LiveCommentIdentity() { }

    static boolean isOwn(Object message) {
        return isOwn(message, currentUserId(message));
    }

    static boolean isOwn(Object message, String currentUserId) {
        return isOwn(message, NativeCommentIdentity.positiveId(currentUserId));
    }

    static boolean isOwn(Object message, long currentUserId) {
        return currentUserId > 0 && NativeCommentIdentity.senderId(message) == currentUserId;
    }

    static long currentUserId(Object message) {
        if (message == null) return -1;
        try {
            ClassLoader loader = message.getClass().getClassLoader();
            if (loader == null) return -1;
            CurrentAccount account = ACCOUNTS.get(loader);
            if (account == null) {
                account = CurrentAccount.find(loader);
                if (account == null) return -1;
                ACCOUNTS.put(loader, account);
            }
            // Cache methods, never account instances or IDs: login/account changes apply immediately.
            return NativeCommentIdentity.positiveId(account.id());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return -1;
        }
    }

    private static Method method(Class<?> type, String name, boolean isStatic) {
        Method method;
        try {
            // getMethod also resolves methods inherited from the user service's interfaces.
            method = type.getMethod(name);
            method.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
            method = Reflect.method(type, name);
        }
        return method != null && Modifier.isStatic(method.getModifiers()) == isStatic ? method : null;
    }

    private static final class CurrentAccount {
        final Method instance, user, id;

        CurrentAccount(Method instance, Method user, Method id) {
            this.instance = instance;
            this.user = user;
            this.id = id;
        }

        static CurrentAccount find(ClassLoader loader) throws ClassNotFoundException {
            // TikTok 48.3.3: UserService.getInstance().user() exposes getCurrentUserId().
            Class<?> service = Class.forName(USER_SERVICE, false, loader);
            Method instance = method(service, "getInstance", true);
            Method user = method(service, "user", false);
            if (instance == null || user == null) return null;
            Method id = method(user.getReturnType(), "getCurrentUserId", false);
            return id == null ? null : new CurrentAccount(instance, user, id);
        }

        Object id() throws ReflectiveOperationException {
            Object service = instance.invoke(null);
            if (service == null) return null;
            Object current = user.invoke(service);
            return current == null ? null : id.invoke(current);
        }
    }
}
