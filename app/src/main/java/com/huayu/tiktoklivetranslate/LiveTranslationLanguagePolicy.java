package com.huayu.tiktoklivetranslate;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Conservative, local eligibility hints. Uncertain or mixed-language text is still translated. */
final class LiveTranslationLanguagePolicy {
    private static final List<String> CODES = Collections.unmodifiableList(Arrays.asList(
            "zh-Hans", "zh-Hant", "ja", "ko", "en", "es", "fr", "de", "pt", "th", "el", "he"));
    private static final List<String> CHINESE_CODES = CODES.subList(0, 2);
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_.])@[\\p{L}\\p{M}\\p{N}_.]+");
    private static final String[] LATIN_CODES = {"en", "es", "fr", "de", "pt"};
    private static final List<Set<String>> DISTINCTIVE_WORDS = Arrays.asList(
            words("hello thanks thank welcome morning evening everyone everybody really please beautiful"),
            words("hola gracias buenos buenas noches mucho muchas español española eres estoy"),
            words("bonjour bonsoir merci beaucoup bienvenue français française salut êtes suis"),
            words("hallo danke guten schön schönheit willkommen deutsch deutsche bitte bist"),
            words("olá obrigado obrigada português portuguesa você vocês muito boa noite parabéns"));
    private static final List<Set<String>> SUPPORTING_WORDS = Arrays.asList(
            words("the you your are how this that good love have here friend friends"),
            words("que qué como cómo por para los las una con bien día dias días"),
            words("vous votre pour avec comment une les des est très bien amis"),
            words("ich du sie ist das die der und wie euch sehr dich"),
            words("como para uma que tudo bom bem meu minha gosto amo"));

    private LiveTranslationLanguagePolicy() { }

    static List<String> supportedCodes() { return CODES; }

    /** An explicit Chinese script takes precedence over its region; plain zh remains a legacy alias. */
    static String canonical(String language) {
        if (language == null) return "";
        String tag = language.trim().toLowerCase(Locale.ROOT);
        if (!tag.matches("[a-z]{2,3}(-[a-z0-9]{2,8})*")) return "";
        String[] parts = tag.split("-");
        String base = parts[0];
        if ("zh".equals(base)) {
            String script = "";
            for (String part : parts) {
                String candidate = "hans".equals(part) ? "zh-Hans" : "hant".equals(part) ? "zh-Hant" : "";
                if (candidate.isEmpty()) continue;
                if (!script.isEmpty() && !script.equals(candidate)) return "";
                script = candidate;
            }
            if (!script.isEmpty()) return script;
            for (String part : parts) {
                if ("cn".equals(part) || "sg".equals(part) || "my".equals(part)) return "zh-Hans";
                if ("tw".equals(part) || "hk".equals(part) || "mo".equals(part)) return "zh-Hant";
            }
            return "zh";
        }
        return CODES.contains(base) ? base : "";
    }

    static List<String> defaultsForTarget(String language) {
        String base = canonical(language);
        if ("zh".equals(base)) return CHINESE_CODES;
        return base.isEmpty() ? Collections.emptyList() : Collections.singletonList(base);
    }

    static boolean isExcluded(String text, Collection<String> languages) {
        if (languages == null || languages.isEmpty()) return false;
        String detected = detectedLanguage(text);
        if (detected.isEmpty()) return false;
        for (String language : languages) {
            String excluded = canonical(language);
            if (detected.equals(excluded)) return true;
            // Shared Han cannot reveal its Chinese script. Either selection includes those comments.
            if (isChinese(detected) && isChinese(excluded)
                    && ("zh".equals(detected) || "zh".equals(excluded))) return true;
        }
        return false;
    }

    /**
     * Han-only text uses unambiguous OpenCC character evidence to distinguish Chinese scripts.
     * Shared Han remains zh; mixed simplified/traditional evidence remains eligible for translation.
     * Kana or Hangul disambiguate Japanese and Korean before considering Chinese script evidence.
     * Latin languages need distinctive vocabulary plus supporting words, not merely a script match.
     */
    static String detectedLanguage(String text) {
        if (text == null || text.isEmpty()) return "";
        String body = MENTION.matcher(URL.matcher(text).replaceAll(" ")).replaceAll(" ");
        int han = 0, kana = 0, hangul = 0, latin = 0, thai = 0, greek = 0, hebrew = 0, other = 0;
        int chineseScript = 0;
        for (int offset = 0; offset < body.length();) {
            int point = body.codePointAt(offset);
            offset += Character.charCount(point);
            if (!Character.isLetter(point)) continue;
            switch (Character.UnicodeScript.of(point)) {
                case HAN:
                    han++;
                    chineseScript |= OpenCcChineseScriptData.evidence(point);
                    break;
                case HIRAGANA:
                case KATAKANA: kana++; break;
                case HANGUL: hangul++; break;
                case LATIN: latin++; break;
                case THAI: thai++; break;
                case GREEK: greek++; break;
                case HEBREW: hebrew++; break;
                case COMMON:
                case INHERITED: break;
                default: other++;
            }
        }
        if (other > 0) return "";
        int groups = (han + kana + hangul > 0 ? 1 : 0) + (latin > 0 ? 1 : 0)
                + (thai > 0 ? 1 : 0) + (greek > 0 ? 1 : 0) + (hebrew > 0 ? 1 : 0);
        if (groups != 1) return "";
        if (kana > 0) return hangul == 0 ? "ja" : "";
        if (hangul > 0) return "ko";
        if (han > 0) {
            if (chineseScript == OpenCcChineseScriptData.SIMPLIFIED) return "zh-Hans";
            if (chineseScript == OpenCcChineseScriptData.TRADITIONAL) return "zh-Hant";
            return chineseScript == 0 ? "zh" : "";
        }
        if (thai > 0) return "th";
        if (greek > 0) return "el";
        if (hebrew > 0) return "he";
        return latinLanguage(body);
    }

    private static boolean isChinese(String language) {
        return "zh".equals(language) || "zh-Hans".equals(language) || "zh-Hant".equals(language);
    }

    private static String latinLanguage(String text) {
        Set<String> tokens = new HashSet<>(Arrays.asList(text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")));
        tokens.remove("");
        int winner = -1;
        int languageEvidence = -1;
        for (int index = 0; index < LATIN_CODES.length; index++) {
            int distinctive = 0, supporting = 0;
            for (String token : tokens) {
                if (DISTINCTIVE_WORDS.get(index).contains(token)) distinctive++;
                if (SUPPORTING_WORDS.get(index).contains(token)) supporting++;
            }
            if (distinctive == 0) continue;
            // Even a short phrase in another known language keeps a mixed comment eligible.
            if (languageEvidence != -1) return "";
            languageEvidence = index;
            // A lone greeting or a few known words within unknown prose are insufficient.
            if (distinctive + supporting < 2 || (distinctive + supporting) * 4 < tokens.size() * 3) continue;
            if (winner != -1) return "";
            winner = index;
        }
        return winner < 0 ? "" : LATIN_CODES[winner];
    }

    private static Set<String> words(String value) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(value.split(" "))));
    }
}
