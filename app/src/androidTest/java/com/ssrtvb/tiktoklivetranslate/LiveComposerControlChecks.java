package com.ssrtvb.tiktoklivetranslate;

import android.app.Dialog;
import android.graphics.Rect;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation.*;

/** Attached native editors exercise the real toolbar, client, and saved-draft lifecycle. */
final class LiveComposerControlChecks {
    private static final String MENTION = "@Full Native Name ";
    private static final String QUOTE = "Full Native Name: The original native reply reference.";
    private final LiveTranslationInstrumentation fixture;
    private final LiveTranslationTestActivity activity;

    LiveComposerControlChecks(LiveTranslationInstrumentation fixture) {
        this.fixture = fixture;
        activity = fixture.activity;
    }

    void composerUsesIndependentOutgoingModel() throws Exception {
        String source = "发送草稿使用独立的模型配置。";
        String translated = "Outgoing drafts use their independently selected model.";
        String backup = fixture.uiValue(AiTranslationSettings::exportPublic);
        AiTranslationSettings.Profile incoming = fixture.uiValue(() -> AiTranslationSettings.active(false));
        String previousOutgoingId = fixture.uiValue(() -> AiTranslationSettings.active(true).id);
        AiTranslationSettings.Profile outgoing = new AiTranslationSettings.Profile(
                incoming.id + "-outgoing-controls", "Independent outgoing fixture", incoming.protocol,
                incoming.baseUrl, incoming.model, incoming.apiKey, incoming.thinking, incoming.userAgent,
                incoming.thinkingEnabled, incoming.customThinking, incoming.thinkingFormat,
                incoming.thinkingEnabledJson, incoming.thinkingDisabledJson, incoming.streamingEnabled);
        Response response = fixture.server.expect(source, translated, false);
        NativeComposer nativeInput = null;
        try {
            fixture.ui(() -> {
                AiTranslationSettings.save(outgoing);
                AiTranslationSettings.select(outgoing.id, true);
                equal(incoming.id, AiTranslationSettings.active(false).id, "selecting an outgoing profile keeps the incoming selection");
                equal(incoming.fingerprint(), AiTranslationSettings.active(false).fingerprint(), "incoming model configuration stays unchanged");
                equal(outgoing.id, AiTranslationSettings.active(true).id, "outgoing profile is selected independently");
                check(!incoming.fingerprint().equals(outgoing.fingerprint()), "independent profile identities produce distinct history keys");
            });
            NativeComposer current = open(source, null, false);
            nativeInput = current;
            String target = fixture.uiValue(LiveComposer::targetLanguage);
            fixture.ui(() -> check(current.composer().translate.performClick(), "toolbar translates with the selected outgoing model"));
            awaitTranslation(current, translated);
            fixture.ui(() -> {
                equal(translated, LiveTranslation.HISTORY.find(LiveTranslation.contentKey(1L,
                        AiTranslationSettings.active(true), target, source)),
                        "accepted draft is stored under the outgoing profile configuration");
                check(LiveTranslation.HISTORY.find(LiveTranslation.contentKey(1L,
                        AiTranslationSettings.active(false), target, source)) == null,
                        "outgoing translation does not populate the incoming model's history key");
                equal(incoming.id, AiTranslationSettings.active(false).id, "real outgoing request preserves the incoming selection");
                equal(1, response.requests.get(), "independent outgoing model makes one real request");
            });
        } finally {
            try {
                if (nativeInput != null) dispose(nativeInput);
            } finally {
                fixture.ui(() -> {
                    AiTranslationSettings.delete(outgoing.id);
                    check(AiTranslationSettings.importPublic(backup), "independent model scenario restores saved settings");
                    equal(incoming.id, AiTranslationSettings.active(false).id, "incoming selection is restored after the model scenario");
                    equal(previousOutgoingId, AiTranslationSettings.active(true).id, "outgoing selection is restored after the model scenario");
                });
            }
        }
    }

