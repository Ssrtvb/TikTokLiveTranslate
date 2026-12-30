package com.ssrtvb.tiktoklivetranslate.core;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.caption.LiveAudioCaptions;
import com.ssrtvb.tiktoklivetranslate.comment.LivePinnedComment;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslationPolicy;
import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslationScanGate;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationAction;
import com.ssrtvb.tiktoklivetranslate.compat.Discovery;
import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.compat.HostFields;
import com.ssrtvb.tiktoklivetranslate.compat.NativeCommentIdentity;
import com.ssrtvb.tiktoklivetranslate.composer.LiveComposer;
import com.ssrtvb.tiktoklivetranslate.composer.NativeDraftCallbacks;
import com.ssrtvb.tiktoklivetranslate.composer.NativeDraftLifecycle;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.ui.Views;
import com.ssrtvb.tiktoklivetranslate.util.Reflect;
import com.ssrtvb.tiktoklivetranslate.util.RuntimeLog;
import com.ssrtvb.tiktoklivetranslate.util.Safe;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Narrow adapters for LIVE chat binders; no global TextView/EditText methods are hooked. */
public final class LiveTranslationHooks {
    private static final String ROOM = "com.ss.android.ugc.aweme.live.LivePlayActivity";
    private static final String ROOM_FRAGMENT = "com.bytedance.android.livesdk.chatroom.ui.LivePlayFragment";
    private static final String COMPOSER = "com.bytedance.android.livesdk.chatroom.ui.LiveEmojiInputDialogFragment";
    private static final String SENT_EVENT = "com.bytedance.android.livesdk.increase.IncreaseSDKTriggerEvent";
    private static final String INTRO = "com.bytedance.android.livesdk.model.message.LiveIntroMessage";
    private static final String PIN_WIDGET = "com.bytedance.android.live.pin.widget.BaseCommentPinnedWidget";
    private static final String[] MESSAGES = {
            "com.bytedance.android.livesdk.model.message.ChatMessage",
            "com.bytedance.android.livesdk.chatroom.model.ChatMessage"
    };
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<Method> INSTALLED = new HashSet<>();
    private static final Set<String> PINNED_DIAGNOSTICS = new HashSet<>();
    private static final ThreadLocal<Boolean> DISCOVERING = new ThreadLocal<>();
    private static final Set<ClassLoader> INDEXED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<ClassLoader> LOADERS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<TextView, Bound> VISIBLE = new WeakHashMap<>();
    private static final Map<Object, ChatBinding> CHAT_BINDINGS = new WeakHashMap<>();
    private static final Map<Object, LiveComposer> DRAFT_HOOKS = new WeakHashMap<>();
    private static final NativeDraftLifecycle<LiveComposer> NATIVE_DRAFTS = new NativeDraftLifecycle<>();
    private static WeakReference<Activity> active = new WeakReference<>(null);
    private static boolean installed;
    private static boolean roomResumed;
    private static WeakReference<Object> roomFragment = new WeakReference<>(null);

    private LiveTranslationHooks() { }

