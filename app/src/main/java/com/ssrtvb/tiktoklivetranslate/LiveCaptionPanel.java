package com.ssrtvb.tiktoklivetranslate;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.AbsListView;
import android.widget.BaseAdapter;

import com.ssrtvb.tiktoklivetranslate.AiTranslationSettings.CaptionOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import android.widget.TextView;

import java.util.Collections;

/** One visible room owns the text. Only the panel's geometry survives leaving a room. */
@android.annotation.SuppressLint("ViewConstructor")
final class LiveCaptionPanel extends FrameLayout {
    private enum Mode { LIVE, HISTORY, IDLE, MINI }
    private static final int ACCENT = 0xff90ebd7;
    private static final int SECONDARY = 0xffcbd3db;
    private static final float CONTROL_ALPHA = .62f;
    private static final String PREFS = "tlt_caption_panel";
    private final ViewGroup root;
    private final SharedPreferences prefs;
    private final float density;
    private final TextView collapse, cc, emptyMessage, historyError;
    private final ImageButton latest;
    private final LinearLayout header, empty;
    private final FrameLayout historyBody;
    private final View grip, outside, handle, waveform, connectingDots;
    private final ListView scroll;
    private final CaptionLines live;
    private final GradientDrawable surface;
    private ValueAnimator surfaceAnimator;
    private final Rect bounds = new Rect();
    private final ArrayList<Entry> history = new ArrayList<>();
    private final HistoryAdapter adapter = new HistoryAdapter();
    private final Map<String, Integer> speakerColors = new HashMap<>();
    private final Rect viewport = new Rect();
    private final int[] location = new int[2];
    private final ViewTreeObserver.OnGlobalLayoutListener relayout = this::updateViewport;
    private int composerTop = Integer.MAX_VALUE;
    private int fullBottom;
    private boolean landscape;
    private final Runnable expire = this::fadeOut;
    private final Runnable follow = this::scrollToLatest;
    private CaptionOptions options = AiTranslationSettings.captions();
    private ValueAnimator modeAnimator;
    private ValueAnimator textAnimator;
    private Mode mode;
    private Entry shown;
    private boolean following = true, touching, error, connected;
    private Entry scrollAnchor;
    private int scrollAnchorTop;
    private final float[] meter = new float[3];
    private String title;
    private int preferredWidth, preferredHeight;
    private float anchorX, anchorY;