    void composerLanguageChoiceStaysInRoom() throws Exception {
        String source = "快捷语言只用于这个直播间。";
        String translated = "この配信の送信言語を選びます。";
        String savedDefault = fixture.uiValue(AiTranslationSettings::sendLanguage);
        Response response = fixture.server.expect(source, translated, false);
        NativeComposer nativeInput = open(source, null, false);
        try {
            chooseLanguage(nativeInput, "日本語");
            fixture.ui(() -> {
                equal("ja", LiveComposer.targetLanguage(), "language row selects the current room target");
                equal(savedDefault, AiTranslationSettings.sendLanguage(), "room shortcut preserves the saved default");
                check(nativeInput.composer().toolbar.language.getContentDescription().toString().contains("日本語"),
                        "language control announces the chosen target");
                check(nativeInput.composer().translate.performClick(), "native toolbar starts the translation");
            });
            awaitTranslation(nativeInput, translated);
            fixture.ui(() -> {
                equal(translated, LiveTranslation.HISTORY.find(LiveTranslation.contentKey(1L,
                        AiTranslationSettings.active(true), "ja", source)),
                        "successful outgoing request is recorded under the selected target");
                equal(1, response.requests.get(), "language shortcut uses one real request");
            });
            String saved = closeNative(nativeInput);
            reopenSame(nativeInput, saved);
            fixture.ui(() -> equal("ja", LiveComposer.targetLanguage(), "composer close keeps the room language"));
            chooseLanguage(nativeInput, label("默认", "Default") + " · " + TranslationLanguages.name(savedDefault));
            fixture.ui(() -> equal(savedDefault, LiveComposer.targetLanguage(), "default row returns to the saved target"));
            chooseLanguage(nativeInput, "日本語");
            fixture.ui(() -> {
                LiveTranslation.selectRoom(2L);
                equal(savedDefault, LiveComposer.targetLanguage(), "a new room starts with the saved target");
                LiveTranslation.selectRoom(1L);
                equal(savedDefault, LiveComposer.targetLanguage(), "returning to the old room does not revive its temporary choice");
                equal(savedDefault, AiTranslationSettings.sendLanguage(), "room transitions never rewrite the saved target");
            });
        } finally { dispose(nativeInput); }
    }

    void composerRestoreSurvivesNativeReopen() throws Exception {
        String body = "同一条未发送草稿 [thanks]";
        String original = MENTION + body;
        String translated = MENTION + "Keep this unsent draft [thanks]";
        Response response = fixture.server.expect(body, translated.substring(MENTION.length()), false);
        NativeComposer first = open(original, QUOTE, false);
        NativeComposer replacement = null;
        try {
            fixture.ui(() -> first.composer().translate.performClick());
            awaitTranslation(first, translated);
            fixture.ui(() -> {
                first.edit.setText(styled(translated));
                check(first.composer().undo.isShown(), "native publication of identical characters keeps Original");
            });
            String saved = closeNative(first);
            reopenSame(first, saved);
            fixture.ui(() -> check(first.composer().undo.isShown(), "reusing the native editor restores Original after its close-time clear"));
            saved = closeNative(first);
            replacement = open("", QUOTE, true);
            restoreNative(replacement, saved);
            NativeComposer current = replacement;
            fixture.ui(() -> check(current.composer().undo.isShown(), "a recreated editor claims the saved draft"));
            saved = closeNative(current);
            reopenSame(first, saved);
            fixture.ui(() -> check(first.composer().undo.isShown(), "explicit reopening lets an older native editor reclaim the draft"));
            saved = closeNative(first);
            reopenSame(current, saved);
            fixture.ui(() -> {
                check(current.composer().undo.isShown(), "Original is available before the host releases its runtime views");
                LiveTranslation.stopRuntime();
                equal(translated, current.edit.getText().toString(), "releasing runtime views preserves the native unsent draft");
                LiveTranslation.selectRoom(1L);
                LiveTranslation.attachComposer(current.edit);
                current.composer().onPreDraw();
            });
            fixture.await("same-room runtime recreation restores Original", () ->
                    current.composer() != null && current.composer().undo.isShown());
            fixture.incomingScreenshot("composer-shortcut-reopened.png");
            fixture.ui(() -> {
                check(current.composer().undo.isShown(), "a recreated editor claims the same unsent translated draft");
                Editable nativeEditable = current.edit.getText();
                CharacterStyle nativeRecipient = nativeEditable.getSpans(0, MENTION.length(), CharacterStyle.class)[0];
                check(current.composer().undo.performClick(), "Original is a real toolbar action after reopening");
                equal(original, current.edit.getText().toString(), "Original restores the exact pretranslation characters");
                check(nativeEditable == current.edit.getText(), "restoration retains the host Editable");
                equal(0, nativeEditable.getSpanStart(nativeRecipient), "restoration preserves the reopened native recipient span");
                equal(current.edit.length(), current.edit.getSelectionStart(), "restored draft is ready for continued typing");
                equal(View.GONE, current.composer().undo.getVisibility(), "Original is consumed after a successful restoration");
                equal(1, response.requests.get(), "reopening and restoring do not make another network request");
            });
        } finally {
            dispose(first);
            if (replacement != null) dispose(replacement);
        }
    }

