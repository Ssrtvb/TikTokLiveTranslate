package com.ssrtvb.tiktoklivetranslate.caption;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.translation.ServiceRequest;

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
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** OpenAI-compatible speech-to-text request. The selected caption model translates its result. */
public final class LiveSpeechClient {
    private LiveSpeechClient() { }

    public static final int TIMEOUT_MILLIS = 20000;

    public static final class EmptyTranscript extends IOException { }

    private static final class InvalidResponse extends IOException {
        InvalidResponse(String message) { super(message); }
    }

    public static String failure(Throwable error, boolean chinese) {
        if (error instanceof AiTranslationClient.TranslationException) {
            AiTranslationClient.TranslationException failure = (AiTranslationClient.TranslationException) error;
            String message = failure.guidance(chinese);
            return (message == null ? (chinese ? "请求失败" : "Request failed") : message)
                    + " (HTTP " + failure.status + ")";
        }
        if (error instanceof Timeout && chinese) return ((Timeout) error).stage.message;
        if (error instanceof SocketTimeoutException) return chinese ? "语音识别超时" : "Speech recognition timed out.";
        if (error instanceof EmptyTranscript) return chinese ? "未识别出测试语音，请检查模型" : "No speech recognized. Check the model.";
        if (error instanceof InvalidResponse) return chinese ? "识别结果格式异常，请检查接口和模型" : "Invalid transcription response. Check the endpoint and model.";
        if (error instanceof javax.net.ssl.SSLException) return chinese ? "安全连接失败，请检查证书" : "TLS failed. Check the certificate.";
        if (error instanceof IOException) return chinese ? "无法连接语音服务，请检查地址和网络" : "Cannot connect. Check the URL and network.";
        return chinese ? "语音识别暂时失败" : "Speech recognition failed.";
    }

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

    static String recognize(AiTranslationSettings.Profile speech, byte[] wav) throws IOException {
        long duration = Math.max(0, wav.length - 44) * 1000L / (2 * LiveSpeechBuffer.RATE);
        return new ServiceRequest(ApiUsage.Source.SPEECH, speech).execute(TIMEOUT_MILLIS, duration,
                (model, budget, sending) -> transcribe(model, wav, budget, sending));
    }

    public static String transcribe(AiTranslationSettings.Profile speech, byte[] wav, int timeoutMillis) throws IOException {
        return transcribe(speech, wav, timeoutMillis, () -> { });
    }

    private static String transcribe(AiTranslationSettings.Profile speech, byte[] wav, int timeoutMillis,
                                     Runnable sending) throws IOException {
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
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> deadline = AiTranslationClient.disconnectAfter(connection, timeoutMillis, timedOut);
        Stage stage = Stage.CONNECT;
        try {
            sending.run();
            try (OutputStream output = connection.getOutputStream()) {
                stage = Stage.UPLOAD;
                body.writeTo(output);
            }
            stage = Stage.RESPONSE;
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw AiTranslationClient.httpFailure(connection, status, "Speech API returned HTTP " + status, false);
            }
            try (InputStream input = connection.getInputStream()) {
                final String result;
                try {
                    Object text = new JSONObject(read(input)).opt("text");
                    if (!(text instanceof String)) throw new InvalidResponse("Speech API returned no text field");
                    result = ((String) text).trim();
                } catch (org.json.JSONException error) {
                    throw new InvalidResponse("Speech API returned invalid JSON");
                }
                if (result.length() > 4096) throw new InvalidResponse("Speech API response is too long");
                if (timedOut.get()) throw new Timeout(stage);
                return result;
            }
        } catch (IOException error) {
            // A deadline disconnect may surface as a closed socket rather than a read timeout.
            if (timedOut.get() || error instanceof SocketTimeoutException) throw new Timeout(stage);
            throw error;
        } finally {
            deadline.cancel(false);
            connection.disconnect();
        }
    }

    private static void write(ByteArrayOutputStream output, String value) throws IOException {
        output.write(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (output.size() + count > 64 * 1024) throw new InvalidResponse("Speech API response is too large");
            output.write(buffer, 0, count);
        }
        return output.toString("UTF-8");
    }
}
