package com.ssrtvb.tiktoklivetranslate.translation;

import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient.Progress;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient.TranslationException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Validates complete responses and provisional SSE events under one size limit. */
final class TranslationResponse {
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final Pattern BINARY_FORMAT_BLOCK = Pattern.compile("\u2063[\u200B\u200C]{16,}\u2063");

    private TranslationResponse() { }

    static String parseResponse(String protocol, String response) throws IOException {
        try {
            JSONObject json = new JSONObject(response);
            String result;
            switch (protocol) {
                case AiTranslationSettings.OPENAI: {
                    JSONObject choice = json.getJSONArray("choices").getJSONObject(0);
                    String reason = choice.optString("finish_reason");
                    JSONObject message = choice.getJSONObject("message");
                    // Android's JSONObject.optString turns explicit JSON null into "null".
                    // Inspect the value itself so normal OpenAI refusal:null responses succeed.
                    Object refusal = message.opt("refusal");
                    if ("length".equals(reason) || "content_filter".equals(reason)
                            || (refusal instanceof String && !((String) refusal).isEmpty())) throw incomplete();
                    Object content = message.opt("content");
                    result = content instanceof String ? (String) content : textParts(content);
                    break;
                }
                case AiTranslationSettings.RESPONSES: {
                    if (!"completed".equals(json.optString("status")) || !json.isNull("error")
                            || !json.isNull("incomplete_details")) throw incomplete();
                    JSONArray output = json.getJSONArray("output");
                    StringBuilder text = new StringBuilder();
                    for (int index = 0; index < output.length(); index++) {
                        JSONObject item = output.getJSONObject(index);
                        if (!"message".equals(item.optString("type")) || !"assistant".equals(item.optString("role"))) continue;
                        String status = item.optString("status");
                        if (!status.isEmpty() && !"completed".equals(status)) throw incomplete();
                        JSONArray content = item.getJSONArray("content");
                        for (int partIndex = 0; partIndex < content.length(); partIndex++) {
                            JSONObject part = content.getJSONObject(partIndex);
                            if ("refusal".equals(part.optString("type"))) throw incomplete();
                            if (!"output_text".equals(part.optString("type"))) continue;
                            if (text.length() > 0) text.append('\n');
                            text.append(part.getString("text"));
                        }
                    }
                    result = text.toString();
                    break;
                }
                case AiTranslationSettings.CLAUDE: {
                    String reason = json.optString("stop_reason");
                    if ("max_tokens".equals(reason) || "refusal".equals(reason) || "pause_turn".equals(reason)) throw incomplete();
                    result = textParts(json.opt("content"));
                    break;
                }
                case AiTranslationSettings.GEMINI: {
                    JSONObject candidate = json.getJSONArray("candidates").getJSONObject(0);
                    String reason = candidate.optString("finishReason");
                    if (!reason.isEmpty() && !"STOP".equals(reason)) throw incomplete();
                    result = textParts(candidate.getJSONObject("content").opt("parts"));
                    break;
                }
                default: throw new TranslationException(0, "Unsupported AI protocol", 0);
            }
            return cleanTranslation(result);
        } catch (JSONException error) { throw new TranslationException(0, "The translation service returned an invalid response", 0); }
    }