    void composerRestoreRejectsChangedDraftIdentity() throws Exception {
        for (String change : new String[]{"edit", "clear", "send", "text", "reply", "active-reply", "room"}) {
            boolean reply = change.contains("reply");
            String body = "原文身份检查 " + change;
            String original = (reply ? MENTION : "") + body;
            String translated = (reply ? MENTION : "") + "Translated identity check " + change;
            fixture.server.expect(body, "Translated identity check " + change, false);
            NativeComposer first = open(original, reply ? QUOTE : null, false);
            NativeComposer replacement = null;
            try {
                fixture.ui(() -> first.composer().translate.performClick());
                awaitTranslation(first, translated);
                fixture.ui(() -> {
                    if ("edit".equals(change)) first.edit.append(" real edit");
                    if ("clear".equals(change)) first.edit.getText().clear();
                    if ("edit".equals(change) || "clear".equals(change)) first.edit.setText(styled(translated));
                    if ("send".equals(change)) first.composer().sentDraft();
                    if ("active-reply".equals(change)) {
                        first.quote.setText("Full Native Name: A different reply reference.");
                        first.composer().onPreDraw();
                        first.quote.setText(QUOTE);
                        first.composer().onPreDraw();
                    }
                    if ("edit".equals(change) || "clear".equals(change) || "send".equals(change)
                            || "active-reply".equals(change)) {
                        equal(View.GONE, first.composer().undo.getVisibility(), change + " immediately relinquishes Original");
                    }
                });
                String saved = closeNative(first);
                dispose(first);
                if ("room".equals(change)) fixture.ui(() -> LiveTranslation.selectRoom(2L));
                replacement = open("", "reply".equals(change)
                        ? "Full Native Name: A different saved reply reference." : reply ? QUOTE : null, true);
                restoreNative(replacement, "text".equals(change) ? saved + " changed" : saved);
                NativeComposer current = replacement;
                fixture.ui(() -> {
                    equal(View.GONE, current.composer().undo.getVisibility(), change + " prevents restoring an unrelated original");
                    current.composer().beginHostDraft();
                    current.edit.setText(styled(translated));
                    current.composer().restoreHostDraft();
                    equal(View.GONE, current.composer().undo.getVisibility(), change + " cannot revive Original by returning to matching text");
                });
            } finally {
                dispose(first);
                if (replacement != null) dispose(replacement);
                fixture.ui(() -> LiveTranslation.selectRoom(1L));
            }
        }
    }

