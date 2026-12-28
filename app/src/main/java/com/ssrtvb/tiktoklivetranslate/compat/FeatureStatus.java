package com.ssrtvb.tiktoklivetranslate.compat;

import java.util.EnumMap;
import java.util.Map;

/** Availability in this host process, independent of user toggles. */
public enum FeatureStatus {
    CHAT, PIN, COMPOSER, DRAFT, STREAM, CAPTION, SPEAKER, GUEST;

    public enum Group {
        COMMENTS("评论翻译", "Comments", CHAT, PIN),
        INPUT("输入框翻译", "Composer", COMPOSER, DRAFT),
        CAPTIONS("直播字幕", "LIVE captions", STREAM, CAPTION, SPEAKER, GUEST);

        public final String zh, en;
        private final FeatureStatus[] checks;

        Group(String zh, String en, FeatureStatus... checks) {
            this.zh = zh;
            this.en = en;
            this.checks = checks;
        }

        // Report the main entry point first, then the first affected subfeature.
        public FeatureStatus issue(Map<FeatureStatus, Evidence> results) {
            if (results.get(checks[0]).state == State.WAITING) return null;
            for (FeatureStatus check : checks) {
                State state = results.get(check).state;
                if (state == State.MISSING || state == State.LIMITED) return check;
            }
            return null;
        }

        public State state(Map<FeatureStatus, Evidence> results) {
            // Only the primary hook can make the whole feature unavailable.
            State primary = results.get(checks[0]).state;
            if (primary == State.MISSING || primary == State.WAITING) return primary;
            if (issue(results) != null) return State.LIMITED;
            // A connected stream alone does not prove that a caption reached the screen.
            if (this == CAPTIONS) return results.get(CAPTION) == Evidence.VERIFIED ? State.OK : State.READY;
            return primary;
        }
    }

    public static Map<FeatureStatus, Evidence> snapshot() {
        Map<FeatureStatus, Evidence> results = new EnumMap<>(FeatureStatus.class);
        for (FeatureStatus feature : values()) results.put(feature, feature.evidence);
        return results;
    }

    public enum State {
        WAITING("待检测", "Pending"),
        READY("已识别入口", "Entry detected"),
        OK("正常", "Working"),
        LIMITED("部分可用", "Limited"),
        MISSING("不可用", "Unavailable");

        public final String zh, en;
        State(String zh, String en) { this.zh = zh; this.en = en; }
    }

    public enum Evidence {
        PENDING(State.WAITING),
        INSTALLED(State.READY),
        VERIFIED(State.OK),
        NO_HOOK(State.MISSING),
        NO_FIELDS(State.MISSING),
        AMBIGUOUS(State.LIMITED),
        NO_NAME(State.LIMITED),
        NO_SEND(State.LIMITED),
        NO_MIC(State.LIMITED),
        NO_STREAM(State.LIMITED);

        final State state;
        Evidence(State state) { this.state = state; }
    }

    private volatile Evidence evidence = Evidence.PENDING;

    /** Late class loaders can recover an earlier failed lookup. Scans cannot erase real usage. */
    public synchronized void installed() {
        if (evidence == Evidence.PENDING || evidence.state == State.MISSING
                || evidence == Evidence.NO_SEND || evidence == Evidence.NO_MIC) {
            evidence = Evidence.INSTALLED;
        }
    }

    public synchronized void problem(Evidence issue) {
        if (evidence == Evidence.VERIFIED && (issue.state == State.MISSING
                || issue == Evidence.NO_SEND || issue == Evidence.NO_MIC)) return;
        evidence = issue;
    }

    public synchronized void verified() {
        evidence = Evidence.VERIFIED;
    }
}