    /** Progress is provisional; only this method's validated return value is a successful result. */
    static String parseStream(String protocol, InputStream source, Progress progress) throws IOException {
        StreamResult result = new StreamResult(protocol, progress);
        InputStream in = new BufferedInputStream(source);
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        StringBuilder data = new StringBuilder();
        String event = "";
        boolean firstLine = true, skipLf = false;
        int total = 0, value;
        try {
            while ((value = in.read()) != -1) {
                if (++total > MAX_RESPONSE_BYTES) throw new TranslationException(0, "Translation response is too large", 0);
                if (skipLf) {
                    skipLf = false;
                    if (value == '\n') continue;
                }
                if (value != '\r' && value != '\n') {
                    line.write(value);
                    continue;
                }
                skipLf = value == '\r';
                String field = new String(line.toByteArray(), StandardCharsets.UTF_8);
                line.reset();
                if (firstLine) {
                    firstLine = false;
                    if (field.startsWith("\uFEFF")) field = field.substring(1);
                }
                if (field.isEmpty()) {
                    if (data.length() > 0) {
                        String payload = data.substring(0, data.length() - 1);
                        String completed = result.accept(event, payload);
                        if (completed != null) return completed;
                        result.publish();
                    }
                    data.setLength(0);
                    event = "";
                } else if (!field.startsWith(":")) {
                    int colon = field.indexOf(':');
                    String name = colon < 0 ? field : field.substring(0, colon);
                    String content = colon < 0 ? "" : field.substring(colon + 1);
                    if (content.startsWith(" ")) content = content.substring(1);
                    if ("data".equals(name)) data.append(content).append('\n');
                    else if ("event".equals(name)) event = content;
                }
            }
        } catch (JSONException invalid) {
            throw new TranslationException(0, "The translation service returned an invalid response", 0);
        }
        // An EOF or deltas alone do not prove that generation completed successfully.
        throw incomplete();
    }

    private static final class StreamResult {
        final String protocol;
        final StringBuilder text = new StringBuilder();
        final Map<Integer, String> blockTypes = new LinkedHashMap<>();
        final Map<Integer, StringBuilder> blocks = new TreeMap<>();
        final Map<Integer, Map<Integer, StringBuilder>> responseParts = new TreeMap<>();
        final Progress progress;
        String lastProgress = "";
        boolean finished, dirty;

        StreamResult(String protocol, Progress progress) {
            this.protocol = protocol;
            this.progress = progress;
        }

        String accept(String event, String payload) throws JSONException, IOException {
            if ("[DONE]".equals(payload)) {
                if (!AiTranslationSettings.OPENAI.equals(protocol) || !finished) throw incomplete();
                return cleanTranslation(text.toString());
            }
            JSONObject item = new JSONObject(payload);
            if (!item.isNull("error") || "error".equals(event)) throw incomplete();
            switch (protocol) {
                case AiTranslationSettings.RESPONSES: {
                    String type = item.getString("type");
                    if (!event.isEmpty() && !event.equals(type)) throw incomplete();
                    if ("response.completed".equals(type)) {
                        return parseResponse(protocol, item.getJSONObject("response").toString());
                    }
                    if ("error".equals(type) || "response.failed".equals(type)
                            || "response.incomplete".equals(type) || type.startsWith("response.refusal.")) throw incomplete();
                    if ("response.output_text.delta".equals(type)) {
                        int output = item.optInt("output_index", 0), part = item.optInt("content_index", 0);
                        if (output < 0 || part < 0) throw incomplete();
                        String delta = item.getString("delta");
                        responseParts.computeIfAbsent(output, ignored -> new TreeMap<>())
                                .computeIfAbsent(part, ignored -> new StringBuilder()).append(delta);
                        if (!delta.isEmpty()) dirty = true;
                    }
                    return null;
                }
                case AiTranslationSettings.OPENAI:
                    chat(item);
                    return null;
                case AiTranslationSettings.CLAUDE:
                    return claude(event, item);
                case AiTranslationSettings.GEMINI:
                    return gemini(item);
                default:
                    throw new TranslationException(0, "Unsupported AI protocol", 0);
            }
        }

