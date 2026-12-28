package com.ssrtvb.tiktoklivetranslate.comment;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Native TikTok emoji spellings; ordinary bracketed comments are not emoji. */
public final class LiveEmojiCodes {
    private static final int MAX_CODES = 256;
    private static final int MAX_CODE_LENGTH = 96;
    private static final Set<String> CODES = new HashSet<>(Arrays.asList(
            "[wow]", "[laugh]", "[thanks]", "[laughcry]", "[thumb]", "[hi]", "[heart]", "[congrat]",
            "[rockyserious]", "[rockyloveit]", "[rockyproud]", "[rockycool]",
            "[rosiedislike]", "[rosiekisskiss]", "[rosieawkward]", "[rosiecute]",
            "[jolliekissingface]", "[jolliewow]", "[jolliesatisfied]", "[jolliespeechless]",
            "[sagethink]", "[sagefulfilled]", "[sageclever]", "[sagemoney]"));

    private LiveEmojiCodes() { }

    public static synchronized boolean isCode(String value) { return CODES.contains(value); }

    /** Only call this for a code whose native image span has already been identified. */
    public static synchronized void register(String value) {
        if (value == null || value.length() < 3 || value.length() > MAX_CODE_LENGTH
                || value.charAt(0) != '[' || value.charAt(value.length() - 1) != ']') return;
        boolean visible = false;
        for (int at = 1; at < value.length() - 1;) {
            int point = value.codePointAt(at);
            if (point == '[' || point == ']' || Character.isISOControl(point)
                    || Character.getType(point) == Character.FORMAT || Character.getType(point) == Character.SURROGATE
                    || point == '\u2028' || point == '\u2029') return;
            visible |= !Character.isWhitespace(point);
            at += Character.charCount(point);
        }
        if (visible && CODES.size() < MAX_CODES) CODES.add(value);
    }

    public static int endAt(String value, int start) {
        if (value == null || start < 0 || start >= value.length() || value.charAt(start) != '[') return start;
        int closing = value.indexOf(']', start + 1);
        if (closing < 0 || closing + 1 - start > MAX_CODE_LENGTH) return start;
        return isCode(value.substring(start, closing + 1)) ? closing + 1 : start;
    }

    /** Keep a word boundary when a native code occurs between two pieces of prose. */
    public static String strip(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder(value.length());
        for (int at = 0; at < value.length();) {
            int end = endAt(value, at);
            if (end > at) {
                result.append(' ');
                at = end;
            } else {
                int point = value.codePointAt(at);
                result.appendCodePoint(point);
                at += Character.charCount(point);
            }
        }
        return result.toString();
    }
}
