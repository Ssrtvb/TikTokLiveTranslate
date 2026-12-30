package com.ssrtvb.tiktoklivetranslate.caption;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.caption.LiveCaptionHistory.Entry;
import com.ssrtvb.tiktoklivetranslate.comment.TranslationReveal;
import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionOptions;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings;
import com.ssrtvb.tiktoklivetranslate.ui.Glyph;

/** One visible room owns the text. Only the panel's geometry survives leaving a room. */
@android.annotation.SuppressLint("ViewConstructor")
public final class LiveCaptionPanel extends FrameLayout {
    enum Mode { LIVE, HISTORY, IDLE, MINI }
    static final int ACCENT = 0xff90ebd7;
    private static final int SECONDARY = 0xffcbd3db;
    static final float CONTROL_ALPHA = .62f;
    private static final String PREFS = "tlt_caption_panel";
    private final ViewGroup root;
    private final SharedPreferences prefs;
    private final float density;
    private final TextView cc, emptyMessage, historyError;
    private final ImageButton pause, collapse, latest;
    private final LinearLayout header, empty;
    private final FrameLayout historyBody;
    private final View grip, outside, handle, waveform, connectingDots;
    private final ListView scroll;
    private final CaptionLines live;
    private final GradientDrawable surface;
    private ValueAnimator surfaceAnimator;
    private final LiveCaptionHistory history;
    private final LiveCaptionLayout geometry;
    private final ViewTreeObserver.OnGlobalLayoutListener relayout = this::updateViewport;
    private final Runnable expire = this::fadeOut;
    private CaptionOptions options = AiTranslationSettings.captions();
    private ValueAnimator modeAnimator;
    private ValueAnimator textAnimator;
    private Mode mode;
    private Entry shown;
    private boolean touching, error, connected;
    private final float[] meter = new float[3];
    private String title;
    private final Runnable pauseToggle;
    private final java.util.function.BooleanSupplier pausedState;
    private boolean ccPending;
    private final Runnable expandCc = this::expandFromCc;

    private void expandFromCc() {
        ccPending = false;
        animateTo(mode == Mode.MINI && history.isEmpty() && !pausedState.getAsBoolean() ? Mode.LIVE : Mode.HISTORY);
    }