    public static void install(Application app, ClassLoader loader) {
        if (installed) return;
        installed = true;
        discover(loader);
        // LIVE code can arrive in a separate class loader after startup. Defer scanning until
        // outside the loader lock; only these named classes trigger a discovery attempt.
        Safe.run("LIVE class loading", () -> Hooks.findAndHook(ClassLoader.class, "loadClass", String.class, boolean.class, new Hooks.Hook() {
            @Override protected void after(Hooks.Call call) {
                if (Boolean.TRUE.equals(DISCOVERING.get())
                        || !(call.getResult() instanceof Class) || call.args.length == 0) return;
                String name = (String) call.args[0];
                if (!ROOM.equals(name) && !ROOM_FRAGMENT.equals(name) && !COMPOSER.equals(name)
                        && !MESSAGES[0].equals(name) && !MESSAGES[1].equals(name)
                        && !INTRO.equals(name) && !PIN_WIDGET.equals(name)) return;
                ClassLoader liveLoader = ((Class<?>) call.getResult()).getClassLoader();
                if (liveLoader != null) MAIN.post(() -> discover(liveLoader));
            }
        })).run();
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                if (!ROOM.equals(activity.getClass().getName())) return;
                if (active.get() != activity) releaseRoomOwner();
                active = new WeakReference<>(activity);
                roomResumed = true;
                pruneVisible(false);
                Object current = activity;
                for (int i = 0; i < 3 && current != null; i++) {
                    current = Reflect.call(current, "getCurrentFragment");
                    if (current != null && ROOM_FRAGMENT.equals(current.getClass().getName())) {
                        roomVisible(current);
                        break;
                    }
                }
                observeRoot(activity.getWindow().getDecorView());
                discover(activity.getClassLoader());
                refreshVisible();
            }
            @Override public void onActivityPaused(Activity activity) {
                if (active.get() == activity) {
                    roomResumed = false;
                    LiveAudioCaptions.roomStopped();
                    LiveTranslation.stopRuntime();
                }
            }
            @Override public void onActivityDestroyed(Activity activity) {
                if (active.get() == activity) {
                    LiveAudioCaptions.roomStopped();
                    roomFragment.clear();
                    LiveTranslation.onRoomActivityDestroyed(activity.isFinishing(), activity.isChangingConfigurations());
                    roomResumed = false;
                    active.clear();
                    VISIBLE.clear();
                    CHAT_BINDINGS.clear();
                }
            }
            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        });
        // Dialog windows are separate roots from the LIVE activity. This lifecycle callback is
        // filtered to a confirmed LIVE owner and comment-specific input ids/classes below.
        Safe.run("LIVE dialog", () -> Hooks.findAndHook(Dialog.class, "show", new Hooks.Hook() {
            @Override protected void after(Hooks.Call call) {
                Dialog dialog = (Dialog) call.thisObject;
                Activity owner = Views.activity(dialog.getContext());
                if (owner != null && ROOM.equals(owner.getClass().getName()) && dialog.getWindow() != null) {
                    observeRoot(dialog.getWindow().getDecorView());
                }
            }
        })).run();
    }

    private static synchronized void discover(ClassLoader loader) {
        if (loader == null) return;
        DISCOVERING.set(Boolean.TRUE);
        try {
            if (INDEXED.add(loader)) {
                try {
                    if (Discovery.include(loader)) LOADERS.clear();
                } catch (RuntimeException | LinkageError error) {
                    INDEXED.remove(loader);
                    Safe.log("LIVE code index", error);
                }
            }
            // Pinned rows and mic presenters can load later than the main chat adapter.
            attempt(FeatureStatus.PIN, () -> {
                Class<?> widget = Hooks.findClass(PIN_WIDGET, loader);
                if (widget != null) installPinnedComments(loader, widget);
                return widget != null;
            });
            attempt(FeatureStatus.SPEAKER, () -> installMicActivity(loader));
            if (LOADERS.contains(loader)) return;
            boolean chat = attempt(FeatureStatus.CHAT, () -> installChat(loader));
            boolean composer = attempt(FeatureStatus.COMPOSER, () -> installComposer(loader));
            boolean room = attempt(FeatureStatus.STREAM, () -> installRoomLifecycle(loader));
            if (chat && composer && room) LOADERS.add(loader);
        } finally {
            DISCOVERING.remove();
            Safe.run("LIVE code index release", Discovery::release).run();
        }
    }

    private static boolean attempt(FeatureStatus feature, java.util.function.BooleanSupplier installer) {
        try {
            return installer.getAsBoolean();
        } catch (RuntimeException | LinkageError error) {
            feature.problem(FeatureStatus.Evidence.NO_HOOK);
            Safe.log("LIVE " + feature, error);
            return false;
        }
    }

    private static boolean installChat(ClassLoader loader) {
        boolean messageFound = false;
        int count = 0;
        for (String name : MESSAGES) {
            Class<?> message = Hooks.findClass(name, loader);
            if (message == null) continue;
            messageFound = true;
            Method content = Reflect.method(message, "getContent");
            if (content != null && content.getReturnType() != String.class) content = null;
            Field contentField = Reflect.field(message, "content");
            if (contentField != null && contentField.getType() != String.class) contentField = null;
            if (content == null && contentField == null) continue;

            // 48.3.3 ChatMessage exposes a public content field, while its public-screen model
            // owns getContent(). The stable log tag locates the real chat holder (X.13tI on
            // this build); a three-argument model/list binder distinguishes rendering from
            // profile clicks and analytics. Never change ChatMessage or hook all TextViews.
            for (String ownerName : Discovery.classesUsing("ChatViewHolder")) {
                Class<?> owner = Hooks.findClass(ownerName, loader);
                if (owner == null || !hasView(owner)) continue;
                for (Method method : Reflect.methods(owner)) {
                    Class<?>[] parameters = method.getParameterTypes();
                    if (parameters.length != 3 || !List.class.isAssignableFrom(parameters[2])
                            || !holdsMessage(parameters[1], message)) continue;
                    if (hookBinder(method, message)) count++;
                }
            }

            // Older builds expose the getter directly on ChatMessage.
            if (content != null) {
                Set<String> callers = new HashSet<>(Discovery.methodsCalling(content.getDeclaringClass().getName(), content.getName()));
                callers.addAll(Discovery.methodsCalling(name, content.getName()));
                for (String caller : callers) {
                    String[] parts = caller.split("#", 2);
                    if (parts.length != 2) continue;
                    Class<?> owner = Hooks.findClass(parts[0], loader);
                    if (owner == null || !hasView(owner)) continue;
                    for (Method method : Reflect.methods(owner)) {
                        if (method.getName().equals(parts[1]) && hookBinder(method, message)) count++;
                    }
                }
            }
        }
        if (count > 0) {
            FeatureStatus.CHAT.installed();
            RuntimeLog.log("LIVE translation: comment binder hooks=" + count);
        } else if (messageFound && roomResumed) {
            FeatureStatus.CHAT.problem(FeatureStatus.Evidence.NO_HOOK);
            RuntimeLog.log("LIVE translation: comment binder not found; incoming translation unavailable");
        } else {
            RuntimeLog.log("LIVE translation: waiting for LIVE component class loader");
        }
        return count > 0;
    }

    private static boolean installMicActivity(ClassLoader loader) {
        Class<?> presenter = Hooks.findClass(
                "com.bytedance.android.live.liveinteract.multiguestv3.main.guest.MultiGuestV3GuestPresenter", loader);
        if (presenter == null) return false;
        Method update = declared(presenter, "handleUserTalkStateUpdated", void.class, List.class, List.class, List.class);
        if (update != null && INSTALLED.contains(update)) return true;
        if (update != null && Hooks.tryHook(update, new Hooks.Hook() {
            @Override protected void after(Hooks.Call call) {
                if (!call.hasThrowable()) LiveAudioCaptions.micActivity(call.thisObject, call.args);
            }
        })) {
            INSTALLED.add(update);
            FeatureStatus.SPEAKER.installed();
            return true;
        }
        FeatureStatus.SPEAKER.problem(FeatureStatus.Evidence.NO_MIC);
        return false;
    }

    /** Read the visible room on the UI thread. A pager may already have loaded a neighbour. */
    public static long currentRoomOwnerId(long expectedRoomId) {
        if (!roomResumed || expectedRoomId <= 0 || LiveTranslation.currentRoomId() != expectedRoomId) return -1;
        Object fragment = roomFragment.get();
        Activity activity = active.get();
        if (fragment == null || activity == null || Reflect.call(fragment, "getActivity") != activity
                || NativeCommentIdentity.positiveId(Reflect.call(fragment, "getRoomId")) != expectedRoomId) return -1;
        Object room = HostFields.read(LiveAudioCaptions.roomField(fragment.getClass()), fragment);
        return NativeCommentIdentity.roomOwnerId(room, expectedRoomId);
    }

    private static boolean belongsToCurrentRoom(Object message) {
        long roomId = LiveTranslation.currentRoomId();
        if (roomId <= 0) return false;
        Object common = Reflect.get(message, "baseMessage");
        Object value = Reflect.get(common, "roomId");
        // Locally inserted comments may not carry a server room id yet.
        return !(value instanceof Number) || ((Number) value).longValue() <= 0
                || ((Number) value).longValue() == roomId;
    }

    private static boolean holdsMessage(Class<?> type, Class<?> message) {
        if (message.isAssignableFrom(type)) return true;
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : Reflect.fields(current)) {
                Class<?> fieldType = field.getType();
                if (!Modifier.isStatic(field.getModifiers()) && fieldType != Object.class
                        && fieldType.isAssignableFrom(message)) return true;
            }
        }
        return false;
    }

    private static boolean hookBinder(Method method, Class<?> message) {
        if (Modifier.isStatic(method.getModifiers()) || Modifier.isAbstract(method.getModifiers())
                || method.getReturnType() != void.class) return false;
        if (!INSTALLED.add(method)) return true;
        if (!Hooks.tryHook(method, new Hooks.Hook() {
            @Override protected void after(Hooks.Call call) {
                if (call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()) return;
                bindChatRow(call.thisObject, call.args, message);
            }
        })) {
            INSTALLED.remove(method);
            return false;
        }
        RuntimeLog.log("LIVE translation: bound " + method.getDeclaringClass().getName() + "#" + method.getName());
        return true;
    }

    private static boolean isIntro(Object model) {
        return model != null && INTRO.equals(model.getClass().getName());
    }

    public static String content(Object model) {
        Object value = Reflect.get(model, "content");
        if (!(value instanceof String)) value = Reflect.call(model, "getContent");
        return value instanceof String ? (String) value : null;
    }

    /** Called after every native chat bind, including rows that do not qualify for translation. */
    public static void bindChatRow(Object owner, Object[] args, Class<?> chatType) {
        if (owner == null || Looper.myLooper() != Looper.getMainLooper()) return;
        Object model = chatModel(args, owner, chatType);
        String original = content(model);
        TextView text = LiveTranslationPolicy.translatable(original) ? text(owner, original) : null;
        ChatBinding previous = CHAT_BINDINGS.get(owner);
        if (previous != null && previous.view.get() != text) unbindChatRow(owner);
        Bound bound = bindRow(text, model, original, null);
        if (bound == null) unbindChatRow(owner);
        else CHAT_BINDINGS.put(owner, new ChatBinding(text, bound));
    }

    private static void unbindChatRow(Object owner) {
        ChatBinding previous = CHAT_BINDINGS.remove(owner);
        if (previous == null) return;
        TextView text = previous.view.get();
        // A recycled holder may still remember a View now owned by a different holder.
        if (text != null && VISIBLE.get(text) == previous.bound) {
            VISIBLE.remove(text);
            LiveTranslation.unbindIncoming(text);
        }
    }

    private static Bound bindRow(TextView text, Object model, String original, LivePinnedComment pin) {
        if (text == null || !liveContext(text)) return null;
        // A pager can prebind the next room before roomVisible confirms its ID.
        Bound bound = new Bound(model, original, pin);
        VISIBLE.put(text, bound);
        if (inLiveRoom(text) && belongsToCurrentRoom(model)) {
            LiveTranslation.bindIncoming(text, model, original, LiveTranslation.currentRoomId(), pin);
        } else {
            LiveTranslation.unbindIncoming(text);
        }
        return bound;
    }

    /**
     * Finds the pinned comment holder from TikTok's stable widget anchor. The obfuscated holder
     * 48.3.3 routes pinned rows through the holder returned by P1. Its p6 wrapper updates the
     * current model and then invokes D6, so its after-hook observes the completed native bind.
     */
    private static void installPinnedComments(ClassLoader loader, Class<?> widget) {
        try {
            PinnedAdapter adapter = resolvePinnedAdapter(widget);
            if (adapter == null) {
                FeatureStatus.PIN.problem(FeatureStatus.Evidence.NO_FIELDS);
                pinnedDiagnostic(loader, "pin holder structure not found under " + widget.getName());
                return;
            }
            Method bind = adapter.bind;
            Method hide = adapter.hide;
            installPinnedTouch(adapter.body.getReturnType(), loader);
            if (INSTALLED.add(bind) && !Hooks.tryHook(bind, new Hooks.Hook() {
                @Override protected void after(Hooks.Call call) {
                    if (call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()) return;
                    LivePinnedComment pin = LivePinnedComment.bind(call.thisObject, call.args[0], adapter.body, pinnedChatTypes(loader));
                    if (pin == null) {
                        unbindPin(call.thisObject);
                        return;
                    }
                    Object message = pin.message();
                    String original = content(message);
                    if (!LiveTranslationPolicy.translatable(original)
                            || bindRow(pin.view(), message, original, pin) == null) {
                        unbindPin(call.thisObject);
                    }
                }
            })) {
                INSTALLED.remove(bind);
                FeatureStatus.PIN.problem(FeatureStatus.Evidence.NO_HOOK);
                pinnedDiagnostic(loader, "could not hook pinned binder " + bind.getDeclaringClass().getName()
                        + "#" + bind.getName());
            }
            if (INSTALLED.add(hide) && !Hooks.tryHook(hide, new Hooks.Hook() {
                @Override protected void after(Hooks.Call call) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        unbindPin(call.thisObject);
                    }
                }
            })) {
                INSTALLED.remove(hide);
                FeatureStatus.PIN.problem(FeatureStatus.Evidence.NO_HOOK);
                pinnedDiagnostic(loader, "could not hook pinned cleanup " + hide.getDeclaringClass().getName()
                        + "#" + hide.getName());
            }
            if (INSTALLED.contains(bind) && INSTALLED.contains(hide)) {
                FeatureStatus.PIN.installed();
                pinnedDiagnostic(loader, "bound " + bind.getDeclaringClass().getName() + "#" + bind.getName());
            }
        } catch (LinkageError | SecurityException incompatible) {
            FeatureStatus.PIN.problem(FeatureStatus.Evidence.NO_HOOK);
            pinnedDiagnostic(loader, "pinned adapter lookup failed: " + incompatible.getClass().getSimpleName()
                    + (incompatible.getMessage() == null ? "" : " (" + incompatible.getMessage() + ")"));
        }
    }

    private static void installPinnedTouch(Class<?> body, ClassLoader loader) {
        try {
            Method touch = body.getMethod("onTouchEvent", MotionEvent.class);
            Class<?> owner = touch.getDeclaringClass();
            // Only hook a host override. Never install a framework-wide TextView hook.
            if (owner.getClassLoader() == View.class.getClassLoader() || !INSTALLED.add(touch)) return;
            if (!Hooks.tryHook(touch, new Hooks.Hook() {
                @Override protected void before(Hooks.Call call) {
                    if (!body.isInstance(call.thisObject)) return;
                    MotionEvent event = (MotionEvent) call.args[0];
                    if (TranslationAction.pinnedTouch((TextView) call.thisObject, event)) {
                        call.setResult(true);
                    }
                }
            })) {
                INSTALLED.remove(touch);
                pinnedDiagnostic(loader, "could not hook pinned touch");
            } else {
                pinnedDiagnostic(loader, "pinned touch on " + owner.getName());
            }
        } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
            pinnedDiagnostic(loader, "using native text movement for pinned touch");
        }
    }

    private static PinnedAdapter resolvePinnedAdapter(Class<?> widget) {
        Method known = Reflect.method(widget, "P1");
        PinnedAdapter preferred = known == null ? null : pinnedAdapter(known.getReturnType());
        if (preferred != null) return preferred;
        PinnedAdapter result = null;
        for (Method method : Reflect.methods(widget)) {
            Class<?> type = method.getReturnType();
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers())
                    || type.isPrimitive() || type.getClassLoader() == null || Reflect.method(type, "onHide") == null) continue;
            PinnedAdapter candidate = pinnedAdapter(type);
            if (candidate == null) continue;
            if (result != null && !result.bind.equals(candidate.bind)) return null;
            result = candidate;
        }
        return result;
    }

    private static PinnedAdapter pinnedAdapter(Class<?> holder) {
        Method hide = Reflect.method(holder, "onHide");
        if (hide == null || hide.getReturnType() != void.class || Modifier.isStatic(hide.getModifiers())) return null;
        Method body = LivePinnedComment.bodyGetter(holder);
        if (body == null) return null;
        Method candidate = null;
        boolean ambiguous = false;
        for (Class<?> type = holder; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Method method : Reflect.methods(type)) {
                if (Modifier.isStatic(method.getModifiers()) || method.isBridge()
                        || Modifier.isAbstract(method.getModifiers()) || method.getReturnType() != void.class) continue;
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length != 2 || parameters[0].isPrimitive()
                        || !List.class.isAssignableFrom(parameters[1])) continue;
                if ("p6".equals(method.getName())) return new PinnedAdapter(body, method, hide);
                if (candidate != null) ambiguous = true;
                candidate = method;
            }
        }
        return candidate == null || ambiguous ? null : new PinnedAdapter(body, candidate, hide);
    }

    private static final class PinnedAdapter {
        final Method body, bind, hide;

        PinnedAdapter(Method body, Method bind, Method hide) {
            this.body = body;
            this.bind = bind;
            this.hide = hide;
        }
    }

    /** Resolve supported models for the hook's loader at bind time, not when its hook is first installed. */
    private static Class<?>[] pinnedChatTypes(ClassLoader loader) {
        ArrayList<Class<?>> types = new ArrayList<>();
        for (String name : MESSAGES) {
            Class<?> type = Hooks.findClass(name, loader);
            if (type != null && !types.contains(type)) types.add(type);
        }
        return types.toArray(new Class<?>[0]);
    }

    private static synchronized void pinnedDiagnostic(ClassLoader loader, String message) {
        String key = System.identityHashCode(loader) + ":" + message;
        if (PINNED_DIAGNOSTICS.add(key)) RuntimeLog.log("LIVE pinned comment: " + message);
    }

    private static void unbindPin(Object holder) {
        // onHide may already have replaced or cleared v6(). Clean the saved binding.
        for (Map.Entry<TextView, Bound> entry : new ArrayList<>(VISIBLE.entrySet())) {
            Bound bound = entry.getValue();
            if (bound.pin != null && bound.pin.belongsTo(holder)) {
                VISIBLE.remove(entry.getKey());
                LiveTranslation.unbindIncoming(entry.getKey());
            }
        }
    }

    private static boolean installComposer(ClassLoader loader) {
        Class<?> fragment = Hooks.findClass(COMPOSER, loader);
        if (fragment == null) return false;
        boolean lifecycle = attempt(FeatureStatus.DRAFT, () -> installDraftLifecycle(fragment));
        boolean sendReady = attempt(FeatureStatus.DRAFT, () -> installNativeSend(fragment, loader));
        if (!lifecycle) FeatureStatus.DRAFT.problem(FeatureStatus.Evidence.NO_HOOK);
        else if (!sendReady) FeatureStatus.DRAFT.problem(FeatureStatus.Evidence.NO_SEND);
        else FeatureStatus.DRAFT.installed();
        boolean ready = false;
        for (Method method : Reflect.methods(fragment)) {
            if (!method.getName().equals("onCreateView") || !View.class.isAssignableFrom(method.getReturnType())) continue;
            if (!INSTALLED.add(method)) { ready = true; continue; }
            if (!Hooks.tryHook(method, new Hooks.Hook() {
                @Override protected void after(Hooks.Call call) {
                    if (call.hasThrowable() || !(call.getResult() instanceof View)) return;
                    View root = (View) call.getResult();
                    if (!liveContext(root)) return;
                    // Resource names and the LiveEditText subclass are obfuscated in 48.3.3.
                    // The confirmed LIVE comment fragment is the narrow input boundary.
                    observeRoot(root, true);
                }
            })) INSTALLED.remove(method);
            else {
                ready = true;
                RuntimeLog.log("LIVE translation: composer hook=" + COMPOSER);
            }
        }
        if (ready) FeatureStatus.COMPOSER.installed();
        else FeatureStatus.COMPOSER.problem(FeatureStatus.Evidence.NO_HOOK);
        return ready && sendReady && lifecycle;
    }

    /** 48.3.3 restores in onViewCreated and may clear the editor before onDismiss in onDestroyView. */
    private static boolean installDraftLifecycle(Class<?> fragment) {
        if (HostFields.typed(fragment, "LLLILZLLLI", EditText.class::isAssignableFrom) == null) return false;
        boolean restoreReady = false, closeReady = false;
        for (Method method : Reflect.methods(fragment)) {
            boolean restoring = NativeDraftCallbacks.restores(method);
            boolean closing = NativeDraftCallbacks.closes(method);
            if (!restoring && !closing) continue;
            if (INSTALLED.add(method) && !Hooks.tryHook(method, new Hooks.Hook() {
                @Override protected void before(Hooks.Call call) {
                    if (Looper.myLooper() != Looper.getMainLooper()) return;
                    LiveComposer composer = nativeComposer(call.thisObject);
                    if (composer == null) return;
                    synchronized (DRAFT_HOOKS) { DRAFT_HOOKS.put(call.thisObject, composer); }
                    if (restoring) composer.beginHostDraft(); else composer.beginHostClose();
                }
                @Override protected void after(Hooks.Call call) {
                    if (Looper.myLooper() != Looper.getMainLooper()) return;
                    LiveComposer composer;
                    synchronized (DRAFT_HOOKS) { composer = DRAFT_HOOKS.remove(call.thisObject); }
                    if (composer == null) composer = nativeComposer(call.thisObject);
                    if (composer == null) return;
                    if (restoring) composer.restoreHostDraft(); else composer.finishHostClose();
                }
            })) INSTALLED.remove(method);
            if (INSTALLED.contains(method)) {
                restoreReady |= restoring;
                closeReady |= closing;
            }
        }
        return restoreReady && closeReady;
    }

    private static LiveComposer nativeComposer(Object fragment) {
        Field editor = HostFields.typed(fragment.getClass(), "LLLILZLLLI", EditText.class::isAssignableFrom);
        Object input = HostFields.read(editor, fragment);
        if (!(input instanceof EditText) || !liveContext((EditText) input)) return null;
        EditText edit = (EditText) input;
        LiveTranslation.attachComposer(edit);
        return LiveTranslation.composer(edit);
    }

    // Match the host event inside its own send method. A button tap may still be rejected.
    private static boolean installNativeSend(Class<?> fragment, ClassLoader loader) {
        Field channel = HostFields.typed(fragment, "LLJJJJ",
                type -> "com.bytedance.ies.sdk.datachannel.DataChannel".equals(type.getName()));
        Class<?> event = Hooks.findClass(SENT_EVENT, loader);
        if (channel == null || event == null) return false;
        Method send = declared(fragment, "wT", void.class, int.class);
        Method publish = declared(channel.getType(), "P90", channel.getType(), Class.class, Object.class);
        if (send == null || publish == null) {
            send = null;
            for (String entry : Discovery.methodsUsing("gbl_did_send_comment")) {
                if (!entry.startsWith(fragment.getName() + "#")) continue;
                Method match = declared(fragment, entry.substring(entry.indexOf('#') + 1), void.class, int.class);
                if (match == null) continue;
                if (send != null) return false;
                send = match;
            }
            if (send == null) return false;
            publish = null;
            for (String entry : Discovery.invokedBy(fragment.getName(), send.getName())) {
                if (!entry.startsWith(channel.getType().getName() + "#")) continue;
                Method match = declared(channel.getType(), entry.substring(entry.indexOf('#') + 1),
                        channel.getType(), Class.class, Object.class);
                if (match == null) continue;
                if (publish != null) return false;
                publish = match;
            }
            if (publish == null) return false;
        }
        if (!INSTALLED.contains(publish)) {
            if (!Hooks.tryHook(publish, new Hooks.Hook() {
                @Override protected void after(Hooks.Call call) {
                    if (call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()
                            || call.args.length != 2 || call.args[0] != event || call.args[1] == null) return;
                    Field trigger = HostFields.typed(call.args[1].getClass(), "LIZIZ", type -> type == String.class);
                    Object name = HostFields.read(trigger, call.args[1]);
                    LiveComposer composer = NATIVE_DRAFTS.submitted(call.thisObject, call.args[0], event,
                            name instanceof String ? (String) name : null);
                    if (composer != null) composer.sentDraft();
                }
            })) return false;
            INSTALLED.add(publish);
        }
        if (INSTALLED.contains(send)) return true;
        if (!Hooks.tryHook(send, new Hooks.Hook() {
            @Override protected void before(Hooks.Call call) {
                if (Looper.myLooper() != Looper.getMainLooper()) return;
                LiveComposer composer = nativeComposer(call.thisObject);
                NATIVE_DRAFTS.begin(call, HostFields.read(channel, call.thisObject), composer);
            }
            @Override protected void after(Hooks.Call call) {
                // Both normal early returns and exceptions leave no send scope behind.
                NATIVE_DRAFTS.finish(call);
            }
        })) return false;
        INSTALLED.add(send);
        return true;
    }

    private static Method declared(Class<?> owner, String name, Class<?> result, Class<?>... args) {
        try {
            Method method = owner.getDeclaredMethod(name, args);
            return !Modifier.isStatic(method.getModifiers()) && method.getReturnType() == result ? method : null;
        } catch (NoSuchMethodException | SecurityException | LinkageError ignored) {
            return null;
        }
    }

    private static boolean installRoomLifecycle(ClassLoader loader) {
        Class<?> fragment = Hooks.findClass(ROOM_FRAGMENT, loader);
        if (fragment == null) return false;
        if (Reflect.method(fragment, "getRoomId") == null) {
            FeatureStatus.STREAM.problem(FeatureStatus.Evidence.NO_FIELDS);
            return false;
        }
        boolean visibleReady = false, hintReady = false, destroyedReady = false;
        for (Method method : Reflect.methods(fragment)) {
            boolean visible = method.getName().equals("onVisible") && method.getParameterTypes().length == 0;
            boolean hint = method.getName().equals("setUserVisibleHint")
                    && java.util.Arrays.equals(method.getParameterTypes(), new Class<?>[]{boolean.class});
            boolean destroyed = method.getName().equals("onDestroyView") && method.getParameterTypes().length == 0;
            if (!visible && !hint && !destroyed) continue;
            boolean ready = INSTALLED.contains(method);
            if (!ready) {
                ready = Hooks.tryHook(method, new Hooks.Hook() {
                    @Override protected void after(Hooks.Call call) {
                        if (call.hasThrowable() || Looper.myLooper() != Looper.getMainLooper()) return;
                        if (visible || (hint && Boolean.TRUE.equals(call.args[0]))) {
                            roomVisible(call.thisObject);
                        } else if (roomFragment.get() == call.thisObject) {
                            releaseRoomOwner();
                        }
                    }
                });
                if (ready) INSTALLED.add(method);
            }
            if (visible) visibleReady |= ready;
            if (hint) hintReady |= ready;
            if (destroyed) destroyedReady |= ready;
        }
        if (!visibleReady && !hintReady) FeatureStatus.STREAM.problem(FeatureStatus.Evidence.NO_HOOK);
        else if (LiveAudioCaptions.roomField(fragment) == null) FeatureStatus.STREAM.problem(FeatureStatus.Evidence.NO_FIELDS);
        else FeatureStatus.STREAM.installed();
        return visibleReady && hintReady && destroyedReady;
    }

    private static void releaseRoomOwner() {
        // Prebound rows may belong to the next room. Wait for a confirmed ID before binding.
        roomFragment.clear();
        LiveAudioCaptions.roomStopped();
        LiveTranslation.stopRuntime();
    }

    private static void roomVisible(Object fragment) {
        Object owner = Reflect.call(fragment, "getActivity");
        if (!(owner instanceof Activity) || owner != active.get() || !roomResumed) return;
        Object value = Reflect.call(fragment, "getRoomId");
        if (!(value instanceof Number) || ((Number) value).longValue() <= 0) {
            if (LiveTranslation.currentRoomId() > 0) releaseRoomOwner();
            return;
        }
        long next = ((Number) value).longValue();
        if (LiveTranslation.currentRoomId() != next) {
            LiveTranslation.selectRoom(next);
            pruneVisible(true);
        }
        roomFragment = new WeakReference<>(fragment);
        Safe.run("LIVE captions", () -> LiveAudioCaptions.roomVisible((Activity) owner, fragment, next)).run();
        observeRoot(((Activity) owner).getWindow().getDecorView());
        refreshVisible();
    }

    private static void pruneVisible(boolean checkRoom) {
        for (Map.Entry<TextView, Bound> entry : new ArrayList<>(VISIBLE.entrySet())) {
            TextView text = entry.getKey();
            Object model = entry.getValue().model.get();
            if (text == null || model == null || Views.activity(text.getContext()) != active.get()
                    || (checkRoom && !belongsToCurrentRoom(model))) VISIBLE.remove(text);
        }
    }

    public static void refreshVisible() {
        if (!installed || !roomResumed) return;
        for (Map.Entry<TextView, Bound> entry : new ArrayList<>(VISIBLE.entrySet())) {
            TextView text = entry.getKey();
            Bound bound = entry.getValue();
            Object model = bound.model.get();
            if (bound.pin != null && !bound.pin.current()) {
                VISIBLE.remove(text);
                LiveTranslation.unbindIncoming(text);
                continue;
            }
            if (text != null && model != null && belongsToCurrentRoom(model)
                    && text.isAttachedToWindow() && inLiveRoom(text)) {
                LiveTranslation.bindIncoming(text, model, bound.original, LiveTranslation.currentRoomId(), bound.pin);
            }
        }
    }

    public static boolean currentSelection(TextView text, Object model, String original) {
        if (model == null || !original.equals(content(model)) || !belongsToCurrentRoom(model)) return false;
        Bound bound = VISIBLE.get(text);
        if (bound == null) return !installed;
        return bound.model.get() == model && bound.original.equals(original) && inLiveRoom(text)
                && (bound.pin == null || bound.pin.current());
    }

    public static Object chatModel(Object[] args, Object owner, Class<?> type) {
        // Both ChatMessage and LiveIntroMessage use this same binder. Its current argument
        // takes precedence over a message left in a recycled holder.
        if (args.length == 3 && args[1] != null && Reflect.field(args[1].getClass(), "LJIL") != null) {
            Object item = Reflect.get(args[1], "LJIL");
            // Resolve a late-loaded introduction from the object itself rather than a
            // possibly-null Class captured when the shared chat binder was installed.
            return type.isInstance(item)
                    || isIntro(item) ? item : null;
        }
        for (Object value : args) if (type.isInstance(value)) return value;
        // Generic holder binders often receive a small wrapper with a typed ChatMessage field.
        for (Object value : args) {
            Object nested = fieldOfType(value, type);
            if (nested != null) return nested;
        }
        return fieldOfType(owner, type);
    }

    private static Object fieldOfType(Object owner, Class<?> type) {
        if (owner == null) return null;
        for (Class<?> current = owner.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : Reflect.fields(current)) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                try { field.setAccessible(true); Object value = field.get(owner); if (type.isInstance(value)) return value; }
                catch (IllegalAccessException | RuntimeException ignored) { }
            }
        }
        return null;
    }

    private static boolean hasView(Class<?> type) {
        if (View.class.isAssignableFrom(type)) return true;
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : Reflect.fields(current)) if (View.class.isAssignableFrom(field.getType())) return true;
        }
        return false;
    }

    private static TextView text(Object owner, String content) {
        // The chat holder has both a plain nickname TextView and a custom multiline content
        // TextView. Prefer the content field, including when a nickname equals the comment.
        for (Class<?> current = owner.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : Reflect.fields(current)) {
                Class<?> type = field.getType();
                if (Modifier.isStatic(field.getModifiers()) || type == TextView.class
                        || !TextView.class.isAssignableFrom(type) || EditText.class.isAssignableFrom(type)) continue;
                try {
                    field.setAccessible(true);
                    TextView candidate = (TextView) field.get(owner);
                    if (candidate != null && candidate.getText() != null
                            && candidate.getText().toString().contains(content)) return candidate;
                } catch (IllegalAccessException | RuntimeException ignored) { }
            }
        }
        TextView found = owner instanceof View ? findText((View) owner, content) : null;
        if (found != null) return found;
        for (Class<?> current = owner.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : Reflect.fields(current)) {
                if (Modifier.isStatic(field.getModifiers()) || !View.class.isAssignableFrom(field.getType())) continue;
                try {
                    field.setAccessible(true);
                    found = findText((View) field.get(owner), content);
                    if (found != null) return found;
                } catch (IllegalAccessException | RuntimeException ignored) { }
            }
        }
        return null;
    }

    private static TextView findText(View view, String content) {
        if (view instanceof TextView && !(view instanceof EditText)) {
            CharSequence value = ((TextView) view).getText();
            if (value != null && value.toString().contains(content)) return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView text = findText(group.getChildAt(i), content);
                if (text != null) return text;
            }
        }
        return null;
    }

    private static final Map<View, Boolean> ROOTS = new WeakHashMap<>();
    private static final Map<View, LiveTranslationScanGate> ROOT_SCAN_GATES = new WeakHashMap<>();
    private static void observeRoot(View root) { observeRoot(root, false); }

    private static void observeRoot(View root, boolean commentRoot) {
        Boolean previous = ROOTS.get(root);
        boolean scanAsCommentRoot = commentRoot || Boolean.TRUE.equals(previous);
        ROOTS.put(root, scanAsCommentRoot);
        WeakReference<View> reference = new WeakReference<>(root);
        if (previous != null) {
            LiveTranslationScanGate gate = ROOT_SCAN_GATES.get(root);
            if (commentRoot && !Boolean.TRUE.equals(previous)) {
                scanInputs(root, true);
            } else if (gate == null || gate.shouldScan(SystemClock.uptimeMillis())) {
                scanInputs(root, scanAsCommentRoot);
            } else {
                scheduleRootScan(reference, scanAsCommentRoot, gate);
            }
            return;
        }
        LiveTranslationScanGate gate = new LiveTranslationScanGate();
        gate.shouldScan(SystemClock.uptimeMillis());
        ROOT_SCAN_GATES.put(root, gate);
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            View view = reference.get();
            if (view == null || !AiTranslationSettings.sendEnabled()) return;
            if (gate.shouldScan(SystemClock.uptimeMillis())) {
                scanInputs(view, Boolean.TRUE.equals(ROOTS.get(view)));
            } else {
                scheduleRootScan(reference, Boolean.TRUE.equals(ROOTS.get(view)), gate);
            }
        };
        ViewTreeObserver observer = root.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(listener);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) {
                if (observer.isAlive()) observer.removeOnGlobalLayoutListener(listener);
                ViewTreeObserver current = view.getViewTreeObserver();
                if (current != observer && current.isAlive()) current.removeOnGlobalLayoutListener(listener);
                view.removeOnAttachStateChangeListener(this);
                ROOTS.remove(view);
                ROOT_SCAN_GATES.remove(view);
            }
        });
        scanInputs(root, commentRoot);
    }

    private static void scheduleRootScan(WeakReference<View> reference, boolean commentRoot,
            LiveTranslationScanGate gate) {
        long delay = gate.deferMillis(SystemClock.uptimeMillis());
        if (delay < 0) return;
        MAIN.postDelayed(() -> {
            View view = reference.get();
            if (view == null || !view.isAttachedToWindow() || !inLiveRoom(view)
                    || !AiTranslationSettings.sendEnabled()) {
                gate.cancelDeferred();
                return;
            }
            if (gate.shouldScan(SystemClock.uptimeMillis())) scanInputs(view, commentRoot);
            else {
                gate.cancelDeferred();
                scheduleRootScan(reference, commentRoot, gate);
            }
        }, delay);
    }

    private static void scanInputs(View root, boolean commentRoot) {
        if (!roomResumed) return;
        if (root instanceof EditText && (commentRoot || commentInput((EditText) root))) {
            LiveTranslation.attachComposer((EditText) root);
        } else if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) scanInputs(group.getChildAt(i), commentRoot);
        }
    }

    private static boolean commentInput(EditText input) {
        String name = input.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        if (name.contains("livesdk") && (name.contains("comment") || name.contains("chat"))) return true;
        try {
            name = input.getResources().getResourceEntryName(input.getId()).toLowerCase(java.util.Locale.ROOT);
            return name.contains("comment") || name.contains("chat_input");
        } catch (android.content.res.Resources.NotFoundException ignored) { return false; }
    }

    private static boolean inLiveRoom(View view) {
        Activity owner = Views.activity(view.getContext());
        return roomResumed && owner != null && owner == active.get() && ROOM.equals(owner.getClass().getName());
    }

    private static boolean liveContext(View view) {
        Activity owner = Views.activity(view.getContext());
        return owner != null && ROOM.equals(owner.getClass().getName());
    }

    private static final class ChatBinding {
        final WeakReference<TextView> view;
        final Bound bound;
        ChatBinding(TextView view, Bound bound) {
            this.view = new WeakReference<>(view);
            this.bound = bound;
        }
    }

    private static final class Bound {
        final WeakReference<Object> model;
        final String original;
        final LivePinnedComment pin;
        Bound(Object model, String original, LivePinnedComment pin) {
            this.model = new WeakReference<>(model);
            this.original = original;
            this.pin = pin;
        }
    }
}