    void composerRejectsLateReplyContextChange() throws Exception {
        String body = "请求过程中回复对象发生变化。";
        String original = MENTION + body;
        Response delayed = fixture.server.expect(body, "This belongs to the previous reply context.", true);
        NativeComposer nativeInput = open(original, QUOTE, false);
        try {
            fixture.ui(() -> nativeInput.composer().translate.performClick());
            check(delayed.received.await(8000, TimeUnit.MILLISECONDS), "reply request reaches the real transport");
            fixture.ui(() -> {
                nativeInput.quote.setText("Full Native Name: This is a different comment.");
                nativeInput.composer().onPreDraw();
                check(!nativeInput.composer().busy, "changing the native reply reference cancels the previous request");
                nativeInput.quote.setText(QUOTE);
                nativeInput.composer().onPreDraw();
            });
            delayed.release.countDown();
            check(delayed.sent.await(8000, TimeUnit.MILLISECONDS), "stale reply response is released");
            dispatcherBarrier();
            fixture.ui(() -> {
                equal(original, nativeInput.edit.getText().toString(), "late completion cannot replace a changed reply context");
                equal(View.GONE, nativeInput.composer().undo.getVisibility(), "stale reply completion cannot publish Original");
            });
        } finally {
            delayed.release.countDown();
            dispose(nativeInput);
        }
    }

    private NativeComposer open(String initial, String quote, boolean restoring) throws Exception {
        NativeComposer result = fixture.uiValue(() -> new NativeComposer(initial, quote, restoring));
        fixture.await("native composer window is attached and focused", () -> result.edit.isAttachedToWindow()
                && result.edit.hasFocus() && result.edit.getGlobalVisibleRect(new Rect()));
        fixture.await("native composer toolbar is ready", () -> result.composer() != null
                && result.composer().toolbar.isShown() && result.composer().translate.getHeight() >= fixture.dp(44));
        return result;
    }

    private void awaitTranslation(NativeComposer target, String translated) throws Exception {
        fixture.await("native draft receives the complete successful translation", () ->
                translated.contentEquals(target.edit.getText()) && target.composer().undo.isShown());
    }

    private String closeNative(NativeComposer target) throws Exception {
        return fixture.uiValue(() -> {
            String saved = target.edit.getText().toString();
            target.composer().beginHostClose();
            target.edit.getText().clear();
            target.composer().finishHostClose();
            target.dialog.dismiss();
            equal(View.GONE, target.composer().undo.getVisibility(), "host dismissal clears only the editor's live Original action");
            return saved;
        });
    }

    private void reopenSame(NativeComposer target, String saved) throws Exception {
        fixture.ui(() -> {
            target.composer().beginHostDraft();
            target.dialog.show();
            target.dialog.getWindow().setLayout(-1, -1);
            target.edit.requestFocus();
        });
        fixture.await("reused native editor attaches", () -> target.edit.isAttachedToWindow()
                && target.edit.hasFocus() && target.edit.getGlobalVisibleRect(new Rect()));
        restoreNative(target, saved);
    }

    private void restoreNative(NativeComposer target, String saved) throws Exception {
        fixture.ui(() -> {
            target.composer().beginHostDraft();
            target.edit.setText(styled(saved));
            target.composer().restoreHostDraft();
            target.composer().onPreDraw();
        });
        fixture.waitForIdleSync();
    }

    private void chooseLanguage(NativeComposer target, String name) throws Exception {
        fixture.ui(() -> check(target.composer().toolbar.language.performClick(), "language shortcut opens its picker"));
        fixture.await("language picker offers a full touch target", () -> {
            Dialog dialog = languageDialog(target.composer());
            View row = dialog == null ? null : findChoice(dialog.getWindow().getDecorView(), name);
            return dialog != null && dialog.isShowing() && row != null && row.getHeight() >= fixture.dp(44);
        });
        fixture.ui(() -> {
            Dialog dialog = languageDialog(target.composer());
            View row = findChoice(dialog.getWindow().getDecorView(), name);
            check(row.performClick(), "language picker handles the chosen language");
            check(!dialog.isShowing(), "choosing a target dismisses the language picker");
        });
        fixture.await("native draft regains focus after choosing its language", target.edit::hasFocus);
    }

