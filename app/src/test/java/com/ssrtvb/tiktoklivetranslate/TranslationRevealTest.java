package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import static org.junit.Assert.*;

public class TranslationRevealTest {
    @Test public void emptyValuesAndClampedOffsetsAlwaysTerminate() {
        assertEquals(0, new TranslationReveal.Plan(null, 3, true).endAt(1, 2));
        assertEquals(0, new TranslationReveal.Plan("", -3, true).endAt(1, 2));
        assertEquals(0, new TranslationReveal.Plan("abc", -3, true).endAt(0, 3));
        assertEquals(1, new TranslationReveal.Plan("abc", -3, true).endAt(1, 3));
        assertEquals(3, new TranslationReveal.Plan("abc", 99, true).endAt(0, 3));
        assertEquals(3, new TranslationReveal.Plan("abc", 3, true).endAt(0, 3));
    }

    @Test public void characterPlanAdvancesByDisplayedCharacters() {
        String text = "你好 abc";
        TranslationReveal.Plan plan = new TranslationReveal.Plan(text, true);
        assertEquals(2, plan.endAt(2, 6));
        assertEquals(4, plan.endAt(4, 6));
        assertEquals(text.length(), plan.endAt(6, 6));
    }

    @Test public void emojiClustersAndCombiningCharactersStayWhole() {
        for (String cluster : new String[]{
                "😀", "👩‍💻", "👨‍👩‍👧‍👦", "👍🏽", "👩🏽‍🚀", "❤️", "1️⃣",
                "e\u0301", "a\u0301\u0327", "\u0915\u093f", "\udb40\udd00",
                "🏴\udb40\udc67\udb40\udc62\udb40\udc65\udb40\udc6e\udb40\udc67\udb40\udc7f"
        }) {
            TranslationReveal.Plan plan = new TranslationReveal.Plan(cluster + "x", true);
            assertEquals(cluster, cluster.length(), plan.endAt(1, 2));
            assertEquals(cluster, cluster.length() + 1, plan.endAt(2, 2));
        }
    }

    @Test public void regionalIndicatorsFormPairsWithoutJoiningTheNextFlag() {
        String first = "🇨🇳", second = "🇺🇸";
        String text = first + second + "🇯";
        TranslationReveal.Plan plan = new TranslationReveal.Plan(text, true);
        assertEquals(first.length(), plan.endAt(1, 3));
        assertEquals(first.length() + second.length(), plan.endAt(2, 3));
        assertEquals(text.length(), plan.endAt(3, 3));
    }

    @Test public void invalidStartingOffsetsAdvancePastTheWholeContainingCluster() {
        for (String cluster : new String[]{"😀", "👩‍💻", "e\u0301", "🇨🇳", "👍🏽"}) {
            for (int offset = 1; offset < cluster.length(); offset++) {
                assertEquals(cluster + "/" + offset, cluster.length(),
                        new TranslationReveal.Plan(cluster + "x", offset, true).endAt(0, 2));
            }
        }
    }

    @Test public void usernamesAppearAsWholeUnitsIncludingUnicodeAndRepeatedMentions() {
        for (String mention : new String[]{"@Alice.Name_123", "@用户", "@e\u0301clair", "@𝒜lice", "@_name"}) {
            String text = "Hi " + mention + "!";
            int start = 3, end = start + mention.length();
            assertEquals(mention, end, new TranslationReveal.Plan(text, start, true).endAt(1, 2));
            for (int inside = start + 1; inside < end; inside++) {
                assertEquals(mention + "/" + inside, end,
                        new TranslationReveal.Plan(text, inside, true).endAt(0, 2));
            }
            assertEquals(text.length(), new TranslationReveal.Plan(text, end, true).endAt(1, 1));
        }
        String mentions = "@Alice@Bob";
        TranslationReveal.Plan plan = new TranslationReveal.Plan(mentions, true);
        assertEquals(6, plan.endAt(1, 2));
        assertEquals(mentions.length(), plan.endAt(2, 2));
        assertEquals(1, new TranslationReveal.Plan("@!", true).endAt(1, 2));
    }

    @Test public void nativeEmojiCodesAreWholeRevealUnitsButOrdinaryBracketsAreText() {
        for (String code : new String[]{"[thanks]", "[laugh]", "[jolliespeechless]"}) {
            String text = "Hi " + code + "!";
            int start = 3, end = start + code.length();
            assertEquals(code, end, new TranslationReveal.Plan(text, start, true).endAt(1, 2));
            for (int inside = start + 1; inside < end; inside++) {
                for (boolean byCharacter : new boolean[]{true, false}) {
                    assertEquals(code + "/" + inside + "/" + byCharacter, end,
                            new TranslationReveal.Plan(text, inside, byCharacter).endAt(0, 1000));
                }
            }
            assertEquals(text.length(), new TranslationReveal.Plan(text, end, true).endAt(1, 1));
        }
        assertEquals(1, new TranslationReveal.Plan("[普通句子]", true).endAt(1, 6));
        assertEquals(1, new TranslationReveal.Plan("[unrecognized]", true).endAt(1, 14));
    }

