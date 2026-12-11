package com.huayu.tiktoklivetranslate;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class LiveTranslationLanguagePolicyTest {
    @Test public void recognizesChineseJapaneseAndKoreanWithoutConfusingSharedHan() {
        assertEquals("zh", LiveTranslationLanguagePolicy.detectedLanguage("你好 👋"));
        assertEquals("zh-Hans", LiveTranslationLanguagePolicy.detectedLanguage("欢迎来到直播间！"));
        assertEquals("zh-Hant", LiveTranslationLanguagePolicy.detectedLanguage("歡迎來到直播間！"));
        assertEquals("ja", LiveTranslationLanguagePolicy.detectedLanguage("今日はありがとう 😊"));
        assertEquals("ja", LiveTranslationLanguagePolicy.detectedLanguage("コンニチハ"));
        assertEquals("ja", LiveTranslationLanguagePolicy.detectedLanguage("歡迎欢迎 こんにちは"));
        assertEquals("ko", LiveTranslationLanguagePolicy.detectedLanguage("안녕하세요 반갑습니다"));
        assertEquals("ko", LiveTranslationLanguagePolicy.detectedLanguage("韓國 안녕"));
    }

    @Test public void recognizesCommonSimplifiedAndTraditionalComments() {
        for (String text : new String[]{"谢谢大家", "喜欢", "简体", "汉语学习", "后台设置", "干净", "发型真好看"}) {
            assertEquals(text, "zh-Hans", LiveTranslationLanguagePolicy.detectedLanguage(text));
        }
        for (String text : new String[]{"謝謝大家", "喜歡", "繁體", "漢語學習", "後臺設置", "乾淨", "髮型真好看",
                "群裏的伙計都來了", "山峰與床上的秘密", "唔該多謝晒", "吓，呢個係咩嚟㗎"}) {
            assertEquals(text, "zh-Hant", LiveTranslationLanguagePolicy.detectedLanguage(text));
        }
    }

    @Test public void sharedAndRegionalCharactersDoNotPretendToIdentifyOneScript() {
        for (String text : new String[]{"你好", "后", "里", "干", "台", "系", "于", "云万丑了丰余", "皇后",
                "后台", "乾隆", "群峰床秘", "温税脱户揾", "咁都得", "八字算命天干地支", "晒吓"}) {
            assertEquals(text, "zh", LiveTranslationLanguagePolicy.detectedLanguage(text));
        }
    }

    @Test public void mixedChineseScriptsRemainEligibleForTranslation() {
        for (String text : new String[]{"歡迎来到直播間", "喜欢繁體", "谢谢大家謝謝大家", "简繁混用體"}) {
            assertEquals(text, "", LiveTranslationLanguagePolicy.detectedLanguage(text));
            assertFalse(text, LiveTranslationLanguagePolicy.isExcluded(text, LiveTranslationLanguagePolicy.supportedCodes()));
            assertFalse(text, LiveTranslationLanguagePolicy.isExcluded(text, Collections.singletonList("zh")));
        }
    }

    @Test public void scriptEvidenceHandlesSupplementaryHanWithoutSplittingSurrogates() {
        assertEquals("zh-Hans", LiveTranslationLanguagePolicy.detectedLanguage("𠀾"));
        assertEquals("zh-Hant", LiveTranslationLanguagePolicy.detectedLanguage("𠁞"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("𠀾𠁞"));
    }

    @Test public void distinctiveScriptsCanBeExcludedLocally() {
        assertEquals("th", LiveTranslationLanguagePolicy.detectedLanguage("สวัสดีครับ"));
        assertEquals("el", LiveTranslationLanguagePolicy.detectedLanguage("Γεια σας"));
        assertEquals("he", LiveTranslationLanguagePolicy.detectedLanguage("שלום חברים"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("Привет всем"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("مرحبا جميعا"));
    }

    @Test public void handlesLinksEmojiAndNumbersDoNotChangeTheBodyLanguage() {
        assertEquals("zh", LiveTranslationLanguagePolicy.detectedLanguage("@alice.123 你好 ❤️ 123"));
        assertEquals("zh-Hans", LiveTranslationLanguagePolicy.detectedLanguage("@alice @bob 欢迎 https://example.test/live"));
        assertEquals("zh-Hans", LiveTranslationLanguagePolicy.detectedLanguage("@繁體名稱 欢迎 https://example.test/繁體"));
        assertEquals("zh-Hant", LiveTranslationLanguagePolicy.detectedLanguage("@简体名称 歡迎 https://example.test/简体"));
        assertEquals("ja", LiveTranslationLanguagePolicy.detectedLanguage("@中文用户名 ありがとうございます https://a.test"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("@中文名 hello"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("@Feruz Avezov 你好"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("@alice www.example.test 123 👋"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("🈳 123 👋"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage(null));
    }

    @Test public void mixedScriptsAndUnknownLatinRemainEligibleForTranslation() {
        for (String text : new String[]{"你好 hello everyone", "こんにちは welcome", "안녕 hello", "שלום hello",
                "你好 สวัสดี", "こんにちは 안녕", "arbitrary product wording", "ciao a tutti", "hello", "bonjour"}) {
            assertEquals(text, "", LiveTranslationLanguagePolicy.detectedLanguage(text));
            assertFalse(text, LiveTranslationLanguagePolicy.isExcluded(text, LiveTranslationLanguagePolicy.supportedCodes()));
        }
    }

    @Test public void latinLanguagesNeedDistinctiveEvidenceAndCanRemainAmbiguous() {
        assertEquals("en", LiveTranslationLanguagePolicy.detectedLanguage("Hello everyone, welcome!"));
        assertEquals("es", LiveTranslationLanguagePolicy.detectedLanguage("Hola, muchas gracias"));
        assertEquals("fr", LiveTranslationLanguagePolicy.detectedLanguage("Bonjour et merci beaucoup"));
        assertEquals("de", LiveTranslationLanguagePolicy.detectedLanguage("Hallo und guten Morgen"));
        assertEquals("pt", LiveTranslationLanguagePolicy.detectedLanguage("Olá, muito obrigado"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("hello everyone bonjour merci"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("hello everyone welcome merci"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("hello everyone lorem ipsum dolor sit amet"));
        assertEquals("", LiveTranslationLanguagePolicy.detectedLanguage("hello hello hello everyone lorem ipsum"));
    }

    @Test public void chineseScriptTagsOverrideRegionsAndGenericChineseRemainsCompatible() {
        assertEquals("zh", LiveTranslationLanguagePolicy.canonical("zh"));
        assertEquals("zh-Hant", LiveTranslationLanguagePolicy.canonical(" ZH-Hant "));
        assertEquals("zh-Hans", LiveTranslationLanguagePolicy.canonical("zh-Hans"));
        for (String region : new String[]{"CN", "SG", "MY"}) {
            assertEquals(region, "zh-Hans", LiveTranslationLanguagePolicy.canonical("zh-" + region));
            assertEquals(region, "zh-Hant", LiveTranslationLanguagePolicy.canonical("zh-Hant-" + region));
        }
        for (String region : new String[]{"TW", "HK", "MO"}) {
            assertEquals(region, "zh-Hant", LiveTranslationLanguagePolicy.canonical("zh-" + region));
            assertEquals(region, "zh-Hans", LiveTranslationLanguagePolicy.canonical("zh-Hans-" + region));
        }
        assertEquals("", LiveTranslationLanguagePolicy.canonical("zh-Hans-Hant"));
        assertEquals("en", LiveTranslationLanguagePolicy.canonical("EN-us"));
        assertEquals("", LiveTranslationLanguagePolicy.canonical("ru"));
        assertEquals("", LiveTranslationLanguagePolicy.canonical("en_uk"));
        assertEquals("", LiveTranslationLanguagePolicy.canonical(null));
    }

    @Test public void defaultsFollowChineseScriptAndGenericChineseIncludesBothScripts() {
        assertEquals(Collections.singletonList("zh-Hans"), LiveTranslationLanguagePolicy.defaultsForTarget("zh-Hans"));
        assertEquals(Collections.singletonList("zh-Hant"), LiveTranslationLanguagePolicy.defaultsForTarget("zh-Hant"));
        assertEquals(Arrays.asList("zh-Hans", "zh-Hant"), LiveTranslationLanguagePolicy.defaultsForTarget("zh"));
        assertEquals(Collections.singletonList("zh-Hans"), LiveTranslationLanguagePolicy.defaultsForTarget("zh-CN"));
        assertEquals(Collections.singletonList("zh-Hant"), LiveTranslationLanguagePolicy.defaultsForTarget("zh-TW"));
        assertEquals(Collections.singletonList("en"), LiveTranslationLanguagePolicy.defaultsForTarget("en-US"));
        assertEquals(Collections.emptyList(), LiveTranslationLanguagePolicy.defaultsForTarget("ru"));
        assertFalse(LiveTranslationLanguagePolicy.supportedCodes().contains("zh"));
        assertTrue(LiveTranslationLanguagePolicy.supportedCodes().containsAll(Arrays.asList("zh-Hans", "zh-Hant")));
        assertThrows(UnsupportedOperationException.class, () -> LiveTranslationLanguagePolicy.defaultsForTarget("zh").add("xx"));
        assertThrows(UnsupportedOperationException.class, () -> LiveTranslationLanguagePolicy.supportedCodes().add("xx"));
    }

    @Test public void selectionsKeepScriptsSeparateAndSharedHanMatchesEitherChineseChoice() {
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("欢迎", Collections.singletonList("zh-Hans")));
        assertFalse(LiveTranslationLanguagePolicy.isExcluded("欢迎", Collections.singletonList("zh-Hant")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("歡迎", Collections.singletonList("zh-Hant")));
        assertFalse(LiveTranslationLanguagePolicy.isExcluded("歡迎", Collections.singletonList("zh-Hans")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("欢迎", Collections.singletonList("zh")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("歡迎", Collections.singletonList("zh")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("欢迎", Collections.singletonList("zh-CN")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("歡迎", Collections.singletonList("zh-TW")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("你好", Collections.singletonList("zh-Hans")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("你好", Collections.singletonList("zh-Hant")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("你好", Collections.singletonList("zh")));
        assertTrue(LiveTranslationLanguagePolicy.isExcluded("你好", Arrays.asList("en", "zh-Hant")));
        assertFalse(LiveTranslationLanguagePolicy.isExcluded("你好", Collections.singletonList("ja")));
        assertFalse(LiveTranslationLanguagePolicy.isExcluded("你好", Collections.emptyList()));
        assertFalse(LiveTranslationLanguagePolicy.isExcluded("你好", null));
    }
}
