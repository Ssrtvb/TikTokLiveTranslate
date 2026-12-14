package com.ssrtvb.tiktoklivetranslate;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded model discovery against the configured service; no model ID is required. */
final class AiModelCatalog {
    private static final int TIMEOUT_MS = 15_000;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_MODELS = 2000;
    private static final int MAX_PAGES = 20;
    private static final ScheduledThreadPoolExecutor DEADLINES = deadlines();

    private AiModelCatalog() { }

    static List<String> fetch(AiTranslationSettings.Profile profile) throws IOException {
        if (profile == null || !header(profile.apiKey, 8192) || !header(profile.userAgent, 256)) {
            throw error(0, "Invalid model service configuration");
        }
        boolean gemini = "gemini".equals(profile.protocol);
        boolean claude = "claude".equals(profile.protocol);
        if ((gemini || claude) && profile.apiKey.isEmpty()) throw error(0, "An API key is required to fetch models");
        URL endpoint = endpoint(profile);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
        LinkedHashSet<String> models = new LinkedHashSet<>();
        Set<String> cursors = new HashSet<>();
        String cursor = "";
        for (int page = 0; page < MAX_PAGES; page++) {
            String query = gemini ? "pageSize=1000" : claude ? "limit=1000" : "";
            if (!cursor.isEmpty()) {
                if (!query.isEmpty()) query += "&";
                query += (gemini ? "pageToken=" : "after_id=") + URLEncoder.encode(cursor, "UTF-8");
            }
            URL next = new URL(endpoint.toExternalForm() + (query.isEmpty() ? "" : "?" + query));
            JSONObject json = get(next, profile, deadline);
            try {
                JSONArray values = json.getJSONArray(gemini ? "models" : "data");
                for (int index = 0; index < values.length(); index++) {
                    JSONObject value = values.getJSONObject(index);
                    if (gemini) {
                        JSONArray methods = value.optJSONArray("supportedGenerationMethods");
                        if (methods != null && !contains(methods, "generateContent")) continue;
                    }
                    String id = value.optString(gemini ? "name" : "id", "").trim();
                    if (id.isEmpty() || id.length() > 256 || id.chars().anyMatch(Character::isISOControl)) continue;
                    models.add(id);
                    if (models.size() > MAX_MODELS) throw error(0, "The model catalog is too large; enter a model ID manually");
                }
                if (gemini) cursor = json.optString("nextPageToken", "");
                else if (json.optBoolean("has_more", false)) {
                    cursor = json.optString("last_id", "");
                    if (cursor.isEmpty() && values.length() > 0) cursor = values.getJSONObject(values.length() - 1).optString("id", "");
                    if (cursor.isEmpty()) throw error(0, "The model service returned invalid pagination");
                } else cursor = "";
                if (cursor.isEmpty()) return new ArrayList<>(models);
                if (cursor.length() > 4096 || !cursors.add(cursor)) throw error(0, "The model service returned invalid pagination");
            } catch (JSONException malformed) { throw error(0, "The model service returned an invalid response"); }
        }
        throw error(0, "The model catalog has too many pages; enter a model ID manually");
    }

    /** Derive a sibling /models endpoint without copying operation queries or user info. */
    static URL endpoint(AiTranslationSettings.Profile profile) throws IOException {
        try {
            String protocol = profile.protocol;
            String base = profile.baseUrl;
            if (base.isEmpty()) {
                if ("openai".equals(protocol) || "openai_responses".equals(protocol)) base = "https://api.openai.com/v1";
                else if ("claude".equals(protocol)) base = "https://api.anthropic.com/v1";
                else if ("gemini".equals(protocol)) base = "https://generativelanguage.googleapis.com/v1beta";
                else throw new IllegalArgumentException();
            }
            URI uri = new URI(base);
            boolean geminiStreamQuery = "gemini".equals(protocol) && "alt=sse".equals(uri.getRawQuery())
                    && uri.getRawPath() != null && uri.getRawPath().endsWith(":streamGenerateContent");
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || (uri.getRawQuery() != null && !geminiStreamQuery) || uri.getRawFragment() != null
                    || base.length() > 2048 || base.chars().anyMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c))) {
                throw new IllegalArgumentException();
            }
            String path = uri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if ("openai".equals(protocol) || "openai_responses".equals(protocol)) {
                if (path.endsWith("/chat/completions")) path = path.substring(0, path.length() - "/chat/completions".length());
                else if (path.endsWith("/responses")) path = path.substring(0, path.length() - "/responses".length());
            } else if ("claude".equals(protocol)) {
                if (path.endsWith("/messages")) path = path.substring(0, path.length() - "/messages".length());
            } else if ("gemini".equals(protocol)) {
                int models = path.lastIndexOf("/models/");
                if (models >= 0 && (path.endsWith(":generateContent") || path.endsWith(":streamGenerateContent"))) path = path.substring(0, models);
            } else throw new IllegalArgumentException();
            if (path.isEmpty()) path = "gemini".equals(protocol) ? "/v1beta" : "/v1";
            if (!path.endsWith("/models")) path += "/models";
            return new URL(uri.getScheme() + "://" + uri.getRawAuthority() + path);
        } catch (java.net.URISyntaxException | IllegalArgumentException invalid) {
            throw error(0, "Invalid model service address");
        }
    }

    private static JSONObject get(URL url, AiTranslationSettings.Profile profile, long deadline) throws IOException {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remaining <= 0) throw new SocketTimeoutException("Fetching models timed out");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout((int) remaining);
        connection.setReadTimeout((int) remaining);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        if (!profile.userAgent.isEmpty()) connection.setRequestProperty("User-Agent", profile.userAgent);
        if ("claude".equals(profile.protocol)) {
            connection.setRequestProperty("x-api-key", profile.apiKey);
            connection.setRequestProperty("anthropic-version", "2023-06-01");
        } else if ("gemini".equals(profile.protocol)) connection.setRequestProperty("x-goog-api-key", profile.apiKey);
        else if (!profile.apiKey.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + profile.apiKey);
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> timer = DEADLINES.schedule(() -> { timedOut.set(true); connection.disconnect(); }, remaining, TimeUnit.MILLISECONDS);
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new AiTranslationClient.TranslationException(status, "Could not fetch models (HTTP " + status + ")",
                        status == 429 ? AiTranslationClient.retryAfter(connection.getHeaderField("Retry-After"), System.currentTimeMillis()) : 0);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > MAX_BYTES) throw error(0, "The model service response is too large");
                    bytes.write(buffer, 0, count);
                }
            }
            if (timedOut.get()) throw new SocketTimeoutException("Fetching models timed out");
            try { return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)); }
            catch (JSONException malformed) { throw error(0, "The model service returned an invalid response"); }
        } catch (IOException failure) {
            if (timedOut.get() || failure instanceof SocketTimeoutException) throw new SocketTimeoutException("Fetching models timed out");
            if (failure instanceof AiTranslationClient.TranslationException) throw failure;
            throw error(0, "Could not connect to the model service");
        } finally { timer.cancel(false); connection.disconnect(); }
    }

    private static boolean contains(JSONArray array, String wanted) {
        for (int i = 0; i < array.length(); i++) if (wanted.equals(array.optString(i))) return true;
        return false;
    }

    private static boolean header(String value, int limit) {
        return value != null && value.length() <= limit && !value.chars().anyMatch(Character::isISOControl);
    }

    private static AiTranslationClient.TranslationException error(int status, String message) {
        return new AiTranslationClient.TranslationException(status, message, 0);
    }

    private static ScheduledThreadPoolExecutor deadlines() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "tlt-model-timeouts");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }
}
