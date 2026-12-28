package com.ssrtvb.tiktoklivetranslate.comment;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** UTF-16 reveal boundaries that keep displayed characters, emoji codes and @usernames intact. */
public final class TranslationReveal {
    private static final Pattern MENTION = Pattern.compile("@[\\p{L}\\p{N}_.][\\p{L}\\p{M}\\p{N}_.]*");

    private TranslationReveal() { }

    /** Precomputes atomic boundaries once; elapsed-time queries do no text scanning. */
    public static final class Plan {
        private static final int STAGES = 8;
        private final int[] ends;
        private final boolean byCharacter;

        public Plan(String value, boolean byCharacter) { this(value, 0, byCharacter); }

        /** Starting inside a character or handle advances to its complete end. */
        Plan(String value, int startEnd, boolean byCharacter) {
            String text = value == null ? "" : value;
            int start = Math.max(0, Math.min(startEnd, text.length()));
            int[] boundaries = new int[text.length() + 1];
            int count = 1;
            Matcher mentions = MENTION.matcher(text);
            for (int at = 0; at < text.length();) {
                at = unitEnd(text, at, mentions);
                boundaries[count++] = at;
            }
            int first = Arrays.binarySearch(boundaries, 0, count, start);
            if (first < 0) first = -first - 1;
            ends = Arrays.copyOfRange(boundaries, first, count);
            this.byCharacter = byCharacter;
        }

        /** Nonpositive duration completes immediately; a late frame always reveals all text. */
        public int endAt(long elapsedMillis, int durationMillis) {
            int units = ends.length - 1;
            if (durationMillis <= 0 || elapsedMillis >= durationMillis) return ends[units];
            if (elapsedMillis <= 0 || units == 0) return ends[0];
            long steps = byCharacter ? units : STAGES;
            long completed = elapsedMillis * steps / durationMillis;
            int index = byCharacter ? (int) completed : (int) (completed * units / STAGES);
            return ends[index];
        }
    }

    private static int unitEnd(String value, int start, Matcher mentions) {
        int emojiEnd = LiveEmojiCodes.endAt(value, start);
        if (emojiEnd > start) return emojiEnd;
        if (value.charAt(start) == '@' && mentions.region(start, value.length()).lookingAt()) {
            return mentions.end();
        }
        return characterEnd(value, start);
    }

    private static int characterEnd(String value, int start) {
        int last = value.codePointAt(start);
        int end = start + Character.charCount(last);
        if (last == '\r') return end < value.length() && value.charAt(end) == '\n' ? end + 1 : end;
        if (last == '\n' || Character.isISOControl(last)) return end;
        int regionalCount = regional(last) ? 1 : 0;
        boolean joinNext = false;
        while (end < value.length()) {
            int next = value.codePointAt(end);
            if (extension(next)) {
                end += Character.charCount(next);
            } else if (next == 0x200d) {
                end += Character.charCount(next);
                joinNext = true;
            } else if (joinNext || hangulJoins(last, next)
                    || regionalCount == 1 && regional(next)) {
                if (next == '\r' || next == '\n' || Character.isISOControl(next)) break;
                end += Character.charCount(next);
                regionalCount = regional(next) ? regionalCount + 1 : 0;
                last = next;
                joinNext = false;
            } else {
                break;
            }
        }
        return end;
    }

    private static boolean extension(int point) {
        int type = Character.getType(point);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK || point == 0x200c
                || point >= 0xfe00 && point <= 0xfe0f || point >= 0xe0100 && point <= 0xe01ef
                || point >= 0x1f3fb && point <= 0x1f3ff || point >= 0xe0020 && point <= 0xe007f;
    }

    private static boolean regional(int point) { return point >= 0x1f1e6 && point <= 0x1f1ff; }

    private static boolean hangulJoins(int left, int right) {
        int before = hangulType(left), after = hangulType(right);
        return before == 1 && (after == 1 || after == 2 || after == 4 || after == 5)
                || (before == 2 || before == 4) && (after == 2 || after == 3)
                || (before == 3 || before == 5) && after == 3;
    }

    // L, V, T, LV and LVT sequences also form a single displayed Hangul syllable.
    private static int hangulType(int point) {
        if (point >= 0x1100 && point <= 0x115f || point >= 0xa960 && point <= 0xa97c) return 1;
        if (point >= 0x1160 && point <= 0x11a7 || point >= 0xd7b0 && point <= 0xd7c6) return 2;
        if (point >= 0x11a8 && point <= 0x11ff || point >= 0xd7cb && point <= 0xd7fb) return 3;
        if (point >= 0xac00 && point <= 0xd7a3) return (point - 0xac00) % 28 == 0 ? 4 : 5;
        return 0;
    }
}
