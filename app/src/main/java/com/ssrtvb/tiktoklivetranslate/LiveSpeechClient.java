package com.ssrtvb.tiktoklivetranslate;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** OpenAI-compatible speech-to-text request. The selected caption model translates its result. */
final class LiveSpeechClient {
    private LiveSpeechClient() { }

    enum Stage {
        CONNECT("语音识别服务连接超时"), UPLOAD("语音上传超时"), RESPONSE("等待语音识别结果超时");

        final String message;
        Stage(String message) { this.message = message; }
    }

    static final class Timeout extends SocketTimeoutException {
        final Stage stage;
        Timeout(Stage stage) {
            super(stage.message);
            this.stage = stage;
        }
    }

    static String transcribe(AiTranslationSettings.Profile speech, byte[] wav, int timeoutMillis) throws IOException {
        if (speech == null || wav == null || wav.length < 48 || timeoutMillis <= 0) throw new IOException("Speech API is not configured");
        StringBuilder base = new StringBuilder(speech.baseUrl);
        while (base.length() > 0 && base.charAt(base.length() - 1) == '/') base.setLength(base.length() - 1);
        if (base.toString().endsWith("/chat/completions")) base.setLength(base.length() - "/chat/completions".length());
        URL address = new URL(base + "/audio/transcriptions");
        String boundary = "TLT" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 2048);
        write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n"
                + speech.model + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"response_format\"\r\n\r\njson\r\n"
                + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"live.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n");
        body.write(wav);
        write(body, "\r\n--" + boundary + "--\r\n");
        HttpURLConnection connection = (HttpURLConnection) address.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(timeoutMillis);
        connection.setReadTimeout(timeoutMillis);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (!speech.userAgent.isEmpty()) connection.setRequestProperty("User-Agent", speech.userAgent);
        if (!speech.apiKey.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + speech.apiKey);
        connection.setFixedLengthStreamingMode(body.size());
        Stage stage = Stage.CONNECT;
        try {
            try (OutputStream output = connection.getOutputStream()) {
                stage = Stage.UPLOAD;
                body.writeTo(output);
            }
            stage = Stage.RESPONSE;
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Speech API returned HTTP " + status);
            try (InputStream input = connection.getInputStream()) {
                final String result;
                try {
                    result = new JSONObject(read(input)).optString("text", "").trim();
                } catch (org.json.JSONException error) {
                    throw new IOException("Speech API returned invalid JSON", error);
                }
                if (result.length() > 4096) throw new IOException("Speech API response is too long");
                return result;
            }
        } catch (SocketTimeoutException timeout) {
            // The original network error can contain the API address. Report only the phase.
            throw new Timeout(stage);
        } finally { connection.disconnect(); }
    }

    private static void write(ByteArrayOutputStream output, String value) throws IOException {
        output.write(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (output.size() + count > 64 * 1024) throw new IOException("Speech API response is too large");
            output.write(buffer, 0, count);
        }
        return output.toString("UTF-8");
    }
}
