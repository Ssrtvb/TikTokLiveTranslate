package com.ssrtvb.tiktoklivetranslate;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/** Exercises actual transport selection and provider completion boundaries with loopback fixtures. */
public class AiTranslationStreamingTest {
    private static final String[] PROTOCOLS = {"openai", "openai_responses", "claude", "gemini"};
    private static final Pattern MENTION = Pattern.compile("⟦M[0-9]+:[a-f0-9]{8}⟧");

    @Test public void everyWireModeUsesTheSameShortNonceAndOnlyActualPlaceholderInstructions() throws Exception {
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                JSONObject body = new JSONObject(request.body);
                String masked = userText(protocol, body);
                Matcher mention = MENTION.matcher(masked);
                Matcher emoji = Pattern.compile("⟦E[0-9]+:[a-f0-9]{8}⟧").matcher(masked);
                assertTrue(mention.find());
                assertTrue(emoji.find());
                assertEquals("⟦M0:", mention.group().substring(0, 4));
                assertEquals("⟦E1:", emoji.group().substring(0, 4));
                assertEquals(mention.group().substring(4, 12), emoji.group().substring(4, 12));
                String instruction = instruction(protocol, body);
                assertTrue(instruction.contains(mention.group()));
                assertTrue(instruction.contains(emoji.group()));
                assertTrue(instruction.contains("exactly once, unchanged"));
                assertFalse(instruction.contains("TPX"));
                assertFalse(request.body.contains("@Alice"));
                assertFalse(request.body.contains("[thanks]"));
                reply(socket, protocol, streaming, masked.replace("Hello", "Bonjour"));
            })) {
                assertEquals(protocol + "/" + streaming, "Bonjour @Alice [thanks]",
                        AiTranslationClient.translate(profile(protocol, server.base(), streaming),
                                "Hello @Alice [thanks]", "fr"));
            }
            JSONObject plain = new JSONObject(AiTranslationClient.request(
                    profile(protocol, "https://example.test/v1", streaming), "Hello everyone", "fr").json);
            assertFalse(protocol, instruction(protocol, plain).contains("opaque placeholders"));
            assertFalse(protocol, instruction(protocol, plain).contains("⟦"));
        }
    }

    @Test public void plainTextCannotAcceptInventedNewMarkerShapesInEitherWireMode() throws Exception {
        String[] invented = {"⟦M0:deadbeef⟧", "⟦E1:deadbeef⟧", "⟦X2:deadbeef⟧", "⟦m0:deadbeef⟧",
                "⟦M99:DEADBEEF⟧", "⟦M0:deadbeef", "⟦M0:", "⟦M", "M0:deadbeef⟧",
                "⟦0:deadbeef⟧", "⟦:deadbeef⟧", "⟦M_0:deadbeef⟧"};
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            for (String candidate : invented) {
                List<String> progress = new ArrayList<>();
                try (LocalServer server = new LocalServer((request, socket) ->
                        reply(socket, protocol, streaming, "Bonjour " + candidate))) {
                    assertThrows(protocol + "/" + streaming + "/" + candidate, IOException.class,
                            () -> AiTranslationClient.translate(profile(protocol, server.base(), streaming),
                                    "Hello everyone", "fr", new AiTranslationSettings.RequestOptions(null, 5),
                                    5000, progress::add));
                    for (String value : progress) {
                        assertFalse(protocol + ": " + value, value.contains("⟦"));
                        assertFalse(protocol + ": " + value, value.contains("⟧"));
                        assertFalse(protocol + ": " + value, value.contains("deadbeef"));
                    }
                }
            }
        }
    }

    @Test public void literalMarkerShapesRemainLiteralButCannotBeAddedOrRemoved() throws Exception {
        String literal = "⟦M0:deadbeef⟧";
        String original = "Hello " + literal + " " + literal + " @Alice";
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            for (int variant = 0; variant < 3; variant++) {
                int kind = variant;
                try (LocalServer server = new LocalServer((request, socket) -> {
                    String masked = userText(protocol, new JSONObject(request.body));
                    assertEquals(2, count(masked, literal));
                    assertFalse(masked.contains("@Alice"));
                    String translated = masked.replace("Hello", "Bonjour");
                    if (kind == 1) translated += " " + literal;
                    if (kind == 2) translated = translated.replaceFirst(Pattern.quote(literal), "");
                    reply(socket, protocol, streaming, translated);
                })) {
                    if (kind == 0) {
                        assertEquals(protocol, original.replace("Hello", "Bonjour"), AiTranslationClient.translate(
                                profile(protocol, server.base(), streaming), original, "fr"));
                    } else {
                        assertThrows(protocol + "/" + streaming + "/" + kind, IOException.class,
                                () -> AiTranslationClient.translate(profile(protocol, server.base(), streaming), original, "fr"));
                    }
                }
            }
        }
    }

    @Test public void oldMarkerWordsAndUsernameRemainOrdinaryTextAcrossBothWireModes() throws Exception {
        String original = "Hello tpx_mention tpx_emoji @TPX_MENTION_0_END my email is apple@orange.com";
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                String masked = userText(protocol, new JSONObject(request.body));
                assertTrue(masked.contains("tpx_mention tpx_emoji"));
                assertTrue(masked.contains("apple@orange.com"));
                assertFalse(masked.contains("@TPX_MENTION_0_END"));
                reply(socket, protocol, streaming, masked.replace("Hello", "Bonjour"));
            })) {
                assertEquals(protocol, original.replace("Hello", "Bonjour"), AiTranslationClient.translate(
                        profile(protocol, server.base(), streaming), original, "fr"));
            }
            try (LocalServer server = new LocalServer((request, socket) ->
                    reply(socket, protocol, streaming, "Bonjour @TPX_MENTION_0_END"))) {
                assertEquals(protocol, "Bonjour @TPX_MENTION_0_END", AiTranslationClient.translate(
                        profile(protocol, server.base(), streaming), "Hello everyone", "fr"));
            }
        }
    }

    @Test public void unbracketedClockLikeTextRemainsOrdinaryAcrossBothWireModes() throws Exception {
        String translated = "Bonjour M0:30 and E1:12345678 in the transcript";
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            try (LocalServer server = new LocalServer((request, socket) ->
                    reply(socket, protocol, streaming, translated))) {
                assertEquals(protocol + "/" + streaming, translated, AiTranslationClient.translate(
                        profile(protocol, server.base(), streaming), "Hello everyone", "fr"));
            }
        }
    }

    @Test public void streamingHoldsOnlyAnAmbiguousUnbracketedTailUntilItsBoundaryArrives() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> progress = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> {
                List<String> pieces = Arrays.asList("Bonjour ", "M0:", "30", " at ", "12:30");
                send(socket, "text/event-stream", stream(protocol, pieces), true);
            })) {
                assertEquals(protocol, "Bonjour M0:30 at 12:30", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello everyone", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, progress::add));
            }
            assertFalse(protocol, progress.isEmpty());
            assertTrue(protocol, progress.stream().anyMatch(value -> value.contains("Bonjour")));
            assertTrue(protocol, progress.stream().anyMatch(value -> value.contains("M0:30")));
        }
    }


    @Test public void bracketedProseAndOverlappingMarkerLikeUsernamesRemainOrdinaryInput() throws Exception {
        String[] originals = {"Hello ⟦hello world⟧ at 12:30", "Hello ⟦ hello world ⟧ at 12:30", "Hello @M0:deadbeef⟧",
                "Hello ⟦M0:@Alice⟧", "Hello ⟦M0:deadbeef⟧ @Alice"};
        for (String protocol : PROTOCOLS) for (boolean streaming : new boolean[]{false, true}) {
            for (String original : originals) {
                try (LocalServer server = new LocalServer((request, socket) -> {
                    String masked = userText(protocol, new JSONObject(request.body));
                    reply(socket, protocol, streaming, masked.replace("Hello", "Bonjour"));
                })) {
                    assertEquals(protocol + "/" + streaming + "/" + original,
                            original.replace("Hello", "Bonjour"), AiTranslationClient.translate(
                                    profile(protocol, server.base(), streaming), original, "fr"));
                }
            }
        }
    }

    @Test public void whitespaceAfterMarkerOpeningNeverLeaksItsPrefixIntoProgress() throws Exception {
        for (String protocol : PROTOCOLS) for (String candidate : new String[]{
                "⟦ M0:deadbeef⟧", "⟦\tE1:deadbeef⟧", "⟦ \nX2:deadbeef⟧"}) {
            assertRejectedBeforePreview(protocol, singleCharacters(candidate));
        }
    }

    @Test public void damagedLabelsStayHiddenBeforeTheNonceIdentifiesTheMarker() throws Exception {
        for (String protocol : PROTOCOLS) {
            assertRejectedBeforePreview(protocol, singleCharacters("⟦M-0:deadbeef⟧"));
            assertRejectedBeforePreview(protocol, Arrays.asList("⟦ \tE.", "1:", "DEADBEE", "F⟧"));
            assertRejectedBeforePreview(protocol, Arrays.asList("⟦unknown", "-type:12", "ab34", "cd⟧"));
        }
    }

    @Test public void streamingReleasesBracketedProseAndCompleteOriginalLiterals() throws Exception {
        String literal = "⟦M-0:deadbeef⟧";
        String prose = "Bonjour ⟦texte libre⟧ ⟦note:cafe⟧";
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            List<String> pieces = new ArrayList<>(Arrays.asList("Bonjour ⟦tex", "te libre⟧ ⟦note:ca", "fe⟧ "));
            pieces.addAll(singleCharacters(literal));
            pieces.add(" !");
            try (LocalServer server = new LocalServer((request, socket) ->
                    send(socket, "text/event-stream", stream(protocol, pieces), true))) {
                assertEquals(protocol, prose + " " + literal + " !", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello ⟦free text⟧ ⟦note:cafe⟧ " + literal + " !", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
            }
            assertTrue(protocol, updates.contains(prose));
            assertTrue(protocol, updates.contains(prose + " " + literal));
            for (String value : updates) {
                if (value.startsWith(prose + " ")) assertTrue(protocol + ": " + value, value.contains(literal));
            }
        }
    }

    private static List<String> singleCharacters(String text) {
        List<String> pieces = new ArrayList<>();
        text.codePoints().forEach(point -> pieces.add(new String(Character.toChars(point))));
        return pieces;
    }

    private static void assertRejectedBeforePreview(String protocol, List<String> fragments) throws Exception {
        List<String> pieces = new ArrayList<>();
        pieces.add("Bonjour ");
        pieces.addAll(fragments);
        pieces.add(" 👋");
        List<String> updates = new ArrayList<>();
        String context = protocol + "/" + String.join("", fragments);
        try (LocalServer server = new LocalServer((request, socket) ->
                send(socket, "text/event-stream", stream(protocol, pieces), true))) {
            assertThrows(context, IOException.class, () -> AiTranslationClient.translate(
                    profile(protocol, server.base(), true), "Hello everyone", "fr",
                    new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
        }
        assertEquals(context, Collections.singletonList("Bonjour"), updates);
    }

    private static int count(String text, String needle) {
        int count = 0;
        for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) count++;
        return count;
    }

    private static String instruction(String protocol, JSONObject body) throws Exception {
        switch (protocol) {
            case "openai": return body.getJSONArray("messages").getJSONObject(0).getString("content");
            case "openai_responses": return body.getString("instructions");
            case "claude": return body.getString("system");
            case "gemini": return body.getJSONObject("systemInstruction").getJSONArray("parts")
                    .getJSONObject(0).getString("text");
            default: throw new IllegalArgumentException(protocol);
        }
    }

    private static void reply(Socket socket, String protocol, boolean streaming, String translated) throws Exception {
        List<String> pieces = new ArrayList<>();
        translated.codePoints().forEach(point -> pieces.add(new String(Character.toChars(point))));
        send(socket, streaming ? "text/event-stream" : "application/json",
                streaming ? stream(protocol, pieces) : completed(protocol, translated).toString(), true);
    }

    @Test public void eachProfileSelectsTheRequestedWireFormat() throws Exception {
        for (String protocol : PROTOCOLS) {
            for (boolean streaming : new boolean[]{false, true}) {
                AiTranslationClient.Request request = AiTranslationClient.request(
                        profile(protocol, "https://example.test/v1", streaming), "hello", "fr");
                JSONObject body = new JSONObject(request.json);
                assertEquals(protocol, streaming ? "text/event-stream" : "application/json",
                        request.headers.get("Accept"));
                if ("gemini".equals(protocol)) {
                    assertFalse(body.has("stream"));
                    assertEquals("https://example.test/v1/models/test-model:"
                            + (streaming ? "streamGenerateContent?alt=sse" : "generateContent"),
                            request.url.toString());
                } else {
                    assertEquals(protocol, streaming, body.getBoolean("stream"));
                }
                if ("openai_responses".equals(protocol)) assertFalse(body.getBoolean("store"));
            }
        }
    }

    @Test public void geminiCompleteOperationUrlsCanSwitchBothWays() throws Exception {
        String root = "https://example.test/v1beta/models/custom-model";
        for (String operation : new String[]{":generateContent", ":streamGenerateContent",
                ":streamGenerateContent?alt=sse"}) {
            for (boolean streaming : new boolean[]{false, true}) {
                assertEquals(root + (streaming ? ":streamGenerateContent?alt=sse" : ":generateContent"),
                        AiTranslationClient.endpoint(profile("gemini", root + operation, streaming)).toString());
            }
        }
        for (String query : new String[]{"?key=private", "?alt=sse&key=private", "?alt=json"}) {
            assertThrows(IllegalArgumentException.class, () -> AiTranslationClient.endpoint(
                    profile("gemini", root + ":streamGenerateContent" + query, true)));
        }
    }

    @Test public void allStreamsAssembleTextWithoutExposingReasoning() throws Exception {
        for (String protocol : PROTOCOLS) {
            assertEquals(protocol, "Bonjour 你好 👋", parse(protocol,
                    stream(protocol, Arrays.asList("Bonjour ", "你好 ", "👋"))));
        }
    }

    @Test public void utf8FragmentsBomCrLfAndMultilineDataAreAccepted() throws Exception {
        for (String protocol : PROTOCOLS) {
            String wire = "\uFEFF: keep-alive\n\n"
                    + stream(protocol, Arrays.asList("你好 ", "🌍"))
                    .replace("data: {", "data: {\ndata: ");
            byte[] bytes = wire.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
            InputStream fragmented = new ByteArrayInputStream(bytes) {
                @Override public synchronized int read(byte[] target, int offset, int length) {
                    return super.read(target, offset, Math.min(1, length));
                }
            };
            assertEquals(protocol, "你好 🌍", AiTranslationClient.parseStream(protocol, fragmented));
        }
    }

    @Test public void noProviderTreatsAnUnfinishedStreamAsACompletedTranslation() throws Exception {
        for (String protocol : PROTOCOLS) {
            String partial = partialStream(protocol, "partial");
            assertThrows(protocol, IOException.class, () -> parse(protocol, partial));
            String missingBoundary = stream(protocol, Collections.singletonList("partial")).stripTrailing();
            assertThrows(protocol, IOException.class, () -> parse(protocol, missingBoundary));
        }
    }

    @Test public void streamErrorsMalformedDataAndBlockedCompletionsAreRejected() throws Exception {
        for (String protocol : PROTOCOLS) {
            assertThrows(protocol, IOException.class, () -> parse(protocol, "data: not-json\n\n"));
            assertThrows(protocol, IOException.class, () -> parse(protocol,
                    event("error", new JSONObject().put("type", "error")
                            .put("error", new JSONObject().put("message", "private service detail")))));
        }
        for (String reason : new String[]{"length", "content_filter"}) {
            assertThrows(IOException.class, () -> parse("openai", chatChunk("partial", null, null)
                    + chatChunk(null, null, reason) + "data: [DONE]\n\n"));
        }
        assertThrows(IOException.class, () -> parse("openai", chatChunk(null, "blocked", null)
                + chatChunk(null, null, "stop") + "data: [DONE]\n\n"));
        for (String reason : new String[]{"max_tokens", "refusal", "pause_turn"}) {
            assertThrows(IOException.class, () -> parse("claude", claudeStart()
                    + claudeText(Collections.singletonList("partial")) + claudeEnd(reason)));
        }
        for (String reason : new String[]{"MAX_TOKENS", "SAFETY", "RECITATION"}) {
            assertThrows(IOException.class, () -> parse("gemini", geminiChunk("partial", false, reason)));
        }
        for (String type : new String[]{"response.failed", "response.incomplete", "response.refusal.delta"}) {
            assertThrows(IOException.class, () -> parse("openai_responses", event(type,
                    new JSONObject().put("type", type).put("delta", "partial"))));
        }
    }

    @Test public void reasoningOnlyCompletionsDoNotProduceTranslations() throws Exception {
        assertThrows(IOException.class, () -> parse("openai", chatChunk(null, null, null)
                + chatChunk(null, null, "stop") + "data: [DONE]\n\n"));
        assertThrows(IOException.class, () -> parse("claude", claudeStart() + claudeEnd("end_turn")));
        assertThrows(IOException.class, () -> parse("gemini", geminiChunk("private thoughts", true, "STOP")));
        JSONObject response = new JSONObject().put("status", "completed").put("output", new JSONArray()
                .put(new JSONObject().put("type", "reasoning").put("summary", new JSONArray()
                        .put(new JSONObject().put("text", "private thoughts")))));
        assertThrows(IOException.class, () -> parse("openai_responses", event("response.completed",
                new JSONObject().put("type", "response.completed").put("response", response))));
    }

    @Test public void claudeCannotCompleteWithAnUnclosedContentBlock() throws Exception {
        String text = claudeText(Collections.singletonList("partial"));
        String stop = event("content_block_stop", new JSONObject().put("type", "content_block_stop").put("index", 1));
        assertThrows(IOException.class, () -> parse("claude",
                claudeStart() + text.replace(stop, "") + claudeEnd("end_turn")));

        String thinkingStop = event("content_block_stop",
                new JSONObject().put("type", "content_block_stop").put("index", 0));
        assertThrows(IOException.class, () -> parse("claude",
                claudeStart().replace(thinkingStop, "") + text + claudeEnd("end_turn")));
    }

    @Test public void responseBudgetBoundsBothCommentsAndTranslationEvents() throws Exception {
        String oversized = "x".repeat(256 * 1024);
        for (String protocol : PROTOCOLS) {
            assertThrows(protocol, IOException.class, () -> parse(protocol,
                    ":" + oversized + "\n\n" + stream(protocol, Collections.singletonList("final"))));
            assertThrows(protocol, IOException.class,
                    () -> parse(protocol, stream(protocol, Collections.singletonList(oversized))));
        }
    }

    @Test public void actualHttpTranslationWorksWithBothTransportModesForEveryProvider() throws Exception {
        for (String protocol : PROTOCOLS) {
            for (boolean streaming : new boolean[]{false, true}) {
                try (LocalServer server = new LocalServer((request, socket) -> {
                    assertRequest(request, protocol, streaming);
                    String response = streaming ? stream(protocol, Arrays.asList("Bon", "jour 👋"))
                            : completed(protocol, "Bonjour 👋").toString();
                    send(socket, streaming ? "text/event-stream; charset=utf-8" : "application/json",
                            response, streaming);
                })) {
                    assertEquals(protocol + "/" + streaming, "Bonjour 👋", AiTranslationClient.translate(
                            profile(protocol, server.base(), streaming), "hello", "fr"));
                }
            }
        }
    }

    @Test public void everyProviderPublishesCumulativeTextBeforeItsCompletionEvent() throws Exception {
        for (String protocol : PROTOCOLS) {
            CountDownLatch receivedProgress = new CountDownLatch(1);
            AtomicBoolean terminalSent = new AtomicBoolean();
            List<String> updates = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> {
                String wire = stream(protocol, Arrays.asList("Bon", "jour"));
                int boundary = wire.indexOf("\n\n", wire.indexOf("\"Bon\"")) + 2;
                assertTrue(boundary > 1);
                byte[] first = wire.substring(0, boundary).getBytes(StandardCharsets.UTF_8);
                byte[] rest = wire.substring(boundary).getBytes(StandardCharsets.UTF_8);
                headers(socket, "text/event-stream", first.length + rest.length);
                socket.getOutputStream().write(first);
                socket.getOutputStream().flush();
                assertTrue("client waits for completion instead of publishing progress: " + protocol,
                        receivedProgress.await(2, TimeUnit.SECONDS));
                terminalSent.set(true);
                socket.getOutputStream().write(rest);
                socket.getOutputStream().flush();
            })) {
                String result = AiTranslationClient.translate(profile(protocol, server.base(), true), "hello", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, value -> {
                            updates.add(value);
                            if (updates.size() == 1) {
                                assertFalse(protocol, terminalSent.get());
                                assertEquals(protocol, "Bon", value);
                                receivedProgress.countDown();
                            }
                        });
                assertEquals(protocol, "Bonjour", result);
                assertFalse(updates.isEmpty());
                for (String value : updates) {
                    assertTrue(protocol + ": " + value, "Bonjour".startsWith(value));
                    assertFalse(value.contains("private"));
                }
            }
        }
    }

    @Test public void completeJsonResponsesDoNotPretendToHaveNetworkProgress() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> send(socket,
                    "application/json", completed(protocol, "Bonjour").toString(), true))) {
                assertEquals(protocol, "Bonjour", AiTranslationClient.translate(
                        profile(protocol, server.base(), false), "hello", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
                assertTrue(protocol, updates.isEmpty());
            }
        }
    }

    @Test public void provisionalTextNeverSubstitutesForAValidatedFinalResponse() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            assertThrows(protocol, IOException.class, () -> AiTranslationClient.parseStream(protocol,
                    new ByteArrayInputStream(partialStream(protocol, "partial").getBytes(StandardCharsets.UTF_8)),
                    updates::add));
            assertEquals(protocol, Collections.singletonList("partial"), updates);
        }
        List<String> updates = new ArrayList<>();
        String wire = event("response.output_text.delta", new JSONObject().put("type", "response.output_text.delta")
                .put("delta", "provisional")) + event("response.completed", new JSONObject()
                .put("type", "response.completed").put("response", completed("openai_responses", "final snapshot")));
        assertEquals("final snapshot", AiTranslationClient.parseStream("openai_responses",
                new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)), updates::add));
        assertEquals(Collections.singletonList("provisional"), updates);
    }

    @Test public void progressWithholdsIncompleteEmojiAndBinaryFormattingBlocks() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            String wire = stream(protocol, Arrays.asList("Hello \uD83D", "\uDE00", "\u2063",
                    "\u200B".repeat(16), "\u2063 world"))
                    .replace("\uD83D", "\\ud83d").replace("\uDE00", "\\ude00");
            assertEquals(protocol, "Hello 😀 world", AiTranslationClient.parseStream(protocol,
                    new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)), updates::add));
            assertFalse(updates.isEmpty());
            for (String value : updates) {
                assertFalse(protocol, Character.isHighSurrogate(value.charAt(value.length() - 1)));
                assertFalse(protocol, value.contains("\u200B"));
                assertFalse(protocol, value.contains("\u2063"));
                assertFalse(protocol, value.contains("private"));
            }
        }
    }

    @Test public void streamEnabledProfilesAcceptServicesReturningACompleteJsonResponse() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                assertRequest(request, protocol, true);
                send(socket, "application/json; charset=utf-8", completed(protocol, "Bonjour").toString(), false);
            })) {
                assertEquals(protocol, "Bonjour", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "hello", "fr"));
            }
        }
    }

    @Test public void completionDoesNotWaitForTheHttpConnectionToClose() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                byte[] body = stream(protocol, Collections.singletonList("Bonjour")).getBytes(StandardCharsets.UTF_8);
                headers(socket, "text/event-stream", body.length + 1000);
                socket.getOutputStream().write(body);
                socket.getOutputStream().flush();
                Thread.sleep(3000);
            })) {
                long before = System.nanoTime();
                assertEquals(protocol, "Bonjour", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "hello", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 2000));
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);
                assertTrue(protocol + " waited for HTTP EOF: " + elapsed, elapsed < 1500);
            }
        }
    }

    @Test public void streamingInlineChineseMentionsStayProtectedAndEmailsStayLiteral() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                String masked = userText(protocol, new JSONObject(request.body));
                Matcher mention = MENTION.matcher(masked);
                assertTrue(mention.find());
                String token = mention.group();
                assertFalse(mention.find());
                assertTrue(masked.contains("apple@orange.com"));
                assertFalse(masked.contains("@alice"));
                reply(socket, protocol, true, masked.replace("\\u4f60\\u597d", "Hello"));
            })) {
                assertEquals(protocol, "Hello@alice, contact apple@orange.com",
                        AiTranslationClient.translate(profile(protocol, server.base(), true),
                                "\\u4f60\\u597d@alice, contact apple@orange.com", "en"));
            }
        }
    }

    @Test public void mentionMarkersAcrossChunksAreRestoredAndBinaryZeroWidthBlocksAreRemoved() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                String masked = userText(protocol, new JSONObject(request.body));
                assertFalse(masked.contains("@Alice.Name_123"));
                Matcher matcher = MENTION.matcher(masked);
                assertTrue(matcher.find());
                String token = matcher.group();
                List<String> pieces = Arrays.asList("Bonjour " + token.substring(0, 7),
                        token.substring(7, token.length() - 4), token.substring(token.length() - 4)
                                + "\u2063" + "\u200B".repeat(16) + "\u2063 👋");
                send(socket, "text/event-stream", stream(protocol, pieces), true);
            })) {
                assertEquals(protocol, "Bonjour @Alice.Name_123 👋", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello @Alice.Name_123 👋", "fr"));
            }
        }
    }

    @Test public void nativeEmojiMarkersAcrossSingleCharacterChunksNeverLeakOrSplitCodes() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> {
                String masked = userText(protocol, new JSONObject(request.body));
                assertFalse(masked.contains("[thanks]"));
                Matcher emoji = Pattern.compile("⟦E[0-9]+:[a-f0-9]{8}⟧").matcher(masked);
                Matcher mention = MENTION.matcher(masked);
                assertTrue(emoji.find());
                assertTrue(mention.find());
                String translated = "Bonjour" + emoji.group() + "monde " + mention.group() + "!";
                List<String> pieces = new ArrayList<>();
                translated.codePoints().forEach(point -> pieces.add(new String(Character.toChars(point))));
                send(socket, "text/event-stream", stream(protocol, pieces), true);
            })) {
                assertEquals(protocol, "Bonjour[thanks]monde @Alice.Name_123!", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello[thanks]world @Alice.Name_123", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
                assertTrue(protocol, updates.contains("Bonjour[thanks]"));
                for (String value : updates) {
                    assertFalse(protocol, value.contains("⟦"));
                    assertFalse(protocol, value.contains("⟧"));
                    int bracket = value.indexOf('[');
                    if (bracket >= 0) assertTrue(protocol + ": " + value, value.startsWith("[thanks]", bracket));
                    int at = value.indexOf('@');
                    if (at >= 0) assertTrue(protocol, value.startsWith("@Alice.Name_123", at));
                }
            }
        }
    }

    @Test public void nativeEmojiCannotBeSilentlyTranslatedOrDroppedFromSuccessfulStreams() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                assertTrue(userText(protocol, new JSONObject(request.body)).contains("⟦E"));
                send(socket, "text/event-stream", stream(protocol, Arrays.asList("Bonjour ", "[谢谢]")), true);
            })) {
                assertThrows(protocol, IOException.class, () -> AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello [thanks]", "fr"));
            }
        }
    }

    @Test public void progressRestoresOnlyCompleteUsernamesAcrossSingleCharacterChunks() throws Exception {
        for (String protocol : PROTOCOLS) {
            List<String> updates = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> {
                Matcher matcher = MENTION.matcher(userText(protocol, new JSONObject(request.body)));
                assertTrue(matcher.find());
                String translated = "Bonjour " + matcher.group() + " 👋";
                List<String> pieces = new ArrayList<>();
                translated.codePoints().forEach(point -> pieces.add(new String(Character.toChars(point))));
                send(socket, "text/event-stream", stream(protocol, pieces), true);
            })) {
                assertEquals(protocol, "Bonjour @Alice.Name_123 👋", AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello @Alice.Name_123 👋", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
                assertTrue(protocol, updates.contains("Bonjour @Alice.Name_123"));
                for (String value : updates) {
                    assertFalse(protocol, value.contains("⟦"));
                    assertFalse(protocol, value.contains("⟧"));
                    int at = value.indexOf('@');
                    if (at >= 0) assertTrue(protocol, value.substring(at).startsWith("@Alice.Name_123"));
                }
            }
        }
    }

    @Test public void malformedOrDuplicatedMarkersNeverLeakIntoProgress() throws Exception {
        for (String protocol : PROTOCOLS) for (int variant = 0; variant < 5; variant++) {
            final int kind = variant;
            List<String> updates = new ArrayList<>();
            try (LocalServer server = new LocalServer((request, socket) -> {
                Matcher matcher = MENTION.matcher(userText(protocol, new JSONObject(request.body)));
                assertTrue(matcher.find());
                String token = matcher.group();
                String changed;
                switch (kind) {
                    case 0: changed = token.toLowerCase(java.util.Locale.ROOT); break;
                    case 1: changed = token + "X"; break;
                    case 2: changed = token + " " + token; break;
                    case 3: changed = "⟦M0:deadbeef⟧"; break;
                    default: changed = token.substring(1); break;
                }
                List<String> pieces = new ArrayList<>();
                pieces.add("Bonjour ");
                changed.codePoints().forEach(point -> pieces.add(new String(Character.toChars(point))));
                pieces.add(" 👋");
                send(socket, "text/event-stream", stream(protocol, pieces), true);
            })) {
                assertThrows(protocol + "/" + kind, IOException.class, () -> AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello @Alice.Name_123 👋", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 5000, updates::add));
                assertFalse(protocol, updates.isEmpty());
                for (String value : updates) {
                    assertFalse(protocol, value.contains("⟦"));
                    assertFalse(protocol, value.contains("⟧"));
                    int at = value.indexOf('@');
                    if (at >= 0) {
                        assertTrue(protocol, value.substring(at).startsWith("@Alice.Name_123"));
                        assertEquals(protocol, at, value.lastIndexOf('@'));
                    }
                }
            }
        }
    }

    @Test public void missingProtectedMentionsCannotBecomeSuccessfulStreamTranslations() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) ->
                    send(socket, "text/event-stream", stream(protocol, Collections.singletonList("Bonjour")), true))) {
                assertThrows(protocol, IOException.class, () -> AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "Hello @Alice", "fr"));
            }
        }
    }

    @Test public void interruptedHttpStreamsNeverReturnTheirPartialText() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) ->
                    send(socket, "text/event-stream", partialStream(protocol, "partial"), true))) {
                assertThrows(protocol, IOException.class, () -> AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "hello", "fr"));
            }
        }
    }

    @Test public void theTotalDeadlineStillBoundsAStreamThatNeverCompletes() throws Exception {
        for (String protocol : PROTOCOLS) {
            try (LocalServer server = new LocalServer((request, socket) -> {
                byte[] partial = partialStream(protocol, "partial").getBytes(StandardCharsets.UTF_8);
                headers(socket, "text/event-stream", partial.length + 1000);
                socket.getOutputStream().write(partial);
                socket.getOutputStream().flush();
                Thread.sleep(3000);
            })) {
                long before = System.nanoTime();
                assertThrows(protocol, SocketTimeoutException.class, () -> AiTranslationClient.translate(
                        profile(protocol, server.base(), true), "hello", "fr",
                        new AiTranslationSettings.RequestOptions(null, 5), 300));
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);
                assertTrue(protocol + " exceeded its remaining budget: " + elapsed, elapsed < 2000);
            }
        }
    }

    private static AiTranslationSettings.Profile profile(String protocol, String base, boolean streaming) {
        return new AiTranslationSettings.Profile("test", "Test", protocol, base, "test-model", "dummy-key",
                "auto", "", false, "", "auto", "{}", "{}", streaming);
    }

    private static String parse(String protocol, String wire) throws IOException {
        return AiTranslationClient.parseStream(protocol,
                new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)));
    }

    private static String event(String type, JSONObject data) {
        return (type.isEmpty() ? "" : "event: " + type + "\n") + "data: " + data + "\n\n";
    }

    private static String stream(String protocol, List<String> pieces) throws Exception {
        StringBuilder wire = new StringBuilder();
        switch (protocol) {
            case "openai":
                wire.append(chatChunk(null, null, null));
                for (String piece : pieces) wire.append(chatChunk(piece, null, null));
                return wire.append(chatChunk(null, null, "stop")).append("data: [DONE]\n\n").toString();
            case "openai_responses":
                for (String piece : pieces) wire.append(event("response.output_text.delta", new JSONObject()
                        .put("type", "response.output_text.delta").put("item_id", "message")
                        .put("output_index", 0).put("content_index", 0).put("delta", piece)));
                return wire.append(event("response.completed", new JSONObject().put("type", "response.completed")
                        .put("response", completed(protocol, String.join("", pieces))))).toString();
            case "claude":
                return claudeStart() + claudeText(pieces) + claudeEnd("end_turn");
            case "gemini":
                wire.append(geminiChunk("private thoughts", true, null));
                for (String piece : pieces) wire.append(geminiChunk(piece, false, null));
                return wire.append(geminiChunk("", false, "STOP")).toString();
            default: throw new IllegalArgumentException(protocol);
        }
    }

    private static String partialStream(String protocol, String text) throws Exception {
        switch (protocol) {
            case "openai": return chatChunk(text, null, null);
            case "openai_responses": return event("response.output_text.delta", new JSONObject()
                    .put("type", "response.output_text.delta").put("delta", text));
            case "claude": return claudeStart() + claudeText(Collections.singletonList(text));
            case "gemini": return geminiChunk(text, false, null);
            default: throw new IllegalArgumentException(protocol);
        }
    }

    private static String chatChunk(String text, String refusal, String finish) throws Exception {
        JSONObject delta = new JSONObject().put("reasoning_content", "private thoughts");
        if (text != null) delta.put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return event("", new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("index", 0).put("delta", delta).put("finish_reason", finish == null ? JSONObject.NULL : finish))));
    }

    private static String claudeStart() throws Exception {
        return event("message_start", new JSONObject().put("type", "message_start").put("message", new JSONObject()
                .put("id", "message").put("type", "message").put("role", "assistant")
                .put("content", new JSONArray()).put("stop_reason", JSONObject.NULL)))
                + event("content_block_start", new JSONObject().put("type", "content_block_start").put("index", 0)
                .put("content_block", new JSONObject().put("type", "thinking").put("thinking", "private")))
                + event("content_block_delta", new JSONObject().put("type", "content_block_delta").put("index", 0)
                .put("delta", new JSONObject().put("type", "thinking_delta").put("thinking", " thoughts")))
                + event("content_block_stop", new JSONObject().put("type", "content_block_stop").put("index", 0));
    }

    private static String claudeText(List<String> pieces) throws Exception {
        StringBuilder wire = new StringBuilder(event("content_block_start", new JSONObject()
                .put("type", "content_block_start").put("index", 1).put("content_block", new JSONObject()
                        .put("type", "text").put("text", ""))));
        for (String piece : pieces) wire.append(event("content_block_delta", new JSONObject()
                .put("type", "content_block_delta").put("index", 1)
                .put("delta", new JSONObject().put("type", "text_delta").put("text", piece))));
        return wire.append(event("content_block_stop", new JSONObject().put("type", "content_block_stop")
                .put("index", 1))).toString();
    }

    private static String claudeEnd(String reason) throws Exception {
        return event("message_delta", new JSONObject().put("type", "message_delta")
                .put("delta", new JSONObject().put("stop_reason", reason).put("stop_sequence", JSONObject.NULL)))
                + event("message_stop", new JSONObject().put("type", "message_stop"));
    }

    private static String geminiChunk(String text, boolean thought, String finish) throws Exception {
        JSONObject candidate = new JSONObject().put("index", 0).put("content", new JSONObject()
                .put("role", "model").put("parts", new JSONArray().put(new JSONObject()
                        .put("text", text).put("thought", thought))));
        if (finish != null) candidate.put("finishReason", finish);
        return event("", new JSONObject().put("candidates", new JSONArray().put(candidate)));
    }

    private static JSONObject completed(String protocol, String text) throws Exception {
        switch (protocol) {
            case "openai": return new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                    .put("finish_reason", "stop").put("message", new JSONObject().put("role", "assistant")
                            .put("content", text).put("refusal", JSONObject.NULL))));
            case "openai_responses": return new JSONObject().put("status", "completed").put("output", new JSONArray()
                    .put(new JSONObject().put("type", "message").put("role", "assistant").put("status", "completed")
                            .put("content", new JSONArray().put(new JSONObject().put("type", "output_text").put("text", text)))));
            case "claude": return new JSONObject().put("type", "message").put("role", "assistant")
                    .put("stop_reason", "end_turn").put("content", new JSONArray()
                            .put(new JSONObject().put("type", "text").put("text", text)));
            case "gemini": return new JSONObject().put("candidates", new JSONArray().put(new JSONObject()
                    .put("finishReason", "STOP").put("content", new JSONObject().put("parts", new JSONArray()
                            .put(new JSONObject().put("text", text))))));
            default: throw new IllegalArgumentException(protocol);
        }
    }

    private static String userText(String protocol, JSONObject body) throws Exception {
        switch (protocol) {
            case "openai": return body.getJSONArray("messages").getJSONObject(1).getString("content");
            case "openai_responses": return body.getJSONArray("input").getJSONObject(0).getString("content");
            case "claude": return body.getJSONArray("messages").getJSONObject(0).getString("content");
            case "gemini": return body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                    .getJSONObject(0).getString("text");
            default: throw new IllegalArgumentException(protocol);
        }
    }

    private static void assertRequest(Request request, String protocol, boolean streaming) throws Exception {
        assertEquals("POST", request.method);
        assertEquals(streaming ? "text/event-stream" : "application/json", request.headers.get("Accept"));
        JSONObject body = new JSONObject(request.body);
        switch (protocol) {
            case "openai": assertEquals("/v1/chat/completions", request.path); break;
            case "openai_responses": assertEquals("/v1/responses", request.path); break;
            case "claude": assertEquals("/v1/messages", request.path); break;
            case "gemini": assertEquals("/v1/models/test-model:"
                    + (streaming ? "streamGenerateContent?alt=sse" : "generateContent"), request.path); break;
            default: throw new IllegalArgumentException(protocol);
        }
        if (!"gemini".equals(protocol)) assertEquals(streaming, body.getBoolean("stream"));
    }

    private static void headers(Socket socket, String type, int length) throws IOException {
        String headers = "HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + length
                + "\r\nConnection: close\r\n\r\n";
        socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
    }

    private static void send(Socket socket, String type, String response, boolean fragmented) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        headers(socket, type, bytes.length);
        OutputStream output = socket.getOutputStream();
        if (fragmented) {
            for (int offset = 0; offset < bytes.length; offset += 3) {
                output.write(bytes, offset, Math.min(3, bytes.length - offset));
                output.flush();
            }
        } else {
            output.write(bytes);
            output.flush();
        }
    }

    private interface Handler { void respond(Request request, Socket socket) throws Exception; }

    /** A one-request server keeps fixture assertions on the test thread through close(). */
    private static final class LocalServer implements AutoCloseable {
        private final ServerSocket listener;
        private final ExecutorService executor;
        private volatile Socket connected;
        private volatile boolean closing;
        private volatile Throwable failure;

        LocalServer(Handler handler) throws IOException {
            listener = new ServerSocket();
            listener.bind(new InetSocketAddress("127.0.0.1", 0));
            executor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "translation-stream-fixture");
                thread.setDaemon(true);
                return thread;
            });
            executor.execute(() -> {
                try (Socket socket = listener.accept()) {
                    connected = socket;
                    socket.setSoTimeout(5000);
                    handler.respond(new Request(socket.getInputStream()), socket);
                } catch (IOException error) {
                    if (!closing) failure = error;
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } catch (Throwable error) { failure = error; }
            });
        }

        String base() { return "http://127.0.0.1:" + listener.getLocalPort() + "/v1"; }

        @Override public void close() throws Exception {
            closing = true;
            listener.close();
            Socket socket = connected;
            if (socket != null) socket.close();
            executor.shutdownNow();
            assertTrue("HTTP fixture did not stop", executor.awaitTermination(2, TimeUnit.SECONDS));
            if (failure != null) throw new AssertionError("HTTP fixture failed", failure);
        }
    }

    private static final class Request {
        final String method, path, body;
        final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        Request(InputStream raw) throws IOException {
            InputStream input = new BufferedInputStream(raw);
            String[] request = line(input).split(" ", 3);
            if (request.length != 3) throw new IOException("Invalid request");
            method = request[0];
            path = request[1];
            String header;
            while (!(header = line(input)).isEmpty()) {
                int colon = header.indexOf(':');
                if (colon < 1) throw new IOException("Invalid header");
                headers.put(header.substring(0, colon), header.substring(colon + 1).trim());
            }
            int length = Integer.parseInt(headers.getOrDefault("Content-Length", "0"));
            if (length < 0 || length > 1024 * 1024) throw new IOException("Invalid request size");
            byte[] bytes = new byte[length];
            int offset = 0;
            while (offset < length) {
                int count = input.read(bytes, offset, length - offset);
                if (count < 0) throw new IOException("Truncated request");
                offset += count;
            }
            body = new String(bytes, StandardCharsets.UTF_8);
        }

        private static String line(InputStream input) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int value;
            while ((value = input.read()) != '\n') {
                if (value < 0 || bytes.size() > 16 * 1024) throw new IOException("Invalid HTTP headers");
                if (value != '\r') bytes.write(value);
            }
            return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
        }
    }
}
