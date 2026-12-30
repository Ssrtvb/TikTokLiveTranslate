package com.ssrtvb.tiktoklivetranslate.caption;

import android.app.Activity;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.compat.HostFields;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.util.Reflect;
import com.ssrtvb.tiktoklivetranslate.util.RuntimeLog;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads AAC from the confirmed LIVE room's own FLV pull and renders bilingual captions in-app. */
public final class LiveAudioCaptions {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String ROOM_MODEL = "com.bytedance.android.livesdkapi.depend.model.live.Room";
    private static final Object LOCK = new Object();
    private static volatile Session current;
    private static WeakReference<Activity> visibleActivity = new WeakReference<>(null);
    private static WeakReference<Object> visibleFragment = new WeakReference<>(null);
    private static long visibleRoomId;

    private LiveAudioCaptions() { }

    /** Audio is taken from TikTok's current room stream; no microphone or overlay permission is used. */
    public static void install() {
        RuntimeLog.log("LIVE audio captions: room-scoped stream reader ready");
    }

    public static void micActivity(Object presenter, Object[] args) {
        Session session = current;
        if (!isCurrent(session) || !session.readerRunning || args.length != 3
                || !(args[0] instanceof List) || !(args[1] instanceof List) || !(args[2] instanceof List)) return;
        Object room = Reflect.get(presenter, "room");
        Object id = Reflect.call(room, "getId");
        if (!(id instanceof Number) || ((Number) id).longValue() != session.roomId) return;
        if (session.speakers.nativeActivity((List<?>) args[0], (List<?>) args[1], (List<?>) args[2],
                android.os.SystemClock.uptimeMillis()) && !session.micReported) {
            session.micReported = true;
            RuntimeLog.log("LIVE audio captions: native mic activity confirmed");
        }
    }

