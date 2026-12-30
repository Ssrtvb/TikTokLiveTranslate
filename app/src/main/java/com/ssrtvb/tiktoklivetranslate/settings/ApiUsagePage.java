package com.ssrtvb.tiktoklivetranslate.settings;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage.Counts;
import com.ssrtvb.tiktoklivetranslate.translation.ApiUsage.Source;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/** Render snapshots only. Reopening or switching periods never increments counters. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic page bound to its settings host.
final class ApiUsagePage extends LiveTranslationSettingsPage.DetailPage {
    private final LiveTranslationSettingsPage host;
    private final Map<Source, TextView> rows = new EnumMap<>(Source.class);
    private final TextView totals, rate, latency, hits, fallbacks, duration;
    private boolean today = true;

    ApiUsagePage(LiveTranslationSettingsPage host) {
        super(host);
        this.host = host;
        ApiUsage.init(host.activity);
        String range = host.t("统计范围", "Period");
        String[] periods = {host.t("今日", "Today"), host.t("累计", "All time")};
        option(host.ui.card(this), range, () -> host.choose(range, periods, periods, periods[today ? 0 : 1], value -> {
            today = periods[0].equals(value);
            refresh();
        }), () -> periods[today ? 0 : 1]);
        host.ui.header(this, host.t("功能 · 请求数 / 成功交付数", "Feature · Requests / Deliveries"));
        LinearLayout calls = host.ui.card(this);
        rows.put(Source.COMMENT, metric(calls, host.t("评论翻译", "Comments")));
        rows.put(Source.DRAFT, metric(calls, host.t("草稿翻译", "Drafts")));
        rows.put(Source.BACK_TRANSLATION, metric(calls, host.t("草稿回译", "Back-translation")));
        rows.put(Source.CAPTION, metric(calls, host.t("字幕翻译", "Caption translation")));
        rows.put(Source.SPEECH, metric(calls, host.t("语音识别", "Speech recognition")));
        totals = metric(calls, host.t("合计", "Total"));
        host.ui.header(this, host.t("服务表现", "Performance"));
        LinearLayout metrics = host.ui.card(this);
        rate = metric(metrics, host.t("请求成功率", "Success rate"));
        latency = metric(metrics, host.t("平均响应时间", "Average latency"));
        hits = metric(metrics, host.t("缓存命中", "Cache hits"));
        fallbacks = metric(metrics, host.t("备用模型请求", "Fallback requests"));
        duration = metric(metrics, host.t("识别时长", "Audio submitted"));
        host.note(this, host.t("重试和备用请求分别计数。缓存命中只计入交付。",
                "Retries and fallback calls count separately. Cache hits count as deliveries only."));
        host.navigation(host.ui.card(this), host.t("清零统计", "Clear usage"), this::confirmClear);
    }

    void show() { host.ui.openPage(host.t("用量统计", "Usage"), this); }

    private TextView metric(LinearLayout parent, String title) {
        LinearLayout row = host.ui.row(parent);
        row.setClickable(false);
        row.setFocusable(false);
        row.setBackground(null);
        host.ui.texts(row, title, null);
        TextView value = new TextView(host.activity);
        value.setTypeface(Fonts.regular(host.activity));
        value.setTextColor(host.palette.textSecondary);
        value.setTextSize(14);
        row.addView(value);
        return value;
    }

    @Override void refresh() {
        super.refresh();
        long requests = 0, deliveries = 0, succeeded = 0, millis = 0, cached = 0, backup = 0, audio = 0;
        for (Map.Entry<Source, Counts> entry : ApiUsage.snapshot(today).entrySet()) {
            Counts counts = entry.getValue();
            rows.get(entry.getKey()).setText(pair(counts.requests, counts.deliveries));
            requests += counts.requests;
            deliveries += counts.deliveries;
            succeeded += counts.succeeded;
            millis += counts.elapsed;
            cached += counts.hits;
            backup += counts.fallbacks;
            audio += counts.audioMillis;
        }
        totals.setText(pair(requests, deliveries));
        rate.setText(requests == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * succeeded / requests));
        latency.setText(requests == 0 ? "—" : String.format(Locale.ROOT, "%d ms", millis / requests));
        hits.setText(String.format(Locale.getDefault(), "%d", cached));
        fallbacks.setText(String.format(Locale.getDefault(), "%d", backup));
        long seconds = audio / 1000;
        duration.setText(String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60));
    }

    private String pair(long requests, long deliveries) {
        return String.format(Locale.ROOT, "%d / %d", requests, deliveries);
    }

    private void confirmClear() {
        LinearLayout sheet = host.ui.sheetColumn();
        host.ui.heading(sheet, host.t("清零今日和累计统计？", "Clear today and all-time usage?"));
        host.ui.button(sheet, host.t("确认清零", "Clear"), () -> {
            ApiUsage.clear();
            refresh();
            host.ui.closeSheet();
        });
        host.ui.openSheet(sheet);
    }
}
