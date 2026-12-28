package com.ssrtvb.tiktoklivetranslate.settings;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.TextView;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;
import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.core.Module;
import com.ssrtvb.tiktoklivetranslate.ui.Fonts;

import java.util.Map;

/** Feature availability and failure details for the current host. */
final class TranslationFeatureStatusPage {
    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;

    TranslationFeatureStatusPage(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
    }

    void show(Map<FeatureStatus, FeatureStatus.Evidence> results) {
        LinearLayout page = ui.column();
        String hostVersion = host.activity.getPackageName();
        try {
            hostVersion += " " + host.activity.getPackageManager().getPackageInfo(hostVersion, 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        if (Module.targets(host.activity.getPackageName())) hostVersion = hostVersion.replace(host.activity.getPackageName(), "TikTok");
        else hostVersion = "Debug";
        host.note(page, hostVersion + " · " + host.t("模块 ", "Module ") + BuildConfig.VERSION_NAME);
        LinearLayout card = ui.card(page);
        for (FeatureStatus.Group group : FeatureStatus.Group.values()) {
            FeatureStatus issue = group.issue(results);
            String reason = issue == null ? null : statusReason(issue, results.get(issue));
            statusRow(card, host.t(group.zh, group.en), group.state(results), reason);
        }
        ui.openPage(host.t("功能状态", "Feature status"), page);
    }

    private String statusReason(FeatureStatus issue, FeatureStatus.Evidence evidence) {
        switch (issue) {
            case CHAT: return host.t("无法读取普通评论", "Unable to read comments");
            case PIN: return host.t("置顶评论翻译不可用", "Pinned comments can't be translated");
            case COMPOSER: return host.t("无法连接直播输入框", "Unable to access the comment editor");
            case DRAFT:
                return evidence == FeatureStatus.Evidence.NO_SEND
                        ? host.t("无法确认草稿是否已发送", "Unable to confirm when a draft is sent")
                        : host.t("草稿恢复不可用", "Draft restoration unavailable");
            case STREAM:
                if (evidence == FeatureStatus.Evidence.NO_STREAM) {
                    return host.t("当前直播间暂无可用音轨", "No audio track available in this room");
                }
                if (evidence == FeatureStatus.Evidence.AMBIGUOUS) {
                    return host.t("无法确定当前直播音轨", "Unable to identify the current audio track");
                }
                return host.t("无法获取直播间音频", "Unable to access LIVE audio");
            case SPEAKER: return host.t("说话人识别受限", "Speaker detection is limited");
            case GUEST: return host.t("部分嘉宾暂用麦位代号", "Some guests are shown by seat");
            default: return host.t("字幕显示不可用", "Caption display unavailable");
        }
    }

    private void statusRow(LinearLayout card, String title, FeatureStatus.State state, String reason) {
        LinearLayout row = ui.row(card);
        row.setClickable(false);
        row.setFocusable(false);
        row.setBackground(null);
        ui.texts(row, title, reason);
        TextView value = new TextView(host.activity);
        value.setText(host.t(state.zh, state.en));
        value.setTypeface(Fonts.regular(host.activity));
        value.setFontVariationSettings("'wght' 500");
        value.setTextSize(13);
        value.setIncludeFontPadding(false);
        value.setGravity(Gravity.CENTER);
        value.setMinHeight(host.dp(25));
        int color;
        switch (state) {
            case READY: color = host.palette.dark ? 0xff82baff : 0xff1d5fba; break;
            case OK: color = host.palette.dark ? 0xff5dd5a0 : 0xff08764b; break;
            case LIMITED: color = host.palette.dark ? 0xffffbe61 : 0xff975400; break;
            case MISSING: color = host.palette.dark ? 0xffff858b : 0xffb52b38; break;
            default: color = host.palette.dark ? 0xffa2a6af : 0xff696d76; break;
        }
        value.setTextColor(color);
        GradientDrawable badge = ModSettingsActivity.rounded(color, host.dp(7));
        badge.setAlpha(Math.round(255 * 0.09f));
        value.setBackground(badge);
        value.setPadding(host.dp(9), host.dp(3), host.dp(9), host.dp(3));
        LayoutParams params = new LayoutParams(-2, -2);
        params.setMarginStart(host.dp(12));
        row.addView(value, params);
    }
}
