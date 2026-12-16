package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveTranslationPolicyTest {
    @Test public void skipsEmojiAndNumbersButKeepsMultilingualComments() {
        assertFalse(LiveTranslationPolicy.translatable(null));
        assertFalse(LiveTranslationPolicy.translatable(" 123 👋❤️ "));
        assertTrue(LiveTranslationPolicy.translatable("你好 👋"));
        assertTrue(LiveTranslationPolicy.translatable("ありがとう"));
        assertTrue(LiveTranslationPolicy.translatable("مرحبا"));
    }

    @Test public void nativeEmojiNamesDoNotCreateTranslatableBodyText() {
        assertFalse(LiveTranslationPolicy.translatable("[thanks]"));
        assertFalse(LiveTranslationPolicy.translatable(" [thanks][laugh][jolliespeechless] 123 👋 "));
        assertTrue(LiveTranslationPolicy.translatable("hello[thanks]"));
        assertTrue(LiveTranslationPolicy.translatable("[thanks]谢谢大家"));
        assertTrue(LiveTranslationPolicy.translatable("[普通句子]"));
        assertTrue(LiveTranslationPolicy.translatable("[unrecognized]"));
    }

    @Test public void preservesOriginalForManualUndoAfterTranslation() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("你好 👋\n@alice");
        assertTrue(draft.accept("你好 👋\n@alice", "你好 👋\n@alice", "Hello 👋\n@alice"));
        assertEquals("你好 👋\n@alice", draft.undo("Hello 👋\n@alice"));
        assertNull(draft.undo("Hello 👋\n@alice"));
    }

    @Test public void editEvenBackToSameTextInvalidatesOldResult() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("原文");
        draft.invalidate(); // The user edits the draft.
        draft.invalidate(); // Returning to the original text must not revive the pending result.
        assertFalse(draft.matches("原文"));
        assertFalse(draft.accept("原文", "原文", "Original"));
        assertNull(draft.undo("原文"));
    }

    @Test public void identicalNativeRefreshMatchesPendingAndAcceptedDraft() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        assertFalse(draft.matches("原文"));
        draft.begin("原文");
        assertTrue(draft.matches(new String("原文")));
        assertFalse(draft.matches("新输入"));
        assertTrue(draft.accept("原文", "原文", "Translation"));
        assertTrue(draft.matches(new String("Translation")));
        assertFalse(draft.matches("Translation edited"));
        assertEquals("原文", draft.undo("Translation"));
        assertFalse(draft.matches("Translation"));
    }

    @Test public void changedDraftAndFailedTranslationNeverOverwriteOrOfferUndo() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("原文");
        assertFalse(draft.accept("原文", "新草稿", "Translation"));
        assertFalse(draft.accept("原文", "原文", "  "));
        assertNull(draft.undo("原文"));
        draft.begin("另一条");
        assertFalse(draft.accept("原文", "原文", "stale"));
    }

    @Test public void undoDoesNotOverwriteTextChangedOutsideTheTranslationFlow() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("原文");
        assertTrue(draft.accept("原文", "原文", "Translation"));
        assertNull(draft.undo("A new draft"));
        assertNull(draft.undo("Translation"));
    }

    @Test public void cancellingPendingWorkRejectsItsResultButKeepsAnAcceptedUndo() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("原文");
        draft.cancelPending();
        assertFalse(draft.accept("原文", "原文", "stale"));
        assertNull(draft.undo("stale"));
        draft.begin("原文");
        assertTrue(draft.accept("原文", "原文", "Translation"));
        draft.cancelPending();
        assertEquals("原文", draft.undo("Translation"));
    }

    @Test public void aSecondTranslationStartsItsOwnUndoState() {
        LiveTranslationPolicy.Draft draft = new LiveTranslationPolicy.Draft();
        draft.begin("原文");
        assertTrue(draft.accept("原文", "原文", "Translation"));
        draft.begin("Translation");
        assertNull(draft.undo("Translation"));
        draft.begin("Translation");
        assertTrue(draft.accept("Translation", "Translation", "New translation"));
        assertEquals("Translation", draft.undo("New translation"));
    }

    @Test public void removingAnOldTranslationPreservesANativeReboundRowsLineLimit() {
        assertEquals(2, LiveTranslationPolicy.restoreMaxLines(5, 5, 2));
        assertEquals(1, LiveTranslationPolicy.restoreMaxLines(1, 5, 2));
        assertEquals(Integer.MAX_VALUE, LiveTranslationPolicy.restoreMaxLines(Integer.MAX_VALUE, 5, 2));
        assertEquals(-1, LiveTranslationPolicy.restoreMaxLines(-1, -1, -1));
        assertEquals(5, LiveTranslationPolicy.restoreMaxLines(5, -1, 2));
    }
}
