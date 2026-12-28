package com.ssrtvb.tiktoklivetranslate.caption;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ListView;

import com.ssrtvb.tiktoklivetranslate.comment.LiveTranslation;
import com.ssrtvb.tiktoklivetranslate.settings.AiTranslationSettings.CaptionOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static android.view.View.INVISIBLE;
import static android.view.View.VISIBLE;

/** Room-local transcript, list binding and browsing position. */
final class LiveCaptionHistory extends BaseAdapter {
    private final ArrayList<Entry> entries = new ArrayList<>();
    private final Map<String, Integer> speakerColors = new HashMap<>();
    private final View panel;
    private final ListView scroll;
    private final ImageButton latest;
    private final BooleanSupplier open;
    private CaptionOptions options;
    private boolean following = true;
    private Entry scrollAnchor;
    private int scrollAnchorTop;
    private final Runnable follow = this::scrollToLatest;

    LiveCaptionHistory(View panel, ListView scroll, ImageButton latest, BooleanSupplier open, CaptionOptions options) {
        this.panel = panel;
        this.scroll = scroll;
        this.latest = latest;
        this.open = open;
        this.options = options;
        scroll.setStackFromBottom(true);
        scroll.setTranscriptMode(AbsListView.TRANSCRIPT_MODE_ALWAYS_SCROLL);
        scroll.setDivider(null);
        scroll.setSelector(new android.graphics.drawable.ColorDrawable(0));
        scroll.setAdapter(this);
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
                if (!open.getAsBoolean() || scroll.getChildCount() == 0) return;
                setFollowing(!scroll.canScrollVertically(1));
            }
        });
        latest.setOnClickListener(view -> {
            if (!open.getAsBoolean() || following) return;
            panel.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            setFollowing(true);
            scrollToLatest();
        });
    }

    void detach() {
        panel.removeCallbacks(follow);
        latest.animate().cancel();
    }

    void refresh(CaptionOptions next) {
        options = next;
        trim();
    }

    Entry latestVisible() {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (!CaptionOptions.TRANSLATED.equals(options.mode) || !TextUtils.isEmpty(entry.target)) return entry;
        }
        return null;
    }

    Entry tail() {
        return entries.isEmpty() ? null : entries.get(entries.size() - 1);
    }

    Entry append(long id, String source, boolean translate, String speaker, boolean host) {
        rememberScrollAnchor();
        Entry entry = new Entry(id, source, translate, speaker, colorForSpeaker(speaker, host));
        entries.add(entry);
        trim();
        return entry;
    }

    boolean extend(long id, String source) {
        Entry tail = tail();
        // An empty target represents a completed failure, which also seals the line.
        if (tail == null || id != tail.id || tail.target != null || source.length() <= tail.source.length()) return false;
        rememberScrollAnchor();
        tail.source = source;
        changed(false);
        return true;
    }

    Entry complete(long id, String text, String failure) {
        if (entries.isEmpty()) return null;
        // IDs are consecutive within this room and trimming only removes a prefix.
        long index = id - entries.get(0).id;
        if (index < 0 || index >= entries.size()) return null;
        Entry entry = entries.get((int) index);
        if (entry.id != id || !entry.translate || entry.target != null) return null;
        rememberScrollAnchor();
        entry.target = text;
        if (text.isEmpty()) entry.failure = failure;
        return entry;
    }

    private void trim() {
        int extra = entries.size() - options.limit;
        if (extra > 0) entries.subList(0, extra).clear();
    }

    void changed(boolean animateLatest) {
        notifyDataSetChanged();
        if (!open.getAsBoolean()) return;
        if (!following) panel.post(this::restoreScrollAnchor);
        else if (animateLatest) scheduleFollow();
        else scroll.setSelection(entries.size() - 1);
    }

    void resetLatestButton() {
        latest.animate().cancel();
        latest.setVisibility(INVISIBLE);
        latest.setAlpha(0f);
        latest.setClickable(false);
    }

    boolean following() { return following; }

    void finishOpening() {
        if (open.getAsBoolean() && following && !entries.isEmpty()) scroll.setSelection(entries.size() - 1);
    }

    void scheduleFollow() {
        if (!following || !open.getAsBoolean()) return;
        panel.removeCallbacks(follow);
        panel.post(follow);
    }

    private void scrollToLatest() {
        if (following && open.getAsBoolean() && !entries.isEmpty()) {
            scroll.setSelection(entries.size() - 1);
            scroll.post(() -> {
                if (!following || !open.getAsBoolean() || scroll.getChildCount() == 0) return;
                int index = scroll.getLastVisiblePosition() - scroll.getFirstVisiblePosition();
                if (index < 0 || index >= scroll.getChildCount()) return;
                View newest = scroll.getChildAt(index);
                newest.setTranslationY(LiveTranslation.dp(panel.getContext(), 8));
                newest.setAlpha(0f);
                newest.animate().translationY(0).alpha(1f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
            });
        }
    }

    void setFollowing(boolean value) {
        if (following == value) return;
        following = value;
        if (open.getAsBoolean()) {
            latest.animate().cancel();
            latest.setClickable(!following);
            if (!following) {
                latest.setVisibility(VISIBLE);
                latest.animate().alpha(LiveCaptionPanel.CONTROL_ALPHA).setDuration(180).start();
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
        return !following || position == entries.size() - 1 ? 1f : CaptionLines.HISTORY_ALPHA;
    }

    void rememberScrollAnchor() {
        if (!open.getAsBoolean() || scroll.getChildCount() == 0) return;
        int first = scroll.getFirstVisiblePosition();
        if (first < 0 || first >= entries.size()) return;
        scrollAnchor = entries.get(first);
        scrollAnchorTop = scroll.getChildAt(0).getTop();
    }

    void restoreScrollAnchor() {
        if (!open.getAsBoolean() || following || entries.isEmpty()) return;
        int index = scrollAnchor == null ? -1 : entries.indexOf(scrollAnchor);
        if (index < 0) {
            index = 0;
            scrollAnchor = entries.get(0);
            scrollAnchorTop = 0;
        }
        final int position = index;
        final int offset = scrollAnchorTop;
        scroll.setSelectionFromTop(position, offset);
        scroll.post(() -> {
            if (open.getAsBoolean() && !following && !scroll.canScrollVertically(1)) {
                setFollowing(true);
            }
        });
    }

    @Override public int getCount() { return entries.size(); }
    @Override public Entry getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return getItem(position).id; }
    @Override public boolean hasStableIds() { return true; }
    @Override public boolean isEnabled(int position) { return false; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public View getView(int position, View recycled, ViewGroup parent) {
        CaptionLines line = recycled instanceof CaptionLines ? (CaptionLines) recycled : new CaptionLines(panel.getContext(), false);
        Entry entry = getItem(position);
        if (line.getTag() != entry || position != entries.size() - 1) {
            line.animate().cancel();
            line.setTranslationY(0);
            line.setAlpha(rowAlpha(position));
            line.setTag(entry);
        }
        boolean showSpeaker = !TextUtils.isEmpty(entry.speaker)
                && (position == 0 || !entry.speaker.equals(getItem(position - 1).speaker));
        entry.bind(line, options, showSpeaker, false);
        return line;
    }

    private int colorForSpeaker(String speaker, boolean host) {
        if (TextUtils.isEmpty(speaker)) return LiveCaptionPanel.ACCENT;
        if (host) return CaptionLines.HOST;
        String name = speaker.startsWith("可能是 ") ? speaker.substring("可能是 ".length()) : speaker;
        return speakerColors.computeIfAbsent(name,
                key -> CaptionLines.GUESTS[speakerColors.size() % CaptionLines.GUESTS.length]);
    }

    static final class Entry {
        final long id;
        private final String speaker;
        private final boolean translate;
        private final int speakerColor;
        private String source;
        String target;
        String revealedTarget;
        private String failure;

        private Entry(long id, String source, boolean translate, String speaker, int speakerColor) {
            this.id = id;
            this.source = source;
            this.translate = translate;
            this.speaker = speaker;
            this.speakerColor = speakerColor;
        }

        void bind(CaptionLines line, CaptionOptions options, boolean showSpeaker, boolean live) {
            String translation = revealedTarget == null ? target : revealedTarget;
            if (target != null && target.isEmpty()) translation = live ? null : failure;
            line.bind(options, showSpeaker ? speaker : null, speakerColor, source,
                    translation, translate && target == null);
        }
    }
}
