package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class AiModelCatalogTest {
    private static AiTranslationSettings.Profile profile(String protocol, String base, String key) {
        // Discovery must work before a configuration has either a name or a model.
        return new AiTranslationSettings.Profile("discovery", "", protocol, base, "", key, "auto", "Catalog-Test/1");
    }

    @Test public void derivesCatalogFromOperationUrlsAndCustomVersionPaths() throws Exception {
        assertEquals("https://example.test/proxy/v7/models", AiModelCatalog.endpoint(profile("openai", "https://example.test/proxy/v7/chat/completions/", "")).toString());
        assertEquals("https://example.test/proxy/v7/models", AiModelCatalog.endpoint(profile("openai_responses", "https://example.test/proxy/v7/responses", "")).toString());
        assertEquals("https://example.test/v1/models", AiModelCatalog.endpoint(profile("claude", "https://example.test/v1/messages", "key")).toString());
        assertEquals("https://example.test/v1beta/models", AiModelCatalog.endpoint(profile("gemini", "https://example.test/v1beta/models/gemini-test:generateContent", "key")).toString());
        assertEquals("https://example.test/v1beta/models", AiModelCatalog.endpoint(profile("gemini", "https://example.test/v1beta/models/gemini-test:streamGenerateContent?alt=sse", "key")).toString());
        assertThrows(IOException.class, () -> AiModelCatalog.endpoint(profile("gemini", "https://example.test/v1beta/models/gemini-test:generateContent?alt=sse", "key")));
        assertThrows(IOException.class, () -> AiModelCatalog.endpoint(profile("gemini", "https://example.test/v1beta/models/gemini-test:streamGenerateContent?key=secret", "key")));
        assertEquals("https://example.test/v1beta/models", AiModelCatalog.endpoint(profile("gemini", "https://example.test/", "key")).toString());
        assertEquals("https://api.openai.com/v1/models", AiModelCatalog.endpoint(profile("openai_responses", "", "")).toString());
    }

    @Test public void openAiListsWithoutModelOrKeyAndDeduplicates() throws Exception {
        try (Mock server = new Mock(response(200, json("{'data':[{'id':'alpha'},{'id':'alpha'},{'id':'beta'},{'id':''}]}")))) {
            assertEquals(Arrays.asList("alpha", "beta"), AiModelCatalog.fetch(profile("openai", server.url() + "/v1", "")));
            server.assertHealthy();
            assertEquals("GET /v1/models HTTP/1.1", server.requests.get(0).line);
            assertEquals("Catalog-Test/1", server.requests.get(0).headers.get("User-Agent"));
            assertFalse(server.requests.get(0).headers.containsKey("Authorization"));
        }
    }

    @Test public void responsesUsesBearerAndSameModelsEndpoint() throws Exception {
        try (Mock server = new Mock(response(200, json("{'data':[]}")))) {
            assertEquals(Collections.emptyList(), AiModelCatalog.fetch(profile("openai_responses", server.url() + "/v1/responses", "secret")));
            server.assertHealthy();
            assertEquals("GET /v1/models HTTP/1.1", server.requests.get(0).line);
            assertEquals("Bearer secret", server.requests.get(0).headers.get("Authorization"));
        }
    }

    @Test public void claudePaginatesAtSameEndpointAndAuthenticatesEachPage() throws Exception {
        try (Mock server = new Mock(
                response(200, json("{'data':[{'id':'one'}],'has_more':true,'last_id':'cursor /?'}")),
                response(200, json("{'data':[{'id':'two'},{'id':'one'}],'has_more':false}")))) {
            assertEquals(Arrays.asList("one", "two"), AiModelCatalog.fetch(profile("claude", server.url() + "/v1/messages", "secret")));
            server.assertHealthy();
            assertEquals("GET /v1/models?limit=1000 HTTP/1.1", server.requests.get(0).line);
            assertEquals("GET /v1/models?limit=1000&after_id=cursor+%2F%3F HTTP/1.1", server.requests.get(1).line);
            for (Request request : server.requests) {
                assertEquals("secret", request.headers.get("x-api-key"));
                assertEquals("2023-06-01", request.headers.get("anthropic-version"));
                assertFalse(request.headers.containsKey("Authorization"));
            }
        }
    }

    @Test public void geminiPaginatesFiltersNonGeneratingModelsAndKeepsKeyOutOfUrl() throws Exception {
        try (Mock server = new Mock(
                response(200, json("{'models':[{'name':'models/chat','supportedGenerationMethods':['generateContent']},{'name':'models/embed','supportedGenerationMethods':['embedContent']}],'nextPageToken':'next token'}")),
                response(200, json("{'models':[{'name':'models/other','supportedGenerationMethods':['generateContent']}]}")))) {
            assertEquals(Arrays.asList("models/chat", "models/other"), AiModelCatalog.fetch(profile("gemini", server.url() + "/v1beta/models/old:generateContent", "private-key")));
            server.assertHealthy();
            assertEquals("GET /v1beta/models?pageSize=1000 HTTP/1.1", server.requests.get(0).line);
            assertEquals("GET /v1beta/models?pageSize=1000&pageToken=next+token HTTP/1.1", server.requests.get(1).line);
            for (Request request : server.requests) {
                assertEquals("private-key", request.headers.get("x-goog-api-key"));
                assertFalse(request.line.contains("private-key"));
            }
        }
    }

    @Test public void httpErrorsKeepStatusAndNeverExposeProviderBodyOrRedirect() throws Exception {
        try (Mock server = new Mock("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:1/secret\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")) {
            try { AiModelCatalog.fetch(profile("openai", server.url(), "private-key")); fail("Expected redirect rejection"); }
            catch (AiTranslationClient.TranslationException error) {
                assertEquals(302, error.status);
                assertFalse(error.getMessage().contains("secret"));
                assertFalse(error.getMessage().contains("127.0.0.1"));
            }
            server.assertHealthy();
        }
        try (Mock server = new Mock(response(401, "private-key and user prompt"))) {
            try { AiModelCatalog.fetch(profile("openai", server.url(), "private-key")); fail("Expected authentication error"); }
            catch (AiTranslationClient.TranslationException error) {
                assertEquals(401, error.status);
                assertFalse(error.getMessage().contains("private-key"));
                assertFalse(error.getMessage().contains("user prompt"));
            }
            server.assertHealthy();
        }
    }

    @Test public void repeatedPaginationAndMalformedResponsesFailClearly() throws Exception {
        String page = response(200, json("{'data':[{'id':'same'}],'has_more':true,'last_id':'same'}"));
        try (Mock server = new Mock(page, page)) {
            try { AiModelCatalog.fetch(profile("claude", server.url(), "key")); fail("Expected cursor loop rejection"); }
            catch (AiTranslationClient.TranslationException error) { assertTrue(error.getMessage().contains("pagination")); }
            server.assertHealthy();
        }
        try (Mock server = new Mock(response(200, json("{'unexpected':[]}")))) {
            try { AiModelCatalog.fetch(profile("openai", server.url(), "")); fail("Expected invalid response"); }
            catch (AiTranslationClient.TranslationException error) { assertTrue(error.getMessage().contains("invalid response")); }
            server.assertHealthy();
        }
    }

    @Test public void unsafeAddressesAndHeadersAreRejectedBeforeConnecting() throws Exception {
        for (String url : Arrays.asList("file:///tmp/key", "https://user:secret@example.test/v1", "https://example.test/v1?key=secret", "https://example.test/v1#fragment")) {
            try { AiModelCatalog.endpoint(profile("openai", url, "")); fail("Expected invalid address"); }
            catch (AiTranslationClient.TranslationException error) { assertFalse(error.getMessage().contains("secret")); }
        }
        try { AiModelCatalog.fetch(profile("openai", "http://127.0.0.1:1", "bad\nheader")); fail("Expected invalid header"); }
        catch (AiTranslationClient.TranslationException error) { assertFalse(error.getMessage().contains("bad")); }
    }

    private static String json(String value) { return value.replace((char) 39, (char) 34); }

    private static String response(int status, String body) {
        return "HTTP/1.1 " + status + " Test\r\nContent-Type: application/json\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body;
    }

    private static final class Request {
        final String line;
        final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Request(String line) { this.line = line; }
    }

    /** Socket fixture works in plain unit tests without Android APIs. */
    private static final class Mock implements AutoCloseable {
        final ServerSocket listener = new ServerSocket(0);
        final List<Request> requests = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final CountDownLatch completed = new CountDownLatch(1);
        final Thread worker;

        Mock(String... responses) throws IOException {
            listener.setSoTimeout(3000);
            worker = new Thread(() -> {
                try {
                    for (String response : responses) {
                        try (Socket socket = listener.accept()) {
                            socket.setSoTimeout(3000);
                            InputStream input = socket.getInputStream();
                            Request request = new Request(line(input));
                            String header;
                            while (!(header = line(input)).isEmpty()) {
                                int colon = header.indexOf(':');
                                if (colon <= 0) throw new IOException("Invalid header");
                                request.headers.put(header.substring(0, colon), header.substring(colon + 1).trim());
                            }
                            requests.add(request);
                            socket.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                            socket.getOutputStream().flush();
                        }
                    }
                } catch (Throwable error) { failure.set(error); }
                finally { completed.countDown(); }
            }, "model-catalog-test");
            worker.setDaemon(true);
            worker.start();
        }

        String url() { return "http://127.0.0.1:" + listener.getLocalPort(); }
        void assertHealthy() throws Exception {
            assertTrue("Mock requests completed", completed.await(3, TimeUnit.SECONDS));
            if (failure.get() != null) throw new AssertionError("Mock failed", failure.get());
        }
        @Override public void close() throws IOException { listener.close(); worker.interrupt(); }
        private static String line(InputStream input) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int next;
            while ((next = input.read()) != -1) {
                if (next == '\n') return new String(bytes.toByteArray(), StandardCharsets.US_ASCII).replace("\r", "");
                bytes.write(next);
                if (bytes.size() > 8192) throw new IOException("Oversized header");
            }
            throw new IOException("Truncated request");
        }
    }
}