    public LiveCaptionPanel(ViewGroup root, String initialStatus) {
        this(root, initialStatus, null, () -> false);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    public LiveCaptionPanel(ViewGroup root, String initialStatus, Runnable pauseToggle,
            java.util.function.BooleanSupplier pausedState) {
        super(root.getContext());
        this.root = root;
        density = getResources().getDisplayMetrics().density;
        prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        title = initialStatus;
        this.pauseToggle = pauseToggle;
        this.pausedState = pausedState == null ? () -> false : pausedState;
        setClickable(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        outside = new View(getContext());
        LiveCaptionGestures.watchOutside(outside, root, () -> mode == Mode.HISTORY, () -> animateTo(Mode.LIVE));
        outside.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        surface = CaptionLines.background(getContext(), options.live.opacity);
        setBackground(surface);
        live = new CaptionLines(getContext(), true);
        live.setOnClickListener(v -> animateTo(Mode.HISTORY));
        addView(live, new LayoutParams(-1, -1));
        cc = new TextView(getContext()) {
            private final Paint bars = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (error || pausedState.getAsBoolean()) return;
                bars.setColor(ACCENT);
                bars.setStrokeWidth(dp(2));
                bars.setStrokeCap(Paint.Cap.ROUND);
                for (int i = 0; i < meter.length; i++) {
                    float half = density * (1 + meter[i] * 6);
                    float x = getWidth() - dp(18 - 4 * i);
                    canvas.drawLine(x, getHeight() / 2f - half, x, getHeight() / 2f + half, bars);
                }
            }
        };
        cc.setTextSize(14);
        cc.setTextColor(0xffffffff);
        cc.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        cc.setGravity(Gravity.CENTER);
        addView(cc, new LayoutParams(-1, -1));

        header = new LinearLayout(getContext());
        header.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        header.setPadding(dp(12), 0, dp(4), 0);
        historyError = label(12, SECONDARY);
        historyError.setMaxLines(2);
        historyError.setEllipsize(TextUtils.TruncateAt.END);
        historyError.setVisibility(GONE);
        header.addView(historyError, new LinearLayout.LayoutParams(0, -2, 1f));
        pause = headerButton();
        pause.setVisibility(pauseToggle == null ? GONE : VISIBLE);
        if (pauseToggle != null) pause.setOnClickListener(view -> pauseToggle.run());
        collapse = headerButton();
        collapse.setImageDrawable(new Glyph(Glyph.Kind.MINUS, SECONDARY, dp(20)));
        collapse.setContentDescription("收起字幕");
        collapse.setOnClickListener(view -> animateTo(Mode.MINI));
        addView(header, new LayoutParams(-1, dp(40)));
        handle = new View(getContext()) {
            private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                mark.setColor(0x99ffffff);
                mark.setStrokeWidth(dp(3));
                mark.setStrokeCap(Paint.Cap.ROUND);
                float centerX = getWidth() / 2f;
                float centerY = dp(12);
                canvas.drawLine(centerX - dp(15), centerY, centerX + dp(15), centerY, mark);
            }
        };
        LayoutParams handleParams = new LayoutParams(dp(76), dp(36), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        handleParams.topMargin = dp(2);
        addView(handle, handleParams);
        handle.setAlpha(.42f);
        handle.setContentDescription("拖动字幕记录");
        handle.setOnClickListener(v -> { });

        scroll = new ListView(getContext());
        // The empty view and real rows share the opening and closing animation.
        historyBody = new FrameLayout(getContext());
        addView(historyBody, new LayoutParams(-1, -1));
        LayoutParams body = new LayoutParams(-1, -1);
        body.topMargin = dp(40);
        body.bottomMargin = dp(28);
        historyBody.addView(scroll, body);
        empty = new LinearLayout(getContext());
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(14), 0, dp(14), 0);
        connectingDots = new CaptionLines.WaitingDots(getContext());
        empty.addView(connectingDots, new LinearLayout.LayoutParams(dp(32), dp(22)));
        waveform = new View(getContext()) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float x = getWidth() / 2f;
                float y = getHeight() / 2f;
                paint.setColor(error ? 0xffffd3a9 : 0xffe1e2e6);
                paint.setStrokeWidth(density * 2.6f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                for (int i = -2; i <= 2; i++) {
                    int distance = Math.abs(i);
                    float level = error ? 0 : meter[2 - distance];
                    float half = density * (1 + (2 - distance) * 1.6f + level * 5);
                    float dx = i * density * 6;
                    canvas.drawLine(x + dx, y - half, x + dx, y + half, paint);
                }
                if (error) {
                    paint.setStrokeWidth(density * 1.6f);
                    canvas.drawLine(x - dp(12), y - dp(9), x + dp(12), y + dp(9), paint);
                }
            }
        };
        empty.addView(waveform, new LinearLayout.LayoutParams(dp(32), dp(22)));
        emptyMessage = label(13, 0xffe1e2e6);
        emptyMessage.setGravity(Gravity.CENTER);
        emptyMessage.setPadding(0, dp(8), 0, 0);
        emptyMessage.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        empty.addView(emptyMessage, new LinearLayout.LayoutParams(-1, -2));
        historyBody.addView(empty, new LayoutParams(-1, -2, Gravity.CENTER));
        latest = new ImageButton(getContext());
        latest.setBackground(null);
        latest.setPadding(0, 0, 0, 0);
        latest.setScaleType(ImageView.ScaleType.CENTER);
        latest.setImageDrawable(new Glyph(Glyph.Kind.CHEVRON_DOWN, SECONDARY, dp(22)));
        latest.setContentDescription("回到最新");
        history = new LiveCaptionHistory(this, scroll, latest, () -> mode == Mode.HISTORY, options);
        geometry = new LiveCaptionLayout(root, this, live, prefs, history::scheduleFollow);
        cc.setOnClickListener(v -> {
            if (pauseToggle == null) {
                expandCc.run();
            } else if (ccPending) {
                removeCallbacks(expandCc);
                ccPending = false;
                pauseToggle.run();
            } else {
                ccPending = true;
                postDelayed(expandCc, android.view.ViewConfiguration.getDoubleTapTimeout());
            }
        });
        // Keep the entire tap target in the footer, clear of text and scroll gestures.
        historyBody.addView(latest, new LayoutParams(dp(64), body.bottomMargin, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        grip = new View(getContext()) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                paint.setColor(0x99dce4ef);
                paint.setStrokeWidth(dp(2));
                paint.setStrokeCap(Paint.Cap.ROUND);
                for (int length = 6; length <= 12; length += 6) {
                    canvas.drawLine(getWidth() - dp(8 + length), getHeight() - dp(8),
                            getWidth() - dp(8), getHeight() - dp(8 + length), paint);
                }
            }
        };
        grip.setContentDescription("拖动调整字幕大小");
        grip.setAlpha(.22f);
        live.setOnTouchListener(new LiveCaptionGestures(this, geometry, false));
        cc.setOnTouchListener(new LiveCaptionGestures(this, geometry, false));
        handle.setOnTouchListener(new LiveCaptionGestures(this, geometry, false));
        grip.setOnTouchListener(new LiveCaptionGestures(this, geometry, true));
        addView(grip, new LayoutParams(dp(32), dp(32), Gravity.BOTTOM | Gravity.END));
        int start = root.getLayoutDirection() == LAYOUT_DIRECTION_RTL ? Gravity.END : Gravity.START;
        root.addView(this, new LayoutParams(1, 1, Gravity.TOP | start));
        root.getViewTreeObserver().addOnGlobalLayoutListener(relayout);
        switchTo(prefs.getBoolean("folded", false) ? Mode.MINI : Mode.LIVE);
        setPaused(this.pausedState.getAsBoolean());
    }

    private ImageButton headerButton() {
        ImageButton button = new ImageButton(getContext());
        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x33ffffff), null, null);
        ripple.setRadius(dp(17));
        button.setBackground(ripple);
        button.setPadding(0, 0, 0, 0);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageTintList(null);
        button.setAlpha(CONTROL_ALPHA);
        header.addView(button, new LinearLayout.LayoutParams(dp(40), -1));
        return button;
    }

    public void setPaused(boolean value) {
        if (pauseToggle == null) return;
        pause.setImageDrawable(new Glyph(value ? Glyph.Kind.PLAY : Glyph.Kind.PAUSE, value ? ACCENT : SECONDARY, dp(20)));
        pause.setAlpha(value ? 1f : CONTROL_ALPHA);
        pause.setContentDescription(value ? "继续字幕" : "暂停字幕");
        cc.setPadding(0, 0, value || error ? 0 : dp(14), 0);
        cc.setText(value ? "CC Ⅱ" : (error ? "CC !" : "CC"));
        cc.setContentDescription((value ? "继续字幕，" : "回看字幕，") + title);
    }

    public void detach() {
        removeCallbacks(expandCc);
        ccPending = false;
        if (surfaceAnimator != null) surfaceAnimator.cancel();
        history.detach();
        historyBody.animate().cancel();
        empty.animate().cancel();
        animate().cancel();
        cancelModeAnimation();
        if (textAnimator != null) {
            ValueAnimator old = textAnimator;
            textAnimator = null;
            old.cancel();
        }
        removeCallbacks(expire);
        root.getViewTreeObserver().removeOnGlobalLayoutListener(relayout);
        removeCallbacks(insetsChanged);
        root.removeView(outside);
        root.removeView(this);
    }

    public void refresh() {
        CaptionOptions next = AiTranslationSettings.captions();
        if (next == options) return;
        boolean modeChanged = !options.mode.equals(next.mode);
        options = next;
        history.refresh(next);
        if (modeChanged) {
            finishReveal();
            shown = history.latestVisible();
        }
        boolean wasFollowing = history.following();
        switchTo(mode);
        history.setFollowing(wasFollowing);
        history.restoreScrollAnchor();
    }

    public void showLevel(float level) {
        if (error || (cc.getVisibility() != VISIBLE && !history.isEmpty())) return;
        // Ignore the same low background noise as the speech segmenter.
        if (level < .037f) level = 0;
        if (meter[0] == level && meter[1] == level && meter[2] == level) return;
        meter[0] = meter[1];
        meter[1] = meter[2];
        meter[2] = level;
        if (cc.getVisibility() == VISIBLE) cc.invalidate();
        if (history.isEmpty() && mode == Mode.HISTORY) waveform.invalidate();
    }

    public void setConnected(boolean ready) {
        connected = ready;
        if (!ready) java.util.Arrays.fill(meter, 0);
        setStatus(ready ? "等待主播说话…" : "正在重新连接…", false);
    }

    public void setRecognizing(boolean pending) {
        if (connected && history.isEmpty()) {
            setStatus(pending ? "正在识别语音…" : "等待主播说话…", false);
        }
    }

    public void recognitionFailed(String message) {
        // A previous request may finish while the stream is reconnecting.
        if (connected) setStatus(message, true);
    }

    void setStatus(String message, boolean failed) {
        title = message;
        error = failed;
        if (history.isEmpty()) {
            boolean loading = !connected && !error && !pausedState.getAsBoolean();
            connectingDots.setVisibility(loading ? VISIBLE : GONE);
            waveform.setVisibility(loading ? GONE : VISIBLE);
            waveform.invalidate();
            if (!TextUtils.equals(emptyMessage.getText(), title)) emptyMessage.setText(title);
        }
        boolean showWarning = failed && !history.isEmpty();
        historyError.setVisibility(showWarning ? VISIBLE : GONE);
        if (showWarning) historyError.setText(message);
        handle.setAlpha(showWarning ? 0f : .42f);
        cc.setPadding(0, 0, error || pausedState.getAsBoolean() ? 0 : dp(14), 0);
        cc.setText(pausedState.getAsBoolean() ? "CC Ⅱ" : (error ? "CC !" : "CC"));
        if (mode == Mode.IDLE && !touching) setAlpha(error ? 1f : .55f);
        cc.setContentDescription((pausedState.getAsBoolean() ? "字幕已暂停，" : mode == Mode.MINI ? "恢复字幕，" : "回看字幕，") + title);
        if (mode == Mode.LIVE && shown == null) render(false);
    }

    private void finishReveal() {
        if (textAnimator != null) {
            if (shown != null && shown.target != null) shown.revealedTarget = shown.target;
            ValueAnimator previous = textAnimator;
            textAnimator = null;
            previous.cancel();
        }
    }

    public void append(long id, String original, boolean translate, String speaker, boolean host) {
        Entry tail = history.tail();
        if (tail != null && id <= tail.id) {
            if (!history.extend(id, original) || shown != tail || touching) return;
            if (mode == Mode.IDLE) switchTo(Mode.LIVE);
            else if (mode == Mode.LIVE) {
                refreshLiveLine();
                scheduleExpiry();
            }
            return;
        }
        boolean showOriginal = !CaptionOptions.TRANSLATED.equals(options.mode);
        if (showOriginal) finishReveal();
        Entry entry = history.append(id, original, translate, speaker, host);
        if (tail == null) {
            if (mode == Mode.HISTORY && ValueAnimator.areAnimatorsEnabled()) {
                empty.animate().alpha(0f).setDuration(200).withEndAction(() -> empty.setVisibility(GONE)).start();
            } else {
                empty.setVisibility(GONE);
            }
        }
        setStatus(translate ? "实时字幕" : "实时转写", false);
        history.changed(true);
        if (showOriginal) {
            FeatureStatus.CAPTION.verified();
            shown = entry;
            reveal(false);
        }
    }

    public boolean finishTranslation(long id, String text) {
        return finishTranslation(id, text, "翻译暂时失败");
    }

    boolean finishTranslation(long id, String text, String failure) {
        Entry entry = history.complete(id, text, failure);
        if (entry == null) return false;
        boolean translatedOnly = CaptionOptions.TRANSLATED.equals(options.mode);
        boolean advance = translatedOnly && (shown == null || entry.id > shown.id);
        if (text.isEmpty() && entry == history.tail()) setStatus(failure, true);
        if (text.isEmpty() || !(advance || shown == entry)) {
            // A late result updates its history row without replaying the latest caption.
            history.changed(false);
            return true;
        }
        finishReveal();
        FeatureStatus.CAPTION.verified();
        shown = entry;
        history.changed(true);
        if (!CaptionOptions.ORIGINAL.equals(options.mode) && AiTranslationSettings.animatedTranslationEnabled()) {
            animateTranslation(entry);
        } else {
            entry.revealedTarget = text;
            reveal(CaptionOptions.BOTH.equals(options.mode));
        }
        return true;
    }

    private void reveal(boolean targetOnly) {
        if (mode == Mode.IDLE && !touching) switchTo(Mode.LIVE);
        else if (mode == Mode.LIVE) {
            render(targetOnly);
            scheduleExpiry();
        }
    }

    private void render(boolean targetOnly) {
        if (touching) return;
        refreshLiveLine();
        View entering = targetOnly ? live.target : live;
        entering.animate().cancel();
        entering.setTranslationY(dp(8));
        entering.setAlpha(0f);
        entering.animate().alpha(1f).translationY(0).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void animateTranslation(Entry entry) {
        String value = entry.target == null ? "" : entry.target;
        int duration = AiTranslationSettings.revealDurationMillis();
        TranslationReveal.Plan plan = new TranslationReveal.Plan(value, AiTranslationSettings.revealByCharacter());
        entry.revealedTarget = "";
        if (mode == Mode.IDLE && !touching) switchTo(Mode.LIVE);
        removeCallbacks(expire);
        if (mode == Mode.LIVE) {
            render(false);
        }
        ValueAnimator animator = ValueAnimator.ofInt(0, Math.max(1, duration));
        textAnimator = animator;
        animator.setDuration(Math.max(1, duration));
        animator.addUpdateListener(valueAnimator -> {
            if (shown != entry) return;
            int elapsed = (int) valueAnimator.getAnimatedValue();
            int end = plan.endAt(elapsed, duration);
            int length = Math.max(0, Math.min(end, value.length()));
            if (entry.revealedTarget.length() == length) return;
            entry.revealedTarget = value.substring(0, length);
            refreshRevealedText();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (textAnimator != animator) return;
                textAnimator = null;
                if (shown == entry) {
                    entry.revealedTarget = value;
                    refreshRevealedText();
                    scheduleExpiry();
                }
            }
        });
        animator.start();
    }

    private void refreshRevealedText() {
        if (mode == Mode.LIVE && !touching) refreshLiveLine();
        history.notifyDataSetChanged();
    }

    void refreshLiveLine() {
        if (shown == null) live.status(options, title);
        else shown.bind(live, options, true, true);
        place();
    }

    private void scheduleExpiry() {
        removeCallbacks(expire);
        animate().cancel();
        setAlpha(1f);
        if (!touching && mode == Mode.LIVE && textAnimator == null) {
            postDelayed(expire, options.seconds * 1000L);
        }
    }

    private void fadeOut() {
        if (mode == Mode.LIVE && !touching) animateTo(Mode.IDLE, false);
    }

    private void animateTo(Mode next) { animateTo(next, true); }

    private void cancelModeAnimation() {
        if (modeAnimator != null) {
            ValueAnimator old = modeAnimator;
            modeAnimator = null;
            old.cancel();
        }
    }

    private void animateTo(Mode next, boolean haptic) {
        if (mode == next) return;
        if (haptic) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        cancelModeAnimation();
        Mode previous = mode;
        int startWidth = getWidth(), startHeight = getHeight();
        float startX = getTranslationX(), startY = getTranslationY();
        switchTo(next);
        ViewGroup.LayoutParams raw = getLayoutParams();
        if (!(raw instanceof LayoutParams) || startWidth < 2 || startHeight < 2) return;
        LayoutParams params = (LayoutParams) raw;
        int endWidth = params.width, endHeight = params.height;
        if (endWidth < 2 || endHeight < 2) return;
        final float targetX = getTranslationX(), targetY = getTranslationY();
        params.width = startWidth;
        params.height = startHeight;
        setLayoutParams(params);
        setTranslationX(startX);
        setTranslationY(startY);
        setAlpha(.86f);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        modeAnimator = animator;
        animator.setDuration(260);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(value -> {
            float progress = (float) value.getAnimatedValue();
            LayoutParams current = (LayoutParams) getLayoutParams();
            current.width = Math.round(startWidth + (endWidth - startWidth) * progress);
            current.height = Math.round(startHeight + (endHeight - startHeight) * progress);
            setLayoutParams(current);
            setTranslationX(startX + (targetX - startX) * progress);
            setTranslationY(startY + (targetY - startY) * progress);
            setAlpha(.86f + .14f * progress);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (modeAnimator != animator) return;
                LayoutParams current = (LayoutParams) getLayoutParams();
                current.width = endWidth;
                current.height = endHeight;
                setLayoutParams(current);
                setTranslationX(targetX);
                setTranslationY(targetY);
                setAlpha(1f);
                modeAnimator = null;
                if (mode == Mode.LIVE) place();
                // The opening frames can be shorter than the list's header and footer.
                history.finishOpening();
            }
        });
        View outgoing = contentFor(previous);
        View incoming = contentFor(next);
        if (outgoing != incoming) {
            outgoing.setVisibility(VISIBLE);
            outgoing.setAlpha(1f);
            outgoing.animate().alpha(0f).setDuration(200).setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> outgoing.setVisibility(GONE)).start();
            incoming.animate().cancel();
            incoming.setAlpha(0f);
            incoming.animate().alpha(1f).setDuration(240).setInterpolator(new DecelerateInterpolator()).start();
        }
        animator.start();
    }

    private View contentFor(Mode state) {
        if (state == Mode.HISTORY) return historyBody;
        return state == Mode.LIVE ? live : cc;
    }

    private void switchTo(Mode next) {
        Mode previous = mode;
        if (mode == Mode.MINI || next == Mode.MINI) prefs.edit().putBoolean("folded", next == Mode.MINI).apply();
        mode = next;
        touching = false;
        boolean card = mode == Mode.HISTORY;
        if (card && outside.getParent() == null) root.addView(outside, root.indexOfChild(this), new LayoutParams(-1, -1));
        if (!card) root.removeView(outside);
        header.setVisibility(card ? VISIBLE : GONE);
        handle.setVisibility(card ? VISIBLE : GONE);
        if (previous != next) history.resetLatestButton();
        // Reset interrupted fades before reusing any of the three surfaces.
        live.animate().cancel();
        historyBody.animate().cancel();
        cc.animate().cancel();
        contentFor(next).setAlpha(1f);
        historyBody.setVisibility(card ? VISIBLE : GONE);
        grip.setVisibility(card ? VISIBLE : GONE);
        live.setVisibility(mode == Mode.LIVE ? VISIBLE : GONE);
        cc.setVisibility(card || mode == Mode.LIVE ? GONE : VISIBLE);
        updateBackground(false, previous != null && previous != next);
        geometry.loadGeometry();
        scheduleExpiry();
        setStatus(title, error);
        if (mode == Mode.LIVE && shown != null) render(false);
        else place();
        if (previous != next && (next == Mode.HISTORY || next == Mode.LIVE)) history.setFollowing(true);
        history.changed(true);
    }

    private void updateBackground(boolean dragging, boolean animate) {
        int opacity = mode == Mode.HISTORY ? options.history.opacity : mode == Mode.LIVE ? options.live.opacity : 60;
        int alpha = Math.round((dragging ? Math.min(40, opacity) : opacity) * 2.55f);
        if (surfaceAnimator != null) surfaceAnimator.cancel();
        if (!animate || surface.getAlpha() == alpha || !ValueAnimator.areAnimatorsEnabled()) {
            surface.setAlpha(alpha);
            return;
        }
        surfaceAnimator = ValueAnimator.ofInt(surface.getAlpha(), alpha);
        surfaceAnimator.setDuration(dragging ? 120 : 240);
        surfaceAnimator.addUpdateListener(value -> surface.setAlpha((int) value.getAnimatedValue()));
        surfaceAnimator.start();
    }

    private TextView label(int size, int color) {
        TextView text = new TextView(getContext());
        text.setTextColor(color);
        text.setTextSize(size);
        text.setIncludeFontPadding(false);
        text.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        return text;
    }

    private int dp(int value) { return Math.round(density * value); }

    private final Runnable insetsChanged = this::updateViewport;

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        removeCallbacks(insetsChanged);
        post(insetsChanged);
        return super.onApplyWindowInsets(insets);
    }

    public void setComposerTop(int screenY) {
        if (geometry.setComposerTop(screenY)) updateViewport();
    }

    private void updateViewport() {
        if (mode == null || getParent() == null || !geometry.readViewport()) return;
        if (modeAnimator != null) modeAnimator.end();
        if (!history.following()) history.rememberScrollAnchor();
        geometry.placeInBounds(mode);
        history.restoreScrollAnchor();
    }

    void place() {
        if (modeAnimator != null) return;
        geometry.readViewport();
        geometry.placeInBounds(mode);
    }

    boolean isLive() { return mode == Mode.LIVE; }

    void beginTouch() {
        cancelModeAnimation();
        touching = true;
        removeCallbacks(expire);
        animate().cancel();
        setAlpha(1f);
    }

    void beginDrag() {
        updateBackground(true, true);
    }

    void endTouch(boolean moving) {
        touching = false;
        if (moving) updateBackground(false, true);
        scheduleExpiry();
    }
}