    private Dialog languageDialog(LiveComposer composer) {
        try {
            Field field = LiveComposer.class.getDeclaredField("languageDialog");
            field.setAccessible(true);
            return (Dialog) field.get(composer);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private View findChoice(View view, String name) {
        if (name.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View result = findChoice(group.getChildAt(index), name);
                if (result != null) return result;
            }
        }
        return null;
    }

    private void dispatcherBarrier() throws Exception {
        String probe = "Outgoing control dispatcher barrier.";
        fixture.server.expect(probe, "Barrier complete.", false);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        fixture.ui(() -> LiveTranslation.translateTest(AiTranslationSettings.active(true), probe, "en", (value, error) -> {
            failure.set(error);
            completed.countDown();
        }));
        check(completed.await(8000, TimeUnit.MILLISECONDS), "dispatcher processes a subsequent real request");
        check(failure.get() == null, "subsequent dispatcher request succeeds");
        fixture.waitForIdleSync();
    }

    private void dispose(NativeComposer target) throws Exception {
        fixture.ui(() -> {
            LiveComposer composer = target.composer();
            if (composer != null) composer.remove();
            target.dialog.dismiss();
        });
    }

    private String label(String chinese, String english) { return LiveTranslation.label(activity, chinese, english); }

    private static CharSequence styled(String value) {
        SpannableString text = new SpannableString(value);
        if (value.startsWith(MENTION)) text.setSpan(new NativeMentionSpan(), 0, MENTION.length() - 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static final class NativeMentionSpan extends CharacterStyle {
        @Override public void updateDrawState(TextPaint paint) { }
    }

    private final class NativeComposer {
        final Dialog dialog = new Dialog(activity);
        final EditText edit = new EditText(activity);
        final TextView quote = new TextView(activity);

        NativeComposer(String initial, String reference, boolean restoring) {
            FrameLayout content = new FrameLayout(activity);
            FrameLayout panel = new FrameLayout(activity);
            FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, fixture.dp(144));
            panelParams.leftMargin = panelParams.rightMargin = fixture.dp(12);
            panelParams.topMargin = fixture.dp(180);
            content.addView(panel, panelParams);
            quote.setText(reference == null ? "" : reference);
            quote.setSingleLine(true);
            quote.setVisibility(reference == null ? View.GONE : View.VISIBLE);
            FrameLayout.LayoutParams quoteParams = new FrameLayout.LayoutParams(-1, fixture.dp(36));
            quoteParams.leftMargin = fixture.dp(24);
            quoteParams.rightMargin = fixture.dp(12);
            quoteParams.topMargin = fixture.dp(12);
            panel.addView(quote, quoteParams);
            FrameLayout branch = new FrameLayout(activity);
            FrameLayout.LayoutParams branchParams = new FrameLayout.LayoutParams(-1, fixture.dp(80));
            branchParams.topMargin = fixture.dp(56);
            panel.addView(branch, branchParams);
            edit.setText(styled(initial));
            edit.setShowSoftInputOnFocus(false);
            edit.setSingleLine(false);
            FrameLayout.LayoutParams inputParams = new FrameLayout.LayoutParams(-1, fixture.dp(64));
            inputParams.leftMargin = inputParams.rightMargin = fixture.dp(12);
            inputParams.topMargin = fixture.dp(8);
            branch.addView(edit, inputParams);
            dialog.setContentView(content);
            dialog.show();
            dialog.getWindow().setLayout(-1, -1);
            edit.requestFocus();
            LiveTranslation.attachComposer(edit);
            if (restoring) composer().beginHostDraft();
        }

        LiveComposer composer() { return LiveTranslation.composer(edit); }
    }
}
