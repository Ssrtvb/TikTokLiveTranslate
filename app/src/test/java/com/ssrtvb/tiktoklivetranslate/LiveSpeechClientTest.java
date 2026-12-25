package com.ssrtvb.tiktoklivetranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class LiveSpeechClientTest {
    private static final byte[] WAV = wav();

    @Test public void postsOpenAiCompatibleMultipartAndReturnsRecognizedText() throws Exception {
        try (LocalServer server = new LocalServer(200, "{\"text\":\"  hello world  \"}")) {
            String result = LiveSpeechClient.transcribe(profile(server.base() + "/", "secret-token"), WAV, 2000);
            assertEquals("hello world", result);

            Request request = server.request();
            assertEquals("POST", request.method);
            assertEquals("/v1/audio/transcriptions", request.path);
            assertEquals("Bearer secret-token", request.headers.get("Authorization"));
            String contentType = request.headers.get("Content-Type");
            assertTrue(contentType.startsWith("multipart/form-data; boundary="));
            String boundary = contentType.substring(contentType.indexOf("boundary=") + "boundary=".length());
            String body = new String(request.body, StandardCharsets.ISO_8859_1);
            assertTrue(body.startsWith("--" + boundary + "\r\n"));
            assertTrue(body.contains("Content-Disposition: form-data; name=\"model\"\r\n\r\nwhisper-test\r\n"));
            assertTrue(body.contains("Content-Disposition: form-data; name=\"response_format\"\r\n\r\njson\r\n"));
            assertTrue(body.contains("name=\"file\"; filename=\"live.wav\"\r\nContent-Type: audio/wav\r\n\r\n"));
            assertTrue(contains(body, WAV));
            assertTrue(body.endsWith("\r\n--" + boundary + "--\r\n"));
        }
    }

    @Test public void longestCaptionClipReachesTheServerAsOneCompleteWav() throws Exception {
        AtomicReference<byte[]> clip = new AtomicReference<>();
        LiveSpeechBuffer buffer = new LiveSpeechBuffer(new LiveCaptionSpeakers(),
                (wav, speaker, key, canMerge) -> clip.set(wav));
        short[] voice = new short[LiveSpeechBuffer.BLOCK];
        Arrays.fill(voice, (short) 900);
        for (int i = 0; i < 400; i++) buffer.accept(voice, 20L * i, 20L * i);
        assertEquals(44 + 8 * 16000 * 2, clip.get().length);
        try (LocalServer server = new LocalServer(200, "{\"text\":\"full clip\"}")) {
            assertEquals("full clip", LiveSpeechClient.transcribe(profile(server.base(), ""), clip.get(), 3000));
            Request request = server.request();
            String body = new String(request.body, StandardCharsets.ISO_8859_1);
            String sent = new String(clip.get(), StandardCharsets.ISO_8859_1);
            assertTrue(body.contains(sent));
            assertEquals(body.indexOf(sent), body.lastIndexOf(sent));
        }
    }

    @Test public void silentServerReportsAResponseTimeoutWithoutItsAddress() throws Exception {
        // Listen so TCP succeeds, but never reply to the small request.
        try (ServerSocket silent = new ServerSocket()) {
            silent.bind(new InetSocketAddress("127.0.0.1", 0));
            String base = "http://127.0.0.1:" + silent.getLocalPort() + "/v1";
            try {
                LiveSpeechClient.transcribe(profile(base, "test-key"), WAV, 500);
                fail("Expected the response to time out");
            } catch (LiveSpeechClient.Timeout timeout) {
                assertEquals(LiveSpeechClient.Stage.RESPONSE, timeout.stage);
                assertFalse(timeout.getMessage().contains("127.0.0.1"));
                assertFalse(timeout.getMessage().contains("test-key"));
            }
        }
    }

    @Test public void omitsAuthorizationWhenSpeechServiceHasNoKey() throws Exception {
        try (LocalServer server = new LocalServer(200, "{\"text\":\" recognised \"}")) {
            assertEquals("recognised", LiveSpeechClient.transcribe(profile(server.base(), ""), WAV, 2000));
            assertFalse(server.request().headers.containsKey("Authorization"));
        }
    }

    @Test public void reportsNonSuccessStatusWithoutLeakingResponseBody() throws Exception {
        try (LocalServer server = new LocalServer(401, "sensitive detail")) {
            try {
                LiveSpeechClient.transcribe(profile(server.base(), "not-a-real-key"), WAV, 2000);
                fail("Expected non-success status to fail");
            } catch (IOException expected) {
                assertEquals("Speech API returned HTTP 401", expected.getMessage());
                assertFalse(expected.getMessage().contains("sensitive detail"));
            }
            server.request();
        }
    }

    @Test public void quotaAndRateLimitHaveDifferentRecoveryAndSafeMessages() throws Exception {
        for (String code : new String[]{"insufficient_quota", "rate_limit_exceeded", "unknown_code"}) {
            String body = "{\"error\":{\"code\":\"" + code + "\",\"message\":\"private diagnostic\"}}";
            try (LocalServer server = new LocalServer(429, body)) {
                try {
                    LiveSpeechClient.transcribe(profile(server.base(), "secret-token"), WAV, 2000);
                    fail("non-success status should fail");
                } catch (AiTranslationClient.TranslationException failure) {
                    boolean quota = "insufficient_quota".equals(code);
                    assertEquals(quota, failure.requiresConfiguration());
                    assertEquals(!quota, RetryPolicy.retryable(failure));
                    String message = LiveSpeechClient.failure(failure, true);
                    assertTrue(message.contains(quota ? "额度不足" : "请求过于频繁"));
                    assertFalse(message.contains("private diagnostic"));
                    assertFalse(message.contains("secret-token"));
                }
            }
        }
    }

    @Test public void distinguishesMissingModelAndWrongEndpoint() throws Exception {
        for (String body : new String[]{"{\"error\":{\"code\":\"model_not_found\"}}", "<html>missing</html>"}) {
            try (LocalServer server = new LocalServer(404, body)) {
                try {
                    LiveSpeechClient.transcribe(profile(server.base(), ""), WAV, 2000);
                    fail("missing model or API should fail");
                } catch (AiTranslationClient.TranslationException failure) {
                    assertTrue(failure.requiresConfiguration());
                    String message = LiveSpeechClient.failure(failure, true);
                    assertTrue(message.contains(body.startsWith("{") ? "模型不可用" : "API 地址"));
                }
            }
        }
    }

    @Test public void invalidSuccessBodyDoesNotMasqueradeAsSilence() throws Exception {
        for (String body : new String[]{"{}", "{\"text\":null}", "{\"text\":[1]}", "invalid"}) {
            try (LocalServer server = new LocalServer(200, body)) {
                try {
                    LiveSpeechClient.transcribe(profile(server.base(), ""), WAV, 2000);
                    fail("invalid transcript should fail");
                } catch (IOException error) {
                    assertTrue(LiveSpeechClient.failure(error, true).contains("格式异常"));
                }
            }
        }
        try (LocalServer server = new LocalServer(200, "{\"text\":\"\"}")) {
            assertEquals("", LiveSpeechClient.transcribe(profile(server.base(), ""), WAV, 2000));
        }
    }

    @Test public void rejectsOversizedSpeechResponse() throws Exception {
        StringBuilder response = new StringBuilder("{\"text\":\"");
        while (response.length() <= 65 * 1024) response.append('x');
        response.append("\"}");
        try (LocalServer server = new LocalServer(200, response.toString())) {
            try {
                LiveSpeechClient.transcribe(profile(server.base(), ""), WAV, 2000);
                fail("Expected oversized response to fail");
            } catch (IOException expected) {
                assertEquals("Speech API response is too large", expected.getMessage());
            }
            server.request();
        }
    }

    @Test public void rejectsInvalidArgumentsBeforeOpeningConnection() throws Exception {
        try (LocalServer server = new LocalServer(200, "{\"text\":\"unused\"}")) {
            for (byte[] wav : new byte[][] {null, new byte[47]}) {
                try {
                    LiveSpeechClient.transcribe(profile(server.base(), ""), wav, 2000);
                    fail("Expected invalid wav to fail");
                } catch (IOException expected) {
                    assertEquals("Speech API is not configured", expected.getMessage());
                }
            }
            assertEquals(null, server.requestIfPresent());
        }
    }

    private static AiTranslationSettings.Profile profile(String baseUrl, String key) {
        return new AiTranslationSettings.Profile("speech-test", "Speech test", AiTranslationSettings.OPENAI,
                baseUrl, "whisper-test", key);
    }

    private static byte[] wav() {
        byte[] bytes = new byte[48];
        byte[] header = new byte[] {'R','I','F','F', 40,0,0,0, 'W','A','V','E', 'f','m','t',' ',
                16,0,0,0, 1,0,1,0, (byte) 0x80,0x3e,0,0, 0,0x7d,0,0, 2,0,16,0, 'd','a','t','a',4,0,0,0};
        System.arraycopy(header, 0, bytes, 0, header.length);
        return bytes;
    }

    private static boolean contains(String haystack, byte[] needle) {
        byte[] bytes = haystack.getBytes(StandardCharsets.ISO_8859_1);
        outer: for (int offset = 0; offset <= bytes.length - needle.length; offset++) {
            for (int index = 0; index < needle.length; index++) {
                if (bytes[offset + index] != needle[index]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static final class LocalServer implements AutoCloseable {
        private final ServerSocket listener;
        private final Thread worker;
        private final CountDownLatch complete = new CountDownLatch(1);
        private final AtomicReference<Request> request = new AtomicReference<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile Socket connected;
        private volatile boolean closing;
        private final int status;
        private final byte[] response;

        LocalServer(int status, String response) throws IOException {
            this.status = status;
            this.response = response.getBytes(StandardCharsets.UTF_8);
            listener = new ServerSocket();
            listener.bind(new InetSocketAddress("127.0.0.1", 0));
            worker = new Thread(this::serve, "live-speech-http-fixture");
            worker.setDaemon(true);
            worker.start();
        }

        String base() { return "http://127.0.0.1:" + listener.getLocalPort() + "/v1"; }

        private void serve() {
            try (Socket socket = listener.accept()) {
                connected = socket;
                socket.setSoTimeout(3000);
                request.set(readRequest(socket.getInputStream()));
                String reason = status == 200 ? "OK" : "Unauthorized";
                String headers = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: application/json\r\n"
                        + "Content-Length: " + response.length + "\r\nConnection: close\r\n\r\n";
                socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().write(response);
                socket.getOutputStream().flush();
            } catch (Throwable error) {
                if (!closing) failure.set(error);
            } finally { complete.countDown(); }
        }

        Request request() throws Exception {
            assertTrue("HTTP request was not received", complete.await(3, TimeUnit.SECONDS));
            if (failure.get() != null) throw new AssertionError("HTTP fixture failed", failure.get());
            Request value = request.get();
            if (value == null) throw new AssertionError("HTTP fixture received no request");
            return value;
        }

        Request requestIfPresent() { return request.get(); }

        @Override public void close() throws Exception {
            closing = true;
            listener.close();
            Socket socket = connected;
            if (socket != null) socket.close();
            worker.join(2000);
            if (worker.isAlive()) throw new AssertionError("HTTP fixture did not stop");
            if (failure.get() != null) throw new AssertionError("HTTP fixture failed", failure.get());
        }
    }

    private static Request readRequest(InputStream input) throws IOException {
        String[] line = line(input).split(" ", 3);
        if (line.length != 3) throw new IOException("Invalid request line");
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String header; !(header = line(input)).isEmpty();) {
            int separator = header.indexOf(':');
            if (separator < 1) throw new IOException("Invalid header");
            headers.put(header.substring(0, separator), header.substring(separator + 1).trim());
        }
        int length;
        try { length = Integer.parseInt(headers.getOrDefault("Content-Length", "-1")); }
        catch (NumberFormatException error) { throw new IOException("Invalid Content-Length", error); }
        if (length < 0 || length > 2 * 1024 * 1024) throw new IOException("Invalid request body size");
        byte[] body = new byte[length];
        for (int offset = 0; offset < length;) {
            int count = input.read(body, offset, length - offset);
            if (count < 0) throw new IOException("Truncated request body");
            offset += count;
        }
        return new Request(line[0], line[1], headers, body);
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int value; (value = input.read()) != '\n';) {
            if (value < 0 || bytes.size() > 16 * 1024) throw new IOException("Invalid HTTP line");
            if (value != '\r') bytes.write(value);
        }
        return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static final class Request {
        final String method, path;
        final Map<String, String> headers;
        final byte[] body;
        Request(String method, String path, Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body;
        }
    }
}
