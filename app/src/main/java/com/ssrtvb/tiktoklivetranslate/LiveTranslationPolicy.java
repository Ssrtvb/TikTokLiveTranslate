package com.ssrtvb.tiktoklivetranslate;

/** Android-free text eligibility and draft ownership rules. */
final class LiveTranslationPolicy {
    private LiveTranslationPolicy() { }

    static boolean translatable(String value) {
        return value != null && value.length() <= 4000
                && LiveEmojiCodes.strip(value).codePoints().anyMatch(Character::isLetter);
    }

    /** A native rebind may have already supplied a new row limit; preserve that newer value. */
    static int restoreMaxLines(int current, int applied, int original) {
        return applied > 0 && original > 0 && current == applied ? original : current;
    }

    static final class Draft {
        private String original;
        private String translated;
        void begin(String value) { original = value; translated = null; }
        boolean accept(String requested, String current, String result) {
            if (original == null || !original.equals(requested) || !requested.equals(current)
                    || result == null || result.trim().isEmpty()) return false;
            translated = result;
            return true;
        }
        boolean matches(String current) {
            return original != null && (translated == null ? original : translated).equals(current);
        }
        void invalidate() { original = null; translated = null; }
        void cancelPending() { if (translated == null) original = null; }
        String undo(String current) {
            String result = translated == null || !translated.equals(current) ? null : original;
            original = null;
            translated = null;
            return result;
        }
    }
}