    public static void roomVisible(Activity activity, Object fragment, long roomId) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> roomVisible(activity, fragment, roomId));
            return;
        }
        synchronized (LOCK) {
            visibleActivity = new WeakReference<>(activity);
            visibleFragment = new WeakReference<>(fragment);
            visibleRoomId = roomId;
        }
        reconcile(activity, fragment, roomId);
    }

    public static void roomStopped() {
        Session old;
        synchronized (LOCK) {
            visibleActivity.clear();
            visibleFragment.clear();
            visibleRoomId = 0;
            old = current;
            current = null;
        }
        stop(old);
    }

    public static void settingsChanged() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(LiveAudioCaptions::settingsChanged);
            return;
        }
        Activity activity;
        Object fragment;
        long roomId;
        synchronized (LOCK) {
            activity = visibleActivity.get();
            fragment = visibleFragment.get();
            roomId = visibleRoomId;
        }
        if (activity == null || fragment == null || roomId <= 0) {
            if (!AiTranslationSettings.audioCaptionsEnabled()) roomStopped();
            return;
        }
        reconcile(activity, fragment, roomId);
    }

    private static void reconcile(Activity activity, Object fragment, long roomId) {
        if (!AiTranslationSettings.audioCaptionsEnabled()) {
            Session old;
            synchronized (LOCK) { old = current; current = null; }
            stop(old);
            return;
        }
        String stream = currentRoomStream(fragment, roomId);
        AiTranslationSettings.Profile speech = AiTranslationSettings.activeSpeech();
        boolean bilingual = AiTranslationSettings.translateCaptions();
        AiTranslationSettings.Profile translation = bilingual ? AiTranslationSettings.activeCaption() : null;
        String target = AiTranslationSettings.receiveLanguage();
        AiTranslationSettings.RequestOptions options = AiTranslationSettings.requestOptions();
        String identity = (speech == null ? "" : speech.fingerprint()) + ":" + AiTranslationSettings.fallbackFingerprint(true)
                + ":" + (bilingual ? AiTranslationSettings.fallbackFingerprint(false) : "") + (bilingual
                ? ":" + (translation == null ? "missing" : translation.fingerprint()) + ":" + target + ":" + options.fingerprint()
                : ":transcript");
        Session old;
        Session next;
        synchronized (LOCK) {
            old = current;
            if (old != null && old.matches(activity, fragment, roomId, stream, identity) && !old.cancelled) {
                old.pipeline.setConcurrency(AiTranslationSettings.concurrency());
                old.speakers.roster(currentRoom(fragment, roomId));
                if (old.panel != null) old.panel.refresh();
                return;
            }
            next = new Session(activity, fragment, roomId, stream, identity, speech, translation, target, options);
            if (old != null && old.roomId == roomId && old.manualPaused) {
                next.manualPaused = true;
                next.pipeline.pause();
            }
            next.speakers.roster(currentRoom(fragment, roomId));
            current = next;
        }
        stop(old);
        attachPanel(next, stream == null ? "正在等待当前直播音轨…" : "正在连接直播音轨…");
        if (speech == null) {
            next.showError("请先选择语音识别模型");
            return;
        }
        if (bilingual && (translation == null || target == null || target.trim().isEmpty())) {
            next.showError("请先选择字幕翻译模型和接收目标语言");
            return;
        }
        if (next.manualPaused) {
            next.update(panel -> panel.setStatus("字幕已暂停", false));
            return;
        }
        if (stream == null) {
            scheduleResolve(next);
            return;
        }
        startReader(next);
    }

    private static void scheduleResolve(Session session) {
        long generation = session.playbackGeneration;
        MAIN.postDelayed(() -> {
            if (session.canRead(generation) && AiTranslationSettings.audioCaptionsEnabled()) {
                refreshAndReconnect(session);
            }
        }, 1500);
    }

    public static java.lang.reflect.Field roomField(Class<?> fragment) {
        return HostFields.typed(fragment, "LLJJJJJIL", type -> ROOM_MODEL.equals(type.getName()));
    }

    private static Object currentRoom(Object fragment, long expectedRoomId) {
        if (fragment == null || expectedRoomId <= 0) return null;
        Object visibleId = Reflect.call(fragment, "getRoomId");
        if (!(visibleId instanceof Number) || ((Number) visibleId).longValue() != expectedRoomId) return null;
        java.lang.reflect.Field field = roomField(fragment.getClass());
        Object room = HostFields.read(field, fragment);
        if (room == null) {
            if (field == null) FeatureStatus.STREAM.problem(FeatureStatus.Evidence.NO_FIELDS);
            return null;
        }
        Object id = Reflect.call(room, "getId");
        return id instanceof Number && ((Number) id).longValue() == expectedRoomId ? room : null;
    }

    private static String currentRoomStream(Object fragment, long expectedRoomId) {
        if (currentRoom(fragment, expectedRoomId) == null) return null;
        String preferred = validFlv(Reflect.get(fragment, "LLJLIL"));
        if (preferred != null) return preferred;
        // Only consider fields on this room fragment. Never reuse a URL from another session.
        String match = null;
        for (java.lang.reflect.Field field : HostFields.instanceFields(fragment.getClass())) {
            if (field.getType() != String.class) continue;
            String candidate = validFlv(HostFields.read(field, fragment));
            if (candidate == null) continue;
            if (match != null && !match.equals(candidate)) {
                FeatureStatus.STREAM.problem(FeatureStatus.Evidence.AMBIGUOUS);
                return null;
            }
            match = candidate;
        }
        if (match == null) FeatureStatus.STREAM.problem(FeatureStatus.Evidence.NO_STREAM);
        return match;
    }

    private static String validFlv(Object candidate) {
        if (!(candidate instanceof String)) return null;
        String value = ((String) candidate).trim();
        if (value.length() > 16 * 1024 || !value.regionMatches(true, 0, "http", 0, 4)) return null;
        try {
            URL url = new URL(value);
            String path = url.getPath();
            if (!("https".equalsIgnoreCase(url.getProtocol()) || "http".equalsIgnoreCase(url.getProtocol()))
                    || url.getHost().isEmpty() || url.getUserInfo() != null || path == null
                    || !path.toLowerCase(java.util.Locale.ROOT).contains(".flv")) return null;
            return url.toExternalForm();
        } catch (Exception ignored) { return null; }
    }

    private static void startReader(Session session) {
        synchronized (session) {
            if (!isCurrent(session) || session.isPaused() || session.readerRunning || session.streamUrl == null) return;
            session.readerGeneration = session.playbackGeneration;
            session.readerRunning = true;
        }
        long generation = session.readerGeneration;
        Thread worker = new Thread(() -> readLive(session, generation), "tlt-live-audio-" + session.roomId);
        worker.setDaemon(true);
        worker.start();
    }

    private static void readLive(Session session, long generation) {
        HttpURLConnection connection = null;
        MediaCodec decoder = null;
        boolean ready = false;
        long readyAt = 0;
        try {
            if (!session.canRead(generation)) return;
            connection = (HttpURLConnection) new URL(session.streamUrl).openConnection();
            if (!registerConnection(session, connection, generation)) {
                connection.disconnect();
                return;
            }
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(25000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "com.zhiliaoapp.musically");
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Accept-Encoding", "identity");
            int response = connection.getResponseCode();
            if (response < 200 || response >= 300) throw new IOException("LIVE stream HTTP " + response);
            if (!session.canRead(generation)) return;
            try (InputStream input = connection.getInputStream()) {
                LiveFlvReader reader = new LiveFlvReader(input, session.speakers);
                session.speakers.reset();
                byte[] frame;
                while (session.canRead(generation) && (frame = reader.nextAacFrame()) != null && session.canRead(generation)) {
                    byte[] config = reader.audioSpecificConfig();
                    if (config == null) continue;
                    if (decoder == null || !Arrays.equals(config, session.decoderConfig)) {
                        if (!session.canRead(generation)) return;
                        FeatureStatus.STREAM.verified();
                        if (decoder != null) {
                            session.finishStream(generation);
                            decoder.stop();
                            decoder.release();
                            decoder = null;
                            session.speakers.reset();
                        }
                        decoder = createDecoder(config, reader.sampleRate(), reader.channelCount());
                        session.decoderConfig = config;
                        session.resamplePhase = 0;
                        session.partialSamples = 0;
                        session.segmenter = new LiveSpeechBuffer(session.speakers, session.pipeline);
                    }
                    boolean decoded = drain(decoder, frame, reader.timestamp() * 1000L, session);
                    if (decoded && !ready) {
                        if (!session.canRead(generation)) return;
                        ready = true;
                        readyAt = android.os.SystemClock.elapsedRealtime();
                        RuntimeLog.log("LIVE audio captions: AAC decoder ready rate=" + reader.sampleRate()
                                + " channels=" + reader.channelCount());
                        session.update(generation, panel -> {
                            if (!session.isPaused()) panel.setConnected(true);
                        });
                    }
                }
            }
        } catch (Throwable error) {
            if (session.canRead(generation)) {
                RuntimeLog.log("LIVE audio captions: stream ended (" + error.getClass().getSimpleName() + ")");
            }
        } finally {
            if (session.canRead(generation)) {
                boolean hadAudio = ready;
                session.update(generation, panel -> {
                    if (session.isPaused()) return;
                    panel.setConnected(false);
                    if (!hadAudio) panel.setStatus("直播音轨连接失败，正在重试…", true);
                });
            }
            session.finishStream(generation);
            if (decoder != null) try { decoder.stop(); decoder.release(); } catch (Throwable ignored) { }
            if (connection != null) connection.disconnect();
            synchronized (session) {
                if (session.liveConnection == connection) session.liveConnection = null;
            }
            synchronized (session) { session.readerRunning = false; }
            if (isCurrent(session) && !session.isPaused() && generation != session.playbackGeneration) {
                // Resume may have raced with disconnect while this reader was still registered.
                MAIN.post(() -> refreshAndReconnect(session));
            } else if (session.canRead(generation)) {
                long decodedAudioDuration = ready
                        ? android.os.SystemClock.elapsedRealtime() - readyAt : 0;
                long delay = session.reconnectBackoff.nextDelayMillis(ready, decodedAudioDuration);
                MAIN.postDelayed(() -> {
                    if (session.canRead(generation)) refreshAndReconnect(session);
                }, delay);
            }
        }
    }

    private static boolean registerConnection(Session session, HttpURLConnection connection, long generation) {
        synchronized (session) {
            if (!session.canRead(generation)) return false;
            session.liveConnection = connection;
            return true;
        }
    }

    private static void refreshAndReconnect(Session session) {
        if (!isCurrent(session) || session.isPaused() || session.readerRunning) return;
        Activity activity = session.activity.get();
        Object fragment = session.fragment.get();
        if (activity == null || fragment == null) return;
        String fresh = currentRoomStream(fragment, session.roomId);
        session.streamUrl = fresh;
        if (fresh == null) {
            scheduleResolve(session);
            return;
        }
        startReader(session);
    }

    public static MediaCodec createDecoder(byte[] config, int sampleRate, int channels) throws IOException {
        MediaCodec decoder = MediaCodec.createDecoderByType("audio/mp4a-latm");
        try {
            MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels);
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            ByteBuffer codecSpecificData = ByteBuffer.allocate(config.length);
            codecSpecificData.put(config);
            codecSpecificData.flip();
            format.setByteBuffer("csd-0", codecSpecificData);
            decoder.configure(format, null, null, 0);
            decoder.start();
            return decoder;
        } catch (RuntimeException error) {
            decoder.release();
            throw new IOException("could not start AAC decoder", error);
        }
    }

    private static boolean drain(MediaCodec decoder, byte[] frame, long ptsUs, Session session) throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean decoded = false;
        int inputIndex = decoder.dequeueInputBuffer(10000);
        if (inputIndex < 0) {
            decoded |= drainOutput(decoder, info, session);
            inputIndex = decoder.dequeueInputBuffer(0);
        }
        if (inputIndex >= 0) {
            ByteBuffer input = decoder.getInputBuffer(inputIndex);
            if (input != null && frame.length <= input.capacity()) {
                input.clear();
                input.put(frame);
                decoder.queueInputBuffer(inputIndex, 0, frame.length, ptsUs, 0);
            } else {
                decoder.queueInputBuffer(inputIndex, 0, 0, ptsUs, 0);
            }
        }
        decoded |= drainOutput(decoder, info, session);
        return decoded;
    }

    private static boolean drainOutput(MediaCodec decoder, MediaCodec.BufferInfo info, Session session) {
        boolean decoded = false;
        for (int count = 0; count < 24; count++) {
            int outputIndex = decoder.dequeueOutputBuffer(info, 0);
            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                continue;
            }
            if (outputIndex < 0) break;
            ByteBuffer pcm = decoder.getOutputBuffer(outputIndex);
            if (pcm != null && info.size > 0) {
                pcm.position(info.offset);
                pcm.limit(info.offset + info.size);
                MediaFormat format = decoder.getOutputFormat();
                int rate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 24000;
                int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
                session.acceptPcm(pcm.slice().order(ByteOrder.LITTLE_ENDIAN), new PcmFormat(rate, channels), info.size, info.presentationTimeUs / 1000L);
                decoded = true;
            }
            decoder.releaseOutputBuffer(outputIndex, false);
        }
        return decoded;
    }

    private static boolean isCurrent(Session session) {
        return session != null && current == session && !session.cancelled;
    }

    private static void stop(Session session) {
        if (session == null) return;
        HttpURLConnection stream;
        synchronized (session) {
            session.cancelled = true;
            stream = session.liveConnection;
            session.liveConnection = null;
        }
        session.pipeline.close();
        if (stream != null) stream.disconnect();
        MAIN.post(() -> {
            if (session.panel != null) session.panel.detach();
            session.panel = null;
        });
    }

    // A match can start or change opponents without replacing the room fragment.
    @android.annotation.SuppressLint("DiscouragedApi")
    private static void refreshMics(Session session) {
        Activity activity = session.activity.get();
        if (activity == null) return;
        Object room = currentRoom(session.fragment.get(), session.roomId);
        if (room == null) return;
        if (session.micLayerId == 0) {
            session.micLayerId = activity.getResources().getIdentifier(
                    "ttlive_link_layout_layer_mic_window", "id", activity.getPackageName());
        }
        if (session.nicknameId == View.NO_ID) {
            session.nicknameId = activity.getResources().getIdentifier("rju", "id", activity.getPackageName());
        }
        View root = activity.findViewById(android.R.id.content);
        Map<String, String> windows = collectMicWindows(root, session.micLayerId, session.nicknameId);
        synchronized (session.speakers) {
            session.speakers.roster(room);
            session.speakers.windows(windows);
        }
    }

    public static Map<String, String> collectMicWindows(View root, int layerId, int nicknameId) {
        Map<String, String> names = new HashMap<>();
        if (layerId > 0) collectWindows(root, layerId, nicknameId, names);
        return names;
    }

    @android.annotation.SuppressLint("ResourceType")
    private static void collectWindows(View view, int layerId, int nicknameId, Map<String, String> names) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE || view instanceof LiveCaptionPanel) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View window = group.getChildAt(i);
            if (group.getId() != layerId) {
                collectWindows(window, layerId, nicknameId, names);
                continue;
            }
            if (!window.isShown()) continue;
            Set<String> ids = new HashSet<>();
            Set<String> candidates = new HashSet<>();
            collectSpeakerTiles(window, ids, candidates, names);
            // A guest label may be a sibling of its mic view. Only a single mic
            // makes that association unambiguous. PK tiles bind their own labels.
            if (ids.size() != 1) continue;
            String id = ids.iterator().next();
            if (names.containsKey(id)) continue;
            View label = nicknameId > 0 ? window.findViewById(nicknameId) : null;
            String name = nicknameText(label);
            if (name == null) {
                collectNicknameLabels(window, candidates);
                if (candidates.size() == 1) name = candidates.iterator().next();
            }
            if (name != null) names.put(id, name);
        }
    }

    private static final String[] SPEAKER_LABELS = {
            "getNickNameFromXml", "getCompactNickname", "getEnlargeNickname", "getUsernameTv", "getViewDisplayId"
    };

    private static void collectSpeakerTiles(View view, Set<String> ids, Set<String> candidates,
            Map<String, String> names) {
        if (view.getVisibility() != View.VISIBLE) return;
        // A position can have its own identity while a different mic supplies the audio.
        Object key = Reflect.call(view, "getContentLinkMicId");
        if (!(key instanceof String) || !LiveCaptionSpeakers.validId((String) key)) {
            key = Reflect.call(view, "getLinkMicId");
        }
        if (key instanceof String || Reflect.method(view.getClass(), "getLinkMicId") != null) {
            String id = key instanceof String ? (String) key : "";
            boolean bound = LiveCaptionSpeakers.validId(id);
            if (bound) ids.add(id);
            for (String getter : SPEAKER_LABELS) {
                Object label = Reflect.call(view, getter);
                if (!(label instanceof View)) continue;
                String name = nicknameText((View) label);
                if (name == null) continue;
                if (bound) names.put(id, name);
                else candidates.add(name);
                break;
            }
        }
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectSpeakerTiles(group.getChildAt(i), ids, candidates, names);
        }
    }

    private static String nicknameText(View view) {
        if (!(view instanceof android.widget.TextView) || !view.isShown()
                || view instanceof android.widget.EditText) return null;
        String text = ((android.widget.TextView) view).getText().toString().trim();
        return text.isEmpty() ? null : text;
    }

    // Ignore scores, buttons and badges in the same mic window. A label must identify its purpose.
    private static void collectNicknameLabels(View view, Set<String> names) {
        if (view.getVisibility() != View.VISIBLE || names.size() > 1) return;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectNicknameLabels(group.getChildAt(i), names);
            return;
        }
        String text = nicknameText(view);
        if (text == null) return;
        String role = view.getClass().getSimpleName();
        if (view.getId() != View.NO_ID && view.getId() != 0) {
            try { role += " " + view.getResources().getResourceEntryName(view.getId()); }
            catch (android.content.res.Resources.NotFoundException ignored) { }
        }
        role = role.toLowerCase(java.util.Locale.ROOT).replace("_", "");
        if (role.contains("nickname") || role.contains("username") || role.contains("guestname")) names.add(text);
    }

    // TikTok may put its composer in a separate dialog with its own IME insets.
    public static void composerChanged(View input, View top) {
        Session session = current;
        if (session == null || session.panel == null || input == null) return;
        if (top == null) {
            if (session.composer.get() != input) return;
            session.composer.clear();
            session.panel.setComposerTop(Integer.MAX_VALUE);
        } else {
            if (session.composer.get() != input) session.composer = new WeakReference<>(input);
            top.getLocationOnScreen(session.composerLocation);
            session.panel.setComposerTop(session.composerLocation[1]);
        }
    }

    private static void togglePause(Session session) {
        if (!isCurrent(session) || session.configurationPaused) return;
        synchronized (session.pipeline) {
            if (session.configurationPaused) return;
            session.manualPaused = !session.manualPaused;
            session.playbackGeneration++;
            if (session.manualPaused) {
                session.pipeline.pause();
                session.disconnectReader();
            } else {
                session.pipeline.resume();
            }
        }
        if (!session.manualPaused) refreshAndReconnect(session);
        if (session.panel != null) {
            session.panel.setStatus(session.manualPaused ? "字幕已暂停" : "正在重新连接…", false);
            session.panel.setPaused(session.manualPaused);
        }
    }

    private static void attachPanel(Session session, String initialStatus) {
        MAIN.post(() -> {
            if (!isCurrent(session)) return;
            Activity activity = session.activity.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return;
            session.panel = new LiveCaptionPanel((ViewGroup) content, initialStatus, () -> togglePause(session), () -> session.manualPaused);
        });
    }

    private static final class PcmFormat {
        final int sampleRate, channels;
        PcmFormat(int sampleRate, int channels) { this.sampleRate = sampleRate; this.channels = channels; }
    }

    private static final class Session implements LiveCaptionPipeline.Listener {
        final WeakReference<Activity> activity;
        final WeakReference<Object> fragment;
        final long roomId;
        volatile String streamUrl;
        final String identity;
        volatile long playbackGeneration, readerGeneration;
        final boolean translate;
        final LiveCaptionPipeline pipeline;
        volatile boolean cancelled, configurationPaused, manualPaused;
        private volatile AiTranslationClient.TranslationException blockedTranslation;
        private long nextSpeechRequest;
        volatile boolean readerRunning;
        volatile HttpURLConnection liveConnection;
        LiveCaptionPanel panel;
        WeakReference<View> composer = new WeakReference<>(null);
        final int[] composerLocation = new int[2];
        volatile byte[] decoderConfig;
        final LiveCaptionReconnectBackoff reconnectBackoff = new LiveCaptionReconnectBackoff();
        volatile int resamplePhase;
        volatile int partialSamples;
        final LiveCaptionSpeakers speakers = new LiveCaptionSpeakers();
        LiveSpeechBuffer segmenter;
        private volatile boolean micReported;
        private boolean labelReported, turnReported, hasTranscript;
        private long nextMeter, nextRoster;
        int micLayerId, nicknameId = View.NO_ID;
        private final short[] block = new short[LiveSpeechBuffer.BLOCK];

        Session(Activity activity, Object fragment, long roomId, String streamUrl, String identity,
                AiTranslationSettings.Profile speech, AiTranslationSettings.Profile translation,
                String target, AiTranslationSettings.RequestOptions options) {
            this.activity = new WeakReference<>(activity);
            this.fragment = new WeakReference<>(fragment);
            this.roomId = roomId;
            this.streamUrl = streamUrl;
            this.identity = identity;
            translate = translation != null;
            pipeline = new LiveCaptionPipeline(
                    wav -> {
                        if (isPaused() || android.os.SystemClock.elapsedRealtime() < nextSpeechRequest) return "";
                        if (!hasTranscript) update(panel -> panel.setRecognizing(true));
                        long generation = playbackGeneration;
                        String text = LiveSpeechClient.recognize(speech, wav);
                        if (!hasTranscript && text.isEmpty()) update(generation, panel -> panel.setRecognizing(false));
                        return text;
                    },
                    translate ? (text, speaker, context, remaining) -> {
                        if (blockedTranslation != null) throw blockedTranslation;
                        long generation = playbackGeneration;
                        try {
                            return AiTranslationClient.translateCaption(translation, text, speaker, context,
                                    target, options, remaining);
                        } catch (AiTranslationClient.TranslationException failure) {
                            if (canRead(generation) && failure.requiresConfiguration()) blockedTranslation = failure;
                            throw failure;
                        }
                    } : null,
                    AiTranslationSettings.concurrency(), options.timeoutMillis(), this);
        }

        void disconnectReader() {
            HttpURLConnection connection;
            synchronized (this) { connection = liveConnection; }
            if (connection != null) new Thread(connection::disconnect, "tlt-stop-audio").start();
        }

        boolean isPaused() { return manualPaused || configurationPaused; }

        boolean matches(Activity activity, Object fragment, long roomId, String stream, String identity) {
            return this.activity.get() == activity && this.fragment.get() == fragment && this.roomId == roomId
                    && (manualPaused || java.util.Objects.equals(streamUrl, stream)) && this.identity.equals(identity);
        }

        boolean canRead(long generation) {
            return isCurrent(this) && !isPaused() && generation == playbackGeneration;
        }

        void finishStream(long generation) {
            LiveSpeechBuffer tail = segmenter;
            segmenter = null;
            synchronized (pipeline) {
                if (!canRead(generation)) return;
                pipeline.streamEnded();
                if (tail != null) tail.flushTail();
            }
        }

        void acceptPcm(ByteBuffer pcm, PcmFormat format, int bytes, long timestamp) {
            if (!canRead(readerGeneration) || format.channels < 1 || format.channels > 8 || format.sampleRate < 8000) return;
            int totalSamples = Math.min(bytes, pcm.remaining()) / 2;
            int frames = totalSamples / format.channels;
            for (int frame = 0; frame < frames && canRead(readerGeneration); frame++) {
                int mixed = 0;
                for (int channel = 0; channel < format.channels; channel++) mixed += pcm.getShort();
                short mono = (short) (mixed / format.channels);
                resamplePhase += LiveSpeechBuffer.RATE;
                while (resamplePhase >= format.sampleRate) {
                    resamplePhase -= format.sampleRate;
                    block[partialSamples++] = mono;
                    if (partialSamples == block.length) {
                        partialSamples = 0;
                        long now = android.os.SystemClock.uptimeMillis();
                        long blockEnd = timestamp + (frame + 1L) * 1000L / format.sampleRate;
                        boolean split;
                        synchronized (pipeline) {
                            if (!canRead(readerGeneration)) return;
                            split = segmenter.accept(block, blockEnd - 20, now);
                        }
                        if (split && !turnReported) {
                            turnReported = true;
                            RuntimeLog.log("LIVE audio captions: split on speaker change");
                        }
                        if (now >= nextMeter) {
                            nextMeter = now + 125;
                            float level = segmenter.meterLevel();
                            update(readerGeneration, panel -> {
                                panel.showLevel(level);
                                if (now >= nextRoster) {
                                    nextRoster = now + 2000;
                                    refreshMics(this);
                                }
                            });
                        }
                    }
                }
            }
        }

        @Override public void recognitionFailed(Exception error) {
            if (!isCurrent(this)) return;
            String message = LiveSpeechClient.failure(error, true);
            if (error instanceof AiTranslationClient.TranslationException) {
                AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
                if (failure.requiresConfiguration()) {
                    configurationPaused = true;
                    playbackGeneration++;
                    pipeline.pause();
                    disconnectReader();
                    update(panel -> panel.setStatus("识别已暂停 · " + message, true));
                    return;
                }
                if (failure.status == 429) {
                    nextSpeechRequest = android.os.SystemClock.elapsedRealtime() + Math.max(1000L, failure.retryAfterMillis);
                }
            }
            RuntimeLog.log("LIVE audio captions: transcription failed (" + error.getClass().getSimpleName() + ")");
            update(panel -> panel.recognitionFailed(message));
        }

        @Override public void recognized(long id, String source, String speaker, ApiUsage.Delivery delivery) {
            if (!isCurrent(this)) return;
            hasTranscript = true;
            if (speaker != null && !labelReported) {
                labelReported = true;
                FeatureStatus.SPEAKER.verified();
                RuntimeLog.log("LIVE audio captions: matched mic activity");
            }
            boolean host = speakers.isHostLabel(speaker);
            update(panel -> {
                panel.append(id, source, translate, speaker, host);
                delivery.accept(false);
            });
        }

        @Override public void translated(long id, String target, Throwable error, ApiUsage.Delivery delivery) {
            if (!isCurrent(this)) return;
            if (error == null) {
                update(panel -> {
                    if (panel.finishTranslation(id, target) && !target.isEmpty()) delivery.accept(false);
                });
                return;
            }
            String detail = null;
            if (error instanceof AiTranslationClient.TranslationException) {
                detail = ((AiTranslationClient.TranslationException) error).guidance(true);
            } else if (error instanceof java.net.SocketTimeoutException) {
                detail = "翻译超时";
            }
            String reason = detail == null ? "翻译暂时失败" : "翻译 · " + detail;
            update(panel -> panel.finishTranslation(id, "", reason));
        }

        void showError(String value) {
            configurationPaused = true;
            pipeline.pause();
            update(panel -> panel.setStatus(value, true));
        }

        private void update(java.util.function.Consumer<LiveCaptionPanel> change) {
            update(playbackGeneration, change);
        }

        private void update(long generation, java.util.function.Consumer<LiveCaptionPanel> change) {
            MAIN.post(() -> {
                if (isCurrent(this) && generation == playbackGeneration && panel != null) change.accept(panel);
            });
        }
    }
}
