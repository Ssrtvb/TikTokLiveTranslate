package com.ssrtvb.tiktoklivetranslate.translation;

import com.ssrtvb.tiktoklivetranslate.comment.LiveEmojiCodes;
import com.ssrtvb.tiktoklivetranslate.translation.AiTranslationClient.TranslationException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

    /** Each username and native emoji occurrence has its own validated anonymous token. */
final class ProtectedText {
    private static final Pattern MENTION = Pattern.compile("@[\\p{L}\\p{N}_.][\\p{L}\\p{M}\\p{N}_.]*");
    final String masked;
    final boolean hasBodyLetters;
    final Map<String, String> originals = new LinkedHashMap<>();
    final Set<String> emojiTokens = new HashSet<>();
    final Set<String> inlineMentionTokens = new HashSet<>();
    final Map<String, Integer> literals = new LinkedHashMap<>();

    ProtectedText(String value) {
        String text = value == null ? "" : value;
        String nonce;
        do { nonce = UUID.randomUUID().toString().substring(0, 8); }
        while (text.contains(nonce));
        StringBuilder maskedText = new StringBuilder();
        StringBuilder body = new StringBuilder();
        Matcher matcher = MENTION.matcher(text);
        int previousTokenEnd = -1;
        for (int at = 0; at < text.length();) {
            int end = LiveEmojiCodes.endAt(text, at);
            boolean emoji = end > at;
            if (!emoji && text.charAt(at) == '@' && matcher.region(at, text.length()).lookingAt()
                    && (at == previousTokenEnd || !emailAddressBefore(text, at, matcher.end()))) end = matcher.end();
            if (end > at) {
                String token = "⟦" + (emoji ? "E" : "M") + originals.size() + ":" + nonce + "⟧";
                originals.put(token, text.substring(at, end));
                if (emoji) emojiTokens.add(token);
                else if (at > 0 && tokenCharacter(text.codePointBefore(at))) inlineMentionTokens.add(token);
                maskedText.append(token);
                body.append(' ');
                at = end;
                previousTokenEnd = end;
            } else {
                int point = text.codePointAt(at);
                maskedText.appendCodePoint(point);
                body.appendCodePoint(point);
                at += Character.charCount(point);
            }
        }
        masked = maskedText.toString();
        // Only unprotected source fragments are literal candidates. A username may itself
        // contain marker-looking text, or sit inside it; its generated token owns that span.
        for (int at = 0; at < masked.length();) {
            String token = matchingToken(masked, at);
            if (token != null) {
                at += token.length();
                continue;
            }
            int end = candidateEnd(masked, at, false);
            if (end > at) {
                increment(literals, masked.substring(at, end));
                at = end;
            } else at += Character.charCount(masked.codePointAt(at));
        }
        hasBodyLetters = body.toString().codePoints().anyMatch(Character::isLetter);
    }

    /** Reference text never needs restoration. Keep word boundaries and remove even literal markers. */
    static String captionReference(String source) {
        String text = MENTION.matcher(LiveEmojiCodes.strip(source)).replaceAll(" ");
        StringBuilder result = new StringBuilder(text.length());
        for (int at = 0; at < text.length();) {
            int end = candidateEnd(text, at, false);
            if (end > at) {
                result.append(' ');
                at = end;
            } else {
                result.append(text.charAt(at++));
            }
        }
        return result.toString();
    }

    String instructions() {
        if (originals.isEmpty()) return "";
        return "\nThe following strings are opaque placeholders present in the input: "
                + String.join(" ", originals.keySet())
                + ". Copy each exactly once, unchanged, in place. Never translate, explain, remove, duplicate, "
                + "renumber or invent them.";
    }

    String restore(String translated) throws IOException {
        StringBuilder result = new StringBuilder();
        if (!appendRestored(translated, false, result)) throw invalidProtectedText();
        return result.toString();
    }

    /** A provisional prefix never reveals an anonymous marker, half a username or half an emoji code. */
    String preview(String translated) {
        StringBuilder result = new StringBuilder();
        appendRestored(translated, true, result);
        return TranslationResponse.cleanProgress(result.toString()).trim();
    }

    /** Append only the safe prefix. A final response must also account for every token and literal. */
    private boolean appendRestored(String translated, boolean partial, StringBuilder result) {
        Set<String> seen = new HashSet<>();
        Map<String, Integer> copiedLiterals = new LinkedHashMap<>();
        for (int at = 0; at < translated.length();) {
            String token = matchingToken(translated, at);
            if (token != null) {
                if (!seen.add(token) || !validBoundary(translated, at, token, partial)) return false;
                result.append(originals.get(token));
                at += token.length();
                continue;
            }
            int end = candidateEnd(translated, at, partial);
            if (end > at) {
                String literal = translated.substring(at, end);
                if (partial && !literal.endsWith("⟧")) return false;
                if (increment(copiedLiterals, literal) > literals.getOrDefault(literal, 0)) return false;
                result.append(literal);
                at = end;
                continue;
            }
            int point = translated.codePointAt(at);
            result.appendCodePoint(point);
            at += Character.charCount(point);
        }
        return seen.size() == originals.size() && copiedLiterals.equals(literals);
    }

    private boolean validBoundary(String text, int start, String token, boolean partial) {
        if (emojiTokens.contains(token)) return true;
        int end = start + token.length();
        return !(start > 0 && tokenCharacter(text.codePointBefore(start)) && !followsToken(text, start)
                && !inlineMentionTokens.contains(token))
                && !(end < text.length() && tokenCharacter(text.codePointAt(end)))
                && !(partial && end == text.length());
    }

