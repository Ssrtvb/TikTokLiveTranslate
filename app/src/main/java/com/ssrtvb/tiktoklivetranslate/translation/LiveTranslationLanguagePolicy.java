package com.ssrtvb.tiktoklivetranslate.translation;

import com.ssrtvb.tiktoklivetranslate.comment.LiveEmojiCodes;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Conservative, local eligibility hints. Uncertain or mixed-language text is still translated. */
public final class LiveTranslationLanguagePolicy {
    private static final List<String> CODES = Collections.unmodifiableList(Arrays.asList(
            "zh-Hans", "zh-Hant", "ja", "ko", "en", "es", "fr", "de", "pt", "th", "el", "he",
            "it", "ru", "ar", "vi", "tr", "id", "ms", "tl", "hi", "uk", "fa", "bn"));
    private static final List<String> CHINESE_CODES = CODES.subList(0, 2);
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_.])@[\\p{L}\\p{M}\\p{N}_.]+");
    private static final Pattern ARABIC_DECORATION = Pattern.compile("[\\u0640\\u064B-\\u065F\\u0670]");
    private static final Vocabulary[] LATIN = {
            new Vocabulary("en", "hello thanks thank welcome morning evening everyone everybody really please beautiful",
                    "the you your are how this that good love have here friend friends"),
            new Vocabulary("es", "hola gracias buenos buenas noches mucho muchas español española eres estoy",
                    "que qué como cómo por para los las una con bien día dias días"),
            new Vocabulary("fr", "bonjour bonsoir merci beaucoup bienvenue français française salut êtes suis",
                    "vous votre pour avec comment une les des est très bien amis"),
            new Vocabulary("de", "hallo danke guten schön schönheit willkommen deutsch deutsche bitte bist",
                    "ich du sie ist das die der und wie euch sehr dich"),
            new Vocabulary("pt", "olá obrigado obrigada português portuguesa você vocês muito boa noite parabéns",
                    "como para uma que tudo bom bem meu minha gosto amo"),
            new Vocabulary("it", "ciao grazie buongiorno buonasera arrivederci italiano italiana benvenuto benvenuta bellissimo bellissima",
                    "a tutti per molto che come stai sei bene buona sera notte"),
            new Vocabulary("vi", "chào cảm ơn mọi người khỏe thích tiếng việt đẹp",
                    "xin bạn các rất quá đang là của và tôi anh chị em"),
            new Vocabulary("tr", "merhaba teşekkür teşekkürler türkçe günaydın nasılsın güzel hoşgeldin hoşgeldiniz",
                    "çok bir iyi geceler akşamlar size seni seviyorum ben nasılsınız ederim"),
            // Common Indonesian/Malay greetings alone cannot distinguish the two languages.
            new Vocabulary("id", "makasih banget nggak enggak kalian",
                    "terima kasih saya kamu sangat suka semua selamat pagi malam ini itu dan untuk"),
            new Vocabulary("ms", "awak korang jom sungguh budak melayu tahniah",
                    "terima kasih saya anda sangat suka semua selamat pagi malam ini itu dan untuk"),
            new Vocabulary("tl", "salamat kamusta kumusta magandang mabuhay pilipino pilipina maraming masaya",
                    "po sa ang mga ka kayo lahat gabi umaga mahal kita at ako mo namin")
    };
    private static final Vocabulary[] CYRILLIC = {
            new Vocabulary("ru", "привет спасибо пожалуйста здравствуйте доброе добрый спокойной отлично красивый красиво русский русская",
                    "всем очень утро вечер день ночи как дела вы ты вас люблю это да нет друзья за здесь большое"),
            new Vocabulary("uk", "привіт дякую гарного українська український українською всім дуже вітаю друзі ранку чудово",
                    "будь ласка доброго вам вас це як справи я ти люблю добрий день вечір")
    };
    private static final Vocabulary[] ARABIC = {
            new Vocabulary("ar", "مرحبا شكرا أهلا أحبكم جميل جميلة رائع رائعة العربية",
                    "بكم الجميع جميعا جزيلا يا صباح مساء الخير لك لكم هذا انا أنا أنت انتم أنتم أحبك مع من في على كل الله سلام"),
            new Vocabulary("fa", "ممنون سپاس متشکرم خیلی فارسی درود دارم هستی",
                    "سلام از به برای همه خوب دوست دوستت من تو شما روز شب بخیر و")
    };
    private static final Vocabulary[] DEVANAGARI = {
            new Vocabulary("hi", "कैसे कैसी कैसा तुम्हारा तुम्हारी मुझे आपको आपका आपकी हिन्दी हिंदी सबको बहुत",
                    "नमस्ते धन्यवाद अच्छा अच्छी आप सब सभी हो हैं है मैं प्यार दोस्तों सुंदर शुभ सुबह रात ये यह के की का से को और")
    };
    private static final Vocabulary[] BENGALI = {
            new Vocabulary("bn", "কেমন সবাই সবাইকে তোমাকে তোমার বাংলা বাংলাদেশ অসাধারণ অনেক",
                    "নমস্কার ধন্যবাদ ভালো খুব আমি তুমি আপনি আছেন আছি আছে এই এটা এবং শুভ সকাল রাত বন্ধু ভাল")
    };

    private LiveTranslationLanguagePolicy() { }

    public static List<String> supportedCodes() { return CODES; }

    /** An explicit Chinese script takes precedence over its region; plain zh remains a legacy alias. */
    public static String canonical(String language) {
        if (language == null) return "";
        String tag = language.trim().toLowerCase(Locale.ROOT);
        if (!tag.matches("[a-z]{2,3}(-[a-z0-9]{2,8})*")) return "";
        String[] parts = tag.split("-");
        String base = parts[0];
        if ("fil".equals(base)) base = "tl";
        else if ("in".equals(base)) base = "id";
        else if ("iw".equals(base)) base = "he";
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

    public static List<String> defaultsForTarget(String language) {
        String base = canonical(language);
        if ("zh".equals(base)) return CHINESE_CODES;
        return base.isEmpty() ? Collections.emptyList() : Collections.singletonList(base);
    }

    public static boolean isExcluded(String text, Collection<String> languages) {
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
     * Shared Latin, Cyrillic, Arabic, Devanagari and Bengali scripts need distinctive vocabulary
     * plus supporting words. A script alone cannot identify the newly supported languages.
     */
    public static String detectedLanguage(String text) {
        if (text == null || text.isEmpty()) return "";
        String body = LiveEmojiCodes.strip(MENTION.matcher(URL.matcher(text).replaceAll(" ")).replaceAll(" "));
        int han = 0, kana = 0, hangul = 0, latin = 0, thai = 0, greek = 0, hebrew = 0, other = 0;
        int cyrillic = 0, arabic = 0, devanagari = 0, bengali = 0;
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
                case CYRILLIC: cyrillic++; break;
                case ARABIC: arabic++; break;
                case DEVANAGARI: devanagari++; break;
                case BENGALI: bengali++; break;
                case COMMON:
                case INHERITED: break;
                default: other++;
            }
        }
        if (other > 0) return "";
        int groups = (han + kana + hangul > 0 ? 1 : 0) + (latin > 0 ? 1 : 0)
                + (thai > 0 ? 1 : 0) + (greek > 0 ? 1 : 0) + (hebrew > 0 ? 1 : 0)
                + (cyrillic > 0 ? 1 : 0) + (arabic > 0 ? 1 : 0)
                + (devanagari > 0 ? 1 : 0) + (bengali > 0 ? 1 : 0);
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
        if (cyrillic > 0) return vocabularyLanguage(body, CYRILLIC);
        if (arabic > 0) return vocabularyLanguage(body, ARABIC);
        if (devanagari > 0) return vocabularyLanguage(body, DEVANAGARI);
        if (bengali > 0) return vocabularyLanguage(body, BENGALI);
        return vocabularyLanguage(body, LATIN);
    }

    private static boolean isChinese(String language) {
        return "zh".equals(language) || "zh-Hans".equals(language) || "zh-Hant".equals(language);
    }

    private static String vocabularyLanguage(String text, Vocabulary[] languages) {
        Set<String> tokens = new HashSet<>(Arrays.asList(normalizeVocabulary(text).split("[^\\p{L}\\p{M}]+")));
        tokens.remove("");
        int winner = -1;
        int languageEvidence = -1;
        for (int index = 0; index < languages.length; index++) {
            Vocabulary language = languages[index];
            int distinctive = 0, known = 0;
            for (String token : tokens) {
                boolean matches = language.distinctive.contains(token);
                if (matches) distinctive++;
                if (matches || language.supporting.contains(token)) known++;
            }
            if (distinctive == 0) continue;
            // Even a short phrase in another known language keeps a mixed comment eligible.
            if (languageEvidence != -1) return "";
            languageEvidence = index;
            // A lone greeting or a few known words within unknown prose are insufficient.
            if (known < 2 || known * 4 < tokens.size() * 3) continue;
            if (winner != -1) return "";
            winner = index;
        }
        return winner < 0 ? "" : languages[winner].code;
    }

    private static String normalizeVocabulary(String value) {
        String normalized = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
        // Turkish capital İ lowercases to i + combining dot with Locale.ROOT.
        return ARABIC_DECORATION.matcher(normalized.replace("i\u0307", "i")).replaceAll("");
    }

    private static Set<String> words(String value) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(normalizeVocabulary(value).split(" "))));
    }

    private static final class Vocabulary {
        final String code;
        final Set<String> distinctive;
        final Set<String> supporting;

        Vocabulary(String code, String distinctive, String supporting) {
            this.code = code;
            this.distinctive = words(distinctive);
            this.supporting = words(supporting);
        }
    }
}