        private void chat(JSONObject item) throws JSONException, IOException {
            JSONArray choices = item.getJSONArray("choices");
            // With include_usage, providers may send an empty choices array before [DONE].
            for (int index = 0; index < choices.length(); index++) {
                JSONObject choice = choices.getJSONObject(index);
                if (choice.optInt("index", 0) != 0) continue;
                JSONObject delta = choice.optJSONObject("delta");
                if (delta != null) {
                    Object refusal = delta.opt("refusal");
                    if ((refusal instanceof String && !((String) refusal).isEmpty())
                            || !delta.isNull("tool_calls") || !delta.isNull("function_call")) throw incomplete();
                    Object content = delta.opt("content");
                    if (content instanceof String && !((String) content).isEmpty()) {
                        if (finished) throw incomplete();
                        text.append((String) content);
                        dirty = true;
                    } else if (content != null && content != JSONObject.NULL && !(content instanceof String)) {
                        throw incomplete();
                    }
                }
                Object reason = choice.opt("finish_reason");
                if (reason != null && reason != JSONObject.NULL) {
                    if (!"stop".equals(reason) || finished) throw incomplete();
                    finished = true;
                }
            }
        }

        private String claude(String event, JSONObject item) throws JSONException, IOException {
            String type = item.getString("type");
            if (!event.isEmpty() && !event.equals(type)) throw incomplete();
            switch (type) {
                case "error":
                    throw incomplete();
                case "content_block_start": {
                    if (finished) throw incomplete();
                    int index = item.getInt("index");
                    JSONObject block = item.getJSONObject("content_block");
                    String kind = block.getString("type");
                    if (index < 0 || blockTypes.put(index, kind) != null) throw incomplete();
                    if ("text".equals(kind)) {
                        String initial = block.optString("text", "");
                        blocks.put(index, new StringBuilder(initial));
                        if (!initial.isEmpty()) dirty = true;
                    }
                    else if (!("thinking".equals(kind) || "redacted_thinking".equals(kind))) throw incomplete();
                    return null;
                }
                case "content_block_delta": {
                    if (finished) throw incomplete();
                    int index = item.getInt("index");
                    String kind = blockTypes.get(index);
                    if (kind == null || kind.startsWith("closed:")) throw incomplete();
                    JSONObject delta = item.getJSONObject("delta");
                    String deltaType = delta.getString("type");
                    if ("text_delta".equals(deltaType)) {
                        if (!"text".equals(kind)) throw incomplete();
                        String added = delta.getString("text");
                        blocks.get(index).append(added);
                        if (!added.isEmpty()) dirty = true;
                    } else if (!("thinking_delta".equals(deltaType) || "signature_delta".equals(deltaType))) {
                        throw incomplete();
                    }
                    return null;
                }
                case "content_block_stop": {
                    int index = item.getInt("index");
                    String kind = blockTypes.get(index);
                    if (kind == null || kind.startsWith("closed:")) throw incomplete();
                    blockTypes.put(index, "closed:" + kind);
                    return null;
                }
                case "message_delta": {
                    JSONObject delta = item.getJSONObject("delta");
                    Object reason = delta.opt("stop_reason");
                    if (reason != null && reason != JSONObject.NULL) {
                        if (!("end_turn".equals(reason) || "stop_sequence".equals(reason)) || finished) throw incomplete();
                        finished = true;
                    }
                    return null;
                }
                case "message_stop":
                    if (!finished) throw incomplete();
                    for (String kind : blockTypes.values()) {
                        if (!kind.startsWith("closed:")) throw incomplete();
                    }
                    return cleanTranslation(joinBlocks(blocks));
                default:
                    return null; // message_start, ping, and metadata do not contain translated text.
            }
        }