    static void resetGeometry(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    LiveCaptionPanel(ViewGroup root, String initialStatus) {
        super(root.getContext());
        this.root = root;
        density = getResources().getDisplayMetrics().density;
        prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        title = initialStatus;
        setClickable(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        outside = new View(getContext());
        outside.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && mode == Mode.HISTORY) {
                v.post(() -> animateTo(Mode.LIVE));
            }
            return false;
        });
        outside.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        surface = CaptionLines.background(getContext(), options.opacity);
        setBackground(surface);
        live = new CaptionLines(getContext(), true);
        live.setOnClickListener(v -> animateTo(Mode.HISTORY));
        live.setOnTouchListener(new Drag(false));
        addView(live, new LayoutParams(-1, -1));
        cc = new TextView(getContext()) {
            private final Paint bars = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (error) return;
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
        cc.setOnClickListener(v -> animateTo(mode == Mode.MINI
                ? (history.isEmpty() ? Mode.LIVE : Mode.HISTORY) : Mode.HISTORY));
        cc.setOnTouchListener(new Drag(false));
        addView(cc, new LayoutParams(-1, -1));

        header = new LinearLayout(getContext());
        header.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        header.setPadding(dp(12), 0, dp(4), 0);
        historyError = label(12, SECONDARY);
        historyError.setMaxLines(2);
        historyError.setEllipsize(TextUtils.TruncateAt.END);
        historyError.setVisibility(GONE);
        header.addView(historyError, new LinearLayout.LayoutParams(0, -2, 1f));
        collapse = label(22, SECONDARY);
        collapse.setText("−");
        collapse.setContentDescription("收起字幕");
        collapse.setGravity(Gravity.CENTER);
        collapse.setAlpha(CONTROL_ALPHA);
        collapse.setOnClickListener(view -> animateTo(Mode.MINI));
        header.addView(collapse, new LinearLayout.LayoutParams(dp(40), -1));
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
        handle.setContentDescription("拖动字幕记录，双击恢复默认位置和大小");
        handle.setOnClickListener(v -> { });
        handle.setOnTouchListener(new Drag(false));

        scroll = new ListView(getContext());
        scroll.setStackFromBottom(true);
        scroll.setTranscriptMode(AbsListView.TRANSCRIPT_MODE_ALWAYS_SCROLL);
        scroll.setDivider(null);
        scroll.setSelector(new android.graphics.drawable.ColorDrawable(0));
        scroll.setAdapter(adapter);
        scroll.setOnScrollListener(new AbsListView.OnScrollListener() {
            private boolean browsing;
            @Override public void onScrollStateChanged(AbsListView list, int state) {
                browsing = state != SCROLL_STATE_IDLE;
                updateFollow();
            }
            @Override public void onScroll(AbsListView list, int first, int count, int total) {
                if (browsing || !following) {
                    updateFollow();
                    if (!following) rememberScrollAnchor();
                }
            }
            private void updateFollow() {
                if (mode != Mode.HISTORY || scroll.getChildCount() == 0) return;
                setFollowing(!scroll.canScrollVertically(1));
            }
        });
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
        latest.setOnClickListener(view -> {
            if (mode != Mode.HISTORY || following) return;
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            setFollowing(true);
            scrollToLatest();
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
        grip.setOnTouchListener(new Drag(true));
        // Near the edge Android's Back gesture can otherwise dismiss the whole LIVE room.
        if (Build.VERSION.SDK_INT >= 29) {
            grip.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, dp(32), dp(32))));
        }
        addView(grip, new LayoutParams(dp(32), dp(32), Gravity.BOTTOM | Gravity.END));
        int start = root.getLayoutDirection() == LAYOUT_DIRECTION_RTL ? Gravity.END : Gravity.START;
        root.addView(this, new LayoutParams(1, 1, Gravity.TOP | start));
        root.getViewTreeObserver().addOnGlobalLayoutListener(relayout);
        landscape = isLandscape();
        switchTo(prefs.getBoolean("folded", false) ? Mode.MINI : Mode.LIVE);
    }

    void detach() {
        if (surfaceAnimator != null) surfaceAnimator.cancel();
        latest.animate().cancel();
        historyBody.animate().cancel();
        empty.animate().cancel();
        animate().cancel();
        if (modeAnimator != null) {
            ValueAnimator old = modeAnimator;
            modeAnimator = null;
            old.cancel();
        }
        if (textAnimator != null) {
            ValueAnimator old = textAnimator;
            textAnimator = null;
            old.cancel();
        }
        removeCallbacks(follow);
        removeCallbacks(expire);
        root.getViewTreeObserver().removeOnGlobalLayoutListener(relayout);
        removeCallbacks(insetsChanged);
        root.removeView(outside);
        root.removeView(this);
    }

    void refresh() {
        CaptionOptions next = AiTranslationSettings.captions();
        if (next == options) return;
        boolean modeChanged = !options.mode.equals(next.mode);
        options = next;
        trim();
        if (modeChanged) {
            finishReveal();
            shown = null;
            for (int i = history.size() - 1; i >= 0; i--) {
                Entry entry = history.get(i);
                if (!CaptionOptions.TRANSLATED.equals(options.mode) || !TextUtils.isEmpty(entry.target)) {
                    shown = entry;
                    break;
                }
            }
        }
        boolean wasFollowing = following;
        switchTo(mode);
        setFollowing(wasFollowing);
        if (mode == Mode.HISTORY && !following) restoreScrollAnchor();
    }

    void showLevel(float level) {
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

    void setConnected(boolean ready) {
        connected = ready;
        if (!ready) java.util.Arrays.fill(meter, 0);
        setStatus(ready ? "等待主播说话…" : "正在重新连接…", false);
    }

    void setRecognizing(boolean pending) {
        if (connected && history.isEmpty()) {
            setStatus(pending ? "正在识别语音…" : "等待主播说话…", false);
        }
    }

    void recognitionFailed(String message) {
        // A previous request may finish while the stream is reconnecting.
        if (connected) setStatus(message, true);
    }

    void setStatus(String message, boolean failed) {
        title = message;
        error = failed;
        if (history.isEmpty()) {
            boolean loading = !connected && !error;
            connectingDots.setVisibility(loading ? VISIBLE : GONE);
            waveform.setVisibility(loading ? GONE : VISIBLE);
            waveform.invalidate();
            if (!TextUtils.equals(emptyMessage.getText(), title)) emptyMessage.setText(title);
        }
        boolean showWarning = failed && !history.isEmpty();
        historyError.setVisibility(showWarning ? VISIBLE : GONE);
        if (showWarning) historyError.setText(message);
        handle.setAlpha(showWarning ? 0f : .42f);
        cc.setPadding(0, 0, error ? 0 : dp(14), 0);
        cc.setText(error ? "CC !" : "CC");
        if (mode == Mode.IDLE && !touching) setAlpha(error ? 1f : .55f);
        cc.setContentDescription((mode == Mode.MINI ? "恢复字幕，" : "回看字幕，") + title);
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

    void append(long id, String original, boolean translate, String speaker, boolean host) {
        Entry tail = history.isEmpty() ? null : history.get(history.size() - 1);
        if (tail != null && id <= tail.id) {
            // A continuation grows the pending line. A failed translation (empty target) is final too.
            if (id < tail.id || tail.target != null || original.length() <= tail.source.length()) return;
            rememberScrollAnchor();
            tail.source = original;
            changed(false);
            if (shown != tail || touching) return;
            if (mode == Mode.IDLE) switchTo(Mode.LIVE);
            else if (mode == Mode.LIVE) {
                bindLine(live, tail, true);
                place();
                scheduleExpiry();
            }
            return;
        }
        rememberScrollAnchor();
        boolean showOriginal = !CaptionOptions.TRANSLATED.equals(options.mode);
        if (showOriginal) finishReveal();
        Entry entry = new Entry(id, original, translate, speaker, colorForSpeaker(speaker, host));
        history.add(entry);
        if (tail == null) {
            if (mode == Mode.HISTORY && ValueAnimator.areAnimatorsEnabled()) {
                empty.animate().alpha(0f).setDuration(200).withEndAction(() -> empty.setVisibility(GONE)).start();
            } else {
                empty.setVisibility(GONE);
            }
        }
        trim();
        setStatus(translate ? "实时字幕" : "实时转写", false);
        changed(true);
        if (showOriginal) {
            shown = entry;
            reveal(false);
        }
    }

    void finishTranslation(long id, String text) {
        finishTranslation(id, text, "翻译暂时失败");
    }

    void finishTranslation(long id, String text, String failure) {
        if (history.isEmpty()) return;
        // IDs are consecutive within this room and trimming only removes a prefix.
        long index = id - history.get(0).id;
        if (index < 0 || index >= history.size()) return;
        Entry entry = history.get((int) index);
        if (entry.id != id || !entry.translate || entry.target != null) return;
        rememberScrollAnchor();
        entry.target = text;
        boolean newest = index == history.size() - 1;
        boolean translatedOnly = CaptionOptions.TRANSLATED.equals(options.mode);
        boolean advance = translatedOnly && (shown == null || entry.id > shown.id);
        if (text.isEmpty()) {
            entry.failure = failure;
            if (newest) setStatus(failure, true);
        }
        if (text.isEmpty() || !(advance || shown == entry)) {
            // A late result updates its history row without replaying the latest caption.
            changed(false);
            return;
        }
        finishReveal();
        shown = entry;
        changed(true);
        if (!CaptionOptions.ORIGINAL.equals(options.mode) && AiTranslationSettings.animatedTranslationEnabled()) {
            animateTranslation(entry);
        } else {
            entry.revealedTarget = text;
            reveal(CaptionOptions.BOTH.equals(options.mode));
        }
    }

    private void trim() {
        int extra = history.size() - options.limit;
        if (extra > 0) history.subList(0, extra).clear();
    }

    private void changed(boolean animateLatest) {
        adapter.notifyDataSetChanged();
        if (mode != Mode.HISTORY) return;
        if (!following) post(this::restoreScrollAnchor);
        else if (animateLatest) scheduleFollow();
        else scroll.setSelection(history.size() - 1);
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
        bindLine(live, shown, true);
        place();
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
            if (mode == Mode.LIVE && !touching) {
                bindLine(live, entry, true);
                place();
            }
            adapter.notifyDataSetChanged();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (textAnimator != animator) return;
                textAnimator = null;
                if (shown == entry) {
                    entry.revealedTarget = value;
                    if (mode == Mode.LIVE && !touching) {
                        bindLine(live, entry, true);
                        place();
                    }
                    adapter.notifyDataSetChanged();
                    scheduleExpiry();
                }
            }
        });
        animator.start();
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

    private void animateTo(Mode next, boolean haptic) {
        if (mode == next) return;
        if (haptic) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        if (modeAnimator != null) {
            ValueAnimator old = modeAnimator;
            modeAnimator = null;
            old.cancel();
        }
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
                if (mode == Mode.HISTORY && following && !history.isEmpty()) scroll.setSelection(history.size() - 1);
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
        if (previous != next) {
            latest.animate().cancel();
            latest.setVisibility(INVISIBLE);
            latest.setAlpha(0f);
            latest.setClickable(false);
        }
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
        loadGeometry();
        scheduleExpiry();
        setStatus(title, error);
        if (mode == Mode.LIVE && shown != null) render(false);
        else place();
        if (previous != next && (next == Mode.HISTORY || next == Mode.LIVE)) setFollowing(true);
        changed(true);
    }

    private void updateBackground(boolean dragging, boolean animate) {
        int opacity = mode == Mode.HISTORY ? options.historyOpacity : mode == Mode.LIVE ? options.opacity : 60;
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

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private String orientationKey() { return landscape ? "land_" : ""; }

    private void loadGeometry() {
        String key = orientationKey();
        // A previous installation may only have a saved live or CC position.
        String position = key;
        if (!prefs.contains(key + "vertical")) {
            position = key + (prefs.contains(key + "live_vertical") ? "live_" : "cc_");
        }
        anchorX = prefs.getFloat(position + "horizontal", .5f);
        anchorY = prefs.getFloat(position + "vertical", .59f);
        preferredWidth = dp(prefs.getInt(key + "width", 0));
        preferredHeight = dp(prefs.getInt(key + "height", 196));
    }

    private void scheduleFollow() {
        if (!following || mode != Mode.HISTORY) return;
        removeCallbacks(follow);
        post(follow);
    }

    private void scrollToLatest() {
        if (following && mode == Mode.HISTORY && !history.isEmpty()) {
            scroll.setSelection(history.size() - 1);
            scroll.post(() -> {
                if (!following || mode != Mode.HISTORY || scroll.getChildCount() == 0) return;
                int index = scroll.getLastVisiblePosition() - scroll.getFirstVisiblePosition();
                if (index < 0 || index >= scroll.getChildCount()) return;
                View newest = scroll.getChildAt(index);
                newest.setTranslationY(dp(8));
                newest.setAlpha(0f);
                newest.animate().translationY(0).alpha(1f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    private void setFollowing(boolean value) {
        if (following == value) return;
        following = value;
        if (mode == Mode.HISTORY) {
            latest.animate().cancel();
            latest.setClickable(!following);
            if (!following) {
                latest.setVisibility(VISIBLE);
                latest.animate().alpha(CONTROL_ALPHA).setDuration(180).start();
            } else if (latest.getVisibility() == VISIBLE) {
                latest.animate().alpha(0f).setDuration(140)
                        .withEndAction(() -> latest.setVisibility(INVISIBLE)).start();
            }
        }
        scroll.setTranscriptMode(value ? AbsListView.TRANSCRIPT_MODE_ALWAYS_SCROLL : AbsListView.TRANSCRIPT_MODE_DISABLED);
        for (int i = 0; i < scroll.getChildCount(); i++) {
            View row = scroll.getChildAt(i);
            row.animate().cancel();
            row.setTranslationY(0);
            row.setAlpha(rowAlpha(scroll.getFirstVisiblePosition() + i));
        }
    }

    private float rowAlpha(int position) {
        return !following || position == history.size() - 1 ? 1f : CaptionLines.HISTORY_ALPHA;
    }

    private void rememberScrollAnchor() {
        if (mode != Mode.HISTORY || scroll.getChildCount() == 0) return;
        int first = scroll.getFirstVisiblePosition();
        if (first < 0 || first >= history.size()) return;
        scrollAnchor = history.get(first);
        scrollAnchorTop = scroll.getChildAt(0).getTop();
    }

    private void restoreScrollAnchor() {
        if (mode != Mode.HISTORY || following || history.isEmpty()) return;
        int index = scrollAnchor == null ? -1 : history.indexOf(scrollAnchor);
        if (index < 0) {
            index = 0;
            scrollAnchor = history.get(0);
            scrollAnchorTop = 0;
        }
        final int position = index;
        final int offset = scrollAnchorTop;
        scroll.setSelectionFromTop(position, offset);
        scroll.post(() -> {
            if (mode == Mode.HISTORY && !following && !scroll.canScrollVertically(1)) {
                setFollowing(true);
            }
        });
    }

    private static final class Entry {
        final long id;
        final String speaker;
        final boolean translate;
        final int speakerColor;
        String source;
        String target;
        String revealedTarget;
        String failure;
        Entry(long id, String source, boolean translate, String speaker, int speakerColor) {
            this.id = id;
            this.source = source;
            this.translate = translate;
            this.speaker = speaker;
            this.speakerColor = speakerColor;
        }
    }

    private final class HistoryAdapter extends BaseAdapter {
        @Override public int getCount() { return history.size(); }
        @Override public Entry getItem(int position) { return history.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }
        @Override public boolean isEnabled(int position) { return false; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            CaptionLines line = recycled instanceof CaptionLines ? (CaptionLines) recycled : new CaptionLines(getContext(), false);
            Entry entry = getItem(position);
            if (line.getTag() != entry || position != history.size() - 1) {
                line.animate().cancel();
                line.setTranslationY(0);
                line.setAlpha(rowAlpha(position));
                line.setTag(entry);
            }
            boolean showSpeaker = !TextUtils.isEmpty(entry.speaker)
                    && (position == 0 || !entry.speaker.equals(getItem(position - 1).speaker));
            bindLine(line, entry, showSpeaker);
            return line;
        }
    }

    private void bindLine(CaptionLines line, Entry entry, boolean showSpeaker) {
        if (entry == null) {
            line.status(options, title);
            return;
        }
        String translation = entry.revealedTarget == null ? entry.target : entry.revealedTarget;
        if (entry.target != null && entry.target.isEmpty()) {
            translation = line == live ? null : entry.failure;
        }
        line.bind(options, showSpeaker ? entry.speaker : null, entry.speakerColor, entry.source,
                translation, entry.translate && entry.target == null);
    }

    private int colorForSpeaker(String speaker, boolean host) {
        if (TextUtils.isEmpty(speaker)) return ACCENT;
        if (host) return CaptionLines.HOST;
        String name = speaker.startsWith("可能是 ") ? speaker.substring("可能是 ".length()) : speaker;
        return speakerColors.computeIfAbsent(name,
                key -> CaptionLines.GUESTS[speakerColors.size() % CaptionLines.GUESTS.length]);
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

    void setComposerTop(int screenY) {
        if (composerTop == screenY) return;
        composerTop = screenY;
        updateViewport();
    }

    private void updateViewport() {
        if (mode == null || getParent() == null || !readViewport()) return;
        if (modeAnimator != null) modeAnimator.end();
        if (mode == Mode.HISTORY && !following) rememberScrollAnchor();
        placeInBounds();
        if (mode == Mode.HISTORY && !following) restoreScrollAnchor();
    }

    // Read the visible frame even when a fullscreen host keeps its root at the same size.
    private boolean readViewport() {
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return false;
        boolean rotated = landscape != isLandscape();
        if (rotated) {
            landscape = isLandscape();
            fullBottom = 0;
            loadGeometry();
        }
        root.getLocationOnScreen(location);
        root.getWindowVisibleDisplayFrame(viewport);
        viewport.offset(-location[0], -location[1]);
        if (!viewport.intersect(0, 0, root.getWidth(), root.getHeight())) {
            viewport.set(0, 0, root.getWidth(), root.getHeight());
        }
        int rootTop = location[1];
        int rootLeft = location[0];
        WindowInsets insets = root.getRootWindowInsets();
        boolean keyboard = false;
        if (Build.VERSION.SDK_INT >= 30 && insets != null) {
            View window = root.getRootView();
            window.getLocationOnScreen(location);
            int x = location[0] - rootLeft, y = location[1] - rootTop;
            // Back gestures start at the sides, but do not obscure a caption dragged there.
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            android.graphics.Insets gestures = insets.getInsets(WindowInsets.Type.systemGestures());
            keyboard = insets.isVisible(WindowInsets.Type.ime());
            int top = y + Math.max(safe.top, gestures.top);
            int bottom = y + window.getHeight() - Math.max(safe.bottom, gestures.bottom);
            if (!viewport.intersect(x + safe.left, top, x + window.getWidth() - safe.right, bottom)) return false;
        }
        viewport.inset(dp(2), dp(6));
        int previousBottom = fullBottom;
        if (fullBottom == 0 || (!keyboard && composerTop == Integer.MAX_VALUE)) fullBottom = viewport.bottom;
        if (composerTop != Integer.MAX_VALUE && composerTop - rootTop >= viewport.top + dp(46)) {
            viewport.bottom = Math.min(viewport.bottom, composerTop - rootTop - dp(6));
        }
        if (viewport.width() < dp(80) || viewport.height() < dp(40)) return false;
        if (!rotated && viewport.equals(bounds) && previousBottom == fullBottom) return false;
        bounds.set(viewport);
        return true;
    }

    private void place() {
        if (modeAnimator != null) return;
        readViewport();
        placeInBounds();
    }

    private void placeInBounds() {
        if (bounds.isEmpty()) return;
        int width, height;
        // Reserve room to drag even long lines, without narrowing a user-sized history card.
        int defaultWidth = Math.min(bounds.width(), Math.max(dp(224), bounds.width() - dp(80)));
        if (mode == Mode.HISTORY) {
            int expandedWidth = preferredWidth > 0 ? preferredWidth : Math.min(dp(560), defaultWidth);
            width = Math.min(bounds.width(), Math.max(dp(224), expandedWidth));
            height = Math.min(bounds.height(), Math.max(dp(120), preferredHeight));
        } else if (mode == Mode.LIVE) {
            live.measure(MeasureSpec.makeMeasureSpec(Math.min(dp(600), defaultWidth), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(bounds.height(), MeasureSpec.AT_MOST));
            width = live.getMeasuredWidth();
            height = live.getMeasuredHeight();
        } else {
            width = dp(60);
            height = dp(36);
        }
        // All surfaces grow from one bottom center. Clamping for a wide card or the IME
        // must not move that point when the smaller surface returns.
        int left = bounds.left + Math.round(bounds.width() * anchorX - width / 2f);
        int top = bounds.top + Math.round((fullBottom - bounds.top) * anchorY) - height;
        position(left, top, width, height);
    }

    private void position(int left, int top, int width, int height) {
        width = Math.min(bounds.width(), Math.max(1, width));
        height = Math.min(bounds.height(), Math.max(1, height));
        left = Math.max(bounds.left, Math.min(bounds.right - width, left));
        top = Math.max(bounds.top, Math.min(bounds.bottom - height, top));
        LayoutParams params = (LayoutParams) getLayoutParams();
        if (params.width != width || params.height != height) {
            params.width = width;
            params.height = height;
            setLayoutParams(params);
            scheduleFollow();
        }
        setTranslationX(left);
        setTranslationY(top);
    }

    private final class Drag implements OnTouchListener {
        private final boolean resize;
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float downX, downY;
        private int left, top, width, height;
        private boolean moving, movedBeforeHold;
        private long lastHandleTap;

        Drag(boolean resize) { this.resize = resize; }

        private void saveGeometry() {
            LayoutParams params = (LayoutParams) getLayoutParams();
            int x = Math.round(getTranslationX()), y = Math.round(getTranslationY());
            // Preserve docked edges across size changes, and leave a temporarily
            // clamped axis alone when dragging along the other one.
            if (x != left || width != params.width) {
                if (x == bounds.left) anchorX = 0f;
                else if (x + params.width == bounds.right) anchorX = 1f;
                else anchorX = (x - bounds.left + params.width / 2f) / bounds.width();
            }
            if (y != top || height != params.height) {
                anchorY = y == bounds.top ? 0f : (float) (y - bounds.top + params.height) / (fullBottom - bounds.top);
            }
            String key = orientationKey();
            SharedPreferences.Editor edit = prefs.edit().putFloat(key + "horizontal", anchorX)
                    .putFloat(key + "vertical", anchorY);
            if (resize) {
                preferredWidth = params.width;
                preferredHeight = params.height;
                edit.putInt(key + "width", Math.round(preferredWidth / density))
                        .putInt(key + "height", Math.round(preferredHeight / density));
            }
            edit.apply();
        }

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (modeAnimator != null) {
                        ValueAnimator old = modeAnimator;
                        modeAnimator = null;
                        old.cancel();
                    }
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                    downX = event.getRawX();
                    downY = event.getRawY();
                    left = Math.round(getTranslationX());
                    top = Math.round(getTranslationY());
                    width = getWidth();
                    height = getHeight();
                    moving = movedBeforeHold = false;
                    touching = true;
                    removeCallbacks(expire);
                    animate().cancel();
                    setAlpha(1f);
                    if (resize) view.animate().alpha(1f).setDuration(100).start();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - downX);
                    int dy = Math.round(event.getRawY() - downY);
                    if (!moving && Math.abs(dx) < slop && Math.abs(dy) < slop) return true;
                    if (mode == Mode.LIVE && event.getEventTime() - event.getDownTime()
                            < ViewConfiguration.getLongPressTimeout()) {
                        movedBeforeHold = true;
                        return true;
                    }
                    if (!moving) updateBackground(true, true);
                    moving = true;
                    if (view == handle) lastHandleTap = 0;
                    if (resize) {
                        position(left, top, Math.min(bounds.right - left, Math.max(dp(224), width + dx)),
                                Math.min(bounds.bottom - top, Math.max(dp(120), height + dy)));
                    } else {
                        position(left + dx, top + dy, width, height);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    touching = false;
                    if (moving) updateBackground(false, true);
                    scheduleExpiry();
                    if (resize) view.animate().alpha(.22f).setDuration(280).start();
                    if (!moving) {
                        if (!resize && !movedBeforeHold) {
                            view.performClick();
                            if (view == handle) {
                                long now = event.getEventTime();
                                if (lastHandleTap > 0 && now - lastHandleTap <= ViewConfiguration.getDoubleTapTimeout()) {
                                    resetCurrentGeometry();
                                    lastHandleTap = 0;
                                } else lastHandleTap = now;
                            }
                        }
                        else if (mode == Mode.LIVE) {
                            bindLine(live, shown, true);
                            place();
                        }
                        return true;
                    }
                    saveGeometry();
                    if (mode == Mode.LIVE) {
                        bindLine(live, shown, true);
                        place();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    touching = false;
                    if (moving) updateBackground(false, true);
                    scheduleExpiry();
                    if (resize) view.animate().alpha(.22f).setDuration(280).start();
                    place();
                    return true;
                default:
                    return true;
            }
        }
    }

    private void resetCurrentGeometry() {
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        String key = orientationKey();
        prefs.edit().remove(key + "horizontal").remove(key + "vertical")
                .remove(key + "live_horizontal").remove(key + "live_vertical")
                .remove(key + "cc_horizontal").remove(key + "cc_vertical")
                .remove(key + "width").remove(key + "height").apply();
        loadGeometry();
        place();
    }
}
