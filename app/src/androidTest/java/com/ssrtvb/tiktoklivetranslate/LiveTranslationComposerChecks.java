package com.ssrtvb.tiktoklivetranslate;

import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.TextView;

import java.util.concurrent.TimeUnit;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Composer restoration through the real Editable, text watchers and loopback HTTP path. */
final class LiveTranslationComposerChecks {
    private static final long WAIT_MS = 8000;
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;
    private final MockAiServer server;

    LiveTranslationComposerChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
        server = fixture.server;
    }

    void composerUndoSurvivesIdenticalEditableRefresh() throws Exception {
        undoSurvivesIdenticalRefresh(false);
    }

    void composerUndoSurvivesIdenticalTextRebind() throws Exception {
        undoSurvivesIdenticalRefresh(true);
    }

    void composerPendingSurvivesIdenticalImeCommit() throws Exception {
        String source = "请求期间输入法提交相同的文字。";
        String translated = "Keep the request while the keyboard commits identical text.";
        Response delayed = server.expect(source, translated, true);
        fixture.ui(() -> {
            activity.composer.setText(source);
            activity.composer.setSelection(activity.composer.length());
            activity.composer.requestFocus();
            LiveTranslation.attachComposer(activity.composer);
            activity.composer.invalidate();
        });
        fixture.await("pending IME test translation action is ready", () -> action(false) != null
                && action(false).isShown() && action(false).isEnabled());
        clickTranslate();
        try {
            check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "pending translation reaches the loopback server");
            fixture.ui(() -> {
                InputConnection connection = activity.composer.onCreateInputConnection(new EditorInfo());
                check(connection != null, "native editor provides an input connection");
                check(connection.setSelection(0, activity.composer.length()), "IME can select the original draft");
                check(connection.commitText(source, 1), "IME commits the identical draft text");
                equal(source, activity.composer.getText().toString(), "IME commit changes no visible character");
                check(!action(false).isEnabled(), "identical IME commit does not cancel the pending request");
            });
            delayed.release.countDown();
            fixture.await("the original pending request fills the translated text", () -> translated.contentEquals(activity.composer.getText())
                    && action(true) != null && action(true).isShown());
            fixture.ui(() -> {
                TextView undo = action(true);
                check(undo != null && undo.isShown(), "pending no-op commit still exposes restoration after success");
                check(undo.performClick(), "restoration handles the post-IME result");
                equal(source, activity.composer.getText().toString(), "post-IME restoration recovers the exact original draft");
                equal(View.GONE, undo.getVisibility(), "restoration is consumed after the pending result is restored");
            });
            equal(1, delayed.requests.get(), "identical IME commit keeps one service request");
        } finally {
            delayed.release.countDown();
        }
    }

    private void undoSurvivesIdenticalRefresh(boolean rebind) throws Exception {
        String mention = "@Undo User";
        String body = rebind ? "宿主重新设置相同文字后仍可恢复原文。" : "输入法提交相同文字后仍可恢复原文。";
        String translated = rebind ? "Keep the original after the host rebinds identical text."
                : "Keep the original after the keyboard commits identical text.";
        String source = mention + " " + body;
        String accepted = mention + " " + translated;
        ReplyMention nativeMention = new ReplyMention();
        Response response = server.expect(body, translated, false);
        fixture.ui(() -> {
            SpannableString rendered = new SpannableString(source);
            rendered.setSpan(nativeMention, 0, mention.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.composer.setText(rendered);
            activity.composer.setSelection(activity.composer.length());
            activity.composer.requestFocus();
            LiveTranslation.attachComposer(activity.composer);
            activity.composer.invalidate();
        });
        fixture.await("translation action is ready", () -> {
            TextView action = action(false);
            return action != null && action.isShown() && action.isEnabled();
        });
        clickTranslate();
        fixture.await("translated text and restoration action are visible", () -> accepted.contentEquals(activity.composer.getText())
                && action(true) != null && action(true).isShown());
        fixture.ui(() -> {
            Editable text = activity.composer.getText();
            TextView undo = action(true);
            check(undo != null && undo.isShown(), "a successful translation exposes restoration");
            assertNativeMention(nativeMention, mention);
            if (rebind) {
                // Hosts can re-publish the same styled text while updating their input state.
                activity.composer.setText(new SpannableString(text));
            } else {
                // An IME may replace a composition with the same committed characters.
                text.replace(mention.length() + 1, text.length(), translated);
            }
            equal(accepted, activity.composer.getText().toString(), "the refresh does not change any visible character");
            assertNativeMention(nativeMention, mention);
            check(undo.isShown(), rebind ? "identical host text rebind must preserve the restoration button"
                    : "identical Editable replacement must preserve the restoration button");
            check(undo.performClick(), "restoration handles the click after an identical refresh");
            equal(source, activity.composer.getText().toString(), "restoration keeps the exact original draft");
            assertNativeMention(nativeMention, mention);
            equal(View.GONE, undo.getVisibility(), "restoration is consumed after restoring the original");
        });
        equal(1, response.requests.get(), "an identical refresh never requires another translation");

        if (rebind) {
            clickTranslate();
            fixture.await("the restored source can be translated again", () -> accepted.contentEquals(activity.composer.getText())
                    && action(true) != null && action(true).isShown());
            fixture.ui(() -> {
                String edited = accepted + " My edit.";
                SpannableString acceptedBeforeEdit = new SpannableString(activity.composer.getText());
                activity.composer.getText().append(" My edit.");
                TextView undo = action(true);
                check(undo == null || undo.getVisibility() == View.GONE, "a real user edit invalidates restoration");
                if (undo != null) undo.performClick();
                equal(edited, activity.composer.getText().toString(), "stale restoration cannot overwrite edited text");
                assertNativeMention(nativeMention, mention);
                activity.composer.setText(acceptedBeforeEdit);
                equal(accepted, activity.composer.getText().toString(), "native refresh can return to the previous translated text");
                check(undo == null || undo.getVisibility() == View.GONE, "returning to old translated text cannot resurrect invalidated restoration");
                if (undo != null) undo.performClick();
                equal(accepted, activity.composer.getText().toString(), "invalidated original remains unavailable after text returns");
                assertNativeMention(nativeMention, mention);
            });
            equal(1, response.requests.get(), "the second translation can use retained successful history");
        }
    }

    private void assertNativeMention(ReplyMention mentionSpan, String mention) {
        Editable text = activity.composer.getText();
        equal(0, text.getSpanStart(mentionSpan), "the native reply span starts at zero");
        equal(mention.length(), text.getSpanEnd(mentionSpan), "the native reply span keeps its original range");
        equal(1, text.getSpans(0, text.length(), ReplyMention.class).length, "the original native reply span is retained once");
    }

    private void clickTranslate() throws Exception {
        fixture.ui(() -> {
            TextView translate = action(false);
            check(translate != null && translate.isShown() && translate.isEnabled(), "translation action is ready");
            check(translate.performClick(), "translation handles the click");
        });
    }

    private TextView action(boolean undo) {
        return action(activity.getWindow().getDecorView(), LiveTranslation.label(activity,
                undo ? "恢复原文" : "翻译", undo ? "Original" : "Translate"));
    }

    private TextView action(View view, String label) {
        if (view instanceof TextView && label.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView found = action(group.getChildAt(index), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static final class ReplyMention extends CharacterStyle {
        @Override public void updateDrawState(TextPaint paint) { }
    }
}