        private String gemini(JSONObject item) throws JSONException, IOException {
            JSONObject feedback = item.optJSONObject("promptFeedback");
            if (feedback != null && !feedback.isNull("blockReason")
                    && !feedback.optString("blockReason").isEmpty()) throw incomplete();
            JSONArray candidates = item.optJSONArray("candidates");
            if (candidates == null) return null; // A provider may emit usage metadata separately.
            for (int index = 0; index < candidates.length(); index++) {
                JSONObject candidate = candidates.getJSONObject(index);
                if (candidate.optInt("index", 0) != 0) continue;
                JSONObject content = candidate.optJSONObject("content");
                if (content != null) {
                    JSONArray parts = content.optJSONArray("parts");
                    if (parts != null) for (int partIndex = 0; partIndex < parts.length(); partIndex++) {
                        JSONObject part = parts.getJSONObject(partIndex);
                        if (!part.optBoolean("thought", false) && part.opt("text") instanceof String) {
                            String added = part.getString("text");
                            text.append(added);
                            if (!added.isEmpty()) dirty = true;
                        }
                    }
                }
                Object reason = candidate.opt("finishReason");
                if (reason != null && reason != JSONObject.NULL && !"".equals(reason)) {
                    if (!"STOP".equals(reason)) throw incomplete();
                    return cleanTranslation(text.toString());
                }
            }
            return null;
        }

        private void publish() {
            if (!dirty) return;
            dirty = false;
            if (progress == null) return;
            String value;
            if (AiTranslationSettings.CLAUDE.equals(protocol)) value = joinBlocks(blocks);
            else if (AiTranslationSettings.RESPONSES.equals(protocol)) {
                StringBuilder collected = new StringBuilder();
                for (Map<Integer, StringBuilder> parts : responseParts.values()) {
                    String part = joinBlocks(parts);
                    if (part.isEmpty()) continue;
                    if (collected.length() > 0) collected.append('\n');
                    collected.append(part);
                }
                value = collected.toString();
            } else value = text.toString();
            value = cleanProgress(value);
            if (!value.trim().isEmpty() && !value.equals(lastProgress)) {
                lastProgress = value;
                progress.updated(value);
            }
        }

        private static String joinBlocks(Map<Integer, StringBuilder> blocks) {
            StringBuilder result = new StringBuilder();
            for (StringBuilder block : blocks.values()) {
                if (block.length() == 0) continue;
                if (result.length() > 0) result.append('\n');
                result.append(block);
            }
            return result.toString();
        }
    }

    static String cleanProgress(String value) {
        String result = BINARY_FORMAT_BLOCK.matcher(value).replaceAll("");
        // A hidden binary block may itself span events. Hold its opening delimiter until classified.
        int opening = result.lastIndexOf('\u2063');
        if (opening >= 0) {
            boolean binaryTail = true;
            for (int index = opening + 1; index < result.length(); index++) {
                char ch = result.charAt(index);
                if (ch != '\u200B' && ch != '\u200C') { binaryTail = false; break; }
            }
            if (binaryTail) result = result.substring(0, opening);
        }
        if (!result.isEmpty() && Character.isHighSurrogate(result.charAt(result.length() - 1))) {
            result = result.substring(0, result.length() - 1);
        }
        // Preserve the right boundary here: mention restoration needs a trailing space to prove
        // that a complete marker has ended. The protected UI preview trims after restoring it.
        return result;
    }

    private static String cleanTranslation(String value) throws IOException {
        String result = BINARY_FORMAT_BLOCK.matcher(value).replaceAll("").trim();
        if (result.isEmpty()) throw new TranslationException(0, "The translation service returned no text", 0);
        return result;
    }

    private static String textParts(Object value) throws JSONException {
        if (!(value instanceof JSONArray)) return "";
        JSONArray parts = (JSONArray) value;
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < parts.length(); index++) {
            JSONObject part = parts.getJSONObject(index);
            if (part.optBoolean("thought", false)) continue;
            if (part.has("type") && !"text".equals(part.optString("type"))) continue;
            Object text = part.opt("text");
            if (text instanceof String) {
                if (result.length() > 0) result.append('\n');
                result.append((String) text);
            }
        }
        return result.toString();
    }

    private static TranslationException incomplete() {
        return new TranslationException(0, "The translation service returned an incomplete or blocked response", 0);
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (out.size() + count > MAX_RESPONSE_BYTES) throw new TranslationException(0, "Translation response is too large", 0);
            out.write(buffer, 0, count);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

}