    @Test public void lineBreaksAndDecomposedHangulAreNotSplit() {
        assertEquals(2, new TranslationReveal.Plan("\r\nx", true).endAt(1, 2));
        assertEquals(2, new TranslationReveal.Plan("\r\nx", 1, true).endAt(0, 2));
        String syllable = "\u1112\u1161\u11ab";
        assertEquals(syllable.length(), new TranslationReveal.Plan(syllable + "!", true).endAt(1, 2));
    }

    @Test public void characterPlanFollowsElapsedTimeAndCompletesOnALateFrame() {
        TranslationReveal.Plan plan = new TranslationReveal.Plan("abcd", true);
        assertEquals(0, plan.endAt(0, 1000));
        assertEquals(0, plan.endAt(249, 1000));
        assertEquals(1, plan.endAt(250, 1000));
        assertEquals(2, plan.endAt(500, 1000));
        assertEquals(3, plan.endAt(999, 1000));
        assertEquals(4, plan.endAt(1000, 1000));
        assertEquals(4, plan.endAt(Long.MAX_VALUE, 1000));
    }

    @Test public void chunkPlanAdvancesInEightTimeStages() {
        TranslationReveal.Plan plan = new TranslationReveal.Plan("abcdefghijklmnop", false);
        for (int stage = 0; stage < 8; stage++) {
            assertEquals(stage * 2, plan.endAt(stage * 100L, 800));
            assertEquals(stage * 2, plan.endAt(stage * 100L + 99, 800));
        }
        assertEquals(16, plan.endAt(800, 800));
        TranslationReveal.Plan shortPlan = new TranslationReveal.Plan("abc", false);
        assertEquals(2, shortPlan.endAt(799, 800));
        assertEquals(3, shortPlan.endAt(800, 800));
    }

    @Test public void timePlansRevealWholeCharactersAndHandlesInEitherStyle() {
        String[] units = {"a\u0301", "👩🏽‍🚀", "🇨🇳", "[thanks]", "@Alice.Name_123", "[heart]", "!"};
        String text = String.join("", units);
        for (boolean byCharacter : new boolean[]{true, false}) {
            TranslationReveal.Plan plan = new TranslationReveal.Plan(text, byCharacter);
            int[] boundaries = new int[units.length + 1];
            for (int i = 0; i < units.length; i++) boundaries[i + 1] = boundaries[i] + units[i].length();
            int previous = 0;
            for (int elapsed = 0; elapsed <= 1000; elapsed++) {
                int end = plan.endAt(elapsed, 1000);
                assertTrue(end >= previous);
                boolean safe = false;
                for (int boundary : boundaries) safe |= end == boundary;
                assertTrue("atomic boundary at " + elapsed + "/" + byCharacter, safe);
                previous = end;
            }
            assertEquals(text.length(), previous);
        }
    }

    @Test public void plansContinueFromExistingPrefixesWithoutRevealingThemAgain() {
        String text = "Hi 👩‍💻@Alice!";
        int emojiEnd = "Hi 👩‍💻".length();
        TranslationReveal.Plan characters = new TranslationReveal.Plan(text, emojiEnd, true);
        assertEquals(emojiEnd, characters.endAt(0, 1000));
        assertEquals(emojiEnd, characters.endAt(499, 1000));
        assertEquals(text.length() - 1, characters.endAt(500, 1000));
        assertEquals(text.length(), characters.endAt(1000, 1000));
        TranslationReveal.Plan chunks = new TranslationReveal.Plan(text, emojiEnd, false);
        assertEquals(emojiEnd, chunks.endAt(499, 1000));
        assertEquals(text.length() - 1, chunks.endAt(500, 1000));
        assertEquals(text.length(), chunks.endAt(1000, 1000));
        assertEquals(emojiEnd, new TranslationReveal.Plan(text, 4, true).endAt(0, 1000));
        assertEquals(text.length() - 1, new TranslationReveal.Plan(text, emojiEnd + 2, true).endAt(0, 1000));
    }

    @Test public void plansClampInvalidInputsAndAvoidTimeArithmeticOverflow() {
        assertEquals(0, new TranslationReveal.Plan(null, true).endAt(Long.MAX_VALUE, 0));
        assertEquals(0, new TranslationReveal.Plan("", false).endAt(Long.MIN_VALUE, 10));
        TranslationReveal.Plan plan = new TranslationReveal.Plan("abcd", -100, true);
        assertEquals(0, plan.endAt(Long.MIN_VALUE, 100));
        assertEquals(4, plan.endAt(0, 0));
        assertEquals(4, plan.endAt(-1, -1));
        assertEquals(4, new TranslationReveal.Plan("abcd", 100, false).endAt(0, 100));
        assertEquals(3, plan.endAt(Integer.MAX_VALUE - 1L, Integer.MAX_VALUE));
        assertEquals(4, plan.endAt(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(3, new TranslationReveal.Plan("abcd", false)
                .endAt(Integer.MAX_VALUE - 1L, Integer.MAX_VALUE));
    }
}
