package com.ssrtvb.tiktoklivetranslate;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.BaseMovementMethod;
import android.text.method.MovementMethod;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dependency-free device tests for the production LIVE presentation and HTTP path.
 * Run with: adb shell am instrument -w
 * com.ssrtvb.tiktoklivetranslate.debug.test/com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation
 * Add -e skipRetry true before the component to omit retry-related scenarios.
 * Add -e onlyScenario exactScenarioName to run one scenario.
 * No account, external API, real credential, or Xposed backend is used.
 */
public final class LiveTranslationInstrumentation extends Instrumentation {
    private static final long WAIT_MS = 8000;
    private final List<String> failures = new ArrayList<>();
    LiveTranslationTestActivity activity;
    private Dialog replyDialog;
    private EditText dialogComposer;
    private TextView replyQuote;
    MockAiServer server;
    private AiTranslationSettings.Profile profile;
    private String settingsBackup;
    private int passed;
    private int skipped;
    private boolean skipRetry;
    private boolean colorTouchOnly;
    private boolean emojiOnly;
    private String onlyScenario;
    private File screenshotDirectory;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        skipRetry = arguments != null && Boolean.parseBoolean(arguments.getString("skipRetry", "false"));
        colorTouchOnly = arguments != null && Boolean.parseBoolean(arguments.getString("colorTouchOnly", "false"));
        emojiOnly = arguments != null && Boolean.parseBoolean(arguments.getString("emojiOnly", "false"));
        onlyScenario = arguments == null ? null : arguments.getString("onlyScenario");
        start();
    }

    @Override public void onStart() {
        if (colorTouchOnly) {
            Bundle results = new Bundle();
            try {
                prepareScreenshots();
                LiveTranslationSettingsChecks.runColorTouch(this);
                results.putInt("tests", 1);
                results.putInt("passed", 1);
                results.putInt("failures", 0);
                results.putString("stream", "\nRGB real-touch check: PASS\n");
                finish(Activity.RESULT_OK, results);
            } catch (Throwable failure) {
                results.putInt("tests", 1);
                results.putInt("passed", 0);
                results.putInt("failures", 1);
                results.putString("stream", "\nRGB real-touch check: FAIL\n" + android.util.Log.getStackTraceString(failure));
                finish(Activity.RESULT_CANCELED, results);
            }
            return;
        }
        try {
            prepareScreenshots();
            setup();
            LiveTranslationIncomingChecks incomingChecks = new LiveTranslationIncomingChecks(this);
            LiveTranslationHistoryChecks historyChecks = new LiveTranslationHistoryChecks(this);
            LiveTranslationComposerChecks composerChecks = new LiveTranslationComposerChecks(this);
            LiveTranslationControlChecks controlChecks = new LiveTranslationControlChecks(this);
            LiveTranslationActionToggleChecks actionSwitchChecks = new LiveTranslationActionToggleChecks(this);
            LiveComposerControlChecks draftControlChecks = new LiveComposerControlChecks(this);
            scenario("liveCaptionHistoryAndGestures", this::liveCaptionHistoryAndGestures);
            scenario("liveAacDecoderConfiguresWithoutNativeAbort", this::liveAacDecoderConfiguresWithoutNativeAbort);
            scenario("incomingCustomEmojiPreservesOriginalAndTranslatedImage", this::incomingCustomEmojiPreservesOriginalAndTranslatedImage);
            scenario("composerCustomEmojiPreservesEditableAndImage", this::composerCustomEmojiPreservesEditableAndImage);
            scenario("incomingStreamCustomEmojiNeverShowsPartialCode", this::incomingStreamCustomEmojiNeverShowsPartialCode);
            if (!emojiOnly) {
                scenario("androidJsonNullRefusalAndExplicitRefusal", this::androidJsonRefusal);
                scenario("incomingPendingHasNoExcessBottomGap", this::incomingPendingHasNoExcessBottomGap);
                scenario("incomingStreamPreviewHasNoExcessBottomGap", this::incomingStreamPreviewHasNoExcessBottomGap);
                scenario("incomingNonstreamAnimationHasNoExcessBottomGap", this::incomingNonstreamAnimationHasNoExcessBottomGap);
                scenario("incomingNativeMinHeightIsPreserved", () -> incomingNativeMinimumIsPreserved(false));
                scenario("incomingNativeMinLinesArePreserved", () -> incomingNativeMinimumIsPreserved(true));
                scenario("incomingProgressKeepsOriginalAndModelThenShowsTranslation", this::incomingKeepsOriginalAndModel);
                scenario("incomingNonstreamRevealPreservesNativeTextAndSuccessCache", this::incomingNonstreamReveal);
                scenario("incomingNewMessageUsesCachedTextAndOwnAnimation", this::incomingNewMessageAnimation);
                scenario("incomingSameMessageViewsShareAnimationAndSurviveDetach", this::incomingSharedMessageAnimation);
                scenario("incomingLocalMessageIdPromotionKeepsAnimationHistory", this::incomingMessageIdPromotion);
                scenario("incomingReusedModelWithNewServerIdAnimatesCachedText", this::incomingReusedModelWithNewServerId);
                scenario("incomingExcludedRebindPreservesDisplayHistoryCapacity", this::incomingExcludedRebindPreservesHistory);
                scenario("incomingAcceptedHiddenAnimationIsConsumed", this::incomingAcceptedHiddenAnimation);
                scenario("incomingNoIdUsesModelIdentityWithoutCrossMessageConsumption", this::incomingNoIdIdentity);
                scenario("incomingDisplayHistorySurvivesAppearanceButNotConfiguration", this::incomingDisplayConfiguration);
                scenario("incomingDisplayHistorySurvivesBackgroundAndClearsOnExit", () -> incomingDisplayHistoryLifecycle(true));
                scenario("incomingDisplayHistorySurvivesExitInProcessMode", () -> incomingDisplayHistoryLifecycle(false));
                scenario("incomingHistoryLimitEvictsRecordsWithSharedResults", this::incomingDisplayHistoryLimit);
                scenario("incomingProcessHistoryKeepsEachRoomTranslation", historyChecks::incomingProcessHistoryKeepsEachRoomTranslation);
                scenario("incomingHistoryModeChangeAfterRuntimeStopKeepsCurrentRoom", historyChecks::incomingHistoryModeChangeAfterRuntimeStopKeepsCurrentRoom);
                scenario("incomingUnknownRoomDoesNotRetainDetachedSuccess", historyChecks::incomingUnknownRoomDoesNotRetainDetachedSuccess);
                scenario("incomingSharedMessageRetryUpdatesEveryView", () -> incomingSharedMessageRetry(false));
                scenario("incomingSharedMessageRetryIdenticalResultClearsEveryFailure", () -> incomingSharedMessageRetry(true));
                scenario("incomingStreamShowsCoalescedPreviewBeforeCompletion", this::incomingStreamPreview);
                scenario("incomingConcurrentStreamBurstsUseBoundedStableFrames", this::incomingConcurrentStreamBursts);
                scenario("incomingBufferedStreamWaitsThenRevealsAcceptedText", this::incomingBufferedStream);
                scenario("incomingRevealDurationAndStylePreserveCompleteCharacters", this::incomingRevealDurationAndStyle);
                scenario("incomingOwnCommentPolicyKeepsOtherCommentsAndCache", this::incomingOwnCommentPolicy);
                scenario("incomingOwnCommentOptInDoesNotAffectManualDrafts", this::incomingOwnCommentOptIn);
                scenario("incomingIncompleteStreamIsMarkedAndNotCached", this::incomingIncompleteStream);
                scenario("incomingRevealSettingChangesWithoutAnotherRequest", this::incomingRevealSetting);
                scenario("incomingHiddenStreamRejectsLatePreviewAndCompletion", this::incomingHiddenStream);
                scenario("incomingRecycledRevealPreservesTheNewNativeRow", this::incomingRecycledReveal);
                scenario("incomingCopyIconOnlyCopiesCompletedTranslation", () -> incomingChecks.withTestClipboard(incomingChecks::incomingCopyIconOnlyCopiesCompletedTranslation));
                scenario("incomingCopyRejectsInvalidGesturesAndRebinding", () -> incomingChecks.withTestClipboard(incomingChecks::incomingCopyRejectsInvalidGesturesAndRebinding));
                scenario("incomingTranslationColorUpdatesWithoutNewRequestOrNativeChanges", this::incomingTranslationColorUpdates);
                scenario("incomingFailureKeepsOriginalAndShowsBriefStatus", this::incomingFailureKeepsOriginal);
                scenario("incomingFailureRetrySucceedsAndKeepsNativeTouchHandling", this::incomingFailureRetrySucceeds);
                scenario("incomingRetryViewDispatchPreservesNativeFlagsAndParentTouches", this::incomingRetryViewDispatchPreservesNativeFlags);
                scenario("incomingRetryHiddenRejectsLateResult", () -> incomingRetryCancellation(false));
                scenario("incomingRetryRecycledRejectsLateResult", () -> incomingRetryCancellation(true));
                scenario("incomingHiddenFailureClearsRetryAndCanRequestAgain", this::incomingHiddenFailureCanRequestAgain);
                scenario("incomingRetryCleanupPreservesLaterNativePresentation", this::incomingRetryPreservesNativeChanges);
                scenario("incomingExcludedChineseDoesNotRequest", this::incomingExcludedChineseDoesNotRequest);
                scenario("incomingSkipSimplifiedStillTranslatesTraditional", () -> incomingChineseVariantsAreIndependent(
                        "zh-Hans", "欢迎来到直播间，大家好！", "歡迎來到直播間，大家好！"));
                scenario("incomingSkipTraditionalStillTranslatesSimplified", () -> incomingChineseVariantsAreIndependent(
                        "zh-Hant", "謝謝大家的喜歡！", "谢谢大家的喜欢！"));
                scenario("incomingIdenticalResultClearsProgress", this::incomingIdenticalResultClearsProgress);
                scenario("incomingHiddenClearsPendingStatus", () -> incomingPendingCancellation("hidden", () -> {
                    activity.comment.setVisibility(View.INVISIBLE);
                    activity.comment.getViewTreeObserver().dispatchOnPreDraw();
                }));
                scenario("incomingDetachedClearsPendingStatus", () -> incomingPendingCancellation("detached",
                        () -> activity.content.removeView(activity.comment)));
                scenario("incomingDisabledClearsPendingStatus", () -> incomingPendingCancellation("disabled",
                        () -> AiTranslationSettings.setReceiveEnabled(false)));
                scenario("incomingRoomExitClearsPendingStatus", () -> incomingPendingCancellation("room exit",
                        () -> LiveTranslation.finishRoom(true)));
                scenario("incomingRecycledTextRejectsPendingResult", this::incomingRecycledTextRejectsPendingResult);
                scenario("incomingCleanupPreservesNativeMaxLinesChange", this::incomingPreservesNativeMaxLinesChange);
                scenario("composerTranslationAndUndo", this::composerTranslationAndUndo);
                scenario("composerToolbarClearsFullWidthPanel", this::composerToolbarClearsFullWidthPanel);
                scenario("composerSharesOutgoingLanguageWithSettings", draftControlChecks::composerSharesOutgoingLanguageWithSettings);
                scenario("composerLanguageShortcutCanBeDisabled", draftControlChecks::composerLanguageShortcutCanBeDisabled);
                scenario("composerUsesIndependentOutgoingModel", draftControlChecks::composerUsesIndependentOutgoingModel);
                scenario("composerRestoreSurvivesNativeReopen", draftControlChecks::composerRestoreSurvivesNativeReopen);
                scenario("composerRestoreRejectsChangedDraftIdentity", draftControlChecks::composerRestoreRejectsChangedDraftIdentity);
                scenario("composerRejectsLateReplyContextChange", draftControlChecks::composerRejectsLateReplyContextChange);
                scenario("composerUndoSurvivesIdenticalEditableRefresh", composerChecks::composerUndoSurvivesIdenticalEditableRefresh);
                scenario("composerUndoSurvivesIdenticalTextRebind", composerChecks::composerUndoSurvivesIdenticalTextRebind);
                scenario("composerPendingSurvivesIdenticalImeCommit", composerChecks::composerPendingSurvivesIdenticalImeCommit);
                scenario("composerHistoryReusesBodyWithCurrentReplyPrefix", historyChecks::composerHistoryReusesBodyWithCurrentReplyPrefix);
                scenario("composerNativeWatcherCancelsHistoryCommit", historyChecks::composerNativeWatcherCancelsHistoryCommit);
                scenario("settingsTestTranslationBypassesBusinessHistory", () -> historyChecks.settingsTestTranslationBypassesBusinessHistory(profile));
                scenario("replyQuoteSurvivesUnchangedTranslation", this::replyQuoteSurvivesUnchangedTranslation);
                scenario("changedReplyTranslationAndUndoPreserveNativeState", this::changedReplyTranslationAndUndoPreserveNativeState);
                scenario("translatedDraftHiddenSuffixIsImmediatelyDeletable", this::translatedDraftHiddenSuffixIsImmediatelyDeletable);
                scenario("rejectedReplyTranslationPreservesSelectionSpansAndFilters", this::rejectedReplyTranslationPreservesSelectionSpansAndFilters);
                scenario("changedReplyRecipientIsRejectedWithoutTouchingNativeState", this::changedReplyRecipientIsRejectedWithoutTouchingNativeState);
                scenario("acceptedReplyTranslationRunsStatefulInputFilterOnce", this::acceptedReplyTranslationRunsStatefulInputFilterOnce);
                scenario("replyReplacementKeepsSurrogateBoundariesForInputFilters", this::replyReplacementKeepsSurrogateBoundariesForInputFilters);
                scenario("replyNameWithSpacesNeverReachesProvider", this::replyNameWithSpacesNeverReachesProvider);
                scenario("nativeMentionWithoutBodyDoesNotRequest", this::nativeMentionWithoutBodyDoesNotRequest);
                scenario("nativeReplyDialogDismissCleansToolbarAndRejectsLateResult", this::nativeReplyDialogDismiss);
                scenario("pendingResultDoesNotOverwriteEditedDraft", this::pendingResultDoesNotOverwriteEditedDraft);
                scenario("composerDetachAndReattachHasOneWorkingToolbar", this::composerDetachAndReattach);
                scenario("composerRemainsResponsiveDuringReplyPanelResize", this::composerRemainsResponsiveDuringReplyPanelResize);
                scenario("composerToolbarKeepsNativeReplyQuoteFullyVisible", this::composerToolbarKeepsNativeReplyQuoteVisible);
                scenario("composerToolbarFollowsQuoteVisibilityWithoutInputMovement", this::composerToolbarFollowsQuoteVisibility);
                scenario("composerToolbarUsesWindowCoordinatesInOffsetDialog", this::composerToolbarUsesWindowCoordinatesInOffsetDialog);
                scenario("composerWithoutQuoteKeepsInputAnchor", this::composerWithoutQuoteKeepsInputAnchor);
                scenario("incomingHostIntroUsesSharedChatBinder", incomingChecks::incomingHostIntroUsesSharedChatBinder);
                scenario("manualCommentTranslatesWithAutomaticDisabled", controlChecks::manualCommentTranslatesWithAutomaticDisabled);
                scenario("incomingSameTextBubblesFollowManualActions", controlChecks::incomingSameTextBubblesFollowManualActions);
                scenario("incomingBubblesFollowHostTheme", controlChecks::incomingBubblesFollowHostTheme);
                scenario("incomingManualSwitchKeepsRunningAndAutomaticTranslations", actionSwitchChecks::incomingManualSwitchKeepsRunningAndAutomaticTranslations);
                scenario("incomingResultActionSwitchesPreserveHistory", actionSwitchChecks::incomingResultActionSwitchesPreserveHistory);
                scenario("incomingActionSwitchesRejectStaleGesturesAndKeepRefresh", actionSwitchChecks::incomingActionSwitchesRejectStaleGesturesAndKeepRefresh);
                scenario("incomingForceRefreshWaitsForFreshSuccess", controlChecks::incomingForceRefreshWaitsForFreshSuccess);
                scenario("incomingRefreshReplaysIdenticalText", controlChecks::incomingRefreshReplaysIdenticalText);
                scenario("incomingRefreshStreamRecoversAfterInterruption", controlChecks::incomingRefreshStreamRecoversAfterInterruption);
                scenario("incomingFailedForceRefreshPreservesAcceptedHistory", controlChecks::incomingFailedForceRefreshPreservesAcceptedHistory);
                scenario("incomingForceRefreshSupersedesOlderSharedRequest", controlChecks::incomingForceRefreshSupersedesOlderSharedRequest);
                scenario("incomingAutoRetryOneRecoversAfterServerFailure", controlChecks::incomingAutoRetryOneRecoversAfterServerFailure);
                scenario("incomingAutoRetryAppearanceChangeKeepsScheduledAttempt", controlChecks::incomingAutoRetryAppearanceChangeKeepsScheduledAttempt);
                scenario("incomingAutoRetryLateDuplicateKeepsExhaustedBudget", controlChecks::incomingAutoRetryLateDuplicateKeepsExhaustedBudget);
                scenario("incomingAutoRetryLimitOne", controlChecks::incomingAutoRetryLimitOne);
                scenario("incomingAutoRetrySharedMessageLimitOne", controlChecks::incomingAutoRetrySharedMessageLimitOne);
                scenario("incomingAutoRetryLimitFive", controlChecks::incomingAutoRetryLimitFive);
                scenario("incomingAutoRetryDisabledMakesSingleAttempt", controlChecks::incomingAutoRetryDisabledMakesSingleAttempt);
                scenario("incomingManualFailureNeverAutoRetries", controlChecks::incomingManualFailureNeverAutoRetries);
                scenario("incomingAutoRetry401IsNotRepeated", controlChecks::incomingAutoRetry401IsNotRepeated);
                scenario("incomingAutoRetry403IsNotRepeated", controlChecks::incomingAutoRetry403IsNotRepeated);
                scenario("incomingAutoRetryHiddenCancelsScheduledAttempt", controlChecks::incomingAutoRetryHiddenCancelsScheduledAttempt);
                scenario("incomingAutoRetryUnboundCancelsScheduledAttempt", controlChecks::incomingAutoRetryUnboundCancelsScheduledAttempt);
                scenario("incomingAutoRetryRoomChangeCancelsScheduledAttempt", controlChecks::incomingAutoRetryRoomChangeCancelsScheduledAttempt);
                scenario("incomingAutoRetryDisabledCancelsScheduledAttempt", controlChecks::incomingAutoRetryDisabledCancelsScheduledAttempt);
                scenario("incomingAutoRetryNetworkFailureRecovers", controlChecks::incomingAutoRetryNetworkFailureRecovers);
                scenario("incomingAutoRetryTimeoutRecovers", controlChecks::incomingAutoRetryTimeoutRecovers);
                scenario("incomingTextSizeUpdatesOnlyAppendedTranslation", controlChecks::incomingTextSizeUpdatesOnlyAppendedTranslation);
                scenario("incomingUnrelatedChatRowRejectsLateTranslation", incomingChecks::incomingUnrelatedChatRowRejectsLateTranslation);
                scenario("incomingReplacedChatBodyRejectsLateTranslation", incomingChecks::incomingReplacedChatBodyRejectsLateTranslation);
                scenario("incomingLongCommentKeepsManualActionReachable", incomingChecks::incomingLongCommentKeepsManualActionReachable);
                scenario("incomingPinnedCommentSharesTranslationAcrossFolds", () -> incomingChecks.withTestClipboard(incomingChecks::incomingPinnedCommentSharesTranslationAcrossFolds));
                scenario("incomingPinnedCommentShowsLongTranslation", incomingChecks::incomingPinnedCommentShowsLongTranslation);
                scenario("incomingPinnedCommentRebindKeepsNativeTimer", incomingChecks::incomingPinnedCommentRebindKeepsNativeTimer);
                scenario("incomingPinnedCommentMatchesCurrentNativeBody", incomingChecks::incomingPinnedCommentMatchesCurrentNativeBody);
                scenario("incomingPinnedCommentMatchesRenderedPlaceholder", incomingChecks::incomingPinnedCommentMatchesRenderedPlaceholder);
                scenario("incomingPinnedCommentShowsTranslationAfterAutoCollapse", incomingChecks::incomingPinnedCommentShowsTranslationAfterAutoCollapse);
                scenario("incomingPinnedCommentCancelsNativeAutoCollapse", incomingChecks::incomingPinnedCommentCancelsNativeAutoCollapse);
                scenario("incomingPinnedCommentAfterReusedExpandedHolderRemainsVisible", incomingChecks::incomingPinnedCommentAfterReusedExpandedHolderRemainsVisible);
                scenario("incomingPinnedCommentFoldedManualIconRemainsVisible", incomingChecks::incomingPinnedCommentFoldedManualIconRemainsVisible);
                scenario("incomingPinnedManualTogglePreservesNativeFold", incomingChecks::incomingPinnedManualTogglePreservesNativeFold);
                scenario("incomingFailureRetryToggleRetainsTerminalState", incomingChecks::incomingFailureRetryToggleRetainsTerminalState);
                scenario("incomingPinnedCommentAcceptsEitherMessageType", incomingChecks::incomingPinnedCommentAcceptsEitherMessageType);
                scenario("incomingPinnedCommentRejectsLateResults", incomingChecks::incomingPinnedCommentRejectsLateResults);
                scenario("liveHookRootScanThrottlesLayoutBurst", this::liveHookRootScanThrottlesLayoutBurst);
                server.expectError("Hello, welcome to the live room.", 400,
                        new JSONObject().put("error", new JSONObject().put("code", "chat_completions_disabled")
                                .put("message", LiveTranslationSettingsChecks.PROVIDER_ERROR_MESSAGE)).toString());
                scenario("settingsLightNavigationConfigurationAndKeyboard", () -> LiveTranslationSettingsChecks.run(this, false, profile));
                scenario("settingsDarkNavigationConfigurationAndKeyboard", () -> LiveTranslationSettingsChecks.run(this, true, profile));
                scenario("settingsEnglishSimpleControlsWithLargeTextPreservesDrafts", () -> LiveTranslationSimpleSettingsChecks.run(this));
                scenario("settingsMoreLightBackupImportAndReset", () -> LiveTranslationMoreChecks.run(this, false));
                scenario("settingsMoreDarkBackupImportAndReset", () -> LiveTranslationMoreChecks.run(this, true));
            }
            check(onlyScenario == null || onlyScenario.isEmpty() || passed + failures.size() + skipped > 0,
                    "no scenario matched onlyScenario=" + onlyScenario);
            server.assertHealthy();
        } catch (Throwable failure) {
            failures.add("setup/teardown: " + failure);
        } finally {
            try { cleanup(); }
            catch (Throwable failure) { failures.add("cleanup: " + failure); }
        }
        Bundle results = new Bundle();
        results.putInt("tests", passed + failures.size());
        results.putInt("passed", passed);
        results.putInt("failures", failures.size());
        results.putInt("skipped", skipped);
        results.putString("stream", "\nLIVE Android view tests: " + passed + " passed, " + failures.size()
                + " failed, " + skipped + " skipped\n" + String.join("\n", failures) + "\n");
        finish(failures.isEmpty() ? Activity.RESULT_OK : Activity.RESULT_CANCELED, results);
    }

    private void liveCaptionHistoryAndGestures() throws Exception {
        android.content.SharedPreferences geometry = activity.getSharedPreferences("tlt_caption_panel", 0);
        geometry.edit().clear().apply();
        String before = uiValue(AiTranslationSettings::exportPublic);
        try {
            ui(() -> {
                AiTranslationSettings.setCaptionOption("seconds", 1);
                AiTranslationSettings.setCaptionOption("mode", "bilingual");
                AiTranslationSettings.resetCaptionStyle();
                AiTranslationSettings.setCaptionOption("limit", 100);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                AiTranslationSettings.setRevealByCharacter(true);
                AiTranslationSettings.setRevealDurationMillis(1200);
            });
            if (Build.VERSION.SDK_INT >= 30) {
                captionKeyboardAvoidance(geometry, false);
                captionKeyboardAvoidance(geometry, true);
            }
            captionSideEdges(geometry);
            emptyCaptionHistory();
            populatedCaptionHistory();
        } finally {
            geometry.edit().clear().apply();
            ui(() -> check(AiTranslationSettings.importPublic(before), "restore caption options"));
        }
    }

    @android.annotation.TargetApi(30)
    private void captionKeyboardAvoidance(android.content.SharedPreferences geometry, boolean savedHistory) throws Exception {
        android.view.inputmethod.InputMethodManager ime = activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
        int keyboard = android.view.WindowInsets.Type.ime();
        int softMode = activity.getWindow().getAttributes().softInputMode;
        geometry.edit().putFloat("live_vertical", 1f).putFloat("cc_vertical", 1f).apply();
        if (savedHistory) geometry.edit().putFloat("vertical", 1f).putFloat("horizontal", 1f).apply();
        LiveCaptionPanel panel = uiValue(() -> {
            activity.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            AiTranslationSettings.setCaptionOption("seconds", 30);
            return new LiveCaptionPanel(activity.findViewById(android.R.id.content), "Keyboard test");
        });
        try {
            View live = (View) Reflect.get(panel, "live");
            View cc = (View) Reflect.get(panel, "cc");
            await("caption at bottom before typing", () -> panel.getHeight() > 1 && panel.getTranslationY() > dp(200));
            int originalBottom = uiValue(() -> screenBottom(panel));
            ui(() -> {
                activity.composer.setShowSoftInputOnFocus(true);
                activity.composer.requestFocus();
                ime.showSoftInput(activity.composer, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            });
            await("keyboard opens above an unresized root", () -> panel.getRootWindowInsets().isVisible(keyboard)
                    && panel.getRootWindowInsets().getInsets(keyboard).bottom > dp(80));
            int keyboardTop = uiValue(() -> screenBottom(panel.getRootView()) - panel.getRootWindowInsets().getInsets(keyboard).bottom);
            await("live caption clears keyboard", () -> screenBottom(panel) <= keyboardTop - dp(5));
            ui(live::performClick);
            await("history fits above keyboard", () -> Reflect.get(panel, "modeAnimator") == null
                    && !live.isShown() && screenBottom(panel) <= keyboardTop - dp(5));
            int toolbar = keyboardTop - dp(100);
            ui(() -> panel.setComposerTop(toolbar));
            await("dialog input toolbar also avoided", () -> screenBottom(panel) <= toolbar - dp(5));
            if (savedHistory) {
                ui(() -> ((View) Reflect.get(panel, "collapse")).performClick());
                await("folded CC clears the toolbar", () -> cc.isShown() && Reflect.get(panel, "modeAnimator") == null
                        && screenBottom(panel) <= toolbar - dp(5));
            }
            ui(() -> {
                panel.setComposerTop(Integer.MAX_VALUE);
                ime.hideSoftInputFromWindow(activity.composer.getWindowToken(), 0);
            });
            String surface = savedHistory ? "folded CC" : "first expanded history";
            await("keyboard closes and " + surface + " returns to the same bottom edge", () ->
                    !panel.getRootWindowInsets().isVisible(keyboard) && cc.isShown() == savedHistory
                            && !live.isShown() && Math.abs(screenBottom(panel) - originalBottom) <= 1);
            check(geometry.getFloat("cc_vertical", 0) == 1f && geometry.getFloat("live_vertical", 0) == 1f,
                    "temporary avoidance keeps saved live and CC positions");
            check(savedHistory ? geometry.getFloat("vertical", 0) == 1f : !geometry.contains("vertical"),
                    "temporary avoidance preserves the user's history position preference");
        } finally {
            ui(() -> {
                ime.hideSoftInputFromWindow(activity.composer.getWindowToken(), 0);
                activity.composer.setShowSoftInputOnFocus(false);
                activity.getWindow().setSoftInputMode(softMode);
                panel.detach();
                AiTranslationSettings.setCaptionOption("seconds", 1);
            });
            geometry.edit().clear().apply();
        }
    }

    private void captionSideEdges(android.content.SharedPreferences geometry) throws Exception {
        View root = activity.findViewById(android.R.id.content);
        LiveCaptionPanel panel = uiValue(() -> {
            AiTranslationSettings.setCaptionOption("seconds", 30);
            return new LiveCaptionPanel(activity.findViewById(android.R.id.content), "Ready");
        });
        try {
            View live = (View) Reflect.get(panel, "live");
            await("short live caption fits its text", () -> panel.getWidth() > 1 && panel.getWidth() < root.getWidth() / 2);
            dragToCaptionEdge(panel, live, root, false);
            ui(() -> panel.append(1, "A much longer caption should wrap and stay at the chosen edge when the next sentence arrives.", false, null, false));
            await("long caption stays left and leaves room to drag", () -> panel.getWidth() > root.getWidth() / 2
                    && panel.getX() <= dp(4) && panel.getWidth() <= Math.max(dp(224), root.getWidth() - dp(64)));
            dragToCaptionEdge(panel, live, root, true);
            captionTap(live);
            View handle = (View) Reflect.get(panel, "handle");
            await("history ready for a sideways drag", () -> handle.isShown() && Reflect.get(panel, "modeAnimator") == null);
            ui(() -> check(root.getWidth() - panel.getX() - panel.getWidth() <= dp(4), "history follows live caption to right edge"));
            dragToCaptionEdge(panel, handle, root, false);
            dragToCaptionEdge(panel, handle, root, true);
            captionDrag(handle, 0, -dp(48));
            int historyBottom = uiValue(() -> screenBottom(panel));
            captionTap((View) Reflect.get(panel, "collapse"));
            View cc = (View) Reflect.get(panel, "cc");
            await("CC ready for a sideways drag", () -> cc.isShown() && Reflect.get(panel, "modeAnimator") == null);
            ui(() -> check(root.getWidth() - panel.getX() - panel.getWidth() <= dp(4)
                    && Math.abs(screenBottom(panel) - historyBottom) <= 1, "CC follows the moved history card"));
            dragToCaptionEdge(panel, cc, root, false);
            captionDrag(cc, 0, dp(72));
            int ccBottom = uiValue(() -> screenBottom(panel));
            captionTap(cc);
            await("history reopens at the dragged CC", () -> handle.isShown() && Reflect.get(panel, "modeAnimator") == null
                    && panel.getX() <= dp(4) && Math.abs(screenBottom(panel) - ccBottom) <= 1);
            ui(() -> uiOutsideTap(panel));
            await("live follows CC after closing history", () -> live.isShown() && Reflect.get(panel, "modeAnimator") == null
                    && panel.getX() <= dp(4) && Math.abs(screenBottom(panel) - ccBottom) <= 1);
            captionDrag(live, dp(30), -dp(24), true);
            float center = uiValue(() -> panel.getX() + panel.getWidth() / 2f);
            int bottom = uiValue(() -> screenBottom(panel));
            ui(() -> panel.append(2, "Short", false, null, false));
            await("shorter live line stays anchored", () -> panel.getWidth() < root.getWidth() / 2
                    && Math.abs(panel.getX() + panel.getWidth() / 2f - center) <= 1 && Math.abs(screenBottom(panel) - bottom) <= 1);
            captionTap(live);
            await("history stays anchored away from edges", () -> handle.isShown() && Reflect.get(panel, "modeAnimator") == null
                    && Math.abs(panel.getX() + panel.getWidth() / 2f - center) <= 1 && Math.abs(screenBottom(panel) - bottom) <= 1);
        } finally {
            ui(() -> {
                panel.detach();
                AiTranslationSettings.setCaptionOption("seconds", 1);
            });
            geometry.edit().clear().apply();
        }
    }

    private void dragToCaptionEdge(LiveCaptionPanel panel, View control, View root, boolean right) throws Exception {
        int dx = uiValue(() -> {
            int[] start = new int[2], origin = new int[2];
            control.getLocationOnScreen(start);
            root.getLocationOnScreen(origin);
            return origin[0] + (right ? root.getWidth() - 2 : 2) - start[0] - control.getWidth() / 2;
        });
        captionDrag(control, dx, 0, control == Reflect.get(panel, "live"));
        ui(() -> {
            float gap = right ? root.getWidth() - panel.getX() - panel.getWidth() : panel.getX();
            check(gap >= 0 && gap <= dp(4), "caption " + Reflect.get(panel, "mode")
                    + (right ? " right" : " left") + " gap=" + gap + "px, width=" + panel.getWidth());
        });
    }

    private static int screenBottom(View view) {
        int[] xy = new int[2];
        view.getLocationOnScreen(xy);
        return xy[1] + view.getHeight();
    }

    private void emptyCaptionHistory() throws Exception {
        LiveCaptionPanel panel = uiValue(() -> new LiveCaptionPanel(
                activity.findViewById(android.R.id.content), "正在连接直播音轨…"));
        try {
            View live = (View) Reflect.get(panel, "live");
            View empty = (View) Reflect.get(panel, "empty");
            TextView message = (TextView) Reflect.get(panel, "emptyMessage");
            android.widget.ListView history = (android.widget.ListView) Reflect.get(panel, "scroll");
            await("first live status laid out", () -> live.isShown() && live.getWidth() > 0);
            ui(live::performClick);
            await("empty history shows the connection state", () -> Reflect.get(panel, "modeAnimator") == null
                    && !live.isShown() && message.isShown() && message.getHeight() > 0
                    && "正在连接直播音轨…".contentEquals(message.getText()) && history.getCount() == 0);
            ui(() -> panel.setConnected(true));
            await("connected and waiting for speech", () -> message.isShown() && !message.isLayoutRequested()
                    && "等待主播说话…".contentEquals(message.getText()));
            captionPanelScreenshot(panel, "live-caption-waiting.png");
            ui(() -> {
                panel.showLevel(.24f);
                panel.showLevel(.58f);
                panel.showLevel(.9f);
                panel.setRecognizing(true);
            });
            await("transcription in progress", () -> message.isShown() && !message.isLayoutRequested()
                    && "正在识别语音…".contentEquals(message.getText()));
            captionPanelScreenshot(panel, "live-caption-recognizing.png");
            ui(() -> {
                panel.setRecognizing(false);
                check("等待主播说话…".contentEquals(message.getText()), "empty transcript resumes waiting");
                panel.setRecognizing(true);
                panel.setConnected(false);
                panel.setRecognizing(false);
                check("正在重新连接…".contentEquals(message.getText()), "late empty result preserves reconnection status");
                panel.recognitionFailed("语音识别暂时失败");
                check("正在重新连接…".contentEquals(message.getText()), "late failure preserves reconnection status");
                panel.setConnected(true);
                panel.setRecognizing(true);
                panel.recognitionFailed("语音识别暂时失败");
            });
            await("failure visible without adding a transcript", () -> message.isShown() && !message.isLayoutRequested()
                    && "语音识别暂时失败".contentEquals(message.getText()) && history.getCount() == 0);
            captionPanelScreenshot(panel, "live-caption-failed.png");
            int height = uiValue(panel::getHeight);
            ui(() -> {
                panel.setRecognizing(true);
                check("正在识别语音…".contentEquals(message.getText()), "new request clears the failure");
                panel.append(1, "Will we make the last ferry?", true, "Mia", true);
            });
            await("first transcript replaces the hint before translation", () -> !empty.isShown() && history.isShown()
                    && history.getChildCount() == 1 && history.getChildAt(0).getAlpha() == 1f
                    && "Will we make the last ferry?".contentEquals(((CaptionLines) history.getChildAt(0)).source.getText()));
            ui(() -> panel.finishTranslation(1, "我们还赶得上最后一班渡轮吗？"));
            await("first translation appears in the open history", () -> history.getChildCount() == 1
                    && history.getChildAt(0).getAlpha() == 1f && !history.isLayoutRequested()
                    && "我们还赶得上最后一班渡轮吗？".contentEquals(((CaptionLines) history.getChildAt(0)).target.getText()));
            captionPanelScreenshot(panel, "live-caption-first.png");
            ui(() -> {
                panel.setRecognizing(true);
                panel.recognitionFailed("语音识别暂时失败");
                panel.setConnected(false);
                check(!empty.isShown() && history.isShown() && history.getCount() == 1 && panel.getHeight() == height,
                        "subsequent speech and connection changes leave the transcript visible");
            });
        } finally {
            ui(panel::detach);
        }
    }

    private void populatedCaptionHistory() throws Exception {
        LiveCaptionPanel panel = uiValue(() -> new LiveCaptionPanel(activity.findViewById(android.R.id.content), "test"));
        android.widget.ListView history = (android.widget.ListView) Reflect.get(panel, "scroll");
        View live = (View) Reflect.get(panel, "live");
        View cc = (View) Reflect.get(panel, "cc");
        TextView name = (TextView) Reflect.get(live, "name");
        TextView original = (TextView) Reflect.get(live, "source");
        TextView translation = (TextView) Reflect.get(live, "target");
        View fold = (View) Reflect.get(panel, "collapse");
        View latest = (View) Reflect.get(panel, "latest");
        java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
        try {
            ui(() -> {
                panel.append(sequence.incrementAndGet(), "Hello", true, "Alex", true);
                check(panel.getBackground().getAlpha() == 140 && name.getCurrentTextColor() == CaptionLines.HOST,
                        "live captions use a 55 percent surface and host blue");
                check(live.isShown() && !translation.isShown() && "Alex".contentEquals(name.getText()), "speaker and transcript first");
                panel.finishTranslation(sequence.get(), "你好");
                check(translation.getTextSize() > original.getTextSize() && original.getCurrentTextColor() == 0xffc5c8ce
                        && translation.getCurrentTextColor() == 0xffffffff && translation.getPaddingTop() > 0,
                        "translation is larger, white and separated from the transcript");
                check("你好".contentEquals(translation.getText()), "translation is added to the same caption");
            });
            await("idle CC appears", () -> cc.isShown() && Reflect.get(panel, "modeAnimator") == null);
            captionDrag(cc, dp(36), -dp(50));
            float idleCenter = uiValue(() -> panel.getX() + panel.getWidth() / 2f);
            int idleBottom = uiValue(() -> screenBottom(panel));
            ui(() -> {
                AiTranslationSettings.setCaptionOption("seconds", 5);
                AiTranslationSettings.setAnimatedTranslationEnabled(true);
                panel.refresh();
                panel.append(sequence.incrementAndGet(), "Animation source", true, "Alex", true);
                panel.finishTranslation(sequence.get(), "abcdefghij");
            });
            await("live caption follows the dragged idle CC", () -> live.isShown()
                    && Math.abs(panel.getX() + panel.getWidth() / 2f - idleCenter) <= 1
                    && Math.abs(screenBottom(panel) - idleBottom) <= 1);
            await("translation reveals a partial character prefix", () -> translation.getText().length() > 0
                    && translation.getText().length() < "abcdefghij".length());
            await("translation finishes the configured reveal", () -> "abcdefghij".contentEquals(translation.getText()));
            ui(() -> {
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                AiTranslationSettings.setCaptionOption("seconds", 1);
                panel.refresh();
                long meeting = sequence.incrementAndGet();
                String correction = "Meet on Friday, sorry, Saturday";
                panel.append(meeting, "Meet on Friday", true, "Mia", false);
                check(name.getCurrentTextColor() == CaptionLines.GUESTS[0], "first guest gets a separate color");
                panel.append(meeting, correction, true, "Mia", false);
                panel.append(meeting, "Meet on Friday", true, "Mia", false);
                check(history.getCount() == meeting && correction.contentEquals(original.getText())
                        && !translation.isShown(), "a repeated fragment cannot undo the live correction or add a row");
                panel.finishTranslation(meeting, "周六见");
                panel.append(meeting, correction + " morning", true, "Mia", false);
                check(history.getCount() == meeting && correction.contentEquals(original.getText())
                        && "周六见".contentEquals(translation.getText()), "translation finalizes the corrected line");
                long slow = sequence.incrementAndGet();
                panel.append(slow, "Same sentence", true, "Sam", false);
                long failed = sequence.incrementAndGet();
                panel.append(failed, "Same sentence", true, "Emma", false);
                panel.append(sequence.incrementAndGet(), "New", true, null, false);
                panel.append(slow, "Same sentence, stale continuation", true, "Sam", false);
                check(live.isShown() && !name.isShown(), "new caption wakes up without a stale name");
                panel.finishTranslation(sequence.get(), "新");
                panel.finishTranslation(slow, "旧句");
                panel.finishTranslation(failed, "");
                check("新".contentEquals(translation.getText()) && "New".contentEquals(original.getText())
                        && !name.isShown() && !Reflect.getBoolean(panel, "error"), "late success and failure stay in history");
                android.widget.BaseAdapter adapter = (android.widget.BaseAdapter) history.getAdapter();
                View oldRow = adapter.getView((int) slow - 1, null, history);
                check("旧句".contentEquals(((TextView) Reflect.get(oldRow, "target")).getText())
                        && "Same sentence".contentEquals(((TextView) Reflect.get(oldRow, "source")).getText())
                        && "Sam".contentEquals(((TextView) Reflect.get(oldRow, "name")).getText()),
                        "duplicate source is matched to the correct speaker");
                AiTranslationSettings.setCaptionOption("history_target_color", "#76E4BC");
                AiTranslationSettings.setCaptionOption("history_target_size", 21);
                panel.refresh();
                CaptionLines styled = (CaptionLines) adapter.getView(adapter.getCount() - 1, oldRow, history);
                check(styled.target.getCurrentTextColor() == 0xff76e4bc && styled.target.getTextSize() > translation.getTextSize()
                        && translation.getCurrentTextColor() == 0xffffffff, "recycled history uses its own style for the latest caption");
                AiTranslationSettings.resetCaptionStyle(true);
                panel.refresh();
                View failedRow = adapter.getView((int) failed - 1, null, history);
                check("翻译暂时失败".contentEquals(((TextView) Reflect.get(failedRow, "target")).getText()),
                        "only the failed row reports the error");
                AiTranslationSettings.setCaptionOption("mode", "translated");
                panel.refresh();
                long older = sequence.incrementAndGet();
                panel.append(older, "Private original", true, null, false);
                panel.append(sequence.incrementAndGet(), "Next private original", true, null, false);
                check(!original.isShown() && "新".contentEquals(translation.getText()), "only the last translation while waiting");
                panel.finishTranslation(sequence.get(), "下一句");
                panel.finishTranslation(older, "迟到");
                check("下一句".contentEquals(translation.getText()) && !original.isShown(), "translated only");
                long ready = sequence.incrementAndGet();
                panel.append(ready, "First pending", true, null, false);
                panel.append(sequence.incrementAndGet(), "Second pending", true, null, false);
                panel.append(sequence.get(), "Second pending, corrected", true, null, false);
                check(!original.isShown() && "下一句".contentEquals(translation.getText()),
                        "translated mode keeps the last translation during a correction");
                panel.finishTranslation(ready, "先到");
                check("先到".contentEquals(translation.getText()), "translation advances while a later line is pending");
                AiTranslationSettings.setCaptionOption("mode", "bilingual");
                panel.refresh();
                check("Second pending, corrected".contentEquals(original.getText()), "bilingual mode shows the newest transcript");
                View pendingRow = adapter.getView(adapter.getCount() - 1, oldRow, history);
                View dots = (View) Reflect.get(pendingRow, "dots");
                check(dots.getVisibility() == View.VISIBLE && ((CaptionLines) pendingRow).target.length() == 0,
                        "pending history replaces recycled text with dots");
                panel.finishTranslation(sequence.get(), "后到");
                adapter.getView(adapter.getCount() - 1, pendingRow, history);
                check(dots.getVisibility() == View.GONE && "后到".contentEquals(((CaptionLines) pendingRow).target.getText()),
                        "completed captions remove dots");
                for (int i = 0; i < 12; i++) {
                    panel.append(sequence.incrementAndGet(), "Original " + i, true, "Alex", true);
                    panel.finishTranslation(sequence.get(), "译文 " + i);
                }
                View sameSpeakerRow = adapter.getView(adapter.getCount() - 1, null, history);
                TextView repeatedName = (TextView) Reflect.get(sameSpeakerRow, "name");
                check(repeatedName.getVisibility() == View.GONE, "consecutive speaker name is shown once");
                live.performClick();
            });
            await("history follows the newest sentence", () -> history.getFirstVisiblePosition() > 0 && !history.canScrollVertically(1));
            await("history expansion finishes before its screenshot", () -> Reflect.get(panel, "modeAnimator") == null
                    && live.getVisibility() == View.GONE && history.getAlpha() == 1f);
            await("history surface and previous lines settle", () -> panel.getBackground().getAlpha() == 199
                    && history.getChildCount() > 1 && history.getChildAt(0).getAlpha() == CaptionLines.HISTORY_ALPHA);
            ui(() -> check(!latest.isShown() && !latest.isClickable(), "no jump target while following"));
            captionPanelScreenshot(panel, "live-caption-history.png");
            ui(() -> history.smoothScrollToPosition(0));
            await("browsing shows return to latest", () -> history.getFirstVisiblePosition() == 0
                    && latest.isShown() && latest.isClickable() && latest.getAlpha() == fold.getAlpha());
            await("browsing restores full brightness", () -> history.getChildAt(0).getAlpha() == 1f);
            ui(() -> {
                Rect target = new Rect(), rows = new Rect();
                check(latest.getGlobalVisibleRect(target) && history.getGlobalVisibleRect(rows)
                        && target.top >= rows.bottom && Math.abs(target.centerX() - rows.centerX()) <= 1,
                        "the jump target stays centered below the scrollable captions");
            });
            captionPanelScreenshot(panel, "live-caption-browsing.png");
            ui(() -> panel.append(sequence.incrementAndGet(), "Only the transcript", false, null, false));
            await("history stays at selected position", () -> history.getFirstVisiblePosition() == 0 && latest.isShown());
            ui(() -> {
                long expired = sequence.incrementAndGet();
                panel.append(expired, "Expired", true, null, false);
                for (int i = 0; i < 101; i++) panel.append(sequence.incrementAndGet(), "Trim " + i, false, null, false);
                panel.append(sequence.get(), "Trim 100 corrected", false, null, false);
                panel.append(expired, "Expired continuation", true, null, false);
                panel.finishTranslation(expired, "Expired result");
            });
            await("trim keeps browsing anchored to the earliest surviving line", () -> history.getCount() == 100
                    && history.getFirstVisiblePosition() == 0 && latest.isShown()
                    && "Trim 1".contentEquals(((TextView) Reflect.get(history.getChildAt(0), "source")).getText()));
            captionTap(latest);
            await("return to corrected transcript", () -> !history.canScrollVertically(1) && !latest.isShown() && !latest.isClickable()
                    && history.getChildCount() > 0 && "Trim 100 corrected".contentEquals(((TextView) Reflect.get(
                            history.getChildAt(history.getChildCount() - 1), "source")).getText()));
            int originalWidth = uiValue(panel::getWidth);
            int originalHeight = uiValue(panel::getHeight);
            int delta = Math.round(48 * activity.getResources().getDisplayMetrics().density);
            captionDrag((View) Reflect.get(panel, "grip"), -delta, delta);
            await("resize changes both axes", () -> panel.getWidth() < originalWidth && panel.getHeight() > originalHeight);
            int height = uiValue(panel::getHeight);
            float top = uiValue(panel::getY);
            View handle = (View) Reflect.get(panel, "handle");
            captionDrag(handle, 0, delta);
            await("handle moves the card", () -> panel.getY() > top);
            float movedTop = uiValue(panel::getY);
            captionTap(handle);
            captionTap(handle);
            ui(() -> check(panel.getY() == movedTop && panel.getHeight() == height,
                    "tapping the handle preserves the custom position and size"));
            ui(() -> fold.performClick());
            await("collapsed card is compact", () -> cc.isShown() && panel.getHeight() < height);
            ui(() -> {
                for (int i = 0; i < 101; i++) panel.append(sequence.incrementAndGet(), "Line " + i, false, null, false);
                check(cc.isShown(), "incoming lines keep manual fold");
                cc.performClick();
                check(history.isShown(), "CC reopens the expanded history card");
                check(history.getCount() == 100, "history keeps its configured limit");
            });
            await("history preserves size and limit", () -> history.isShown()
                    && panel.getHeight() == height && history.getCount() == 100 && !history.canScrollVertically(1));
            ui(() -> uiOutsideTap(panel));
            await("outside tap restores subtitles", live::isShown);
            ui(() -> {
                AiTranslationSettings.setCaptionOption("mode", "original");
                panel.refresh();
                check(original.isShown() && !translation.isShown() && original.getCurrentTextColor() == 0xffffffff,
                        "transcript-only mode promotes the source to the main caption style");
            });
        } finally {
            ui(panel::detach);
        }
    }

    private void captionTap(View view) throws Exception {
        int[] point = uiValue(() -> {
            int[] value = new int[2];
            view.getLocationOnScreen(value);
            value[0] += view.getWidth() / 2;
            value[1] += view.getHeight() / 2;
            return value;
        });
        long down = SystemClock.uptimeMillis();
        MotionEvent start = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, point[0], point[1], 0);
        MotionEvent end = MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, point[0], point[1], 0);
        start.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        end.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { sendPointerSync(start); sendPointerSync(end); waitForIdleSync(); }
        finally { start.recycle(); end.recycle(); }
    }

    private void captionPanelScreenshot(LiveCaptionPanel panel, String name) throws Exception {
        Bitmap[] image = new Bitmap[1];
        ui(() -> {
            check(panel.getWidth() > 0 && panel.getHeight() > 0, "caption card is laid out for screenshot");
            image[0] = Bitmap.createBitmap(panel.getWidth(), panel.getHeight(), Bitmap.Config.ARGB_8888);
            panel.draw(new Canvas(image[0]));
        });
        saveScreenshot(name, image[0]);
    }

    private void uiOutsideTap(LiveCaptionPanel panel) {
        View outside = (View) Reflect.get(panel, "outside");
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 4, 4, 0);
        try { check(!outside.dispatchTouchEvent(event), "outside down is not consumed by the caption layer"); }
        finally { event.recycle(); }
    }

    private void captionDrag(View view, int dx, int dy) throws Exception {
        captionDrag(view, dx, dy, false);
    }

    private void captionDrag(View view, int dx, int dy, boolean hold) throws Exception {
        int[] start = uiValue(() -> {
            int[] point = new int[2];
            view.getLocationOnScreen(point);
            point[0] += view.getWidth() / 2;
            point[1] += view.getHeight() / 2;
            return point;
        });
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= 6; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : i == 6 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            float progress = Math.min(i, 5) / 5f;
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    start[0] + progress * dx, start[1] + progress * dy, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { sendPointerSync(event); }
            finally { event.recycle(); }
            if (i == 0 && hold) SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 40L);
            waitForIdleSync();
        }
    }

    private void liveAacDecoderConfiguresWithoutNativeAbort() throws Exception {
        android.media.MediaCodec decoder = LiveAudioCaptions.createDecoder(
                new byte[] {0x11, (byte) 0x90}, 48000, 2);
        try {
            check(decoder != null, "AAC decoder is configured for a 48 kHz stereo FLV stream");
        } finally {
            if (decoder != null) {
                try { decoder.stop(); }
                catch (IllegalStateException ignored) { }
                decoder.release();
            }
        }
    }

    private void setup() throws Exception {
        ui(() -> {
            LiveTranslation.initialize(getTargetContext());
            settingsBackup = AiTranslationSettings.exportPublic();
        });
        server = new MockAiServer();
        profile = new AiTranslationSettings.Profile("android-view-test-" + UUID.randomUUID(),
                "Android view mock", AiTranslationSettings.OPENAI,
                "http://127.0.0.1:" + server.port() + "/v1", "test-translation-model", "dummy-view-test-key");
        ui(() -> {
            AiTranslationSettings.save(profile);
            AiTranslationSettings.select(profile.id);
            AiTranslationSettings.select(profile.id, true);
            AiTranslationSettings.setConcurrency(1);
            AiTranslationSettings.setReceiveLanguage("zh-Hans");
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.singletonList("zh-Hans"));
            AiTranslationSettings.setSendLanguage("en");
            AiTranslationSettings.setReceiveEnabled(true);
            AiTranslationSettings.setSendEnabled(true);
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
        });
        Intent intent = new Intent(getTargetContext(), LiveTranslationTestActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = (LiveTranslationTestActivity) startActivitySync(intent);
        await("fixture window must be attached and focused", () -> activity.hasWindowFocus()
                && activity.comment.isAttachedToWindow() && activity.composer.hasFocus()
                && activity.composer.getGlobalVisibleRect(new Rect()));
    }

    private void scenario(String name, CheckedRunnable test) throws Exception {
        if (onlyScenario != null && !onlyScenario.isEmpty() && !onlyScenario.equals(name)) return;
        Bundle status = new Bundle();
        status.putString("class", getClass().getName());
        status.putString("test", name);
        if (skipRetry && (name.toLowerCase(Locale.ROOT).contains("retry")
                || "incomingFailureKeepsOriginalAndShowsBriefStatus".equals(name))) {
            skipped++;
            status.putString("stream", "SKIP " + name + " (skipRetry=true)\n");
            sendStatus(0, status);
            return;
        }
        status.putString("stream", "\nRunning " + name + "\n");
        sendStatus(1, status);
        try {
            resetViews();
            test.run();
            server.assertHealthy();
            passed++;
            status.putString("stream", "PASS " + name + "\n");
            sendStatus(0, status);
        } catch (Throwable failure) {
            failures.add(name + ": " + failure);
            status.putString("stack", android.util.Log.getStackTraceString(failure));
            status.putString("stream", "FAIL " + name + ": " + failure + "\n");
            sendStatus(-2, status);
        } finally {
            server.releaseAll();
            ui(() -> {
                LiveTranslation.finishRoom(true);
                if (replyDialog != null) replyDialog.dismiss();
                replyDialog = null;
                dialogComposer = null;
                replyQuote = null;
            });
        }
    }

    private void resetViews() throws Exception {
        ui(() -> {
            LiveTranslation.finishRoom(true);
            AiTranslationSettings.setReceiveEnabled(true);
            AiTranslationSettings.setSendEnabled(true);
            AiTranslationSettings.setComposerLanguageShortcutEnabled(true);
            AiTranslationSettings.setManualTranslationEnabled(true);
            AiTranslationSettings.setManualRetryEnabled(true);
            AiTranslationSettings.setRetranslationEnabled(true);
            AiTranslationSettings.setCopyTranslationEnabled(true);
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.singletonList("zh-Hans"));
            AiTranslationSettings.setAutoRetryEnabled(false);
            AiTranslationSettings.setAutoRetryCount(1);
            AiTranslationSettings.setTranslationTextSizePercent(90);
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
            AiTranslationSettings.setRevealAfterComplete(false);
            AiTranslationSettings.setRevealDurationMillis(600);
            AiTranslationSettings.setDisplayRecordLimit(AiTranslationSettings.DEFAULT_DISPLAY_RECORD_LIMIT);
            AiTranslationSettings.setDisplayRetentionMode(AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT);
            LiveTranslation.selectRoom(1L);
            AiTranslationSettings.setRevealByCharacter(false);
            AiTranslationSettings.setTranslateOwnCommentsEnabled(false);
            selectStreamingTransport(false);
            activity.comment.setText("");
            activity.comment.setMovementMethod(null);
            activity.comment.setMaxLines(2);
            activity.comment.setMinHeight(0);
            activity.comment.setVisibility(View.VISIBLE);
            if (activity.comment.getParent() == null) {
                activity.content.addView(activity.comment, 0, activity.comment.getLayoutParams());
            }
            if (activity.composer.getParent() == null) activity.reattachComposer();
            activity.composer.setText("");
            activity.composer.requestFocus();
        });
        waitForIdleSync();
    }

    private void androidJsonRefusal() throws Exception {
        // Run against the device framework's org.json; the JVM test dependency differs.
        JSONObject message = new JSONObject().put("content", "Hello 👋").put("refusal", JSONObject.NULL);
        JSONObject response = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("finish_reason", "stop").put("message", message)));
        equal("Hello 👋", AiTranslationClient.parseResponse("openai", response.toString()), "JSON null is not a refusal");
        message.put("refusal", "blocked");
        boolean rejected = false;
        try { AiTranslationClient.parseResponse("openai", response.toString()); }
        catch (AiTranslationClient.TranslationException expected) { rejected = true; }
        check(rejected, "nonempty refusals are rejected even when content is present");
    }

    private void incomingPendingHasNoExcessBottomGap() throws Exception {
        String original = "Born game its realy done";
        String translated = "这局真的结束了";
        Message model = new Message(original);
        Response delayed = server.expect(original, translated, true);
        try {
            ui(() -> setIncomingText(model));
            waitForIdleSync();
            int nativeMinimum = uiValue(() -> activity.comment.getMinHeight());
            int nativeMinLines = uiValue(() -> activity.comment.getMinLines());
            ui(() -> {
                assertIncomingBottomGap("native");
                LiveTranslation.bindIncoming(activity.comment, model, original);
            });
            check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS),
                    "the short incoming comment is held at the real pending state");
            waitForIdleSync();
            ui(() -> {
                assertIncomingPresentation(original, progressLabel(), 5);
                assertIncomingBottomGap("pending");
                assertIncomingNativeMinimum("pending", nativeMinimum, nativeMinLines);
            });
            incomingScreenshot("incoming-pending-compact.png");
            delayed.release.countDown();
            await("short incoming translation completes", () -> incomingBody(original).equals(translated));
            waitForIdleSync();
            ui(() -> {
                assertIncomingPresentation(original, translated, 5);
                assertIncomingBottomGap("complete");
                assertIncomingNativeMinimum("complete", nativeMinimum, nativeMinLines);
                equal(original, model.content, "layout checks preserve the native comment model");
            });
        } finally {
            delayed.release.countDown();
        }
    }

    private void incomingStreamPreviewHasNoExcessBottomGap() throws Exception {
        ui(() -> selectStreamingTransport(true));
        String original = "Hello friend";
        String partial = "你好";
        String translated = partial + "朋友";
        Message model = new Message(original);
        Response stream = server.expectStream(original, partial, translated, true);
        try {
            ui(() -> setIncomingText(model));
            waitForIdleSync();
            int nativeMinimum = uiValue(() -> activity.comment.getMinHeight());
            int nativeMinLines = uiValue(() -> activity.comment.getMinLines());
            ui(() -> {
                assertIncomingBottomGap("stream-native");
                LiveTranslation.bindIncoming(activity.comment, model, original);
            });
            check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "short stream prefix reaches the client");
            await("short stream preview is visible before completion", () -> incomingPreview(original, partial));
            waitForIdleSync();
            ui(() -> {
                equal(1L, stream.sent.getCount(), "short preview remains held before stream completion");
                assertIncomingPreviewHasNoStatusLabel(original);
                assertIncomingBottomGap("stream-preview");
                assertIncomingNativeMinimum("stream-preview", nativeMinimum, nativeMinLines);
                assertIncomingNativeSpans(original);
            });
            incomingScreenshot("incoming-stream-preview-compact.png");
            stream.finishStream.countDown();
            await("short stream completes", () -> incomingBody(original).equals(translated));
            waitForIdleSync();
            ui(() -> {
                assertIncomingPresentation(original, translated, 5);
                assertIncomingBottomGap("stream-complete");
                assertIncomingNativeMinimum("stream-complete", nativeMinimum, nativeMinLines);
                equal(original, model.content, "stream layout checks preserve the native comment model");
            });
        } finally {
            stream.finishStream.countDown();
        }
    }

    private void incomingNonstreamAnimationHasNoExcessBottomGap() throws Exception {
        ui(() -> {
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealByCharacter(true);
        });
        String original = "Welcome friend";
        String translated = "你好朋友欢迎来聊天";
        Message model = new Message(original);
        Response delayed = server.expect(original, translated, true);
        try {
            ui(() -> setIncomingText(model));
            waitForIdleSync();
            int nativeMinimum = uiValue(() -> activity.comment.getMinHeight());
            int nativeMinLines = uiValue(() -> activity.comment.getMinLines());
            ui(() -> LiveTranslation.bindIncoming(activity.comment, model, original));
            check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "short nonstream response is ready for local animation");
            delayed.release.countDown();
            await("short accepted result has a visible animation", () ->
                    incomingPreview(original, "你好") && incomingPartial(original, translated));
            waitForIdleSync();
            ui(() -> {
                equal(0L, delayed.sent.getCount(), "local animation follows a fully returned response");
                check(incomingPartial(original, translated), "layout is checked while a nonempty accepted prefix is still animating");
                assertIncomingPreviewHasNoStatusLabel(original);
                assertIncomingBottomGap("nonstream-animation");
                assertIncomingNativeMinimum("nonstream-animation", nativeMinimum, nativeMinLines);
                assertIncomingNativeSpans(original);
            });
            incomingScreenshot("incoming-nonstream-animation-compact.png");
            await("short nonstream animation completes", () -> incomingBody(original).equals(translated));
            waitForIdleSync();
            ui(() -> {
                assertIncomingPresentation(original, translated, 5);
                assertIncomingBottomGap("nonstream-animation-complete");
                assertIncomingNativeMinimum("nonstream-animation-complete", nativeMinimum, nativeMinLines);
                equal(original, model.content, "animation layout checks preserve the native comment model");
            });
        } finally {
            delayed.release.countDown();
        }
    }

    private void incomingNativeMinimumIsPreserved(boolean useMinLines) throws Exception {
        String original = useMinLines ? "Respect native minimum lines" : "Respect native minimum height";
        String translated = useMinLines ? "保留原生最小行数" : "保留原生最小高度";
        Message model = new Message(original);
        Response delayed = server.expect(original, translated, true);
        try {
            ui(() -> {
                activity.comment.setMaxLines(6);
                if (useMinLines) activity.comment.setMinLines(4);
                else activity.comment.setMinHeight(dp(120));
                setIncomingText(model);
            });
            waitForIdleSync();
            int nativeMinimum = uiValue(() -> activity.comment.getMinHeight());
            int nativeMinLines = uiValue(() -> activity.comment.getMinLines());
            int nativeHeight = uiValue(() -> activity.comment.getHeight());
            ui(() -> LiveTranslation.bindIncoming(activity.comment, model, original));
            check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "native minimum fixture is held while pending");
            waitForIdleSync();
            ui(() -> {
                assertIncomingNativeMinimum("native-minimum-pending", nativeMinimum, nativeMinLines);
                check(activity.comment.getHeight() >= nativeHeight, "pending text respects the native minimum measured height"
                        + " (native=" + nativeHeight + ", pending=" + activity.comment.getHeight()
                        + ", lineHeight=" + activity.comment.getLineHeight() + ")");
            });
            delayed.release.countDown();
            await("native minimum fixture completes", () -> incomingBody(original).equals(translated));
            waitForIdleSync();
            ui(() -> {
                assertIncomingNativeMinimum("native-minimum-complete", nativeMinimum, nativeMinLines);
                check(activity.comment.getHeight() >= nativeHeight, "complete text respects the native minimum measured height"
                        + " (native=" + nativeHeight + ", complete=" + activity.comment.getHeight() + ")");
                AiTranslationSettings.setReceiveEnabled(false);
                assertIncomingNativeMinimum("native-minimum-cleanup", nativeMinimum, nativeMinLines);
                equal(original, model.content, "native minimum checks preserve the native comment model");
            });
        } finally {
            delayed.release.countDown();
        }
    }

    private void assertIncomingNativeMinimum(String state, int nativeMinimum, int nativeMinLines) {
        equal(nativeMinimum, activity.comment.getMinHeight(), state + ": native minimum height is unchanged");
        equal(nativeMinLines, activity.comment.getMinLines(), state + ": native minimum lines are unchanged");
    }

    private void assertIncomingBottomGap(String state) {
        TextView comment = activity.comment;
        android.text.Layout layout = comment.getLayout();
        check(layout != null && layout.getLineCount() > 0, state + ": comment has a measured text layout");
        int visibleLineCount = Math.min(layout.getLineCount(), comment.getMaxLines());
        check(visibleLineCount > 0, state + ": comment has a visible text line");
        int lastLineBottom = layout.getLineBottom(visibleLineCount - 1);
        int expectedBottom = comment.getCompoundPaddingTop() + lastLineBottom + comment.getCompoundPaddingBottom();
        int gap = comment.getHeight() - expectedBottom;
        String signal = state + ": bottomGap=" + gap + ", tolerance=" + dp(2)
                + ", height=" + comment.getHeight() + ", measuredHeight=" + comment.getMeasuredHeight()
                + ", minHeight=" + comment.getMinHeight() + ", layoutHeight=" + layout.getHeight()
                + ", minLines=" + comment.getMinLines()
                + ", lineCount=" + layout.getLineCount() + ", visibleLineCount=" + visibleLineCount
                + ", lineHeight=" + comment.getLineHeight() + ", lastLineBottom=" + lastLineBottom
                + ", maxLines=" + comment.getMaxLines() + ", paddingTop=" + comment.getPaddingTop()
                + ", paddingBottom=" + comment.getPaddingBottom()
                + ", compoundPaddingTop=" + comment.getCompoundPaddingTop()
                + ", compoundPaddingBottom=" + comment.getCompoundPaddingBottom()
                + ", totalPaddingTop=" + comment.getTotalPaddingTop()
                + ", totalPaddingBottom=" + comment.getTotalPaddingBottom()
                + ", text=" + comment.getText().toString().replace("\n", "\\n");
        Bundle diagnostic = new Bundle();
        diagnostic.putString("stream", "Incoming layout: " + signal + "\n");
        sendStatus(0, diagnostic);
        check(gap <= dp(2), "no unexplained space below the last visible text line; " + signal);
    }

    private void incomingKeepsOriginalAndModel() throws Exception {
        String original = "Hello, live room!";
        String translated = "你好，直播间！";
        Message model = new Message(original);
        Response delayed = server.expect(original, translated, true);
        bindPendingIncoming(model);
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "incoming request reaches the mock while progress is visible");
        ui(() -> {
            LiveTranslation.bindIncoming(activity.comment, model, original);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, progressLabel(), 5);
        });
        incomingScreenshot("incoming-progress.png");
        delayed.release.countDown();
        await("incoming original plus translation", () -> incomingBody(original).equals(translated));
        await("completed translation has its copy action", () -> hasCopyIcon(activity.comment.getText()));
        incomingScreenshot("incoming-translated.png");
        ui(() -> {
            equal(original, model.content, "comment model must remain unchanged");
            assertIncomingPresentation(original, translated, 5);
            equal(1, delayed.requests.get(), "rebinding a pending row shares its request");
            AiTranslationSettings.setReceiveEnabled(false);
            assertIncomingPresentation(original, null, 2);
            equal(original, model.content, "cleanup never edits the model");
        });
    }

    TranslationBubble bubble() {
        return (TranslationBubble) Reflect.get(activity.comment.getMovementMethod(), "bubble");
    }

    TranslationBubble awaitBubble(String message) throws Exception {
        await("visible feedback: " + message, () -> {
            TranslationBubble current = bubble();
            return current != null && current.isAttachedToWindow() && current.getAlpha() > .95f
                    && message.contentEquals(current.getText());
        });
        return uiValue(this::bubble);
    }

    TranslationBubble awaitCopyBubble() throws Exception {
        TranslationBubble copied = awaitBubble(LiveTranslation.label(activity, "已复制译文", "Translation copied"));
        ui(() -> {
            int[] location = new int[2];
            activity.comment.getLocationOnScreen(location);
            float center = location[0] + commentPosition(activity.comment.length() - 1).x;
            copied.getLocationOnScreen(location);
            int tip = location[0] + (int) Reflect.get(copied, "pointer");
            check(Math.abs(tip - center) <= 2, "the bubble points at the copy icon");
        });
        return copied;
    }

    void incomingScreenshot(String name) throws Exception {
        waitForIdleSync();
        captureNextFrame(name);
    }

    private void captureNextFrame(String name) throws Exception {
        CountDownLatch frame = new CountDownLatch(1);
        ui(() -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && activity.content.isHardwareAccelerated()) {
                activity.content.getViewTreeObserver().registerFrameCommitCallback(frame::countDown);
                activity.content.invalidate();
            } else {
                activity.content.postOnAnimation(() -> activity.content.post(frame::countDown));
            }
        });
        check(frame.await(WAIT_MS, TimeUnit.MILLISECONDS), "incoming screenshot waits for the latest rendered frame");
        captureScreenshot(name);
    }

    private void prepareScreenshots() {
        check(BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.equals(getTargetContext().getPackageName()),
                "screenshots require the debug fixture");
        screenshotDirectory = getTargetContext().getExternalFilesDir("fixture-screenshots");
        check(screenshotDirectory != null, "fixture screenshot directory is available");
        check(screenshotDirectory.isDirectory() || screenshotDirectory.mkdirs(),
                "fixture screenshot directory is created");
        File[] files = screenshotDirectory.listFiles();
        check(files != null, "fixture screenshot directory is readable");
        for (File file : files) {
            if (file.isFile() && file.getName().matches("shot-[A-Za-z0-9_-]+\\.png")) {
                check(file.delete(), "remove previous fixture screenshot " + file.getName());
            }
        }
    }

    void captureScreenshot(String name) throws IOException {
        saveScreenshot(name, getUiAutomation().takeScreenshot());
    }

    private void saveScreenshot(String name, Bitmap bitmap) throws IOException {
        check(bitmap != null, "screenshot available: " + name);
        File file = new File(screenshotDirectory, "shot-" + name);
        try (FileOutputStream output = new FileOutputStream(file)) {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "save screenshot " + name);
        } finally {
            bitmap.recycle();
        }
    }

    private void incomingNonstreamReveal() throws Exception {
        String original = "Animate this complete JSON result while keeping the original comment.";
        String translated = "非流式服务先完整返回，再逐段显示这条译文，保留原评论与昵称样式。👩‍💻";
        Message model = new Message(original);
        Response response = server.expect(original, translated, false);
        int nativeMinimum = uiValue(() -> activity.comment.getMinHeight());
        bindPendingIncoming(model);
        await("a complete nonstream result has a visible intermediate reveal", () ->
                incomingPreview(original, "非流式") && incomingPartial(original, translated));
        check(response.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "nonstream body was fully returned before its animation");
        ui(() -> {
            equal(original, model.content, "a reveal never changes the native message model");
            check(incomingPartial(original, translated), "accepted nonstream text is shown as an actual intermediate prefix");
            assertIncomingPreviewHasNoStatusLabel(original);
            assertIncomingNativeSpans(original);
            equal(nativeMinimum, activity.comment.getMinHeight(), "revealing preserves the native minimum height");
        });
        incomingScreenshot("incoming-nonstream-reveal.png");
        await("nonstream reveal completes", () -> incomingBody(original).equals(translated));
        ui(() -> equal(nativeMinimum, activity.comment.getMinHeight(), "an accepted result preserves the native minimum height"));
        Message rebound = model.reconstructed();
        ui(() -> {
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original);
            equal(translated, incomingBody(original),
                    "a rebound comment shows a cached result immediately without replaying animation");
        });
        equal(1, response.requests.get(), "a completed result stays cached while the row is rebound");
        equal(original, rebound.content, "the new native binding remains alive and unchanged through cache delivery");
        ui(() -> {
            AiTranslationSettings.setReceiveEnabled(false);
            equal(nativeMinimum, activity.comment.getMinHeight(), "removing our reveal preserves the native minimum height");
            assertIncomingPresentation(original, null, 2);
        });
    }

    private void incomingNewMessageAnimation() throws Exception {
        String original = "Repeated comment bodies belong to different native message identifiers.";
        String translated = "同样的正文属于不同的新消息，每条消息都应独立播放一次译文动画。";
        Message first = new Message(original), second = new Message(original);
        Response response = server.expect(original, translated, false);
        ui(() -> { AiTranslationSettings.setRevealDurationMillis(1200); AiTranslationSettings.setRevealByCharacter(true); });
        bindPendingIncoming(first);
        await("first message completes its animation", () -> incomingBody(original).equals(translated));
        ui(() -> {
            setIncomingText(second);
            LiveTranslation.bindIncoming(activity.comment, second, original, second.baseMessage.roomId);
        });
        await("a new message animates the cached text", () -> incomingPartial(original, translated));
        ui(() -> { assertIncomingPreviewHasNoStatusLabel(original); assertIncomingNativeSpans(original); });
        await("second message completes its own animation", () -> incomingBody(original).equals(translated));
        ui(() -> {
            Message rebound = second.reconstructed();
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original, rebound.baseMessage.roomId);
            equal(translated, incomingBody(original), "reconstructed consumed message does not replay");
        });
        Message anotherRoom = new Message(original, 2, second.baseMessage.messageId);
        ui(() -> {
            setIncomingText(anotherRoom);
            LiveTranslation.bindIncoming(activity.comment, anotherRoom, original, 2L);
        });
        await("same numeric message ID in another room has independent animation history", () -> incomingPartial(original, translated));
        await("the other room message completes", () -> incomingBody(original).equals(translated));
        equal(2, response.requests.get(), "same-room messages share text, while another room uses an isolated successful result");
    }

    private TextView addIncomingView(Message model) {
        TextView view = new TextView(activity);
        view.setTextSize(18);
        view.setMaxLines(2);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        params.topMargin = dp(152);
        activity.content.addView(view, params);
        setIncomingText(view, model);
        return view;
    }

    // Strip each trailing action only when our span owns its placeholder. Native emoji are content.
    static String incomingText(CharSequence value) {
        String raw = value.toString();
        if (!(value instanceof Spanned)) return raw;
        Spanned text = (Spanned) value;
        int end = raw.length();
        while (raw.startsWith(TranslationIcon.SUFFIX, end - TranslationIcon.SUFFIX.length())) {
            TranslationIcon[] icons = text.getSpans(end - 1, end, TranslationIcon.class);
            if (icons.length != 1 || text.getSpanStart(icons[0]) != end - 1 || text.getSpanEnd(icons[0]) != end) break;
            end -= TranslationIcon.SUFFIX.length();
        }
        return raw.substring(0, end);
    }

    static boolean hasCopyIcon(CharSequence text) {
        return text instanceof Spanned && text.length() > 0
                && ((Spanned) text).getSpans(text.length() - 1, text.length(), TranslationCopyIcon.class).length == 1;
    }

    String incomingBody(TextView view, String original) {
        String text = incomingText(view.getText());
        String prefix = "Alice: " + original + "\n";
        return text.startsWith(prefix) ? text.substring(prefix.length()) : "";
    }

    private void incomingSharedMessageAnimation() throws Exception {
        String original = "Two native views can temporarily render the same server message.";
        String translated = "同一条服务器消息的两个可见视图共享动画时钟与进度，移除其中一个后另一个继续显示完整译文。";
        Message model = new Message(original), duplicate = model.reconstructed();
        Response response = server.expect(original, translated, false);
        AtomicReference<TextView> second = new AtomicReference<>();
        ui(() -> { AiTranslationSettings.setRevealDurationMillis(2400); AiTranslationSettings.setRevealByCharacter(true); });
        try {
            bindPendingIncoming(model);
            await("first view begins shared animation", () -> incomingPartial(original, translated));
            ui(() -> {
                TextView view = addIncomingView(duplicate);
                second.set(view);
                LiveTranslation.bindIncoming(view, duplicate, original, duplicate.baseMessage.roomId);
            });
            await("both views share the same intermediate prefix", () -> incomingPartial(original, translated)
                    && incomingBody(second.get(), original).equals(incomingBody(original)));
            ui(() -> {
                assertIncomingNativeSpans(original);
                activity.content.removeView(activity.comment);
            });
            await("remaining view completes after the first detaches", () -> incomingBody(second.get(), original).equals(translated));
            equal(1, response.requests.get(), "both views share one HTTP success");
            ui(() -> {
                activity.content.addView(activity.comment, 0, activity.comment.getLayoutParams());
                Message rebound = model.reconstructed();
                setIncomingText(rebound);
                LiveTranslation.bindIncoming(activity.comment, rebound, original);
                equal(translated, incomingBody(original), "shared completed animation is consumed for every view");
            });
        } finally {
            ui(() -> { if (second.get() != null) activity.content.removeView(second.get()); });
        }
    }

    private void incomingMessageIdPromotion() throws Exception {
        String original = "A local message receives its positive server identifier while the animation runs.";
        String translated = "本地消息在动画过程中取得服务器编号后，仍然保留原来的展示进度，重新创建模型后也不会再次播放。";
        Message local = new Message(original, 42, 0);
        Response response = server.expect(original, translated, false);
        ui(() -> { AiTranslationSettings.setRevealDurationMillis(1800); AiTranslationSettings.setRevealByCharacter(true); });
        bindPendingIncoming(local);
        await("local message begins revealing before server ID assignment", () -> incomingPartial(original, translated));
        ui(() -> {
            String before = incomingBody(original);
            local.baseMessage.messageId = 920001;
            LiveTranslation.bindIncoming(activity.comment, local, original, 42L);
            equal(before, incomingBody(original), "assigning a server ID does not restart or consume the active animation");
        });
        await("promoted message completes", () -> incomingBody(original).equals(translated));
        ui(() -> {
            Message rebound = local.reconstructed();
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original, 42L);
            equal(translated, incomingBody(original), "new model with the assigned ID inherits consumption history");
        });
        equal(1, response.requests.get(), "ID promotion does not repeat the request");
    }

    private void incomingReusedModelWithNewServerId() throws Exception {
        String original = "A recycled native model can represent a different message with the same body.";
        String translated = "同一行和消息对象换成新的服务器编号后，应该用缓存中的译文重新播放一次动画。";
        Message model = new Message(original, 42, 920002);
        Response response = server.expect(original, translated, false);
        bindPendingIncoming(model);
        await("first server message completes", () -> incomingBody(original).equals(translated));
        ui(() -> {
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealByCharacter(true);
            // The host reuses both the model and the still-translated TextView.
            model.baseMessage.messageId = 920003;
            LiveTranslation.bindIncoming(activity.comment, model, original, 42L);
            assertIncomingPresentation(original, progressLabel(), 5);
        });
        await("new server ID starts its own reveal", () -> incomingPartial(original, translated));
        await("reused row completes without appending to the old translation", () -> incomingBody(original).equals(translated));
        ui(() -> assertIncomingNativeSpans(original));
        equal(1, response.requests.get(), "changing a server ID reuses the successful translation");
    }

    private void incomingExcludedRebindPreservesHistory() throws Exception {
        String original = "An excluded comment must not evict an animation record when a row is recycled.";
        String translated = "被过滤的评论不能挤掉已播放的动画记录。";
        Message first = new Message(original);
        Response response = server.expect(original, translated, false);
        ui(() -> {
            AiTranslationSettings.setDisplayRecordLimit(100);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
        });
        bindPendingIncoming(first);
        await("first message is consumed", () -> incomingBody(original).equals(translated));
        ui(() -> {
            for (int index = 1; index < 100; index++) {
                Message next = new Message(original);
                setIncomingText(next);
                LiveTranslation.bindIncoming(activity.comment, next, original);
                equal(translated, incomingBody(original), "fill the history exactly to its limit");
            }
            Message excluded = new Message("欢迎来到直播间，大家好！");
            setIncomingText(excluded);
            LiveTranslation.bindIncoming(activity.comment, excluded, excluded.content);
            assertManualTranslationAvailable(excluded.content);
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
            setIncomingText(first);
            LiveTranslation.bindIncoming(activity.comment, first, original);
            equal(translated, incomingBody(original), "excluded rebind leaves the oldest consumed record intact");
        });
        equal(1, response.requests.get(), "history checks reuse one cached translation");
    }

    private void incomingAcceptedHiddenAnimation() throws Exception {
        String original = "Scrolling away after complete acceptance consumes the local animation.";
        String translated = "译文已经完整成功返回，播放过程中滚出可见区域后再次回来应直接显示完整内容，不能重新播放。";
        Message model = new Message(original);
        Response response = server.expect(original, translated, false);
        ui(() -> { AiTranslationSettings.setRevealDurationMillis(2400); AiTranslationSettings.setRevealByCharacter(true); });
        bindPendingIncoming(model);
        await("accepted result is still playing before hide", () -> incomingPartial(original, translated));
        ui(() -> {
            equal(0L, response.sent.getCount(), "the provider has completely returned before hiding");
            activity.comment.setVisibility(View.INVISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, null, 2);
            activity.comment.setVisibility(View.VISIBLE);
            Message rebound = model.reconstructed();
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original);
            equal(translated, incomingBody(original), "a hidden accepted animation is consumed before the row returns");
        });
        SystemClock.sleep(160);
        ui(() -> equal(translated, incomingBody(original), "stale frames do not restart the consumed animation"));
        equal(1, response.requests.get(), "returning from hidden uses successful cached text");
    }

    private void incomingNoIdIdentity() throws Exception {
        String original = "Missing server IDs fall back to the native model identity.";
        String translated = "缺少服务器编号时，同一个原生模型保留展示记录，不同模型即使正文相同也独立播放动画。";
        Message model = new Message(original, 1, 0), other = new Message(original, 1, 0);
        Response response = server.expect(original, translated, false);
        bindPendingIncoming(model);
        await("model without ID completes", () -> incomingBody(original).equals(translated));
        ui(() -> {
            setIncomingText(model);
            LiveTranslation.bindIncoming(activity.comment, model, original);
            equal(translated, incomingBody(original), "the same model without an ID retains consumption");
            setIncomingText(other);
            LiveTranslation.bindIncoming(activity.comment, other, original);
        });
        await("a distinct model without an ID has its own animation", () -> incomingPartial(original, translated));
        await("distinct no-ID model completes", () -> incomingBody(original).equals(translated));
        equal(1, response.requests.get(), "no-ID fallback keeps the shared HTTP cache");
    }

    private void incomingDisplayConfiguration() throws Exception {
        String original = "Display settings keep history while translation configuration starts fresh.";
        String translated = "颜色和速度修改保留当前消息已播放记录，目标语言变化后则重新获取并播放译文。";
        Message model = new Message(original);
        Response response = server.expect(original, translated, false);
        String language = uiValue(AiTranslationSettings::receiveLanguage);
        String color = uiValue(AiTranslationSettings::translationColor);
        try {
            bindPendingIncoming(model);
            await("message is consumed before appearance changes", () -> incomingBody(original).equals(translated));
            ui(() -> {
                AiTranslationSettings.setTranslationColor("#34C759");
                AiTranslationSettings.setRevealDurationMillis(2400);
                AiTranslationSettings.setRevealByCharacter(true);
                Message rebound = model.reconstructed();
                setIncomingText(rebound);
                LiveTranslation.bindIncoming(activity.comment, rebound, original);
                equal(translated, incomingBody(original), "color and animation speed preserve consumed history");
            });
            equal(1, response.requests.get(), "appearance changes do not repeat a successful request");
            Response fresh = server.expectRetry(original, translated, false);
            Message configured = model.reconstructed();
            ui(() -> {
                AiTranslationSettings.setReceiveLanguage("en".equals(language) ? "fr" : "en");
                setIncomingText(configured);
                LiveTranslation.bindIncoming(activity.comment, configured, original);
            });
            check(fresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "a new translation configuration makes a fresh request");
            await("configuration change gives the same message a fresh animation", () -> incomingPartial(original, translated));
            await("new configuration animation completes", () -> incomingBody(original).equals(translated));
            equal(1, fresh.requests.get(), "the configuration change makes only one new request");
        } finally {
            ui(() -> { AiTranslationSettings.setReceiveLanguage(language); AiTranslationSettings.setTranslationColor(color); });
        }
    }

    private void incomingDisplayHistoryLifecycle(boolean clearOnExit) throws Exception {
        String original = clearOnExit ? "Room exit clears a completed animation." : "Keep animations until the process ends.";
        String translated = "临时切到后台再回到直播间时，同一条评论应该一次显示完整的译文。";
        Message first = new Message(original);
        String previous = AiTranslationSettings.displayRetentionMode();
        AtomicInteger frames = new AtomicInteger();
        TextWatcher watcher = countChanges(frames, original, translated);
        try {
            ui(() -> AiTranslationSettings.setDisplayRetentionMode(clearOnExit
                    ? AiTranslationSettings.DISPLAY_RETENTION_CLEAR_ON_EXIT : AiTranslationSettings.DISPLAY_RETENTION_PROCESS));
            Response response = server.expect(original, translated, false);
            bindPendingIncoming(first);
            await("first animation finishes", () -> incomingBody(original).equals(translated));
            ui(() -> activity.comment.addTextChangedListener(watcher));
            for (boolean finishing : new boolean[]{false, true}) {
                ui(() -> {
                    LiveTranslation.onRoomActivityDestroyed(finishing, false);
                    LiveTranslation.selectRoom(first.baseMessage.roomId);
                });
                frames.set(0);
                Message rebound = first.reconstructed();
                ui(() -> {
                    setIncomingText(rebound);
                    LiveTranslation.bindIncoming(activity.comment, rebound, original);
                });
                await("rebound row receives its new response", () -> incomingBody(original).equals(translated));
                if (finishing && clearOnExit) check(frames.get() > 1, "confirmed exit allows animation to replay");
                else equal(1, frames.get(), "retained history displays only the full translation");
                equal(first.content, rebound.content, "native model survives rebinding");
            }
            equal(clearOnExit ? 2 : 1, response.requests.get(),
                    "runtime stop keeps successful text and only confirmed exit in room mode requests again");
        } finally {
            ui(() -> {
                activity.comment.removeTextChangedListener(watcher);
                AiTranslationSettings.setDisplayRetentionMode(previous);
            });
        }
    }

    private void incomingDisplayHistoryLimit() throws Exception {
        String original = "Bounded history owns the accepted text and each message animation state.";
        String translated = "历史记录统一保留完整译文和动画状态，同文仍被其他记录保留时，被淘汰的消息可以共享译文重新播放。";
        Message first = new Message(original);
        Response response = server.expect(original, translated, false);
        List<Message> retained = new ArrayList<>();
        ui(() -> AiTranslationSettings.setAnimatedTranslationEnabled(false));
        bindPendingIncoming(first);
        await("prime successful text and first consumed record", () -> incomingBody(original).equals(translated));
        Message evicted = first.reconstructed();
        ui(() -> {
            for (int index = 0; index < 100; index++) {
                Message next = new Message(original);
                retained.add(next);
                setIncomingText(next);
                LiveTranslation.bindIncoming(activity.comment, next, original);
                equal(translated, incomingBody(original), "cached disabled-animation row is immediately consumed");
            }
            AiTranslationSettings.setDisplayRecordLimit(100);
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
            AiTranslationSettings.setRevealDurationMillis(1200);
            Message recent = retained.get(retained.size() - 1).reconstructed();
            setIncomingText(recent);
            LiveTranslation.bindIncoming(activity.comment, recent, original);
            equal(translated, incomingBody(original), "lowering the limit retains the newest consumed record");
            setIncomingText(evicted);
            LiveTranslation.bindIncoming(activity.comment, evicted, original);
        });
        await("oldest evicted message can animate cached text again", () -> incomingPartial(original, translated));
        await("evicted message finishes its renewed local animation", () -> incomingBody(original).equals(translated));
        equal(1, response.requests.get(), "other retained messages still own this shared successful result");
        incomingEvictedHiddenViewRejoinsSharedAnimation();
    }

    private void incomingEvictedHiddenViewRejoinsSharedAnimation() throws Exception {
        String original = "An invisible native view may survive longer than its bounded animation record.";
        String translated = "隐藏的原生评论视图可能在展示记录被容量淘汰后再次出现，此时应重新加入登记表，并与同一消息的其他视图共享动画进度。";
        Message model = new Message(original), duplicate = model.reconstructed();
        Response response = server.expect(original, translated, false);
        AtomicReference<TextView> extra = new AtomicReference<>();
        List<Message> retained = new ArrayList<>();
        ui(() -> {
            AiTranslationSettings.setDisplayRecordLimit(100);
            AiTranslationSettings.setRevealDurationMillis(2400);
            AiTranslationSettings.setRevealByCharacter(true);
        });
        try {
            bindPendingIncoming(model);
            await("native view begins animating before it is hidden", () -> incomingPartial(original, translated));
            Message firstChurn = new Message(original);
            retained.add(firstChurn);
            ui(() -> {
                activity.comment.setVisibility(View.INVISIBLE);
                activity.comment.getViewTreeObserver().dispatchOnPreDraw();
                assertIncomingPresentation(original, null, 2);
                AiTranslationSettings.setAnimatedTranslationEnabled(false);
                TextView view = addIncomingView(firstChurn);
                extra.set(view);
                LiveTranslation.bindIncoming(view, firstChurn, original);
            });
            await("temporary native view obtains the cached success", () -> incomingBody(extra.get(), original).equals(translated));
            ui(() -> {
                for (int index = 0; index < 101; index++) {
                    Message next = new Message(original);
                    retained.add(next);
                    setIncomingText(extra.get(), next);
                    LiveTranslation.bindIncoming(extra.get(), next, original);
                    equal(translated, incomingBody(extra.get(), original), "churn keeps the successful content cache");
                }
                activity.content.removeView(extra.get());
                extra.set(null);
                AiTranslationSettings.setAnimatedTranslationEnabled(true);
                // Deliberately do not bind again: this is the old Incoming resuming through
                // its real visibility callback after its history record was evicted.
                activity.comment.setVisibility(View.VISIBLE);
                activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            });
            await("the evicted native view rejoins a fresh animation", () -> incomingPartial(original, translated));
            ui(() -> {
                TextView view = addIncomingView(duplicate);
                extra.set(view);
                LiveTranslation.bindIncoming(view, duplicate, original);
            });
            await("resumed and rebuilt views share the same intermediate animation", () -> incomingPartial(original, translated)
                    && incomingBody(extra.get(), original).equals(incomingBody(original)));
            await("both views complete the same accepted translation", () -> incomingBody(original).equals(translated)
                    && incomingBody(extra.get(), original).equals(translated));
            equal(1, response.requests.get(), "resuming an evicted record and binding a duplicate reuse one HTTP success");
        } finally {
            ui(() -> {
                if (extra.get() != null) activity.content.removeView(extra.get());
                activity.comment.setVisibility(View.VISIBLE);
            });
        }
    }

    private void incomingSharedMessageRetry(boolean identical) throws Exception {
        String original = identical ? "Shared retry may accept the unchanged native text."
                : "Retrying one failed view must update every visible view of that message.";
        String translated = identical ? original : "一处重试成功后，同一消息的所有可见视图都要同步显示译文。";
        Message model = new Message(original), duplicate = model.reconstructed();
        Response failed = server.expectError(original, 500, "{\"error\":{\"message\":\"shared-view mock failure\"}}", true);
        AtomicReference<TextView> second = new AtomicReference<>();
        CountDownLatch secondSubscribed = new CountDownLatch(1);
        ViewTreeObserver.OnPreDrawListener subscribed = () -> {
            TextView view = second.get();
            if (view != null && incomingBody(view, original).equals(progressLabel())) secondSubscribed.countDown();
            return true;
        };
        ui(() -> AiTranslationSettings.setAnimatedTranslationEnabled(false));
        try {
            bindPendingIncoming(model);
            check(failed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "shared initial failure is held before the second view binds");
            ui(() -> {
                TextView view = addIncomingView(duplicate);
                second.set(view);
                LiveTranslation.bindIncoming(view, duplicate, original);
                view.getViewTreeObserver().addOnPreDrawListener(subscribed);
            });
            check(secondSubscribed.await(WAIT_MS, TimeUnit.MILLISECONDS),
                    "second view is laid out, visible, and subscribed before the shared failure is released");
            ui(() -> {
                ViewTreeObserver observer = second.get().getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(subscribed);
            });
            failed.release.countDown();
            await("both shared views expose the same failure action", () -> incomingBody(original).equals(failureLabel())
                    && incomingBody(second.get(), original).equals(failureLabel()));
            ui(() -> { retrySpan(activity.comment); retrySpan(second.get()); });
            Response success = server.expectRetry(original, translated, true);
            ui(() -> retrySpan(activity.comment).onClick(activity.comment));
            check(success.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "one native retry click makes a fresh local request");
            success.release.countDown();
            if (identical) {
                await("identical retry clears every failure suffix", () -> incomingText(activity.comment.getText()).equals("Alice: " + original)
                        && incomingText(second.get().getText()).equals("Alice: " + original));
                ui(() -> {
                    activity.comment.getViewTreeObserver().dispatchOnPreDraw();
                    assertManualTranslationAvailable(original);
                    assertIcons((Spanned) second.get().getText(), TranslationIcon.Translate.class);
                    equal(2, second.get().getMaxLines(), "second native view restores its original line allowance");
                    equal(0, ((Spanned) second.get().getText()).getSpans(0, second.get().length(), ClickableSpan.class).length,
                            "the second view no longer exposes a stale failure action");
                });
            } else {
                await("nonanimated success replaces both failure states", () -> incomingBody(original).equals(translated)
                        && incomingBody(second.get(), original).equals(translated));
                ui(() -> {
                    assertIncomingPresentation(original, translated, 5);
                    equal(0, ((Spanned) second.get().getText()).getSpans(0, second.get().length(), ClickableSpan.class).length,
                            "successful shared view has no stale retry action");
                });
            }
            equal(1, failed.requests.get(), "the two initial views shared one failing HTTP request");
            equal(1, success.requests.get(), "one click updates both views with only one retry request");
            equal(original, model.content, "retry synchronization preserves the first native model");
            equal(original, duplicate.content, "retry synchronization preserves the second native model");
        } finally {
            failed.release.countDown();
            ui(() -> {
                if (second.get() == null) return;
                ViewTreeObserver observer = second.get().getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(subscribed);
                activity.content.removeView(second.get());
            });
        }
    }

    private void incomingBufferedStream() throws Exception {
        ui(() -> { selectStreamingTransport(true); AiTranslationSettings.setRevealAfterComplete(true); });
        String original = "Buffer all service events before showing the accepted complete translation.";
        String partial = "完整成功之前不要显示网络片段";
        String complete = partial + "，完整返回之后再播放译文动画。";
        Message model = new Message(original);
        Response stream = server.expectStream(original, partial, complete, true);
        bindPendingIncoming(model);
        check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "buffered stream sends translated fragments");
        SystemClock.sleep(240);
        ui(() -> {
            assertIncomingPresentation(original, progressLabel(), 5);
            check(!activity.comment.getText().toString().contains(partial), "buffered stream does not disclose unfinished fragments");
            equal(1L, stream.sent.getCount(), "no complete success event has arrived yet");
        });
        stream.finishStream.countDown();
        await("buffered stream animates only after acceptance", () -> incomingPreview(original, "完整成功")
                && incomingPartial(original, complete));
        ui(() -> {
            equal(0L, stream.sent.getCount(), "buffered playback begins after the provider completes");
            check(incomingPartial(original, complete), "buffered playback shows a nonempty accepted prefix before the complete text");
            assertIncomingPreviewHasNoStatusLabel(original);
        });
        incomingScreenshot("incoming-buffered-reveal.png");
        await("buffered stream finishes its local animation", () -> incomingBody(original).equals(complete));

        String failedSource = "Discard buffered fragments if the service never reports a complete result.";
        Response failed = server.expectStream(failedSource, "未被接受的内部片段", "未被接受的内部片段", false);
        Message failedModel = new Message(failedSource);
        bindPendingIncoming(failedModel);
        check(failed.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "buffered incomplete response sends its private fragments");
        failed.finishStream.countDown();
        await("buffered incomplete response has a normal failure state", () -> activity.comment.getText().toString().contains(
                LiveTranslation.label(activity, "翻译失败", "Translation failed")));
        ui(() -> {
            String shown = activity.comment.getText().toString();
            check(!shown.contains("未被接受的内部片段") && !shown.contains(incompleteLabel()), "hidden buffered fragments never become a visible incomplete preview");
            equal(failedSource, failedModel.content, "buffered failure preserves the native message");
        });
    }

    private void incomingRevealDurationAndStyle() throws Exception {
        ui(() -> { AiTranslationSettings.setRevealDurationMillis(1200); AiTranslationSettings.setRevealByCharacter(true); });
        String original = "Use a longer character reveal while keeping complete emoji and usernames.";
        String translated = "👩‍💻👍🏽e\u0301 @Whole.User_123，逐字显示也不能拆开完整字符或用户名，而且播放时长应遵循所选设置。";
        Message model = new Message(original);
        Response slow = server.expect(original, translated, true);
        AtomicReference<String> brokenBoundary = new AtomicReference<>();
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void afterTextChanged(Editable value) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                String shown = incomingText(text);
                String nativePrefix = "Alice: " + original + "\n";
                if (!shown.startsWith(nativePrefix)) return;
                String body = shown.substring(nativePrefix.length());
                if (body.isEmpty() || body.equals(progressLabel())) return;
                if (!translated.startsWith(body)) brokenBoundary.compareAndSet(null, body);
                if (!body.isEmpty() && Character.isHighSurrogate(body.charAt(body.length() - 1))) brokenBoundary.set(body);
                if (!body.isEmpty() && "👩‍💻".startsWith(body) && !body.startsWith("👩‍💻")) brokenBoundary.set(body);
                int mention = body.indexOf('@');
                if (mention >= 0 && !body.substring(mention).startsWith("@Whole.User_123")) brokenBoundary.set(body);
            }
        };
        ui(() -> activity.comment.addTextChangedListener(watcher));
        try {
            bindPendingIncoming(model);
            check(slow.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "slow reveal response is ready");
            long start = SystemClock.uptimeMillis();
            slow.release.countDown();
            await("long character reveal begins", () -> incomingPreview(original, "👩‍💻") && incomingPartial(original, translated));
            equal(0L, slow.sent.getCount(), "character playback starts after the full response is sent");
            SystemClock.sleep(600);
            ui(() -> {
                check(incomingPartial(original, translated), "1200ms playback still shows an actual incomplete accepted prefix");
                assertIncomingPreviewHasNoStatusLabel(original);
            });
            await("long character reveal completes", () -> incomingBody(original).equals(translated));
            check(SystemClock.uptimeMillis() - start >= 950, "slow playback follows the configured duration");
            check(brokenBoundary.get() == null, "intermediate text never splits a surrogate, joined emoji or username: " + brokenBoundary.get());
        } finally { ui(() -> activity.comment.removeTextChangedListener(watcher)); }

        ui(() -> { AiTranslationSettings.setRevealDurationMillis(100); AiTranslationSettings.setRevealByCharacter(false); });
        String fastSource = "Use the minimum duration for a short chunk animation.";
        String fastText = "最短播放时长也会完整显示译文。";
        Message fastModel = new Message(fastSource);
        Response fast = server.expect(fastSource, fastText, true);
        bindPendingIncoming(fastModel);
        check(fast.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "fast response is ready");
        long start = SystemClock.uptimeMillis();
        fast.release.countDown();
        await("minimum-duration chunks complete", () -> incomingBody(fastSource).equals(fastText));
        check(SystemClock.uptimeMillis() - start < 800, "100ms chunk playback completes within a bounded few UI batches");
        equal(fastSource, fastModel.content, "fast playback preserves its message model");
    }

    private void incomingOwnCommentPolicy() throws Exception {
        String original = "An identical body can belong to me or to another person.";
        String translated = "同样正文的其他人评论仍然应该翻译。";
        Message own = new Message(original), other = new Message(original);
        Response result = server.expect(original, translated, false);
        ui(() -> {
            setIncomingText(own);
            LiveTranslation.bindIncoming(activity.comment, own, original, true);
            assertManualTranslationAvailable(original);
        });
        dispatcherBarrier();
        equal(0, result.requests.get(), "own comments do not request translation by default");
        bindPendingIncoming(other);
        await("same body from another author still translates", () -> incomingBody(original).equals(translated));
        ui(() -> { AiTranslationSettings.setTranslateOwnCommentsEnabled(true); AiTranslationSettings.setTranslateOwnCommentsEnabled(false); });
        Message rebound = other.reconstructed();
        ui(() -> {
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original, false);
            equal(translated, incomingBody(original), "own-comment policy changes preserve other authors' accepted cache");
        });
        equal(1, result.requests.get(), "changing own-comment policy does not repeat others' successful work");

        String source = "Translate my posted comment only when I tap it.";
        String manualText = "手动翻译自己发出的这条评论。";
        Message local = new Message(source, 1, 0);
        Response manualResult = server.expect(source, manualText, false);
        ui(() -> {
            setIncomingText(local);
            LiveTranslation.bindIncoming(activity.comment, local, source, true);
            assertManualTranslationAvailable(source);
        });
        waitForIdleSync();
        ui(() -> dispatchCommentGesture(activity.comment.length() - 1, true, "tap my own comment's translate icon"));
        await("my manual translation is shown", () -> incomingBody(source).equals(manualText));
        ui(() -> {
            local.baseMessage.messageId = 910005;
            setIncomingText(local);
            LiveTranslation.bindIncoming(activity.comment, local, source, true);
            equal(manualText, incomingBody(source), "native refresh keeps my manual result after ID assignment");
            Message duplicate = new Message(source);
            setIncomingText(duplicate);
            LiveTranslation.bindIncoming(activity.comment, duplicate, source, true);
            assertManualTranslationAvailable(source);
            Message restored = local.reconstructed();
            setIncomingText(restored);
            LiveTranslation.bindIncoming(activity.comment, restored, source, true);
            equal(manualText, incomingBody(source), "only the selected message restores its manual translation");
            check(!AiTranslationSettings.translateOwnCommentsEnabled(), "my automatic translations stay disabled");
        });
        dispatcherBarrier();
        equal(1, manualResult.requests.get(), "manual result restoration does not repeat the request");

        String skippedSource = "A visible own comment can translate when its option is enabled.";
        Message skippedModel = new Message(skippedSource);
        String accepted = "开启选项后允许翻译自己的评论。";
        Response skipped = server.expect(skippedSource, accepted, false);
        ui(() -> {
            setIncomingText(skippedModel);
            LiveTranslation.bindIncoming(activity.comment, skippedModel, skippedSource, true);
        });
        dispatcherBarrier();
        ui(() -> assertManualTranslationAvailable(skippedSource));
        equal(0, skipped.requests.get(), "a skipped own binding cannot request while filtering is active");
        ui(() -> {
            AiTranslationSettings.setTranslateOwnCommentsEnabled(true);
            // The independent fixture has no TikTok binder hook; invoke its visible rebind explicitly.
            LiveTranslation.bindIncoming(activity.comment, skippedModel, skippedSource, true);
        });
        await("a visible own comment can translate after enabling its option", () -> incomingBody(skippedSource).equals(accepted));
        equal(1, skipped.requests.get(), "visible own rebind shares one request after opt-in");
        ui(() -> {
            AiTranslationSettings.setTranslateOwnCommentsEnabled(false);
            setIncomingText(skippedModel);
            LiveTranslation.bindIncoming(activity.comment, skippedModel, skippedSource, true);
            assertManualTranslationAvailable(skippedSource);
        });
    }

    private void incomingOwnCommentOptIn() throws Exception {
        ui(() -> AiTranslationSettings.setTranslateOwnCommentsEnabled(true));
        String original = "Translate my received comment when I explicitly enable this option.";
        String translated = "主动开启后可以翻译自己的评论。";
        Message own = new Message(original);
        Response result = server.expect(original, translated, false);
        ui(() -> { setIncomingText(own); LiveTranslation.bindIncoming(activity.comment, own, original, true); });
        await("own comments translate after explicit opt-in", () -> incomingBody(original).equals(translated));
        equal(1, result.requests.get(), "opted-in own comment requests only once");

        ui(() -> selectStreamingTransport(true));
        String otherSource = "Keep another author's accepted translation while filtering my pending stream.";
        String otherText = "其他人的成功译文不受自己的评论开关影响。";
        Message other = new Message(otherSource);
        Response otherResult = server.expect(otherSource, otherText, false);
        bindPendingIncoming(other);
        await("another author's translation is cached", () -> incomingBody(otherSource).equals(otherText));
        String pendingSource = "Late events from my own disabled stream must stay invisible.";
        String pendingPart = "自己的等待中片段";
        Message pendingOwn = new Message(pendingSource);
        Response stream = server.expectStream(pendingSource, pendingPart, pendingPart + "不能迟到覆盖。", true);
        ui(() -> { setIncomingText(pendingOwn); LiveTranslation.bindIncoming(activity.comment, pendingOwn, pendingSource, true); });
        check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "opted-in own stream sends a preview");
        await("opted-in own stream preview is shown", () -> incomingPreview(pendingSource, "自己的等待"));
        ui(() -> {
            AiTranslationSettings.setTranslateOwnCommentsEnabled(false);
            assertIncomingPresentation(pendingSource, null, 2);
        });
        stream.finishStream.countDown();
        check(stream.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "disabled own stream still receives its late ending");
        dispatcherBarrier();
        SystemClock.sleep(160);
        ui(() -> {
            assertIncomingPresentation(pendingSource, null, 2);
            setIncomingText(other);
            LiveTranslation.bindIncoming(activity.comment, other, otherSource, false);
            equal(otherText, incomingBody(otherSource),
                    "disabling a pending own stream retains another author's immediate cached result");
        });
        equal(1, otherResult.requests.get(), "own-stream cancellation never repeats other authors' requests");
        equal(pendingSource, pendingOwn.content, "canceling an own stream preserves its native message object");
        String draft = "手动输入仍然可以翻译。", draftTranslation = "Manual drafts can still be translated.";
        server.expect(draft, draftTranslation, false);
        prepareComposer(draft);
        click(translateLabel());
        await("own-comment filtering does not disable manual composer translation", () -> activity.composer.getText().toString().equals(draftTranslation));
        equal(original, own.content, "own-comment translation does not edit its message model");
    }

    private void incomingStreamPreview() throws Exception {
        ui(() -> selectStreamingTransport(true));
        String original = "Show each translated part before the provider finishes this response.";
        String partial = "流式服务已经返回了一部分内容，这些片段应合并刷新，保留原文与昵称样式。"
                + "即使片段很长超过了当前行数，用户也必须能够看到未完成状态，不能把预览误认为最终完整译文。";
        String translated = partial + "完整结束后移除翻译中标记。";
        Message model = new Message(original);
        Response stream = server.expectStream(original, partial, translated, true);
        AtomicInteger changes = new AtomicInteger();
        TextWatcher watcher = countChanges(changes, original, partial);
        ui(() -> activity.comment.addTextChangedListener(watcher));
        try {
            bindPendingIncoming(model);
            check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the mock sends a burst of stream fragments");
            await("stream preview is visible before a completion event", () -> incomingPreview(original, "流式服务"));
            ui(() -> {
                check(stream.sent.getCount() == 1, "the provider has not completed generation yet");
                equal(original, model.content, "streaming leaves the native message unchanged");
                assertIncomingPreviewHasNoStatusLabel(original);
                assertIncomingNativeSpans(original);
            });
            await("actual translated text begins on the line immediately after native content", () -> {
                String text = activity.comment.getText().toString();
                int start = ("Alice: " + original + "\n").length();
                android.text.Layout layout = activity.comment.getLayout();
                return layout != null && incomingPreview(original, "流式服务") && start < text.length()
                        && layout.getLineForOffset(start) == layout.getLineForOffset(start - 1) + 1
                        && layout.getLineForOffset(start) < activity.comment.getMaxLines();
            });
            check(changes.get() > 0 && changes.get() < partial.codePointCount(0, partial.length()),
                    "the burst is merged into fewer view updates than provider fragments");
            incomingScreenshot("incoming-stream-preview.png");
            stream.finishStream.countDown();
            await("stream completes to the full translation", () -> incomingBody(original).equals(translated));
            equal(1, stream.requests.get(), "preview and completion share one HTTP request");
            equal(original, model.content, "stream completion leaves the native message unchanged");
        } finally {
            stream.finishStream.countDown();
            ui(() -> activity.comment.removeTextChangedListener(watcher));
        }
    }

    private void incomingConcurrentStreamBursts() throws Exception {
        final int count = 10;
        String partial = "批量片段需要在统一帧内合并刷新，不能为每个网络事件单独重排评论行。"
                + "多条评论同时接收流式内容时仍保留原生最小高度和清楚的翻译中标记。";
        List<TextView> comments = new ArrayList<>();
        List<Message> models = new ArrayList<>();
        List<Response> streams = new ArrayList<>();
        List<Long> redraws = new ArrayList<>();
        int[] minimums = new int[count], heights = new int[count], tops = new int[count];
        AtomicInteger changes = new AtomicInteger();
        LinearLayout group = uiValue(() -> {
            selectStreamingTransport(true);
            AiTranslationSettings.setConcurrency(count);
            LinearLayout rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            params.topMargin = dp(48);
            activity.content.addView(rows, params);
            for (int index = 0; index < count; index++) {
                Message model = new Message("Concurrent stream number " + index + ".");
                models.add(model);
                streams.add(server.expectStream(model.content, partial, partial + "完成。", true));
                TextView row = new TextView(activity);
                row.setTextSize(10);
                row.setMaxLines(2);
                row.setMinHeight(dp(16));
                row.setText("Alice: " + model.content);
                row.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence text, int start, int length, int after) { }
                    @Override public void afterTextChanged(Editable value) { }
                    @Override public void onTextChanged(CharSequence text, int start, int before, int length) {
                        String nativePrefix = "Alice: " + model.content + "\n";
                        String shown = incomingText(text);
                        String body = shown.startsWith(nativePrefix) ? shown.substring(nativePrefix.length()) : "";
                        if (!body.isEmpty() && partial.startsWith(body)) {
                            changes.incrementAndGet();
                            redraws.add(SystemClock.uptimeMillis());
                        }
                    }
                });
                comments.add(row);
                rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            return rows;
        });
        try {
            await("all concurrent stream rows are attached and visible", () -> comments.stream().allMatch(row -> row.getGlobalVisibleRect(new Rect())));
            ui(() -> {
                for (int index = 0; index < count; index++) {
                    LiveTranslation.bindIncoming(comments.get(index), models.get(index), models.get(index).content);
                    minimums[index] = comments.get(index).getMinHeight();
                }
            });
            for (Response stream : streams) check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "all ten streams send their bursts before completion");
            await("all concurrent streams display the complete held prefix", () -> {
                for (int index = 0; index < count; index++) {
                    if (!comments.get(index).getText().toString().equals("Alice: " + models.get(index).content + "\n" + partial)) return false;
                }
                return true;
            });
            // Text delivery precedes measure/layout. Compare only after the held
            // prefix is fully drawn, rather than while it still adds real lines.
            waitForIdleSync();
            ui(() -> {
                for (int index = 0; index < count; index++) {
                    equal(minimums[index], comments.get(index).getMinHeight(), "burst updates preserve the native minimum height");
                    heights[index] = comments.get(index).getHeight();
                    tops[index] = comments.get(index).getTop();
                }
                for (int start = 0, end = 0; end < redraws.size(); end++) {
                    while (redraws.get(end) - redraws.get(start) >= 55) start++;
                    check(end - start + 1 <= 8, "a sub-frame interval redraws at most eight comments");
                }
            });
            SystemClock.sleep(240);
            ui(() -> {
                check(changes.get() >= count && changes.get() < count * partial.codePointCount(0, partial.length()) / 4, "concurrent token bursts are coalesced into far fewer layout updates");
                for (int index = 0; index < count; index++) {
                    equal(heights[index], comments.get(index).getHeight(), "holding a stream preview does not change row height");
                    equal(tops[index], comments.get(index).getTop(), "holding a stream preview does not move following rows");
                    equal(1L, streams.get(index).sent.getCount(), "all previews appear before the provider finishes");
                    streams.get(index).finishStream.countDown();
                }
            });
            await("all concurrent streams finish independently", () -> {
                for (int index = 0; index < count; index++) {
                    if (!incomingBody(comments.get(index), models.get(index).content).equals(partial + "完成。")) return false;
                }
                return true;
            });
        } finally {
            for (Response stream : streams) stream.finishStream.countDown();
            ui(() -> { LiveTranslation.finishRoom(true); activity.content.removeView(group); AiTranslationSettings.setConcurrency(1); });
        }
    }

    private void incomingIncompleteStream() throws Exception {
        ui(() -> selectStreamingTransport(true));
        String original = "Do not cache the visible fragments of an unfinished provider response.";
        String partial = "这是一段尚未完整结束的译文";
        Response stream = server.expectStream(original, partial, partial, false);
        Message model = new Message(original);
        bindPendingIncoming(model);
        check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "unfinished stream sends some translated text");
        await("unfinished stream first has a live preview", () -> incomingPreview(original, "这是一段"));
        stream.finishStream.countDown();
        await("unfinished stream is explicitly marked", () -> activity.comment.getText().toString().contains(incompleteLabel()));
        ui(() -> {
            assertCopyIcon(false);
            String text = activity.comment.getText().toString();
            check(text.startsWith("Alice: " + original + "\n") && text.contains("这是一段"),
                    "the original and clearly marked partial text remain visible");
            check(!text.contains(progressLabel()), "failure does not keep an active progress indicator");
            equal(original, model.content, "an unfinished preview preserves its native message");
        });
        incomingScreenshot("incoming-stream-incomplete.png");
        String accepted = "新的独立评论绑定需要重新取得完整结果，不能命中上次的片段。";
        Response fresh = server.replaceCompleted(original, accepted);
        Message newBinding = model.reconstructed();
        bindPendingIncoming(newBinding);
        check(fresh.received.await(WAIT_MS, TimeUnit.MILLISECONDS),
                "a new row cannot use an incomplete stream as a cached success");
        await("new row receives a complete result", () -> incomingBody(original).equals(accepted));
        equal(1, fresh.requests.get(), "the new binding makes exactly one independent request without clicking any failure action");
        equal(original, newBinding.content, "the new binding stays unchanged after a complete result");
    }

    private void incomingRevealSetting() throws Exception {
        String original = "Finish a local reveal immediately when its display switch is disabled.";
        String translated = "关闭逐段显示时，已完整取得的译文应立即全部显示，不再发起请求。";
        Response result = server.expect(original, translated, false);
        Message model = new Message(original);
        bindPendingIncoming(model);
        await("nonstream result starts revealing", () -> incomingPreview(original, "关闭逐段") && incomingPartial(original, translated));
        ui(() -> {
            equal(0L, result.sent.getCount(), "the display switch is changed after a full response is accepted");
            check(incomingPartial(original, translated), "the display switch interrupts a real in-progress animation");
            assertIncomingPreviewHasNoStatusLabel(original);
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            equal(translated, incomingBody(original),
                    "turning off reveal immediately displays an accepted complete result");
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
            equal(translated, incomingBody(original),
                    "reenabling reveal keeps already completed text visible");
        });
        equal(1, result.requests.get(), "a display switch does not restart a successful request");
        equal(original, model.content, "display changes preserve the first native binding");

        ui(() -> selectStreamingTransport(true));
        String streamingSource = "Hiding a pending stream preview must not restart its network request.";
        String partial = "正在接收的译文预览";
        String complete = partial + "会在完整成功后显示。";
        Response stream = server.expectStream(streamingSource, partial, complete, true);
        Message streamingModel = new Message(streamingSource);
        bindPendingIncoming(streamingModel);
        check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "pending stream sends its preview");
        await("pending stream preview is visible", () -> incomingPreview(streamingSource, "正在接收"));
        ui(() -> {
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            equal("Alice: " + streamingSource + "\n" + progressLabel(), activity.comment.getText().toString(),
                    "turning off reveal hides unfinished text until the request succeeds");
            AiTranslationSettings.setAnimatedTranslationEnabled(true);
        });
        await("reenabling reveal can show the current stream preview", () -> incomingPreview(streamingSource, "正在接收"));
        equal(1, stream.requests.get(), "toggling a pending preview does not restart its HTTP request");
        stream.finishStream.countDown();
        await("the original pending request finishes", () -> incomingBody(streamingSource).equals(complete));
        equal(streamingSource, streamingModel.content, "display changes preserve the streaming native binding");
    }

    private void incomingHiddenStream() throws Exception {
        ui(() -> selectStreamingTransport(true));
        String original = "Do not update a hidden row when later stream events arrive.";
        String partial = "隐藏前已经可见的片段";
        Response stream = server.expectStream(original, partial, partial + "不应写入隐藏行。", true);
        Message model = new Message(original);
        bindPendingIncoming(model);
        check(stream.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "stream prefix arrives before hiding");
        await("stream prefix appears before hiding", () -> incomingPreview(original, "隐藏前"));
        ui(() -> {
            activity.comment.setVisibility(View.INVISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, null, 2);
        });
        stream.finishStream.countDown();
        check(stream.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "the provider sends the now-stale final events");
        dispatcherBarrier();
        SystemClock.sleep(240);
        ui(() -> {
            assertIncomingPresentation(original, null, 2);
            equal(original, model.content, "hiding never mutates the message model");
        });
        String accepted = partial + "不应写入隐藏行。";
        Message rebound = model.reconstructed();
        ui(() -> {
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealByCharacter(true);
            // Hiding cancelled the last subscriber, so even a successful late HTTP completion
            // cannot enter history. Returning must request again and can still animate success.
            // Rebind atomically with visibility so an old row cannot resume between UI turns.
            activity.comment.setVisibility(View.VISIBLE);
            setIncomingText(rebound);
            LiveTranslation.bindIncoming(activity.comment, rebound, original);
        });
        await("the previously hidden unfinished message still gets its first accepted animation", () -> incomingPartial(original, accepted));
        await("returned unfinished message completes normally", () -> incomingBody(original).equals(accepted));
        equal(2, stream.requests.get(), "returning requests again because the cancelled hidden completion was not retained");
    }

    private void incomingRecycledReveal() throws Exception {
        String original = "A local reveal must stop as soon as the native row is reused.";
        String translated = "这段已经完整取得但仍在动画中的长译文，不能覆盖随后复用在同一视图中的新评论。";
        Response result = server.expect(original, translated, false);
        Message model = new Message(original);
        bindPendingIncoming(model);
        await("a local animation begins before recycling", () -> incomingPreview(original, "这段已经") && incomingPartial(original, translated));
        String replacement = "Bob: A newer native comment owns this row now.";
        ui(() -> {
            equal(0L, result.sent.getCount(), "recycling interrupts a fully accepted local animation");
            check(incomingPartial(original, translated), "the native row is recycled before the animation finishes");
            assertIncomingPreviewHasNoStatusLabel(original);
            activity.comment.setText(replacement);
            activity.comment.setMaxLines(11);
            activity.comment.setMinHeight(dp(44));
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
        });
        SystemClock.sleep(1100);
        ui(() -> {
            equal(replacement, activity.comment.getText().toString(), "stale animation frames cannot overwrite a recycled row");
            equal(11, activity.comment.getMaxLines(), "cleanup retains the new native row's maxLines");
            equal(dp(44), activity.comment.getMinHeight(), "cleanup retains the new native row's minimum height");
            equal(original, model.content, "recycling leaves the old message object unchanged");
        });
    }

    private boolean incomingPreview(String original, String prefix) {
        String body = incomingBody(original);
        return !prefix.isEmpty() && body.startsWith(prefix);
    }

    private boolean incomingPartial(String original, String translated) {
        String body = incomingBody(original);
        return !body.isEmpty() && body.length() < translated.length() && translated.startsWith(body);
    }

    String incomingBody(String original) {
        return incomingBody(activity.comment, original);
    }

    private void assertIncomingPreviewHasNoStatusLabel(String original) {
        assertCopyIcon(false);
        String body = incomingBody(original);
        check(!body.isEmpty(), "translated preview has actual content");
        check(!body.contains(progressLabel()) && !body.contains("显示中…") && !body.contains("Revealing…"),
                "translation content has no pending or animation status label");
    }

    private void assertIncomingNativeSpans(String original) {
        Spanned text = (Spanned) activity.comment.getText();
        StyleSpan[] styles = text.getSpans(0, 5, StyleSpan.class);
        equal(1, styles.length, "the native nickname span remains during intermediate presentation");
        equal(0, text.getSpanStart(styles[0]), "nickname span keeps its start");
        equal(5, text.getSpanEnd(styles[0]), "nickname span keeps its end");
        check(text.toString().startsWith("Alice: " + original + "\n"), "the native original is never replaced by a preview");
    }

    private static TextWatcher countChanges(AtomicInteger count, String original, String translated) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int length, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int countChanged) {
                String nativePrefix = "Alice: " + original + "\n";
                String shown = incomingText(text);
                String body = shown.startsWith(nativePrefix) ? shown.substring(nativePrefix.length()) : "";
                if (!body.isEmpty() && translated.startsWith(body)) count.incrementAndGet();
            }
            @Override public void afterTextChanged(Editable value) { }
        };
    }

    /** Called on the UI thread; only dummy loopback profiles are ever copied here. */
    void selectStreamingTransport(boolean streaming) {
        if (profile.streamingEnabled == streaming) return;
        profile = new AiTranslationSettings.Profile(profile.id, profile.name, profile.protocol, profile.baseUrl,
                profile.model, profile.apiKey, profile.thinking, profile.userAgent, profile.thinkingEnabled,
                profile.customThinking, profile.thinkingFormat, profile.thinkingEnabledJson, profile.thinkingDisabledJson, streaming);
        AiTranslationSettings.save(profile);
        AiTranslationSettings.select(profile.id);
    }

    private void incomingTranslationColorUpdates() throws Exception {
        String original = "Keep the original colors and this translation.";
        String translated = "保留原文颜色和这条译文。";
        Message model = new Message(original);
        Response delayed = server.expect(original, translated, true);
        String previousColor = uiValue(AiTranslationSettings::translationColor);
        try {
            ui(() -> {
                AiTranslationSettings.setTranslationColor("#34C759");
                SpannableString rendered = new SpannableString("Alice: " + original);
                rendered.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                rendered.setSpan(new ForegroundColorSpan(0xff663399), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                activity.comment.setText(rendered);
                LiveTranslation.bindIncoming(activity.comment, model, original);
                assertIncomingPresentation(original, progressLabel(), 5);
                assertIncomingSuffixColor(original, 0xffd0d0d0);
            });
            check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "color test request reaches the mock");
            delayed.release.countDown();
            await("colored translation is displayed", () -> incomingBody(original).equals(translated));
            ui(() -> {
                assertIncomingPresentation(original, translated, 5);
                assertIncomingSuffixColor(original, 0xff34c759);
                AiTranslationSettings.setTranslationColor("#FE2C55");
                assertIncomingSuffixColor(original, 0xfffe2c55);
                AiTranslationSettings.setTranslationColor("");
                assertIncomingSuffixColor(original, TranslationAppearance.DEFAULT_COLOR);
                LiveTranslation.bindIncoming(activity.comment, model, original);
                assertIncomingPresentation(original, translated, 5);
                equal(original, model.content, "changing color never edits the comment model");
                equal(1, delayed.requests.get(), "changing color never re-requests a successful translation");
            });
            waitForIdleSync();
            equal(1, delayed.requests.get(), "color refresh does not queue a later duplicate request");
        } finally {
            ui(() -> AiTranslationSettings.setTranslationColor(previousColor));
        }
    }

    private void assertIncomingSuffixColor(String original, int color) {
        Spanned text = (Spanned) activity.comment.getText();
        int start = ("Alice: " + original).length() + 1;
        ForegroundColorSpan[] translated = text.getSpans(start, text.length(), ForegroundColorSpan.class);
        equal(1, translated.length, "only one color is applied to the appended translation or status");
        equal(color, translated[0].getForegroundColor(), "appended text has the selected color");
        equal(start, text.getSpanStart(translated[0]), "custom color begins after native content");
        equal(incomingText(text).length(), text.getSpanEnd(translated[0]), "custom color ends with the appended text");
        ForegroundColorSpan[] nativeColors = text.getSpans(0, 5, ForegroundColorSpan.class);
        equal(1, nativeColors.length, "native nickname color remains present");
        equal(0xff663399, nativeColors[0].getForegroundColor(), "native nickname color is unchanged");
        equal(0, text.getSpanStart(nativeColors[0]), "native nickname color keeps its start");
        equal(5, text.getSpanEnd(nativeColors[0]), "native nickname color keeps its end");
        equal(0, text.getSpans(7, start - 1, ForegroundColorSpan.class).length,
                "native comment body is not recolored");
    }

    private void incomingFailureKeepsOriginal() throws Exception {
        String original = "Please keep this comment when translation fails.";
        Message model = new Message(original);
        Response delayed = server.expectError(original, 500,
                new JSONObject().put("error", new JSONObject().put("message", "internal-only mock failure")).toString(), true);
        bindPendingIncoming(model);
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "failing incoming request reaches the mock");
        ui(() -> {
            LiveTranslation.bindIncoming(activity.comment, model, original);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, progressLabel(), 5);
        });
        delayed.release.countDown();
        await("generic failure replaces progress", () -> activity.comment.getText().toString()
                .equals("Alice: " + original + "\n" + failureLabel()));
        ui(() -> {
            assertIncomingPresentation(original, failureLabel(), 5);
            retrySpan(activity.comment);
            equal(1, delayed.requests.get(), "failed incoming work is not retried automatically");
            equal(original, model.content, "failure never edits the native model");
            LiveTranslation.finishRoom(true);
            assertIncomingPresentation(original, null, 2);
        });
    }

    private void incomingFailureRetrySucceeds() throws Exception {
        String original = "Retry this failed native comment only when asked.";
        String translated = "重试后的评论。";
        Message model = new Message(original);
        NativeMovementMethod nativeMovement = new NativeMovementMethod();
        ui(() -> activity.comment.setMovementMethod(nativeMovement));
        server.expectError(original, 500, "{\"error\":{\"message\":\"retry mock failure\"}}");
        bindPendingIncoming(model);
        await("failed comment offers retry", () -> activity.comment.getText().toString().equals("Alice: " + original + "\n" + failureLabel()));
        waitForIdleSync();
        Response retry = server.expectRetry(original, translated, true);
        ui(() -> {
            ClickableSpan retryAction = retrySpan(activity.comment);
            MovementMethod wrapper = activity.comment.getMovementMethod();
            check(wrapper != null && wrapper != nativeMovement, "retry temporarily wraps native text movement");
            float x = activity.comment.getTotalPaddingLeft() + activity.comment.getLayout().getPrimaryHorizontal(0) + 1;
            float y = activity.comment.getTotalPaddingTop() + activity.comment.getLayout().getLineTop(0) + 1;
            long now = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 1, MotionEvent.ACTION_UP, x, y, 0);
            try {
                check(wrapper.onTouchEvent(activity.comment, (Spannable) activity.comment.getText(), down), "ordinary comment touch delegates to native movement");
                check(wrapper.onTouchEvent(activity.comment, (Spannable) activity.comment.getText(), up), "ordinary comment click delegates to native movement");
            } finally { down.recycle(); up.recycle(); }
            equal(2, nativeMovement.touches.get(), "retry does not consume touches on the original comment");
            equal(1L, retry.received.getCount(), "touching native comment text does not retry");
            Spannable failedText = (Spannable) activity.comment.getText();
            int retryStart = failedText.getSpanStart(retryAction);
            int retryLine = activity.comment.getLayout().getLineForOffset(retryStart);
            float retryX = activity.comment.getTotalPaddingLeft() - activity.comment.getScrollX()
                    + (activity.comment.getLayout().getPrimaryHorizontal(retryStart)
                    + activity.comment.getLayout().getPrimaryHorizontal(retryStart + 1)) / 2;
            float retryY = activity.comment.getTotalPaddingTop() - activity.comment.getScrollY()
                    + (activity.comment.getLayout().getLineTop(retryLine)
                    + activity.comment.getLayout().getLineBottom(retryLine)) / 2f;
            MotionEvent retryDown = MotionEvent.obtain(now + 2, now + 2, MotionEvent.ACTION_DOWN, retryX, retryY, 0);
            MotionEvent retryUp = MotionEvent.obtain(now + 2, now + 3, MotionEvent.ACTION_UP, retryX, retryY, 0);
            try {
                check(wrapper.onTouchEvent(activity.comment, failedText, retryDown), "retry label handles touch down");
                check(wrapper.onTouchEvent(activity.comment, failedText, retryUp), "retry label handles touch up");
            } finally { retryDown.recycle(); retryUp.recycle(); }
            equal(2, nativeMovement.touches.get(), "only the retry label consumes its own touch gesture");
            assertIncomingPresentation(original, progressLabel(), 5);
            retryAction.onClick(activity.comment);
            retryAction.onClick(activity.comment);
        });
        check(retry.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "explicit retry reaches the mock");
        retry.release.countDown();
        await("retry succeeds", () -> incomingBody(original).equals(translated));
        dispatcherBarrier();
        waitForIdleSync();
        ui(() -> {
            assertIncomingPresentation(original, translated, 5);
            equal(1, retry.requests.get(), "repeated stale retry clicks produce one request");
            dispatchCommentGesture(0, true, "successful retry still delegates native touches");
            equal(4, nativeMovement.touches.get(), "native movement receives the next full gesture after retry");
            equal(0, ((Spanned) activity.comment.getText()).getSpans(0, activity.comment.length(), ClickableSpan.class).length, "successful translation has no stale retry action");
            LiveTranslation.finishRoom(true);
            assertIncomingPresentation(original, null, 2);
            check(activity.comment.getMovementMethod() == nativeMovement, "cleanup retains native movement");
            equal(original, model.content, "retry preserves the native message model");
        });
    }

    private void incomingRetryViewDispatchPreservesNativeFlags() throws Exception {
        String original = "Parent handles ordinary comment taps; only Retry is interactive.";
        String translated = "通过真实文本控件触摸完成重试。";
        Message model = new Message(original);
        ui(this::makeCommentPassive);
        server.expectError(original, 500, "{\"error\":{\"message\":\"view dispatch retry mock\"}}");
        bindPendingIncoming(model);
        await("noninteractive native comment offers retry", () -> activity.comment.getText().toString()
                .equals("Alice: " + original + "\n" + failureLabel()));
        waitForIdleSync();
        Response retry = server.expectRetry(original, translated, true);
        ui(() -> {
            assertPassiveNativeCommentFlags();
            ClickableSpan retryAction = retrySpan(activity.comment);
            dispatchCommentGesture(0, false, "original comment touch remains available to its parent");
            equal(1L, retry.received.getCount(), "native comment view dispatch does not trigger retry");
            assertIncomingPresentation(original, failureLabel(), 5);
            int retryStart = ((Spanned) activity.comment.getText()).getSpanStart(retryAction);
            dispatchCommentGesture(retryStart, true, "retry label handles a real TextView touch gesture");
            assertIncomingPresentation(original, progressLabel(), 5);
            assertPassiveNativeCommentFlags();
        });
        check(retry.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "TextView dispatch starts the requested retry");
        retry.release.countDown();
        await("TextView-dispatched retry succeeds", () -> incomingBody(original).equals(translated));
        waitForIdleSync();
        ui(() -> {
            assertIncomingPresentation(original, translated, 5);
            assertPassiveNativeCommentFlags();
            dispatchCommentGesture(0, false, "native touches stay available to the parent after retry");
            equal(1, retry.requests.get(), "TextView retry gesture starts one request");
            LiveTranslation.finishRoom(true);
            assertIncomingPresentation(original, null, 2);
            assertPassiveNativeCommentFlags();
            check(activity.comment.getMovementMethod() == null, "cleanup restores the passive native movement method");
            equal(original, model.content, "view-dispatched retry leaves the native message intact");
        });
    }

    void makeCommentPassive() {
        activity.comment.setMovementMethod(null);
        activity.comment.setClickable(false);
        activity.comment.setLongClickable(false);
        activity.comment.setFocusableInTouchMode(false);
        activity.comment.setFocusable(false);
        assertPassiveNativeCommentFlags();
    }

    void assertPassiveNativeCommentFlags() {
        check(!activity.comment.isClickable(), "native comment remains non-clickable");
        check(!activity.comment.isLongClickable(), "native comment remains non-long-clickable");
        check(!activity.comment.isFocusable(), "native comment remains non-focusable");
        check(!activity.comment.isFocusableInTouchMode(), "native touch focus remains disabled");
    }

    PointF commentPosition(int character) {
        return commentPosition(activity.comment, character);
    }

    PointF commentPosition(TextView text, int character) {
        check(text.getLayout() != null, "native comment has a laid-out touch target");
        int line = text.getLayout().getLineForOffset(character);
        float x = text.getTotalPaddingLeft() - text.getScrollX()
                + (text.getLayout().getPrimaryHorizontal(character)
                + text.getLayout().getPrimaryHorizontal(character + 1)) / 2;
        float y = text.getTotalPaddingTop() - text.getScrollY()
                + (text.getLayout().getLineTop(line) + text.getLayout().getLineBottom(line)) / 2f;
        return new PointF(x, y);
    }

    void dispatchCommentGesture(int character, boolean expectedHandled, String message) {
        dispatchCommentGesture(activity.comment, character, expectedHandled, message);
    }

    void dispatchCommentGesture(TextView text, int character, boolean expectedHandled, String message) {
        PointF point = commentPosition(text, character);
        long now = SystemClock.uptimeMillis();
        equal(expectedHandled, commentEvent(text, now, 0, MotionEvent.ACTION_DOWN, point), message + " (down)");
        equal(expectedHandled, commentEvent(text, now, 1, MotionEvent.ACTION_UP, point), message + " (up)");
    }

    boolean commentEvent(long downTime, long elapsed, int action, PointF point) {
        return commentEvent(activity.comment, downTime, elapsed, action, point);
    }

    boolean commentEvent(TextView text, long downTime, long elapsed, int action, PointF point) {
        MotionEvent event = MotionEvent.obtain(downTime, downTime + elapsed, action, point.x, point.y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        return dispatchCommentEvent(text, event);
    }

    private boolean dispatchCommentEvent(MotionEvent event) {
        return dispatchCommentEvent(activity.comment, event);
    }

    private boolean dispatchCommentEvent(TextView text, MotionEvent event) {
        try {
            return text.dispatchTouchEvent(event);
        } finally { event.recycle(); }
    }

    void batchedCommentMove(long downTime, PointF first, PointF last) {
        MotionEvent move = MotionEvent.obtain(downTime, downTime + 1, MotionEvent.ACTION_MOVE, first.x, first.y, 0);
        move.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        move.addBatch(downTime + 2, last.x, last.y, 1, 1, 0);
        dispatchCommentEvent(move);
    }

    void secondFingerTap(long downTime, PointF point) {
        MotionEvent.PointerProperties[] fingers = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] positions = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            fingers[i] = new MotionEvent.PointerProperties();
            fingers[i].id = i;
            fingers[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            positions[i] = new MotionEvent.PointerCoords();
            positions[i].x = point.x + i * dp(24);
            positions[i].y = point.y;
        }
        long time = downTime;
        for (int action : new int[]{MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP}) {
            int secondFinger = action | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            dispatchCommentEvent(MotionEvent.obtain(downTime, ++time, secondFinger, 2, fingers, positions,
                    0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0));
        }
    }

    private void incomingRetryCancellation(boolean recycled) throws Exception {
        String original = "Retry before the native row is " + (recycled ? "recycled." : "hidden.");
        String replacement = "A replacement native comment owns this view.";
        Message model = new Message(original);
        NativeMovementMethod nativeMovement = new NativeMovementMethod();
        ui(() -> activity.comment.setMovementMethod(nativeMovement));
        server.expectError(original, 500, "{\"error\":{\"message\":\"cancel retry mock\"}}");
        bindPendingIncoming(model);
        await("cancellable failed comment offers retry", () -> activity.comment.getText().toString().equals("Alice: " + original + "\n" + failureLabel()));
        Response retry = server.expectRetry(original, "This late retry translation must not appear.", true);
        ui(() -> retrySpan(activity.comment).onClick(activity.comment));
        check(retry.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "cancellable retry reaches the mock");
        ui(() -> {
            if (recycled) activity.comment.setText(replacement);
            else activity.comment.setVisibility(View.INVISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            if (recycled) equal(replacement, activity.comment.getText().toString(), "recycling keeps the replacement native comment");
            else assertIncomingPresentation(original, null, 2);
            equal(2, activity.comment.getMaxLines(), "cancelling retry restores native line allowance");
            check(activity.comment.getMovementMethod() == nativeMovement, "cancelling retry restores native movement");
        });
        retry.release.countDown();
        check(retry.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "cancelled retry response was sent");
        dispatcherBarrier();
        ui(() -> {
            equal(recycled ? replacement : "Alice: " + original, activity.comment.getText().toString(), "late retry never overwrites hidden or recycled native content");
            equal(1, retry.requests.get(), "cancelled retry is not repeated");
            check(activity.comment.getMovementMethod() == nativeMovement, "late retry cannot replace native movement");
            equal(original, model.content, "retry cancellation preserves the native model");
        });
    }

    private void incomingHiddenFailureCanRequestAgain() throws Exception {
        String original = "The failed row can return after being hidden.";
        String translated = "重新可见的评论已翻译。";
        Message model = new Message(original);
        NativeMovementMethod nativeMovement = new NativeMovementMethod();
        ui(() -> activity.comment.setMovementMethod(nativeMovement));
        server.expectError(original, 500, "{\"error\":{\"message\":\"hide failed mock\"}}");
        bindPendingIncoming(model);
        await("failed row offers retry before hiding", () -> activity.comment.getText().toString().equals("Alice: " + original + "\n" + failureLabel()));
        AtomicReference<ClickableSpan> stale = new AtomicReference<>();
        ui(() -> {
            stale.set(retrySpan(activity.comment));
            activity.comment.setVisibility(View.INVISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, null, 2);
            check(activity.comment.getMovementMethod() == nativeMovement, "hiding failed row removes the retry movement wrapper");
            stale.get().onClick(activity.comment);
            assertIncomingPresentation(original, null, 2);
        });
        Response retry = server.expectRetry(original, translated, true);
        ui(() -> {
            activity.comment.setVisibility(View.VISIBLE);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertIncomingPresentation(original, progressLabel(), 5);
        });
        check(retry.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "reappearing row starts one fresh request");
        retry.release.countDown();
        await("reappearing failed row translates", () -> incomingBody(original).equals(translated));
        ui(() -> {
            equal(1, retry.requests.get(), "reappearing row retries once");
            equal(original, model.content, "reappearing row keeps the native model");
        });
    }

    private void incomingRetryPreservesNativeChanges() throws Exception {
        String original = "Native presentation can change while retry is shown.";
        Message model = new Message(original);
        NativeMovementMethod first = new NativeMovementMethod();
        NativeMovementMethod later = new NativeMovementMethod();
        ui(() -> activity.comment.setMovementMethod(first));
        server.expectError(original, 500, "{\"error\":{\"message\":\"native change mock\"}}");
        bindPendingIncoming(model);
        await("failed row offers retry before native change", () -> activity.comment.getText().toString().equals("Alice: " + original + "\n" + failureLabel()));
        ui(() -> {
            retrySpan(activity.comment);
            activity.comment.setMovementMethod(later);
            activity.comment.setMaxLines(9);
            LiveTranslation.finishRoom(true);
            assertIncomingPresentation(original, null, 9);
            check(activity.comment.getMovementMethod() == later, "retry cleanup preserves a later native movement method");
            equal(original, model.content, "native presentation changes preserve the message model");
        });
    }

    private void incomingExcludedChineseDoesNotRequest() throws Exception {
        String original = "你好，直播间！";
        Message model = new Message(original);
        ui(() -> {
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.singletonList("zh"));
            SpannableString rendered = new SpannableString("Alice: " + original);
            rendered.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.comment.setText(rendered);
            LiveTranslation.bindIncoming(activity.comment, model, original);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertManualTranslationAvailable(original);
        });
        dispatcherBarrier();
        ui(() -> {
            assertManualTranslationAvailable(original);
            equal(original, model.content, "excluding a language preserves the native model");
        });
    }

    private void incomingChineseVariantsAreIndependent(String excluded, String skipped, String eligible) throws Exception {
        Message skippedModel = new Message(skipped);
        ui(() -> {
            AiTranslationSettings.setExcludedReceiveLanguages(Collections.singletonList(excluded));
            SpannableString rendered = new SpannableString("Alice: " + skipped);
            rendered.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.comment.setText(rendered);
            LiveTranslation.bindIncoming(activity.comment, skippedModel, skipped);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertManualTranslationAvailable(skipped);
        });
        dispatcherBarrier();
        ui(() -> {
            assertManualTranslationAvailable(skipped);
            equal(skipped, skippedModel.content, "skipping one Chinese variant preserves its native message");
        });

        String translated = "Chinese variant translated for " + excluded + ".";
        Response response = server.expect(eligible, translated, true);
        Message eligibleModel = new Message(eligible);
        bindPendingIncoming(eligibleModel);
        check(response.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "the other Chinese variant reaches the provider");
        response.release.countDown();
        await("the other Chinese variant shows its translation", () -> incomingBody(eligible).equals(translated));
        ui(() -> {
            assertIncomingPresentation(eligible, translated, 5);
            equal(eligible, eligibleModel.content, "translating the other variant preserves its native message");
            equal(1, response.requests.get(), "the eligible Chinese variant translates exactly once");
        });
    }

    private ClickableSpan retrySpan(TextView text) {
        check(text.getText() instanceof Spanned, "failed comment retains a spanned retry action");
        Spanned rendered = (Spanned) text.getText();
        ClickableSpan[] spans = rendered.getSpans(0, rendered.length(), ClickableSpan.class);
        equal(1, spans.length, "failed comment has one retry action");
        equal(rendered.length() - retryLabel().length(), rendered.getSpanStart(spans[0]), "retry span covers only the trailing retry label");
        equal(rendered.length(), rendered.getSpanEnd(spans[0]), "retry span ends at the label boundary");
        equal(retryLabel(), rendered.subSequence(rendered.getSpanStart(spans[0]), rendered.getSpanEnd(spans[0])).toString(), "retry action does not consume the original native comment");
        return spans[0];
    }

    private void incomingIdenticalResultClearsProgress() throws Exception {
        String original = "Already in the requested language.";
        Message model = new Message(original);
        Response delayed = server.expect(original, original, true);
        bindPendingIncoming(model);
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "identical-result request reaches the mock");
        delayed.release.countDown();
        check(delayed.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "identical response was sent");
        dispatcherBarrier();
        ui(() -> {
            equal("Alice: " + original, incomingText(activity.comment.getText()), "identical result removes progress");
            equal(original, model.content, "identical result never changes the native model");
            // A frame after completion must not restart the already-completed request.
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            assertManualTranslationAvailable(original);
            check(Reflect.get(activity.comment.getMovementMethod(), "bubble") == null, "automatic translation stays silent");
            equal(1, delayed.requests.get(), "identical translation is requested once");
        });
    }

    private void incomingPendingCancellation(String reason, CheckedRunnable cancel) throws Exception {
        String original = "Pending incoming comment before " + reason + ".";
        Message model = new Message(original);
        Response delayed = server.expect(original, "This stale result must not appear after " + reason + ".", true);
        bindPendingIncoming(model);
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), reason + " request reaches the mock");
        ui(() -> {
            cancel.run();
            assertIncomingPresentation(original, null, 2);
            equal(original, model.content, reason + " preserves the native model");
        });
        delayed.release.countDown();
        check(delayed.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), reason + " stale response was sent");
        dispatcherBarrier();
        ui(() -> {
            assertIncomingPresentation(original, null, 2);
            equal(original, model.content, reason + " ignores the late result");
            equal(1, delayed.requests.get(), reason + " never starts another request");
        });
    }

    private void incomingRecycledTextRejectsPendingResult() throws Exception {
        String original = "The row originally displayed this message.";
        Message oldModel = new Message(original);
        Response oldResponse = server.expect(original, "This old translation must never replace the recycled row.", true);
        bindPendingIncoming(oldModel);
        check(oldResponse.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "old row request reaches the mock");
        String replacement = "A new native comment now owns this row.";
        Message newModel = new Message(replacement);
        String translated = "这行现在显示新的评论。";
        Response newResponse = server.expect(replacement, translated, true);
        ui(() -> {
            activity.comment.setText(replacement);
            activity.comment.getViewTreeObserver().dispatchOnPreDraw();
            equal(replacement, activity.comment.getText().toString(), "recycling retains the new native text");
            equal(2, activity.comment.getMaxLines(), "recycling clears the old progress line limit");
        });
        bindPendingIncoming(newModel);
        oldResponse.release.countDown();
        check(oldResponse.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "old recycled response was sent");
        // With one dispatcher slot, the second request reaching the server proves the old
        // request finished; its cancelled callback must not disturb the new pending row.
        check(newResponse.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "new row request follows the old request");
        ui(() -> assertIncomingPresentation(replacement, progressLabel(), 5));
        newResponse.release.countDown();
        await("recycled row receives only its own translation", () -> incomingBody(replacement).equals(translated));
        ui(() -> {
            assertIncomingPresentation(replacement, translated, 5);
            equal(original, oldModel.content, "recycling never edits the old model");
            equal(replacement, newModel.content, "recycling never edits the new model");
            equal(1, oldResponse.requests.get(), "old recycled message was requested once");
            equal(1, newResponse.requests.get(), "new recycled message was requested once");
        });
    }

    void bindPendingIncoming(Message model) throws Exception {
        ui(() -> {
            setIncomingText(model);
            LiveTranslation.bindIncoming(activity.comment, model, model.content);
            // Assert in the same UI turn: progress cannot wait for a response or another frame.
            assertIncomingPresentation(model.content, progressLabel(), 5);
            activity.comment.invalidate();
        });
    }

    void setIncomingText(Message model) { setIncomingText(activity.comment, model); }

    void setIncomingText(TextView view, Message model) {
        SpannableString rendered = new SpannableString("Alice: " + model.content);
        rendered.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        view.setText(rendered);
    }

    void assertIncomingPresentation(String original, String suffix, int maxLines) {
        assertIncomingPresentation(original, suffix, maxLines, false);
    }

    void assertManualTranslationAvailable(String original) {
        assertIncomingPresentation(original, null, 2, true);
    }

    private void assertIncomingPresentation(String original, String suffix, int maxLines, boolean manualAction) {
        equal("Alice: " + original + (suffix == null ? "" : "\n" + suffix),
                incomingText(activity.comment.getText()), "native text has exactly the expected translation/status suffix");
        check(activity.comment.getText() instanceof Spanned, "native spans remain");
        Spanned text = (Spanned) activity.comment.getText();
        if (manualAction) assertIcons(text, TranslationIcon.Translate.class);
        else assertCopyIcon(suffix != null && !suffix.equals(progressLabel()) && !suffix.equals(failureLabel()));
        StyleSpan[] styles = text.getSpans(0, 5, StyleSpan.class);
        equal(1, styles.length, "nickname has exactly one native style span");
        equal(Typeface.BOLD, styles[0].getStyle(), "nickname remains bold");
        equal(0, text.getSpanStart(styles[0]), "native style span start is unchanged");
        equal(5, text.getSpanEnd(styles[0]), "native style span end is unchanged");
        equal(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, text.getSpanFlags(styles[0]), "native style span flags are unchanged");
        equal(maxLines, activity.comment.getMaxLines(), "status/translation uses only its temporary line allowance");
    }

    void assertCopyIcon(boolean expected) {
        Spanned text = (Spanned) activity.comment.getText();
        if (expected) assertIcons(text, TranslationIcon.Retranslate.class, TranslationCopyIcon.class);
        else assertIcons(text);
    }

    static void assertIcons(Spanned text, Class<?>... expected) {
        equal(expected.length, text.getSpans(0, text.length(), TranslationIcon.class).length,
                "inline actions have the expected count");
        int offset = incomingText(text).length();
        for (Class<?> type : expected) {
            offset += TranslationIcon.SUFFIX.length();
            Object[] icons = text.getSpans(0, text.length(), type);
            equal(1, icons.length, "exactly one " + type.getSimpleName());
            equal(offset - 1, text.getSpanStart(icons[0]), type.getSimpleName() + " starts at its placeholder");
            equal(offset, text.getSpanEnd(icons[0]), type.getSimpleName() + " covers only its placeholder");
        }
        equal(text.length(), offset, "the last action ends at the text boundary");
    }

    private void incomingPreservesNativeMaxLinesChange() throws Exception {
        String source = "Please keep the native line limit.";
        Message model = new Message(source);
        server.expect(source, "请保留原生行数设置。", false);
        ui(() -> {
            activity.comment.setMaxLines(3);
            activity.comment.setText(source);
            LiveTranslation.bindIncoming(activity.comment, model, source);
        });
        await("second incoming translation appears", () -> incomingText(activity.comment.getText())
                .equals(source + "\n请保留原生行数设置。"));
        ui(() -> {
            equal(6, activity.comment.getMaxLines(), "line limit expands from its actual prior value");
            activity.comment.setMaxLines(9);
            LiveTranslation.finishRoom(true);
            equal(source, activity.comment.getText().toString(), "leaving restores original content");
            equal(9, activity.comment.getMaxLines(), "cleanup preserves a later native maxLines change");
            equal(source, model.content, "the message stays unchanged through cleanup");
        });
    }

    private void incomingCustomEmojiPreservesOriginalAndTranslatedImage() throws Exception {
        String code = "[thanks]";
        String original = "Hello " + code + " friend 👩‍💻";
        String translated = "你好 " + code + " 朋友 👩‍💻";
        String renderedText = "Alice: " + original;
        Message model = new Message(original);
        server.expect(original, translated, false);
        ImageSpan nativeEmoji = fixtureEmojiSpan();
        Rect nativeBounds = new Rect(nativeEmoji.getDrawable().getBounds());
        int originalStart = renderedText.indexOf(code);
        ui(() -> {
            assertUncloneableEmojiIsNeverMutated();
            AiTranslationSettings.setAnimatedTranslationEnabled(false);
            SpannableString rendered = new SpannableString(renderedText);
            rendered.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            rendered.setSpan(nativeEmoji, originalStart, originalStart + code.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.comment.setText(rendered);
            LiveTranslation.bindIncoming(activity.comment, model, original);
        });
        await("custom emoji translation reaches the comment", () -> incomingBody(original).equals(translated));
        ui(() -> {
            Spanned actual = (Spanned) activity.comment.getText();
            equal(originalStart, actual.getSpanStart(nativeEmoji), "original custom emoji span start is unchanged");
            equal(originalStart + code.length(), actual.getSpanEnd(nativeEmoji), "original custom emoji span end is unchanged");
            equal(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, actual.getSpanFlags(nativeEmoji), "original custom emoji span flags are unchanged");
            equal(original, model.content, "custom emoji rendering never changes the native comment model");
            int translatedStart = renderedText.length() + 1 + translated.indexOf(code);
            ReplacementSpan translatedEmoji = exactEmojiSpan(actual, translatedStart, translatedStart + code.length());
            check(translatedEmoji != null, "translated custom emoji has a replacement span instead of raw [thanks] text");
            check(translatedEmoji != nativeEmoji, "translated custom emoji uses an independent span without moving the original");
            assertIndependentEmojiDraw(actual, translatedStart, translatedEmoji, nativeEmoji, nativeBounds);
        });
    }

    private void composerCustomEmojiPreservesEditableAndImage() throws Exception {
        String code = "[thanks]";
        String original = "你好 " + code + " 朋友 👩‍💻";
        String translated = "Hello " + code + " friend 👩‍💻";
        server.expect(original, translated, false);
        prepareComposer(original);
        Editable originalEditable = uiValue(() -> activity.composer.getText());
        ImageSpan nativeEmoji = fixtureEmojiSpan();
        Rect nativeBounds = new Rect(nativeEmoji.getDrawable().getBounds());
        ui(() -> originalEditable.setSpan(nativeEmoji, original.indexOf(code), original.indexOf(code) + code.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE));
        click(translateLabel());
        await("custom emoji translation fills the composer", () -> activity.composer.getText().toString().equals(translated));
        ui(() -> {
            Editable actual = activity.composer.getText();
            check(actual == originalEditable, "custom emoji translation retains the native Editable instance");
            int translatedStart = translated.indexOf(code);
            ReplacementSpan translatedEmoji = exactEmojiSpan(actual, translatedStart, translatedStart + code.length());
            check(translatedEmoji != null,
                    "translated composer custom emoji has a replacement span instead of raw [thanks] text");
            check(translatedEmoji != nativeEmoji, "composer translation copies the custom emoji span");
            assertIndependentEmojiDraw(actual, translatedStart, translatedEmoji, nativeEmoji, nativeBounds);
            TextView undo = action(undoLabel());
            check(undo != null && undo.isShown(), "custom emoji draft exposes undo");
            check(undo.performClick(), "custom emoji draft handles undo");
            check(activity.composer.getText() == originalEditable, "custom emoji undo keeps the native Editable");
            equal(original, originalEditable.toString(), "custom emoji undo restores original code and Unicode emoji");
            int restoredStart = original.indexOf(code);
            check(exactEmojiSpan(originalEditable, restoredStart, restoredStart + code.length()) != null,
                    "custom emoji undo restores the original graphically rendered emoji");
            equal(nativeBounds, nativeEmoji.getDrawable().getBounds(), "custom emoji undo never changes the original drawable bounds");
        });
    }

    private void incomingStreamCustomEmojiNeverShowsPartialCode() throws Exception {
        String code = "[thanks]";
        String original = "Keep this streamed " + code + " emoji complete 👩‍💻";
        String prefix = "你好 " + code + " ";
        String translated = prefix + "朋友 👩‍💻";
        String renderedText = "Alice: " + original;
        Message model = new Message(original);
        Response response = server.expectStream(original, prefix, translated, true);
        ImageSpan nativeEmoji = fixtureEmojiSpan();
        Rect nativeBounds = new Rect(nativeEmoji.getDrawable().getBounds());
        AtomicReference<String> broken = new AtomicReference<>();
        ViewTreeObserver.OnPreDrawListener frames = () -> {
            CharSequence current = activity.comment.getText();
            String full = incomingText(current);
            int newline = full.indexOf('\n');
            if (newline < 0) return true;
            String suffix = full.substring(newline + 1);
            if (suffix.indexOf('@') >= 0 || suffix.contains("⟦") || suffix.contains("⟧")
                    || suffix.contains("TPX_EMOJI") || suffix.contains("TPX_MENTION")) {
                broken.compareAndSet(null, "anonymous marker reached the rendered preview");
            }
            int bracket = suffix.indexOf('[');
            if (bracket >= 0 && !suffix.startsWith(code, bracket)) {
                broken.compareAndSet(null, "partial custom emoji reached the rendered preview: " + suffix);
            }
            if (bracket >= 0 && suffix.startsWith(code, bracket)
                    && (!(current instanceof Spanned) || exactEmojiSpan((Spanned) current,
                            newline + 1 + bracket, newline + 1 + bracket + code.length()) == null)) {
                broken.compareAndSet(null, "complete custom emoji preview lost its graphic span");
            }
            int unicode = suffix.indexOf("👩");
            if (unicode >= 0 && !suffix.startsWith("👩‍💻", unicode)
                    || !suffix.isEmpty() && Character.isHighSurrogate(suffix.charAt(suffix.length() - 1))) {
                broken.compareAndSet(null, "Unicode emoji was split in the custom emoji stream");
            }
            return true;
        };
        ui(() -> {
            selectStreamingTransport(true);
            AiTranslationSettings.setRevealDurationMillis(1200);
            AiTranslationSettings.setRevealByCharacter(true);
            SpannableString rendered = new SpannableString(renderedText);
            int from = renderedText.indexOf(code);
            rendered.setSpan(nativeEmoji, from, from + code.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            activity.comment.setText(rendered);
            activity.comment.getViewTreeObserver().addOnPreDrawListener(frames);
            LiveTranslation.bindIncoming(activity.comment, model, original);
        });
        try {
            check(response.prefixSent.await(WAIT_MS, TimeUnit.MILLISECONDS), "stream fixture sends the complete protected emoji prefix");
            await("streamed custom emoji appears as a complete preview before completion", () ->
                    incomingPreview(original, "你好 " + code));
            ui(() -> {
                equal(1L, response.sent.getCount(), "custom emoji is visible while the provider completion is held");
                assertIncomingPreviewHasNoStatusLabel(original);
                Spanned actual = (Spanned) activity.comment.getText();
                int from = actual.toString().indexOf(code, renderedText.length());
                ReplacementSpan previewEmoji = exactEmojiSpan(actual, from, from + code.length());
                check(previewEmoji != null && previewEmoji != nativeEmoji, "stream preview renders its own custom emoji span");
                assertIndependentEmojiDraw(actual, from, previewEmoji, nativeEmoji, nativeBounds);
            });
            response.finishStream.countDown();
            await("streamed custom emoji reaches the accepted result", () ->
                    incomingBody(original).equals(translated));
            ui(() -> {
                check(broken.get() == null, "custom emoji stream and reveal stay atomic: " + broken.get());
                Spanned actual = (Spanned) activity.comment.getText();
                int from = renderedText.length() + 1 + translated.indexOf(code);
                ReplacementSpan acceptedEmoji = exactEmojiSpan(actual, from, from + code.length());
                check(acceptedEmoji != null, "accepted stream retains the custom emoji graphic");
                assertIndependentEmojiDraw(actual, from, acceptedEmoji, nativeEmoji, nativeBounds);
            });
        } finally {
            response.finishStream.countDown();
            ui(() -> {
                ViewTreeObserver observer = activity.comment.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(frames);
            });
        }
    }

    private void assertIndependentEmojiDraw(Spanned text, int start, ReplacementSpan translatedEmoji,
                                           ImageSpan nativeEmoji, Rect nativeBounds) {
        check(translatedEmoji instanceof DynamicDrawableSpan, "translated emoji is a drawable replacement span");
        check(((DynamicDrawableSpan) translatedEmoji).getDrawable() != nativeEmoji.getDrawable(),
                "translated emoji owns an independent drawable");
        Bitmap bitmap = Bitmap.createBitmap(dp(64), dp(64), Bitmap.Config.ARGB_8888);
        try {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(dp(20));
            int end = text.getSpanEnd(translatedEmoji);
            int width = translatedEmoji.getSize(paint, text, start, end, new Paint.FontMetricsInt());
            check(width > 0, "translated custom emoji reserves visible graphic width");
            translatedEmoji.draw(new Canvas(bitmap), text, start, end, 0, 0, dp(24), dp(40), paint);
            boolean visible = false;
            for (int y = 0; y < bitmap.getHeight() && !visible; y++) {
                for (int x = 0; x < bitmap.getWidth(); x++) {
                    if ((bitmap.getPixel(x, y) >>> 24) != 0) { visible = true; break; }
                }
            }
            check(visible, "translated custom emoji draws visible pixels");
            equal(nativeBounds, nativeEmoji.getDrawable().getBounds(), "drawing a translation leaves the original emoji bounds unchanged");
        } finally {
            bitmap.recycle();
        }
    }

    private ImageSpan fixtureEmojiSpan() {
        ColorDrawable drawable = new ColorDrawable(0xffff5500);
        drawable.setBounds(0, 0, dp(20), dp(20));
        return new ImageSpan(drawable, ImageSpan.ALIGN_BOTTOM);
    }

    private void assertUncloneableEmojiIsNeverMutated() {
        String uncloneableCode = "[wow]";
        String cloneableCode = "[thanks]";
        String original = uncloneableCode + " beside " + cloneableCode;
        String translated = "保留 " + cloneableCode + " 和 " + uncloneableCode;
        UncloneableEmojiDrawable uncloneable = new UncloneableEmojiDrawable();
        uncloneable.setBounds(2, 3, dp(24), dp(18));
        uncloneable.setAlpha(139);
        ImageSpan originalUncloneable = new ImageSpan(uncloneable, ImageSpan.ALIGN_BOTTOM);
        ImageSpan originalCloneable = fixtureEmojiSpan();
        Rect uncloneableBounds = new Rect(uncloneable.getBounds());
        Rect cloneableBounds = new Rect(originalCloneable.getDrawable().getBounds());
        int uncloneableStart = original.indexOf(uncloneableCode);
        int cloneableStart = original.indexOf(cloneableCode);
        SpannableString source = new SpannableString(original);
        source.setSpan(originalUncloneable, uncloneableStart, uncloneableStart + uncloneableCode.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        source.setSpan(originalCloneable, cloneableStart, cloneableStart + cloneableCode.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        uncloneable.boundsCalls = uncloneable.alphaCalls = uncloneable.drawCalls = 0;

        // Keep this source off-screen so any native draw cannot mask a capture/render side effect.
        LiveEmojiSpans captured = LiveEmojiSpans.capture(source, activity.getResources());
        CharSequence result = captured.render(translated);
        equal(translated, result.toString(), "uncloneable emoji keeps its protected shortcode unchanged");
        check(result instanceof Spanned, "a cloneable companion still produces graphic translation spans");
        Spanned rendered = (Spanned) result;
        int missingStart = translated.indexOf(uncloneableCode);
        check(exactEmojiSpan(rendered, missingStart, missingStart + uncloneableCode.length()) == null,
                "an uncloneable emoji is never rendered through its original mutable drawable");
        int renderedCloneableStart = translated.indexOf(cloneableCode);
        ReplacementSpan copied = exactEmojiSpan(rendered, renderedCloneableStart,
                renderedCloneableStart + cloneableCode.length());
        check(copied != null && copied != originalCloneable,
                "an uncloneable emoji does not prevent another emoji from being copied");
        assertIndependentEmojiDraw(rendered, renderedCloneableStart, copied, originalCloneable, cloneableBounds);

        captured.apply(source);
        equal(original, source.toString(), "emoji capture and restoration preserve the original text");
        equal(uncloneableStart, source.getSpanStart(originalUncloneable), "uncloneable native span start is retained");
        equal(uncloneableStart + uncloneableCode.length(), source.getSpanEnd(originalUncloneable),
                "uncloneable native span end is retained");
        equal(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, source.getSpanFlags(originalUncloneable),
                "uncloneable native span flags are retained");
        check(exactEmojiSpan(source, cloneableStart, cloneableStart + cloneableCode.length()) == originalCloneable,
                "restoration also retains the companion's original native span");
        equal(0, uncloneable.boundsCalls, "capture/render never sets bounds on an uncloneable source drawable");
        equal(0, uncloneable.alphaCalls, "capture/render never sets alpha on an uncloneable source drawable");
        equal(0, uncloneable.drawCalls, "capture/render never draws an uncloneable source drawable");
        equal(uncloneableBounds, uncloneable.getBounds(), "uncloneable source bounds remain unchanged");
        equal(139, uncloneable.getAlpha(), "uncloneable source alpha remains unchanged");
    }

    private static final class UncloneableEmojiDrawable extends Drawable {
        int boundsCalls;
        int alphaCalls;
        int drawCalls;
        private int alpha = 255;

        @Override public void setBounds(int left, int top, int right, int bottom) {
            boundsCalls++;
            super.setBounds(left, top, right, bottom);
        }

        @Override public void setAlpha(int value) { alphaCalls++; alpha = value; }
        @Override public int getAlpha() { return alpha; }
        @Override public void draw(Canvas canvas) { drawCalls++; }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @SuppressWarnings("deprecation") // Drawable still requires this legacy abstract method.
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public ConstantState getConstantState() { return null; }
    }

    private static ReplacementSpan exactEmojiSpan(Spanned text, int start, int end) {
        for (ReplacementSpan span : text.getSpans(start, end, ReplacementSpan.class)) {
            if (text.getSpanStart(span) == start && text.getSpanEnd(span) == end) return span;
        }
        return null;
    }

    private void composerTranslationAndUndo() throws Exception {
        String source = "你好，朋友。";
        String translated = "Hello, friend.";
        server.expect(source, translated, false);
        prepareComposer(source);
        click(translateLabel());
        await("translated text fills the composer", () -> activity.composer.getText().toString().equals(translated));
        ui(() -> {
            TextView undo = action(undoLabel());
            check(undo != null && undo.isShown(), "undo is visible after translation");
            undo.performClick();
            equal(source, activity.composer.getText().toString(), "undo restores the original draft");
            equal(View.GONE, undo.getVisibility(), "undo is hidden after restoration");
        });
    }

    private void composerToolbarClearsFullWidthPanel() throws Exception {
        String source = "这首歌真好听！";
        Response reply = server.expect(source, "Love this song!", true);
        FrameLayout panel = uiValue(() -> {
            FrameLayout row = new FrameLayout(activity);
            row.setBackgroundColor(0xfff4f4f5);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, dp(60));
            params.topMargin = dp(164);
            activity.content.addView(row, params);
            android.content.res.Configuration chinese = new android.content.res.Configuration();
            chinese.setLocale(Locale.SIMPLIFIED_CHINESE);
            EditText edit = new EditText(activity.createConfigurationContext(chinese));
            edit.setText(source);
            edit.setShowSoftInputOnFocus(false);
            FrameLayout.LayoutParams input = new FrameLayout.LayoutParams(-1, dp(36), Gravity.CENTER_VERTICAL);
            input.leftMargin = dp(48);
            input.rightMargin = dp(104);
            row.addView(edit, input);
            row.addView(new View(activity), new FrameLayout.LayoutParams(dp(48), -1, Gravity.END));
            edit.requestFocus();
            return row;
        });
        EditText edit = uiValue(() -> (EditText) panel.getChildAt(0));
        try {
            ui(() -> LiveTranslation.attachComposer(edit));
            ComposerToolbar bar = uiValue(() -> LiveTranslation.composer(edit).toolbar);
            await("toolbar is ready above the panel", () -> bar.isShown() && bar.getWidth() > 0);
            ui(() -> {
                check(!bar.isDark(), "light input panel uses a light toolbar");
                panel.setBackgroundColor(0xff25262a);
            });
            await("toolbar follows a dark input panel", () -> bar.isDark() && bar.language.getCurrentTextColor() == 0xfff2f3f5);
            ui(() -> panel.setBackgroundColor(0xfff4f4f5));
            await("toolbar returns to light", () -> !bar.isDark() && bar.translate.getCurrentTextColor() == 0xff25272d);
            Rect before = uiValue(() -> viewBounds(bar));
            Rect language = uiValue(() -> viewBounds(bar.language));
            ui(() -> {
                check(before.bottom <= viewBounds(panel).top, "toolbar clears the whole input panel");
                check(before.right > viewBounds(edit).right, "toolbar uses space above the native side controls");
                bar.translate.performClick();
            });
            check(reply.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "draft translation is pending");
            // The spinner stays active until we release the response. Wait for a frame, not an idle queue.
            captureNextFrame("composer-toolbar-busy.png");
            ui(() -> {
                check(!bar.translate.isEnabled(), "the screenshot captures an in-flight draft");
                equal(before, viewBounds(bar), "loading does not resize the toolbar");
            });
            reply.release.countDown();
            await("restore action has appeared", () -> bar.undo.isShown() && bar.undo.getWidth() > 0
                    && !bar.getLayoutTransition().isRunning());
            incomingScreenshot("composer-toolbar-translated.png");
            ui(() -> {
                equal(language, viewBounds(bar.language), "restoration does not displace the language action");
                check(!Rect.intersects(viewBounds(bar.translate), viewBounds(bar.undo)), "actions stay separate");
                bar.undo.performClick();
            });
            await("the toolbar returns to its original bounds", () -> before.equals(viewBounds(bar)));
            ui(() -> equal(source, edit.getText().toString(), "the original draft is restored"));
        } finally {
            reply.release.countDown();
            ui(() -> {
                activity.content.removeView(panel);
                activity.composer.requestFocus();
            });
        }
    }

    private void replyQuoteSurvivesUnchangedTranslation() throws Exception {
        String original = "@maidely_brow_skin";
        AtomicInteger draftChanges = new AtomicInteger();
        ui(() -> {
            replyDialog = new Dialog(activity);
            FrameLayout content = new FrameLayout(activity);
            replyQuote = new TextView(activity);
            replyQuote.setText("maidely_brow_skin: Me gusta lo que...");
            content.addView(replyQuote, new FrameLayout.LayoutParams(-1, dp(48)));
            dialogComposer = new EditText(activity);
            dialogComposer.setText(original);
            dialogComposer.setShowSoftInputOnFocus(false);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, dp(64));
            params.topMargin = dp(56);
            content.addView(dialogComposer, params);
            dialogComposer.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable text) {
                    draftChanges.incrementAndGet();
                    replyQuote.setVisibility(View.GONE);
                }
            });
            replyDialog.setContentView(content);
            replyDialog.show();
            dialogComposer.requestFocus();
            LiveTranslation.attachComposer(dialogComposer);
        });
        await("reply dialog translation action is visible", () -> {
            TextView translate = action(translateLabel());
            return translate != null && translate.isShown() && translate.isEnabled();
        });
        click(translateLabel());
        dispatcherBarrier();
        ui(() -> {
            equal(original, dialogComposer.getText().toString(), "unchanged translation preserves the reply draft");
            equal(0, draftChanges.get(), "unchanged translation does not rewrite the native input");
            equal(View.VISIBLE, replyQuote.getVisibility(), "reply reference remains visible");
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "unchanged text has no undo action");
        });
    }

    private void changedReplyTranslationAndUndoPreserveNativeState() throws Exception {
        String source = "@alice 你好，回复朋友。";
        String translated = "@alice Hello, friend.";
        server.expect("你好，回复朋友。", "Hello, friend.", false);
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        click(translateLabel());
        await("changed translation fills the native reply", () -> dialogComposer.getText().toString().equals(translated));
        ui(() -> {
            assertNativeReplyState(nativeReply, translated);
            check(nativeReply.callbacks.get() > 0, "changed reply exercises the native text watcher");
            TextView undo = action(undoLabel());
            check(undo != null && undo.isShown(), "changed reply exposes restoration");
            undo.performClick();
            assertNativeReplyState(nativeReply, source);
            equal(View.GONE, undo.getVisibility(), "reply restoration consumes the undo action");
        });
    }

    private void translatedDraftHiddenSuffixIsImmediatelyDeletable() throws Exception {
        String source = "@alice 键盘删除检查";
        String visible = "@alice Reply text.";
        // A binary zero-width watermark must not consume dozens of invisible backspaces.
        StringBuilder hidden = new StringBuilder("\u2063");
        for (int index = 0; index < 48; index++) hidden.append(index % 2 == 0 ? '\u200b' : '\u200c');
        hidden.append('\u2063');
        server.expect("键盘删除检查", "Reply text." + hidden, false);
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        click(translateLabel());
        await("translation with hidden provider suffix reaches the reply", () -> dialogComposer.getText().toString().startsWith(visible)
                && action(undoLabel()) != null && action(undoLabel()).isShown());
        ui(() -> {
            dialogComposer.setSelection(dialogComposer.length());
            InputConnection connection = dialogComposer.onCreateInputConnection(new EditorInfo());
            check(connection != null, "native reply provides a real input connection");
            check(connection.deleteSurroundingTextInCodePoints(1, 0), "native input connection handles code-point backspace");
            String shortened = visible.substring(0, visible.length() - 1);
            equal(shortened, dialogComposer.getText().toString(), "one backspace immediately removes a visible translated character");
            assertNativeReplyState(nativeReply, shortened);
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "a keyboard edit invalidates restoration of stale text");

            check(connection.setSelection(nativeReply.mention.length() + 1, dialogComposer.length()), "translated body can be selected");
            check(connection.commitText("", 1), "selected translated body can be deleted");
            assertNativeReplyState(nativeReply, nativeReply.mention + " ");
            check(connection.setSelection(0, dialogComposer.length()), "whole reply can be selected");
            check(connection.commitText("", 1), "selected whole reply can be deleted");
            equal("", dialogComposer.getText().toString(), "unwanted translation can be cleared completely");
            equal(View.GONE, replyQuote.getVisibility(), "deleting the mention clears the native reply quote");
            check(connection.commitText("新草稿😀", 1), "a fresh draft can be typed after clearing");
            check(connection.deleteSurroundingTextInCodePoints(1, 0), "input connection deletes an emoji code point");
            equal("新草稿", dialogComposer.getText().toString(), "code-point deletion does not leave half an emoji");
            check(connection.commitText("继续", 1), "typing remains available after deleting translation");
        });
        dispatcherBarrier();
        ui(() -> {
            equal("新草稿继续", dialogComposer.getText().toString(), "late callbacks never restore the deleted translation");
            check(dialogComposer.getText() == nativeReply.editable, "keyboard deletion and new input retain the native editable");
        });
    }

    private void rejectedReplyTranslationPreservesSelectionSpansAndFilters() throws Exception {
        String source = "@alice 超限草稿";
        Response response = server.expect("超限草稿", "This translation is too long for the native input limit.", false);
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<InputFilter[]> editFilters = new AtomicReference<>();
        AtomicReference<InputFilter[]> textFilters = new AtomicReference<>();
        int selectionStart = nativeReply.mention.length() + 1;
        int selectionEnd = source.length() - 1;
        ui(() -> {
            InputFilter counter = (text, start, end, dest, dstart, dend) -> { calls.incrementAndGet(); return null; };
            dialogComposer.setFilters(new InputFilter[]{counter, new InputFilter.LengthFilter(source.length() + 2)});
            editFilters.set(dialogComposer.getFilters());
            textFilters.set(dialogComposer.getText().getFilters());
            dialogComposer.setSelection(selectionStart, selectionEnd);
        });
        click(translateLabel());
        check(response.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "oversized reply translation is returned");
        dispatcherBarrier();
        ui(() -> {
            assertNativeReplyState(nativeReply, source);
            equal(selectionStart, dialogComposer.getSelectionStart(), "rejected translation preserves selection start");
            equal(selectionEnd, dialogComposer.getSelectionEnd(), "rejected translation preserves selection end");
            equal(0, nativeReply.callbacks.get(), "filter rejection never publishes a temporary truncated draft");
            equal(1, calls.get(), "filter rejection runs the native filter chain once");
            check(dialogComposer.getFilters() == editFilters.get(), "input filter array is preserved on rejection");
            check(dialogComposer.getText().getFilters() == textFilters.get(), "editable filter array is preserved on rejection");
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "rejected translation does not offer stale restoration");
        });
    }

    private void changedReplyRecipientIsRejectedWithoutTouchingNativeState() throws Exception {
        String source = "@alice 请保留回复人";
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        ui(() -> {
            LiveComposer composer = LiveTranslation.composer(dialogComposer);
            check(composer != null, "native reply has an attached production composer");
            LiveEmojiSpans emoji = LiveEmojiSpans.capture(dialogComposer.getText(), dialogComposer.getResources());
            equal(false, composer.replace(dialogComposer, "@mallory Please keep the reply recipient.", emoji),
                    "unsafe replacement refuses to change the native reply recipient");
            assertNativeReplyState(nativeReply, source);
            equal(0, nativeReply.callbacks.get(), "unsafe recipient change is rejected before native watchers run");
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "unsafe reply translation does not expose restoration");
        });
    }

    private void acceptedReplyTranslationRunsStatefulInputFilterOnce() throws Exception {
        String source = "@alice 只过滤一次";
        String translated = "@alice Run the filter once.";
        server.expect("只过滤一次", "Run the filter once.", false);
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<InputFilter[]> editFilters = new AtomicReference<>();
        AtomicReference<InputFilter[]> textFilters = new AtomicReference<>();
        ui(() -> {
            InputFilter stateful = (text, start, end, dest, dstart, dend) -> calls.incrementAndGet() == 1
                    ? null : "A second filter call must not alter the accepted translation.";
            dialogComposer.setFilters(new InputFilter[]{stateful});
            editFilters.set(dialogComposer.getFilters());
            textFilters.set(dialogComposer.getText().getFilters());
        });
        click(translateLabel());
        await("accepted reply passes through the stateful filter", () -> dialogComposer.getText().toString().equals(translated));
        ui(() -> {
            assertNativeReplyState(nativeReply, translated);
            equal(1, calls.get(), "accepted replacement invokes native input filters exactly once");
            check(dialogComposer.getFilters() == editFilters.get(), "input filters remain installed after acceptance");
            check(dialogComposer.getText().getFilters() == textFilters.get(), "editable filters are restored after acceptance");
        });
    }

    private void replyReplacementKeepsSurrogateBoundariesForInputFilters() throws Exception {
        String source = "@alice Face \uD83D\uDE03 tail";
        String translated = "@alice Face \uD83D\uDE04 tail";
        server.expect("Face \uD83D\uDE03 tail", "Face \uD83D\uDE04 tail", false);
        NativeReplyState nativeReply = prepareNativeReply(source, "@alice");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> splitBoundary = new AtomicReference<>();
        ui(() -> dialogComposer.setFilters(new InputFilter[]{(text, start, end, dest, dstart, dend) -> {
            calls.incrementAndGet();
            if (!isCodePointBoundary(text, start)) splitBoundary.compareAndSet(null, "source start");
            if (!isCodePointBoundary(text, end)) splitBoundary.compareAndSet(null, "source end");
            if (!isCodePointBoundary(dest, dstart)) splitBoundary.compareAndSet(null, "destination start");
            if (!isCodePointBoundary(dest, dend)) splitBoundary.compareAndSet(null, "destination end");
            return null;
        }}));
        click(translateLabel());
        await("emoji translation reaches the native reply", () -> dialogComposer.getText().toString().equals(translated));
        ui(() -> {
            assertNativeReplyState(nativeReply, translated);
            equal(1, calls.get(), "emoji replacement invokes native input filters exactly once");
            check(splitBoundary.get() == null, "native filter ranges never split surrogate pairs: " + splitBoundary.get());
        });
    }

    private void replyNameWithSpacesNeverReachesProvider() throws Exception {
        String mention = "@Feruz Avezov";
        String source = mention + " \t请保留完整回复名。";
        String translated = mention + " \tKeep the complete reply name.";
        server.expect("请保留完整回复名。", "Keep the complete reply name.", false);
        NativeReplyState nativeReply = prepareNativeReply(source, mention);
        click(translateLabel());
        await("reply name with spaces stays outside the translation request", () -> dialogComposer.getText().toString().equals(translated));
        ui(() -> {
            assertNativeReplyState(nativeReply, translated);
            TextView undo = action(undoLabel());
            check(undo != null && undo.isShown(), "spaced reply name supports restoration");
            undo.performClick();
            assertNativeReplyState(nativeReply, source);
        });
    }

    private void nativeMentionWithoutBodyDoesNotRequest() throws Exception {
        String mention = "@Feruz Avezov";
        String source = mention + " ";
        NativeReplyState nativeReply = prepareNativeReply(source, mention);
        click(translateLabel());
        dispatcherBarrier();
        ui(() -> {
            assertNativeReplyState(nativeReply, source);
            equal(0, nativeReply.callbacks.get(), "empty reply body never rewrites native input");
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "empty reply body has no restoration action");
        });
    }

    private static boolean isCodePointBoundary(CharSequence text, int offset) {
        return offset == 0 || offset == text.length()
                || !(Character.isHighSurrogate(text.charAt(offset - 1)) && Character.isLowSurrogate(text.charAt(offset)));
    }

    private NativeReplyState prepareNativeReply(String source, String mention) throws Exception {
        AtomicReference<NativeReplyState> saved = new AtomicReference<>();
        ui(() -> {
            replyDialog = new Dialog(activity);
            FrameLayout content = new FrameLayout(activity);
            replyQuote = new TextView(activity);
            replyQuote.setText("alice: The message being replied to.");
            content.addView(replyQuote, new FrameLayout.LayoutParams(-1, dp(48)));
            dialogComposer = new EditText(activity);
            dialogComposer.setShowSoftInputOnFocus(false);
            SpannableString rendered = new SpannableString(source);
            NativeMentionSpan mentionSpan = new NativeMentionSpan();
            rendered.setSpan(mentionSpan, 0, mention.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dialogComposer.setText(rendered);
            NativeReplyState state = new NativeReplyState(mention, mentionSpan, dialogComposer.getText());
            saved.set(state);
            // TikTok's reply watcher requires the original CharacterStyle mention
            // span and an '@' at its start; losing either permanently clears its quote.
            dialogComposer.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable text) {
                    state.callbacks.incrementAndGet();
                    NativeMentionSpan[] spans = text.getSpans(0, text.length(), NativeMentionSpan.class);
                    int start = spans.length == 0 ? -1 : text.getSpanStart(spans[0]);
                    if (start < 0 || start >= text.length() || text.charAt(start) != '@') {
                        state.invalidReplyCallbacks.incrementAndGet();
                        if (spans.length > 0) text.removeSpan(spans[0]);
                        replyQuote.setVisibility(View.GONE);
                        replyQuote.setText("");
                    }
                }
            });
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, dp(64));
            params.topMargin = dp(56);
            content.addView(dialogComposer, params);
            replyDialog.setContentView(content);
            replyDialog.show();
            dialogComposer.requestFocus();
        });
        await("native-like reply window is attached", () -> dialogComposer.isAttachedToWindow()
                && dialogComposer.hasFocus() && dialogComposer.getGlobalVisibleRect(new Rect()));
        ui(() -> LiveTranslation.attachComposer(dialogComposer));
        await("native-like reply translation action is ready", () -> {
            TextView translate = action(translateLabel());
            return translate != null && translate.isShown() && translate.isEnabled();
        });
        return saved.get();
    }

    private void assertNativeReplyState(NativeReplyState state, String expected) {
        equal(expected, dialogComposer.getText().toString(), "native reply has the expected draft");
        check(dialogComposer.getText() == state.editable, "translation preserves the original native Editable");
        equal(0, state.editable.getSpanStart(state.mentionSpan), "native mention span start is unchanged");
        equal(state.mention.length(), state.editable.getSpanEnd(state.mentionSpan), "native mention span never expands into translated body");
        equal(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, state.editable.getSpanFlags(state.mentionSpan), "native mention span flags are unchanged");
        equal(1, state.editable.getSpans(0, state.editable.length(), NativeMentionSpan.class).length, "native mention span stays unique");
        equal(0, state.invalidReplyCallbacks.get(), "every native watcher callback sees a valid reply span");
        equal(View.VISIBLE, replyQuote.getVisibility(), "native reply quote stays visible");
        equal("alice: The message being replied to.", replyQuote.getText().toString(), "native reply quote content stays intact");
    }

    private void pendingResultDoesNotOverwriteEditedDraft() throws Exception {
        String source = "请求期间编辑保护";
        Response delayed = server.expect(source, "Stale translation must never replace the draft.", true);
        prepareComposer(source);
        click(translateLabel());
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "translation request reached the mock server");
        String latest = "我已经改成新的评论";
        ui(() -> activity.composer.setText(latest));
        delayed.release.countDown();
        check(delayed.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "delayed response was sent");
        dispatcherBarrier();
        ui(() -> {
            equal(latest, activity.composer.getText().toString(), "late translation must not overwrite an edit");
            TextView undo = action(undoLabel());
            check(undo == null || undo.getVisibility() == View.GONE, "edited draft has no stale undo action");
        });
    }

    private void nativeReplyDialogDismiss() throws Exception {
        String original = "关闭回复窗口保留草稿";
        Response delayed = server.expect(original, "A late reply translation must not replace the draft.", true);
        AtomicReference<View> dialogRoot = new AtomicReference<>();
        AtomicReference<View> toolbar = new AtomicReference<>();
        ui(() -> {
            replyDialog = new Dialog(activity);
            FrameLayout content = new FrameLayout(activity);
            dialogComposer = new EditText(activity);
            dialogComposer.setText(original);
            dialogComposer.setShowSoftInputOnFocus(false);
            content.addView(dialogComposer, new FrameLayout.LayoutParams(-1, dp(64)));
            replyDialog.setContentView(content);
            replyDialog.show();
            dialogRoot.set(replyDialog.getWindow().getDecorView());
        });
        await("native reply dialog root is attached", () -> dialogRoot.get().isAttachedToWindow());
        ui(() -> {
            dialogComposer.requestFocus();
            LiveTranslation.attachComposer(dialogComposer);
        });
        await("native reply dialog translation action is visible", () -> {
            TextView translate = action(translateLabel());
            return translate != null && translate.isShown() && translate.isEnabled();
        });
        ui(() -> {
            toolbar.set((View) action(translateLabel()).getParent());
            check(toolbar.get().getParent() == dialogRoot.get(), "reply toolbar is a direct decor child");
        });
        click(translateLabel());
        check(delayed.received.await(WAIT_MS, TimeUnit.MILLISECONDS), "reply translation is pending before dismissal");
        // Exercise the native window teardown with the toolbar still present. Calling leaveRoom
        // first would remove that decor sibling before Android dispatches its detach callbacks.
        ui(() -> replyDialog.dismiss());
        await("native reply dialog root is detached", () -> !dialogRoot.get().isAttachedToWindow());
        await("dismissed reply toolbar has no parent", () -> toolbar.get().getParent() == null);
        delayed.release.countDown();
        check(delayed.sent.await(WAIT_MS, TimeUnit.MILLISECONDS), "late reply translation is returned after dismissal");
        dispatcherBarrier();
        ui(() -> {
            equal(original, dialogComposer.getText().toString(), "dismissed reply draft rejects the late translation");
            check(toolbar.get().getParent() == null, "late response does not reattach the reply toolbar");
        });
    }

    private void composerDetachAndReattach() throws Exception {
        String source = "重新打开输入框";
        prepareComposer(source);
        AtomicReference<View> toolbar = new AtomicReference<>();
        ui(() -> {
            equal(1, actions(translateLabel()).size(), "one toolbar starts attached");
            toolbar.set((View) action(translateLabel()).getParent());
            activity.detachComposer();
        });
        await("detaching input eventually removes its toolbar", () -> toolbar.get().getParent() == null);
        ui(() -> {
            equal(0, actions(translateLabel()).size(), "detached input has no toolbar");
            activity.reattachComposer();
            LiveTranslation.attachComposer(activity.composer);
        });
        await("reattached toolbar becomes visible", () -> {
            TextView translate = action(translateLabel());
            return translate != null && translate.isShown();
        });
        ui(() -> equal(1, actions(translateLabel()).size(), "reattaching and rebinding do not duplicate the toolbar"));
        server.expect(source, "Reopen the composer.", false);
        click(translateLabel());
        await("reattached composer still translates", () -> activity.composer.getText().toString().equals("Reopen the composer."));

        String rapidSource = "快速关闭并重新打开输入框";
        ui(() -> {
            activity.composer.setText(rapidSource);
            toolbar.set((View) action(translateLabel()).getParent());
            activity.detachComposer();
            activity.reattachComposer();
            LiveTranslation.attachComposer(activity.composer);
        });
        waitForIdleSync();
        ui(() -> {
            equal(1, actions(translateLabel()).size(), "rapid reattach keeps one toolbar after queued cleanup");
            TextView translate = action(translateLabel());
            check(translate.getParent() == toolbar.get(), "queued detach cleanup preserves the reattached toolbar");
            check(toolbar.get().getParent() == activity.composer.getRootView(), "reattached toolbar stays in the current root");
            check(translate.isShown() && translate.isEnabled(), "rapidly reattached composer remains interactive");
        });
        server.expect(rapidSource, "Rapidly reopen the composer.", false);
        click(translateLabel());
        await("rapidly reattached composer still translates",
                () -> activity.composer.getText().toString().equals("Rapidly reopen the composer."));
        ui(() -> {
            LiveTranslation.finishRoom(true);
            equal(0, actions(translateLabel()).size(), "leaving removes the reattached toolbar");
        });
    }

    private void composerRemainsResponsiveDuringReplyPanelResize() throws Exception {
        String source = "回复面板缩放测试";
        String translated = "Reply panel resize test";
        server.expect(source, translated, false);
        prepareComposer(source);
        ui(() -> {
            TextView translate = action(translateLabel());
            check(translate != null, "reply composer action exists");
            View toolbar = (View) translate.getParent();
            float originalY = toolbar.getY();
            activity.composer.setTranslationY(32f);
            activity.composer.getViewTreeObserver().dispatchOnPreDraw();
            check(toolbar.getY() > originalY, "toolbar follows the composer when the reply panel moves");
            for (int index = 0; index < 24; index++) {
                activity.composer.getViewTreeObserver().dispatchOnPreDraw();
            }
            equal(1, actions(translateLabel()).size(), "repeated layout frames keep exactly one toolbar");
            check(translate.isShown() && translate.isEnabled(), "reply composer remains interactive after resize");
            activity.composer.setTranslationY(0f);
            activity.composer.getViewTreeObserver().dispatchOnPreDraw();
            equal((int) originalY, (int) toolbar.getY(), "toolbar returns to its original position");
        });
        click(translateLabel());
        await("reply composer still translates after resize", () -> activity.composer.getText().toString().equals(translated));
    }

    private void composerToolbarKeepsNativeReplyQuoteVisible() throws Exception {
        String source = "引用工具栏位置检查";
        String translated = "Toolbar keeps the reply quote visible.";
        server.expect(source, translated, false);
        prepareQuoteGeometryComposer(source);
        ui(() -> assertToolbarAboveReplyQuote());
        click(translateLabel());
        await("reply geometry fixture translates", () -> dialogComposer.getText().toString().equals(translated));
        waitForIdleSync();
        ui(() -> {
            dialogComposer.getViewTreeObserver().dispatchOnPreDraw();
            assertToolbarAboveReplyQuote();
            equal("Alice: Native reply reference stays fully visible.", replyQuote.getText().toString(), "translation leaves the reply quote intact");
            TextView undo = action(undoLabel());
            check(undo != null && undo.isShown(), "wider toolbar exposes restoration without covering the quote");
            undo.performClick();
        });
        waitForIdleSync();
        ui(() -> {
            dialogComposer.getViewTreeObserver().dispatchOnPreDraw();
            assertToolbarAboveReplyQuote();
            equal(source, dialogComposer.getText().toString(), "restoration keeps the geometry fixture responsive");
        });
    }

    private void composerToolbarFollowsQuoteVisibility() throws Exception {
        prepareQuoteGeometryComposer("引用显隐位置检查");
        ui(() -> {
            View toolbar = (View) action(translateLabel()).getParent();
            int inputTop = viewBounds(dialogComposer).top;
            float withQuote = toolbar.getY();
            assertToolbarAboveReplyQuote();
            replyQuote.setTranslationY(-dp(12));
            dialogComposer.getViewTreeObserver().dispatchOnPreDraw();
            equal(inputTop, viewBounds(dialogComposer).top, "quote movement does not move the input");
            equal((int) withQuote - dp(12), (int) toolbar.getY(), "toolbar follows a moved quote even when input bounds stay unchanged");
            assertToolbarAboveReplyQuote();
            replyQuote.setVisibility(View.GONE);
            dialogComposer.getViewTreeObserver().dispatchOnPreDraw();
            equal(inputTop, viewBounds(dialogComposer).top, "hiding the quote leaves input bounds unchanged");
            equal(inputTop - dp(4), viewBounds(toolbar).bottom, "hidden quote returns the toolbar to the ordinary input anchor");
            replyQuote.setVisibility(View.VISIBLE);
            dialogComposer.getViewTreeObserver().dispatchOnPreDraw();
            assertToolbarAboveReplyQuote();
            equal(1, actions(translateLabel()).size(), "quote layout changes preserve one interactive toolbar");
        });
    }

    private void composerWithoutQuoteKeepsInputAnchor() throws Exception {
        prepareComposer("普通输入工具栏位置检查");
        try {
            ui(() -> {
                // A nearby room comment belongs to the full-height screen, not the compact
                // composer panel; discovering an anchor must never scan that whole tree.
                activity.comment.setText("A room comment is not a reply reference.");
                activity.comment.setTranslationY(dp(80));
            });
            waitForIdleSync();
            ui(() -> {
                activity.composer.getViewTreeObserver().dispatchOnPreDraw();
                View toolbar = (View) action(translateLabel()).getParent();
                equal(viewBounds(activity.composer).top - dp(4), viewBounds(toolbar).bottom, "ordinary input keeps its toolbar immediately above the input");
                check(action(translateLabel()).isEnabled(), "ordinary input translation remains interactive");
            });
        } finally {
            ui(() -> activity.comment.setTranslationY(0f));
        }
    }

    private void composerToolbarUsesWindowCoordinatesInOffsetDialog() throws Exception {
        prepareQuoteGeometryComposer("偏移回复窗口工具栏检查", true);
        ui(() -> {
            int[] screen = new int[2];
            int[] window = new int[2];
            View root = dialogComposer.getRootView();
            root.getLocationOnScreen(screen);
            root.getLocationInWindow(window);
            check(screen[0] - window[0] > 0 && screen[1] - window[1] > 0,
                    "dialog fixture has a real nonzero screen/window offset");
            assertToolbarAboveReplyQuote();
            View toolbar = (View) action(translateLabel()).getParent();
            equal(viewBounds(replyQuote).top - dp(4), viewBounds(toolbar).bottom,
                    "offset dialog keeps the exact quote gap without adding the window offset");
            equal(viewBounds(dialogComposer).right, viewBounds(toolbar).right,
                    "offset dialog toolbar stays aligned to the input's right edge");
        });
    }

    private void prepareQuoteGeometryComposer(String source) throws Exception {
        prepareQuoteGeometryComposer(source, false);
    }

    private void prepareQuoteGeometryComposer(String source, boolean offsetWindow) throws Exception {
        ui(() -> {
            replyDialog = new Dialog(activity);
            FrameLayout content = new FrameLayout(activity);
            FrameLayout panel = new FrameLayout(activity);
            FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, dp(144));
            panelParams.leftMargin = panelParams.rightMargin = dp(12);
            panelParams.topMargin = dp(180);
            content.addView(panel, panelParams);
            replyQuote = new TextView(activity);
            replyQuote.setSingleLine(true);
            replyQuote.setText("Alice: Native reply reference stays fully visible.");
            FrameLayout.LayoutParams quoteParams = new FrameLayout.LayoutParams(-1, dp(36));
            quoteParams.leftMargin = dp(24);
            quoteParams.rightMargin = dp(12);
            quoteParams.topMargin = dp(12);
            panel.addView(replyQuote, quoteParams);
            FrameLayout inputBranch = new FrameLayout(activity);
            FrameLayout.LayoutParams branchParams = new FrameLayout.LayoutParams(-1, dp(80));
            branchParams.topMargin = dp(56);
            panel.addView(inputBranch, branchParams);
            dialogComposer = new EditText(activity);
            dialogComposer.setText(source);
            dialogComposer.setShowSoftInputOnFocus(false);
            FrameLayout.LayoutParams inputParams = new FrameLayout.LayoutParams(-1, dp(64));
            inputParams.leftMargin = dp(12);
            inputParams.rightMargin = dp(72);
            inputParams.topMargin = dp(8);
            inputBranch.addView(dialogComposer, inputParams);
            replyDialog.setContentView(content);
            replyDialog.show();
            if (offsetWindow) {
                replyDialog.getWindow().setGravity(Gravity.TOP | Gravity.LEFT);
                android.view.WindowManager.LayoutParams window = replyDialog.getWindow().getAttributes();
                window.x = dp(24);
                window.y = dp(72);
                window.width = activity.getResources().getDisplayMetrics().widthPixels - dp(48);
                window.height = dp(420);
                replyDialog.getWindow().setAttributes(window);
            } else {
                replyDialog.getWindow().setLayout(-1, -1);
            }
            dialogComposer.requestFocus();
        });
        await("native quote geometry window is attached", () -> dialogComposer.isAttachedToWindow()
                && dialogComposer.hasFocus() && dialogComposer.getGlobalVisibleRect(new Rect()));
        ui(() -> LiveTranslation.attachComposer(dialogComposer));
        await("native quote geometry toolbar is visible", () -> action(translateLabel()) != null
                && action(translateLabel()).isShown() && ((View) action(translateLabel()).getParent()).getHeight() > 0);
        waitForIdleSync();
        ui(() -> dialogComposer.getViewTreeObserver().dispatchOnPreDraw());
    }

    private void assertToolbarAboveReplyQuote() {
        View toolbar = (View) action(translateLabel()).getParent();
        Rect quote = viewBounds(replyQuote);
        Rect actions = viewBounds(toolbar);
        equal(replyQuote.getHeight(), quote.height(), "the whole native quote is visible");
        check(actions.bottom <= quote.top - dp(4), "translation toolbar leaves a gap above the complete reply quote; toolbar=" + actions + ", quote=" + quote);
        check(!Rect.intersects(actions, quote), "translation toolbar never covers the native reply quote");
        check(action(translateLabel()).isShown() && action(translateLabel()).isEnabled(), "quote-safe toolbar remains interactive");
    }

    private Rect viewBounds(View view) {
        Rect bounds = new Rect();
        check(view.getGlobalVisibleRect(bounds), "geometry target is visible: " + view.getClass().getSimpleName());
        return bounds;
    }

    interface RoomItem { }

    private void liveHookRootScanThrottlesLayoutBurst() throws Exception {
        AtomicReference<Dialog> scanDialog = new AtomicReference<>();
        AtomicReference<View> scanRoot = new AtomicReference<>();
        AtomicReference<Field> roomResumedField = new AtomicReference<>();
        AtomicReference<Boolean> previousRoomResumed = new AtomicReference<>();
        AtomicReference<Field> rootGatesField = new AtomicReference<>();
        AtomicReference<Map<?, ?>> rootGates = new AtomicReference<>();
        AtomicReference<Object> gate = new AtomicReference<>();
        AtomicReference<Field> lastScanField = new AtomicReference<>();
        long[] firstScanAt = new long[1];
        try {
            ui(() -> {
                FrameLayout content = new FrameLayout(activity);
                FrameLayout branch = content;
                for (int depth = 0; depth < 6; depth++) {
                    FrameLayout child = new FrameLayout(activity);
                    branch.addView(child, new FrameLayout.LayoutParams(-1, -1));
                    branch = child;
                }
                for (int index = 0; index < 32; index++) {
                    branch.addView(new TextView(activity), new FrameLayout.LayoutParams(1, 1));
                }
                Dialog dialog = new Dialog(activity);
                dialog.setContentView(content);
                dialog.show();
                scanDialog.set(dialog);
                View root = dialog.getWindow().getDecorView();
                scanRoot.set(root);
            });
            await("synthetic dialog root is attached", () -> scanRoot.get().isAttachedToWindow());
            ui(() -> {
                View root = scanRoot.get();
                ClassLoader loader = activity.getClassLoader();
                Class<?> hooks = loader.loadClass("com.ssrtvb.tiktoklivetranslate.LiveTranslationHooks");
                Field roomResumed = hooks.getDeclaredField("roomResumed");
                roomResumed.setAccessible(true);
                previousRoomResumed.set(roomResumed.getBoolean(null));
                roomResumed.setBoolean(null, true);
                roomResumedField.set(roomResumed);

                Method observeRoot = hooks.getDeclaredMethod("observeRoot", View.class, boolean.class);
                observeRoot.setAccessible(true);
                observeRoot.invoke(null, root, false);
                Field gates = hooks.getDeclaredField("ROOT_SCAN_GATES");
                gates.setAccessible(true);
                Map<?, ?> values = (Map<?, ?>) gates.get(null);
                Object scanGate = values.get(root);
                check(scanGate != null, "production LIVE hook registered a gate for the root");
                rootGatesField.set(gates);
                rootGates.set(values);
                gate.set(scanGate);
                Field lastScan = scanGate.getClass().getDeclaredField("lastScanAt");
                lastScan.setAccessible(true);
                lastScanField.set(lastScan);
                firstScanAt[0] = lastScan.getLong(scanGate);

                ViewTreeObserver observer = root.getViewTreeObserver();
                long burstStart = SystemClock.uptimeMillis();
                for (int index = 0; index < 32; index++) observer.dispatchOnGlobalLayout();
                check(SystemClock.uptimeMillis() - burstStart < LiveTranslationScanGate.MIN_INTERVAL_MS,
                        "synthetic layout burst fits inside the production throttle interval");
                equal(firstScanAt[0], lastScan.getLong(scanGate),
                        "production global-layout listener skips repeated full-tree scans inside the interval");
            });
            Thread.sleep(LiveTranslationScanGate.MIN_INTERVAL_MS + 40);
            waitForIdleSync();
            ui(() -> {
                View root = scanRoot.get();
                root.getViewTreeObserver().dispatchOnGlobalLayout();
                long nextScanAt = lastScanField.get().getLong(gate.get());
                check(nextScanAt >= firstScanAt[0] + LiveTranslationScanGate.MIN_INTERVAL_MS,
                        "production scan resumes after the throttle interval");
            });
        } finally {
            try {
                ui(() -> {
                    Dialog dialog = scanDialog.get();
                    if (dialog != null && dialog.isShowing()) dialog.dismiss();
                });
                if (scanRoot.get() != null) {
                    await("synthetic dialog root is detached", () -> !scanRoot.get().isAttachedToWindow());
                }
                ui(() -> {
                    if (rootGates.get() != null && scanRoot.get() != null) {
                        check(rootGates.get().get(scanRoot.get()) == null,
                                "detached synthetic root releases production scan state");
                    }
                });
            } finally {
                ui(() -> {
                    Field roomResumed = roomResumedField.get();
                    if (roomResumed != null && previousRoomResumed.get() != null) {
                        roomResumed.setBoolean(null, previousRoomResumed.get());
                    }
                });
            }
        }
    }

    void dispatcherBarrier() throws Exception {
        // The test profile has one slot. A unique outgoing request cannot complete until
        // the preceding request finishes, including posting its incoming UI callback.
        String probe = "view-test-drain-barrier-" + UUID.randomUUID();
        server.expect(probe, "Barrier completed.", false);
        CountDownLatch complete = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        LiveTranslation.translateTest(profile, probe, "en", (value, failure) -> {
            error.set(failure);
            complete.countDown();
        });
        check(complete.await(WAIT_MS, TimeUnit.MILLISECONDS), "dispatcher barrier completes");
        check(error.get() == null, "dispatcher barrier succeeds");
        waitForIdleSync();
    }

    private void prepareComposer(String text) throws Exception {
        ui(() -> {
            activity.composer.setText(text);
            activity.composer.requestFocus();
            LiveTranslation.attachComposer(activity.composer);
            activity.composer.invalidate();
        });
        await("translate action is visible and enabled", () -> {
            TextView view = action(translateLabel());
            return view != null && view.isShown() && view.isEnabled();
        });
    }

    private void click(String label) throws Exception {
        ui(() -> {
            TextView view = action(label);
            check(view != null && view.isShown() && view.isEnabled(), "action is ready: " + label);
            check(view.performClick(), "click is handled: " + label);
        });
    }

    String progressLabel() { return LiveTranslation.label(activity, "翻译中…", "Translating…"); }
    private String incompleteLabel() { return LiveTranslation.label(activity, "译文未完成", "Incomplete translation"); }
    private String failureLabel() { return LiveTranslation.label(activity, "翻译失败", "Translation failed") + " · " + retryLabel(); }
    private String retryLabel() { return LiveTranslation.label(activity, "重试", "Retry"); }
    private String translateLabel() { return LiveTranslation.label(activity, "翻译", "Translate"); }
    private String undoLabel() { return LiveTranslation.label(activity, "恢复原文", "Original"); }
    int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private TextView action(String label) {
        List<TextView> matches = actions(label);
        return matches.isEmpty() ? null : matches.get(0);
    }

    private List<TextView> actions(String label) {
        List<TextView> result = new ArrayList<>();
        collect(activity.getWindow().getDecorView(), label, result);
        if (replyDialog != null && replyDialog.isShowing()) {
            collect(replyDialog.getWindow().getDecorView(), label, result);
        }
        return result;
    }

    private void collect(View view, String label, List<TextView> result) {
        if (view instanceof TextView && label.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription())) result.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) collect(group.getChildAt(index), label, result);
        }
    }

    private void cleanup() throws Exception {
        if (server != null) server.releaseAll();
        ui(() -> {
            LiveTranslation.finishRoom(true);
            if (profile != null) AiTranslationSettings.delete(profile.id);
            if (settingsBackup != null) check(AiTranslationSettings.importPublic(settingsBackup), "original settings restored");
            if (activity != null) activity.finish();
        });
        if (server != null) server.close();
    }

    void await(String description, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            if (uiValue(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out: " + description);
    }

    void ui(CheckedRunnable action) throws Exception { uiValue(() -> { action.run(); return null; }); }

    <T> T uiValue(Callable<T> action) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            try { value.set(action.call()); }
            catch (Throwable error) { failure.set(error); }
        });
        Throwable error = failure.get();
        if (error instanceof Exception) throw (Exception) error;
        if (error != null) throw new AssertionError(error);
        return value.get();
    }

    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static void equal(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + "; expected=" + expected + ", actual=" + actual);
    }
    interface CheckedRunnable { void run() throws Exception; }
    static final class Message implements RoomItem {
        private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
        final String content;
        final BaseMessage baseMessage;
        Message(String content) { this(content, 1, NEXT_ID.incrementAndGet()); }
        Message(String content, long roomId, long messageId) {
            this.content = content;
            baseMessage = new BaseMessage(roomId, messageId);
        }
        Message reconstructed() { return new Message(content, baseMessage.roomId, baseMessage.messageId); }
    }
    static final class BaseMessage {
        long roomId, messageId;
        BaseMessage(long roomId, long messageId) { this.roomId = roomId; this.messageId = messageId; }
    }

    static final class NativeMovementMethod extends BaseMovementMethod {
        final AtomicInteger touches = new AtomicInteger();
        @Override public boolean onTouchEvent(TextView widget, Spannable text, MotionEvent event) {
            touches.incrementAndGet();
            return true;
        }
    }

    /** TikTok's mention marker is an otherwise empty CharacterStyle, not plain text. */
    private static final class NativeMentionSpan extends CharacterStyle {
        @Override public void updateDrawState(TextPaint paint) { }
    }

    private static final class NativeReplyState {
        final String mention;
        final NativeMentionSpan mentionSpan;
        final Editable editable;
        final AtomicInteger callbacks = new AtomicInteger();
        final AtomicInteger invalidReplyCallbacks = new AtomicInteger();

        NativeReplyState(String mention, NativeMentionSpan mentionSpan, Editable editable) {
            this.mention = mention;
            this.mentionSpan = mentionSpan;
            this.editable = editable;
        }
    }

    static final class Response {
        final String translation;
        final int status;
        final String errorBody;
        final AtomicInteger requests = new AtomicInteger();
        final CountDownLatch received = new CountDownLatch(1);
        final CountDownLatch release;
        final CountDownLatch sent = new CountDownLatch(1);
        final CountDownLatch prefixSent = new CountDownLatch(1);
        final CountDownLatch finishStream = new CountDownLatch(1);
        String streamPrefix;
        boolean streamCompleted;
        Response(String translation, boolean delayed) {
            this(translation, delayed, 200, null);
        }
        Response(String translation, boolean delayed, int status, String errorBody) {
            this.translation = translation;
            this.status = status;
            this.errorBody = errorBody;
            release = new CountDownLatch(delayed ? 1 : 0);
        }
    }

    /** Small loopback HTTP mock so the tests execute the real client and dispatcher. */
    static final class MockAiServer implements AutoCloseable {
        private static final Pattern EMOJI_CODE = Pattern.compile("\\[(?:wow|laugh|thanks|laughcry|thumb|hi|heart|congrat|rockyserious|rockyloveit|rockyproud|rockycool|rosiedislike|rosiekisskiss|rosieawkward|rosiecute|jolliekissingface|jolliewow|jolliesatisfied|jolliespeechless|sagethink|sagefulfilled|sageclever|sagemoney)\\]");
        private static final Pattern EMOJI_TOKEN = Pattern.compile("⟦E[0-9]+:[a-f0-9]{8}⟧");
        final ServerSocket socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        final Map<String, Response> expected = Collections.synchronizedMap(new LinkedHashMap<>());
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final List<Socket> clients = Collections.synchronizedList(new ArrayList<>());
        volatile boolean closed;

        MockAiServer() throws IOException {
            Thread accept = new Thread(() -> {
                while (!closed) {
                    try {
                        Socket client = socket.accept();
                        clients.add(client);
                        Thread worker = new Thread(() -> handle(client), "tpx-view-test-http");
                        worker.setDaemon(true);
                        worker.start();
                    } catch (IOException error) { if (!closed) failure.compareAndSet(null, error); }
                }
            }, "tpx-view-test-listener");
            accept.setDaemon(true);
            accept.start();
        }

        int port() { return socket.getLocalPort(); }

        Response expect(String original, String translation, boolean delayed) {
            Response response = new Response(translation, delayed);
            check(expected.put(original, response) == null, "unique mock source");
            return response;
        }

        Response expectStream(String original, String partial, String complete, boolean completed) {
            return expectStream(original, partial, complete, completed, false);
        }

        Response expectStream(String original, String partial, String complete, boolean completed, boolean delayed) {
            check(complete.startsWith(partial), "stream fixture extends the partial text");
            Response response = new Response(complete, delayed);
            response.streamPrefix = partial;
            response.streamCompleted = completed;
            check(expected.put(original, response) == null, "unique stream mock source");
            return response;
        }

        Response replaceCompleted(String original, String translation) {
            Response previous = expected.get(original);
            check(previous != null && previous.sent.getCount() == 0,
                    "a new native row replaces a completed fixture response");
            Response response = new Response(translation, false);
            expected.put(original, response);
            return response;
        }

        Response expectRetry(String original, String translation, boolean delayed) {
            Response previous = expected.get(original);
            check(previous != null && previous.sent.getCount() == 0, "retry follows a completed mock response");
            Response response = new Response(translation, delayed);
            expected.put(original, response);
            return response;
        }

        Response expectError(String original, int status, String body) {
            return expectError(original, status, body, false);
        }

        Response expectError(String original, int status, String body, boolean delayed) {
            Response response = new Response(null, delayed, status, body);
            check(expected.put(original, response) == null, "unique mock source");
            return response;
        }

        void handle(Socket client) {
            Response response = null;
            try (Socket connection = client) {
                connection.setSoTimeout((int) WAIT_MS);
                InputStream in = connection.getInputStream();
                String operation = line(in);
                boolean speech = operation.equals("POST /v1/audio/transcriptions HTTP/1.1");
                if (!speech) equal("POST /v1/chat/completions HTTP/1.1", operation, "real client uses the configured operation URL");
                Map<String, String> headers = new LinkedHashMap<>();
                String line;
                while (!(line = line(in)).isEmpty()) {
                    int colon = line.indexOf(':');
                    check(colon > 0, "valid HTTP header");
                    headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                }
                equal("Bearer dummy-view-test-key", headers.get("authorization"), "dummy credential reaches only loopback mock");
                int length = Integer.parseInt(headers.get("content-length"));
                check(length > 0 && length < 64 * 1024, "bounded request body");
                byte[] bytes = new byte[length];
                int count = 0;
                while (count < length) {
                    int next = in.read(bytes, count, length - count);
                    if (next < 0) throw new IOException("Truncated mock request");
                    count += next;
                }
                if (speech) {
                    String form = new String(bytes, StandardCharsets.ISO_8859_1);
                    check(form.contains("test-asr") && form.contains("RIFF") && form.contains("WAVEfmt ")
                            && bytes.length > 32000, "model test uploads the bundled WAV with the speech model ID");
                    byte[] answer = new JSONObject().put("text", "hello from mock").toString().getBytes(StandardCharsets.UTF_8);
                    OutputStream reply = connection.getOutputStream();
                    reply.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                            + answer.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    reply.write(answer);
                    reply.flush();
                    return;
                }
                JSONObject request = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                equal("test-translation-model", request.getString("model"), "configured model is used");
                JSONArray messages = request.getJSONArray("messages");
                String original = messages.getJSONObject(1).getString("content");
                EmojiExchange exchange = matchSource(original);
                response = exchange == null ? null : exchange.response;
                check(response != null, "request has an expected source");
                response.requests.incrementAndGet();
                response.received.countDown();
                check(response.release.await(WAIT_MS, TimeUnit.MILLISECONDS), "controlled mock response released");
                if (response.streamPrefix != null) {
                    check(request.getBoolean("stream"), "stream preview uses the selected stream transport");
                    equal("text/event-stream", headers.get("accept"), "stream preview requests SSE");
                    sendStream(connection, response, exchange);
                    return;
                }
                String json = response.errorBody != null ? response.errorBody : new JSONObject()
                        .put("choices", new JSONArray().put(new JSONObject().put("finish_reason", "stop")
                                .put("message", new JSONObject().put("content", exchange.wire(response.translation)).put("refusal", JSONObject.NULL))))
                        .toString();
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                OutputStream out = connection.getOutputStream();
                out.write(("HTTP/1.1 " + response.status + " Mock\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "
                        + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
                response.sent.countDown();
            } catch (Throwable error) { if (!closed) failure.compareAndSet(null, error); }
            finally { clients.remove(client); }
        }

        private EmojiExchange matchSource(String original) {
            Response direct = expected.get(original);
            if (direct != null) return new EmojiExchange(direct, Collections.emptyMap());
            List<String> tokens = new ArrayList<>();
            Matcher received = EMOJI_TOKEN.matcher(original);
            while (received.find()) tokens.add(received.group());
            if (tokens.isEmpty()) return null;
            synchronized (expected) {
                for (Map.Entry<String, Response> entry : expected.entrySet()) {
                    Matcher codes = EMOJI_CODE.matcher(entry.getKey());
                    Map<String, List<String>> replacements = new LinkedHashMap<>();
                    StringBuffer masked = new StringBuffer();
                    int occurrence = 0;
                    while (codes.find()) {
                        if (occurrence == tokens.size()) break;
                        String token = tokens.get(occurrence++);
                        replacements.computeIfAbsent(codes.group(), ignored -> new ArrayList<>()).add(token);
                        codes.appendReplacement(masked, Matcher.quoteReplacement(token));
                    }
                    codes.appendTail(masked);
                    if (occurrence == tokens.size() && original.contentEquals(masked)) {
                        return new EmojiExchange(entry.getValue(), replacements);
                    }
                }
            }
            return null;
        }

        /** Test-only model behavior: copy each received anonymous emoji token verbatim. */
        private static final class EmojiExchange {
            final Response response;
            final Map<String, List<String>> tokensByCode;

            EmojiExchange(Response response, Map<String, List<String>> tokensByCode) {
                this.response = response;
                this.tokensByCode = tokensByCode;
            }

            String wire(String value) {
                if (value == null || tokensByCode.isEmpty()) return value;
                Map<String, Integer> used = new HashMap<>();
                Matcher codes = EMOJI_CODE.matcher(value);
                StringBuffer wire = new StringBuffer();
                while (codes.find()) {
                    List<String> tokens = tokensByCode.get(codes.group());
                    if (tokens == null) continue;
                    int index = used.getOrDefault(codes.group(), 0);
                    check(index < tokens.size(), "mock output does not duplicate protected emoji");
                    used.put(codes.group(), index + 1);
                    codes.appendReplacement(wire, Matcher.quoteReplacement(tokens.get(index)));
                }
                codes.appendTail(wire);
                return wire.toString();
            }
        }

        private void sendStream(Socket connection, Response response, EmojiExchange exchange) throws Exception {
            String streamPrefix = exchange.wire(response.streamPrefix);
            String translation = exchange.wire(response.translation);
            check(translation.startsWith(streamPrefix), "masked stream prefix remains a prefix of the complete fixture");
            StringBuilder prefix = new StringBuilder();
            for (int offset = 0; offset < streamPrefix.length();) {
                int end = offset + Character.charCount(streamPrefix.codePointAt(offset));
                prefix.append(chatEvent(streamPrefix.substring(offset, end), null));
                offset = end;
            }
            String suffix = response.streamCompleted
                    ? chatEvent(translation.substring(streamPrefix.length()), null)
                        + chatEvent(null, "stop") + "data: [DONE]\n\n"
                    : "";
            byte[] beginning = prefix.toString().getBytes(StandardCharsets.UTF_8);
            byte[] ending = suffix.getBytes(StandardCharsets.UTF_8);
            OutputStream output = connection.getOutputStream();
            output.write(("HTTP/1.1 200 Mock\r\nContent-Type: text/event-stream; charset=utf-8\r\nContent-Length: "
                    + (beginning.length + ending.length + (response.streamCompleted ? 0 : 128))
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(beginning);
            output.flush();
            response.prefixSent.countDown();
            check(response.finishStream.await(WAIT_MS, TimeUnit.MILLISECONDS), "stream fixture completion is released");
            output.write(ending);
            output.flush();
            response.sent.countDown();
        }

        private static String chatEvent(String text, String reason) throws Exception {
            JSONObject delta = new JSONObject();
            if (text != null) delta.put("content", text);
            return "data: " + new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                    .put("index", 0).put("delta", delta).put("finish_reason", reason == null ? JSONObject.NULL : reason))) + "\n\n";
        }

        static String line(InputStream in) throws IOException {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            int character;
            while ((character = in.read()) != -1) {
                if (character == '\n') return new String(result.toByteArray(), StandardCharsets.US_ASCII).replace("\r", "");
                result.write(character);
                if (result.size() > 8192) throw new IOException("Oversized mock header");
            }
            throw new IOException("Unexpected end of HTTP headers");
        }

        void assertHealthy() {
            Throwable error = failure.get();
            if (error != null) throw new AssertionError("Mock AI server failed", error);
        }

        void releaseAll() {
            synchronized (expected) {
                for (Response response : expected.values()) {
                    response.release.countDown();
                    response.finishStream.countDown();
                }
            }
        }

        @Override public void close() throws IOException {
            closed = true;
            releaseAll();
            socket.close();
            synchronized (clients) { for (Socket client : clients) client.close(); }
        }
    }
}
