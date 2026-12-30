package com.ssrtvb.tiktoklivetranslate.translation;

import com.ssrtvb.tiktoklivetranslate.caption.LiveCaptionPipeline;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Provider adapters with provisional progress and validated results. Call from a worker. */
public final class AiTranslationClient {
    public interface Progress { void updated(String value); }

    private static final int MAX_ERROR_BYTES = 16 * 1024;
    private static final ScheduledThreadPoolExecutor DEADLINES = deadlines();

    private AiTranslationClient() { }

    public static List<String> fetchModels(AiTranslationSettings.Profile profile) throws IOException {
        return AiModelCatalog.fetch(profile);
    }

    static String translate(AiTranslationSettings.Profile profile, String text, String target) throws IOException {
        AiTranslationSettings.RequestOptions options = AiTranslationSettings.requestOptions();
        return translate(profile, text, target, options, options.timeoutMillis());
    }

    static String translate(AiTranslationSettings.Profile profile, String text, String target,
                            AiTranslationSettings.RequestOptions options, long remainingMillis) throws IOException {
        return translate(profile, text, target, options, remainingMillis, null);
    }

    public static String translate(AiTranslationSettings.Profile profile, String text, String target,
                            AiTranslationSettings.RequestOptions options, long remainingMillis,
                            Progress progress) throws IOException {
        return translate(profile, text, target, options, remainingMillis, progress, null, null, "", () -> { });
    }

    public static String translateLive(AiTranslationSettings.Profile profile, String text, String target,
                            AiTranslationSettings.RequestOptions options, long remainingMillis,
                            Progress progress, String tone, ApiUsage.Source source) throws IOException {
        return new ServiceRequest(source, profile).execute(remainingMillis, 0, (model, budget, sending) ->
                translate(model, text, target, options, budget, progress, null, null, tone, sending));
    }

    public static String translateCaption(AiTranslationSettings.Profile profile, String text, String speaker,
                                   List<LiveCaptionPipeline.ContextLine> context, String target,
                                   AiTranslationSettings.RequestOptions options, long remainingMillis) throws IOException {
        return new ServiceRequest(ApiUsage.Source.CAPTION, profile).execute(remainingMillis, 0, (model, budget, sending) ->
                translate(model, text, target, options, budget, null, speaker,
                        context == null ? Collections.emptyList() : context, "", sending));
    }

