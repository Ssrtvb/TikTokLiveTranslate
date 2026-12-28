package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.widget.LinearLayout;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;

/** Settings transfer, reset and project information. */
final class TranslationMaintenancePages {
    private final LiveTranslationSettingsPage host;
    private final ModSettingsActivity.TranslationUi ui;

    TranslationMaintenancePages(LiveTranslationSettingsPage host) {
        this.host = host;
        ui = host.ui;
    }

    void editBackup() {
        LinearLayout page = ui.column();
        ui.header(page, host.t("设置备份", "Settings backup"));
        LinearLayout backup = ui.card(page);
        host.navigation(backup, host.t("导出设置", "Export settings"), this::confirmExport);
        host.navigation(backup, host.t("导入设置", "Import settings"), this::confirmImport);

        ui.header(page, host.t("重置", "Reset"));
        LinearLayout danger = ui.card(page);
        host.navigation(danger, host.t("重置所有设置", "Reset all settings"), this::confirmReset);
        ui.openPage(host.t("备份与恢复", "Backup and restore"), page);
    }

    private void confirmExport() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("导出设置", "Export settings"));
        host.note(content, host.t("导出文件包含明文 API Key，请勿分享。", "The export contains API keys in plain text. Do not share it."));
        ui.button(content, host.t("导出", "Export"), () -> {
            ui.closeSheet();
            host.activity.exportTranslationSettings();
        });
        host.navigation(content, host.t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmImport() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("导入设置", "Import settings"));
        host.note(content, host.t("将覆盖全部设置及 API Key。", "This replaces all settings and API keys."));
        ui.button(content, host.t("选择 JSON 文件", "Choose JSON file"), () -> {
            ui.closeSheet();
            host.activity.importTranslationSettings();
        });
        host.navigation(content, host.t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmReset() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("重置所有设置？", "Reset all settings?"));
        host.note(content, host.t("删除全部配置和 API Key，无法撤销。", "Delete all configurations and API keys. This cannot be undone."));
        ui.button(content, host.t("重置全部设置", "Reset all settings"), () -> {
            if (host.activity.isSettingsTransferBusy()) {
                host.toast(host.t("正在导入或导出，请稍候", "Import or export is in progress. Please wait."));
                return;
            }
            if (host.save(AiTranslationSettings::reset)) {
                ui.closeSheet();
                host.toast(host.t("已重置所有设置", "All settings reset"));
            }
        });
        host.navigation(content, host.t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    void editAbout() {
        LinearLayout page = ui.column();
        page.setPadding(0, host.dp(8), 0, 0);
        LinearLayout about = ui.card(page);
        ui.navigation(about, host.t("版本", "Version"),
                "v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", null);
        host.navigation(about, host.t("项目 GitHub", "Project GitHub"), this::openGitHub);

        ui.openPage(host.t("关于", "About"), page);
    }

    private void openGitHub() {
        try {
            host.activity.startActivity(new Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/Ssrtvb/TikTokLiveTranslate")));
        } catch (ActivityNotFoundException error) {
            host.toast(host.t("没有可打开链接的应用", "No app can open this link"));
        }
    }
}