    private boolean followsToken(String text, int start) {
        for (String token : originals.keySet()) {
            if (start >= token.length() && text.regionMatches(start - token.length(), token, 0, token.length())) return true;
        }
        return false;
    }

    private String matchingToken(String text, int start) {
        if (text.charAt(start) != '⟦') return null;
        for (String token : originals.keySet()) {
            if (text.startsWith(token, start)) return token;
        }
        return null;
    }

    private static int increment(Map<String, Integer> counts, String value) {
        int next = counts.getOrDefault(value, 0) + 1;
        counts.put(value, next);
        return next;
    }

    /** Recognize placeholder syntax and plausible damage without reserving ordinary prose. */
    private static int candidateEnd(String text, int start, boolean partial) {
        int length = text.length();
        boolean opening = text.charAt(start) == '⟦';
        int begin = opening ? start + 1 : start;
        // Keep a damaged token's opening bracket private while whitespace and its
        // label arrive in separate chunks. Ordinary bracketed prose is released
        // as soon as the first word disambiguates it from placeholder syntax.
        while (opening && begin < length && Character.isWhitespace(text.charAt(begin))) begin++;
        if (begin == length) return opening ? length : -1;
        if (!opening) {
            // A missing opening bracket is suspicious only when the whole shape,
            // including its closing bracket, matches a generated token. While a
            // stream is still at the end of a plausible prefix, hold that suffix
            // privately so a split malformed marker cannot flash as ordinary text.
            char first = text.charAt(begin);
            if (begin + 1 == length) return partial && first >= 'A' && first <= 'Z' ? length : -1;
            char next = text.charAt(begin + 1);
            if (!asciiLetter(first) || next < '0' || next > '9') return -1;
            int labelEnd = begin + 1;
            while (labelEnd < length && text.charAt(labelEnd) >= '0' && text.charAt(labelEnd) <= '9') labelEnd++;
            if (labelEnd == length) return partial ? length : -1;
            if (text.charAt(labelEnd) != ':') return -1;
            int nonceStart = labelEnd + 1;
            int nonceEnd = nonceStart;
            while (nonceEnd < length && isAsciiHex(text.charAt(nonceEnd)) && nonceEnd - nonceStart < 8) nonceEnd++;
            if (nonceEnd < length && text.charAt(nonceEnd) == '⟧') {
                return nonceEnd - nonceStart == 8 ? nonceEnd + 1 : -1;
            }
            if (nonceEnd == length && partial && nonceEnd - nonceStart <= 8) return length;
            return -1;
        }
        int end = begin;
        while (end < length && text.charAt(end) != '⟧' && text.charAt(end) != '⟦'
                && !Character.isWhitespace(text.charAt(end))) end++;
        boolean closed = end < length && text.charAt(end) == '⟧';
        String content = text.substring(begin, end);
        int colon = content.indexOf(':');
        // Any label can become a rejected marker when followed by an eight-digit hex nonce.
        // Keep the unfinished word private until a boundary or a non-hex suffix rules it out.
        boolean pending = partial && end == length;
        boolean candidate;
        if (colon >= 0) {
            String label = content.substring(0, colon);
            String nonce = content.substring(colon + 1);
            candidate = label.matches("(?:[A-Za-z][0-9]+|[MmEe][_0-9]*)")
                    || (pending || nonce.length() == 8) && nonce.matches("[a-fA-F0-9]{0,8}");
        } else {
            candidate = pending || content.matches("(?:[MmEe][_0-9]*|[A-Za-z][0-9]+[^\\s]*)");
        }
        if (!candidate) return -1;
        return closed ? end + 1 : end;
    }

    private static boolean asciiLetter(char value) {
        return value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z';
    }

    private static boolean isAsciiHex(char value) {
        return value >= '0' && value <= '9' || value >= 'A' && value <= 'F' || value >= 'a' && value <= 'f';
    }

    private static boolean handleCharacter(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK
                || codePoint == '_' || codePoint == '.';
    }

    private static boolean emailLocalCharacter(int codePoint) {
        return handleCharacter(codePoint) || "!#$%&'*+-/=?^`{|}~".indexOf(codePoint) >= 0;
    }

    private static boolean tokenCharacter(int codePoint) {
        return codePoint != '.' && handleCharacter(codePoint);
    }

    private static boolean emailAddressBefore(String text, int at, int mentionEnd) {
        if (at == 0) return false;
        if (text.charAt(at - 1) == '"') {
            int opening = -1;
            boolean quoted = false;
            for (int index = 0; index < at; index++) {
                if (text.charAt(index) == '\\') { index++; continue; }
                if (text.charAt(index) == '"') {
                    quoted = !quoted;
                    if (quoted) opening = index;
                }
            }
            return !quoted && opening >= 0 && opening < at - 2;
        }
        boolean hasName = false;
        for (int cursor = at; cursor > 0;) {
            int point = text.codePointBefore(cursor);
            // CJK chat text commonly runs directly into @username (你好@xxx).
            // Only preserve ASCII local-parts followed by a dotted domain as emails.
            if (point > 0x7f || !emailLocalCharacter(point)) break;
            hasName |= Character.isLetterOrDigit(point);
            cursor -= Character.charCount(point);
        }
        if (!hasName || mentionEnd <= at + 1) return false;
        String domain = text.substring(at + 1, mentionEnd);
        return domain.matches("(?i)[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+");
    }

    private static TranslationException invalidProtectedText() {
        return new TranslationException(0, "The translation service changed a protected username or emoji; your text was kept", 0);
    }

}