    private static String translate(AiTranslationSettings.Profile profile, String text, String target,
                                    AiTranslationSettings.RequestOptions options, long remainingMillis,
                                    Progress progress, String speaker, List<LiveCaptionPipeline.ContextLine> context,
                                    String tone, Runnable sending) throws IOException {
        if (remainingMillis <= 0) throw new SocketTimeoutException("Translation timed out");
        int timeoutMillis = (int) Math.min(options.timeoutMillis(), remainingMillis);
        ProtectedText protectedText = new ProtectedText(text);
        Request request = TranslationProtocol.request(profile, protectedText, target, options, speaker, context, tone);
        // Usernames, emoji and whitespace alone have no body to translate. Keep the exact draft.
        if (!protectedText.hasBodyLetters) return text;
        HttpURLConnection connection = (HttpURLConnection) request.url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(timeoutMillis);
        connection.setReadTimeout(timeoutMillis);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setUseCaches(false);
        for (Map.Entry<String, String> header : request.headers.entrySet()) {
            connection.setRequestProperty(header.getKey(), header.getValue());
        }
        byte[] payload = request.json.getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(payload.length);
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> deadline = disconnectAfter(connection, timeoutMillis, timedOut);
        try {
            sending.run();
            try (OutputStream out = connection.getOutputStream()) { out.write(payload); }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw httpFailure(connection, status, errorMessage(status), AiTranslationSettings.OPENAI.equals(profile.protocol));
            }
            String translated;
            try (InputStream in = connection.getInputStream()) {
                String type = connection.getContentType();
                boolean events = type != null && "text/event-stream".equalsIgnoreCase(type.split(";", 2)[0].trim());
                Progress protectedProgress = progress == null ? null : new Progress() {
                    private String previous = "";

                    @Override public void updated(String raw) {
                        if (timedOut.get()) return;
                        String value = protectedText.preview(raw);
                        if (!value.isEmpty() && !value.equals(previous)) {
                            previous = value;
                            progress.updated(value);
                        }
                    }
                };
                translated = events ? parseStream(profile.protocol, in, protectedProgress)
                        : parseResponse(profile.protocol, TranslationResponse.read(in));
            }
            if (timedOut.get()) throw new SocketTimeoutException("Translation timed out");
            return protectedText.restore(translated);
        } catch (IOException error) {
            // Reading optional diagnostics must not replace a received HTTP status with a timeout.
            if (error instanceof TranslationException && ((TranslationException) error).status > 0) throw error;
            if (timedOut.get()) throw new SocketTimeoutException("Translation timed out");
            // Network exception messages may contain a URL supplied by the user. Keep only type.
            if (error instanceof TranslationException || error instanceof SocketTimeoutException) throw error;
            if (error instanceof javax.net.ssl.SSLException) {
                throw new TranslationException(0, "Could not establish a secure connection", 0, ServiceHint.NONE, false);
            }
            if (error instanceof InterruptedIOException) throw new InterruptedIOException("Translation interrupted");
            throw new TranslationException(0, "Could not connect to the translation service", 0, ServiceHint.NONE, true);
        } finally {
            deadline.cancel(false);
            connection.disconnect();
        }
    }

    public static ScheduledFuture<?> disconnectAfter(HttpURLConnection connection, int timeoutMillis,
                                                      AtomicBoolean timedOut) {
        return DEADLINES.schedule(() -> {
            timedOut.set(true);
            connection.disconnect();
        }, timeoutMillis, TimeUnit.MILLISECONDS);
    }

    private static ScheduledThreadPoolExecutor deadlines() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "tlt-ai-timeouts");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    static Request request(AiTranslationSettings.Profile profile, String text, String target) throws IOException {
        return request(profile, text, target, AiTranslationSettings.requestOptions());
    }

    static Request request(AiTranslationSettings.Profile profile, String text, String target,
                           AiTranslationSettings.RequestOptions options) throws IOException {
        return TranslationProtocol.request(profile, new ProtectedText(text), target, options, null, null);
    }

    public static boolean protectedField(String key) {
        return TranslationProtocol.protectedField(key);
    }

    public static URL endpoint(AiTranslationSettings.Profile profile) {
        return TranslationProtocol.endpoint(profile);
    }

    public static String parseResponse(String protocol, String response) throws IOException {
        return TranslationResponse.parseResponse(protocol, response);
    }

    static String parseStream(String protocol, InputStream source) throws IOException {
        return TranslationResponse.parseStream(protocol, source, null);
    }

    static String parseStream(String protocol, InputStream source, Progress progress) throws IOException {
        return TranslationResponse.parseStream(protocol, source, progress);
    }

    static long retryAfter(String value, long now) {
        if (value != null) {
            try { return Math.max(1, Math.min(300, Long.parseLong(value.trim()))) * 1_000L; }
            catch (NumberFormatException ignored) {
                SimpleDateFormat format = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                format.setTimeZone(TimeZone.getTimeZone("GMT"));
                try { return Math.max(1_000, Math.min(300_000, format.parse(value).getTime() - now)); }
                catch (ParseException | NullPointerException invalid) { /* Default below. */ }
            }
        }
        return 60_000;
    }

    private static String errorMessage(int status) {
        if (status == 401 || status == 403) return "AI authentication failed; check the API key and permissions";
        if (status == 429) return "AI rate limit reached; try again later";
        if (status >= 300 && status < 400) return "AI API redirects are not supported; use the final API address";
        if (status == 404) return "AI endpoint or model was not found";
        if (status >= 500) return "The AI service is temporarily unavailable";
        return "The AI service rejected the request (HTTP " + status + ")";
    }

    static final class Request {
        final URL url;
        final String json;
        final Map<String, String> headers;

        Request(URL url, String json, Map<String, String> headers) {
            this.url = url;
            this.json = json;
            this.headers = headers;
        }
    }

    public enum ServiceHint { NONE, USE_RESPONSES, QUOTA, MODEL, KEY, RATE_LIMIT }

    public static TranslationException httpFailure(HttpURLConnection connection, int status, String message, boolean chat) {
        ServiceHint hint = ServiceHint.NONE;
        if (status == 400 || status == 402 || status == 403 || status == 404 || status == 429) {
            try (InputStream error = connection.getErrorStream()) {
                hint = serviceHint(error);
            } catch (IOException ignored) { /* The received HTTP status still applies. */ }
        }
        if (hint == ServiceHint.USE_RESPONSES && (!chat || status != 400)) hint = ServiceHint.NONE;
        long retry = status == 429 ? retryAfter(connection.getHeaderField("Retry-After"), System.currentTimeMillis()) : 0;
        return new TranslationException(status, message, retry, hint);
    }

    /** Bounded, allowlisted diagnostics: no provider-controlled text escapes this method. */
    static ServiceHint serviceHint(InputStream in) {
        if (in == null) return ServiceHint.NONE;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = in.read(buffer, 0, Math.min(buffer.length, MAX_ERROR_BYTES + 1 - out.size()))) != -1) {
                if (out.size() + count > MAX_ERROR_BYTES) return ServiceHint.NONE;
                out.write(buffer, 0, count);
            }
            JSONObject error = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)).optJSONObject("error");
            if (error == null) return ServiceHint.NONE;
            if ("chat_completions_disabled".equals(error.opt("code"))) return ServiceHint.USE_RESPONSES;
            for (String field : new String[]{"code", "type"}) {
                switch (error.optString(field, "")) {
                    case "insufficient_quota":
                    case "insufficient_balance":
                    case "billing_hard_limit_reached": return ServiceHint.QUOTA;
                    case "model_not_found":
                    case "invalid_model":
                    case "unsupported_model": return ServiceHint.MODEL;
                    case "invalid_api_key": return ServiceHint.KEY;
                    case "rate_limit_exceeded": return ServiceHint.RATE_LIMIT;
                }
            }
        } catch (IOException | JSONException ignored) { /* Missing or untrusted diagnostics. */ }
        return ServiceHint.NONE;
    }

    public static final class TranslationException extends IOException {
        public final int status;
        public final long retryAfterMillis;
        public final ServiceHint hint;
        public final boolean retryable;

        public boolean requiresConfiguration() {
            return status == 401 || status == 402 || status == 403 || status == 404
                    || hint == ServiceHint.KEY || hint == ServiceHint.MODEL || hint == ServiceHint.QUOTA
                    || hint == ServiceHint.USE_RESPONSES;
        }

        public String guidance(boolean chinese) {
            if (hint == ServiceHint.QUOTA || status == 402)
                return chinese ? "服务额度不足，请检查余额或配额" : "Insufficient quota. Check your balance or quota.";
            if (hint == ServiceHint.MODEL)
                return chinese ? "模型不可用，请检查模型 ID 和权限" : "Model unavailable. Check the model ID and permissions.";
            if (hint == ServiceHint.KEY || status == 401)
                return chinese ? "鉴权失败，请检查 API Key" : "Authentication failed. Check the API key.";
            if (status == 403)
                return chinese ? "没有访问权限，请检查服务和模型权限" : "Access denied. Check service and model permissions.";
            if (status == 404)
                return chinese ? "接口或模型不存在，请检查 API 地址和模型 ID" : "Endpoint or model not found. Check the URL and model ID.";
            if (status == 429 || hint == ServiceHint.RATE_LIMIT)
                return chinese ? "请求过于频繁，请稍后重试" : "Too many requests. Try again later.";
            if (status == 408 || status == 504) return chinese ? "服务响应超时" : "Service timed out.";
            if (status >= 500) return chinese ? "服务暂不可用，请稍后重试" : "Service unavailable. Try again later.";
            if (status >= 300 && status < 400) return chinese ? "请使用重定向后的 API 地址" : "Use the final API URL.";
            if (status == 400 || status == 422)
                return chinese ? "请求参数不受支持，请检查接口和模型" : "Unsupported request. Check the endpoint and model.";
            if (status == 0 && retryable) return chinese ? "无法连接服务，请检查地址和网络" : "Cannot connect. Check the URL and network.";
            return null;
        }

        TranslationException(int status, String message, long retryAfterMillis) {
            this(status, message, retryAfterMillis, ServiceHint.NONE);
        }

        TranslationException(int status, String message, long retryAfterMillis, ServiceHint hint) {
            this(status, message, retryAfterMillis, hint, status == 408
                    || status == 429 && (hint == ServiceHint.NONE || hint == ServiceHint.RATE_LIMIT)
                    || status >= 500 && status <= 599);
        }

        TranslationException(int status, String message, long retryAfterMillis, ServiceHint hint, boolean retryable) {
            super(message);
            this.status = status;
            this.retryAfterMillis = retryAfterMillis;
            this.hint = hint;
            this.retryable = retryable;
        }
    }
}
