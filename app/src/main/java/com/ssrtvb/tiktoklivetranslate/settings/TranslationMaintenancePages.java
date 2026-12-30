package com.ssrtvb.tiktoklivetranslate.settings;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.text.Editable;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.ssrtvb.tiktoklivetranslate.BuildConfig;
import com.ssrtvb.tiktoklivetranslate.ModSettingsActivity;

import java.util.Arrays;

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
        host.navigation(backup, host.t("普通备份", "Public backup"), this::confirmPublicExport);
        host.navigation(backup, host.t("加密完整备份", "Encrypted full backup"), this::confirmSecureExport);
        host.navigation(backup, host.t("导入设置", "Import settings"), this::confirmImport);

        ui.header(page, host.t("重置", "Reset"));
        LinearLayout danger = ui.card(page);
        host.navigation(danger, host.t("重置所有设置", "Reset all settings"), this::confirmReset);
        ui.openPage(host.t("备份与恢复", "Backup and restore"), page);
    }

    private void confirmPublicExport() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("普通备份", "Public backup"));
        host.note(content, host.t("普通备份不包含 API Key。仅当模型配置 ID、协议和服务地址都匹配时，导入会沿用本机密钥。",
                "Public backups omit API keys. Import reuses local keys only for matching profile IDs, protocols and endpoints."));
        ui.button(content, host.t("导出普通备份", "Export public backup"), () -> {
            ui.closeSheet();
            host.activity.exportTranslationSettings();
        });
        host.navigation(content, host.t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmSecureExport() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("加密完整备份", "Encrypted full backup"));
        host.note(content, host.t("完整备份包含 API Key。请设置 6 到 256 个字符的密码并妥善保管，忘记密码将无法恢复备份。",
                "Includes API keys. Use a password of 6 to 256 characters and keep it safe. A lost password cannot be recovered."));
        EditText password = ui.field(content, host.t("备份密码", "Backup password"), "", true, false);
        EditText confirmation = ui.field(content, host.t("确认密码", "Confirm password"), "", true, false);
        ui.button(content, host.t("加密并导出", "Encrypt and export"), () -> {
            Editable first = password.getText();
            if (!SecureSettingsBackup.validPasswordLength(first.length())) {
                password.setError(host.t("密码需为 6 到 256 个字符", "Password must contain 6 to 256 characters"));
                return;
            }
            if (!TextUtils.equals(first, confirmation.getText())) {
                confirmation.setError(host.t("两次密码不一致", "Passwords do not match"));
                return;
            }
            char[] value = new char[first.length()];
            first.getChars(0, first.length(), value, 0);
            try {
                first.clear();
                confirmation.getText().clear();
                ui.closeSheet();
                host.activity.exportTranslationSettings(true, value);
            } finally {
                Arrays.fill(value, '\0');
            }
        });
        host.navigation(content, host.t("取消", "Cancel"), ui::closeSheet);
        ui.openSheet(content);
    }

    private void confirmImport() {
        LinearLayout content = ui.sheetColumn();
        ui.heading(content, host.t("导入设置", "Import settings"));
        host.note(content, host.t("导入会覆盖全部设置。支持普通备份、加密完整备份和旧版明文备份。旧版文件可能含有明文 API Key，请妥善保管。",
                "Import replaces all settings. Choose a public, encrypted full or legacy plaintext backup. Keep legacy files private as they can contain plaintext API keys."));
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
