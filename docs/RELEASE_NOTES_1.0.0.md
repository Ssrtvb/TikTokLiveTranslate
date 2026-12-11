# TikTok LIVE Translate 1.0.0

发布入口：[GitHub 源码仓库](https://github.com/Ssrtvb/TikTokLiveTranslate) · [v1.0.0](https://github.com/Ssrtvb/TikTokLiveTranslate/releases/tag/v1.0.0)

首个独立正式版本。模块提供直播接收评论翻译与发送前草稿翻译，可独立构建和安装，无需原 TiktokPatchXposed 工程或 APK。

## 本版功能

- 收到的评论在原文下方显示译文；支持翻译状态和手动重试入口。
- 草稿翻译后可编辑、删除或恢复原文，保留原生 @收件人及上方回复引用。
- 所有翻译路径保护普通 @用户名；简体、繁体中文可独立设为不翻译语言。
- 精修默认提示词，支持自定义提示词和 `{targetLanguage}` 变量。
- 翻译超时可设为 5–120 秒，默认 15 秒；收到评论的成功译文可选择颜色或填写 `#RRGGBB`。
- 支持 OpenAI Chat Completions、OpenAI Responses、Claude、Gemini，以及多配置、模型列表、思考参数和 User-Agent。
- 并发 1–10，默认 2；同一直播间成功结果最多缓存 512 条、10 分钟。

## 安装

发布资产为 `TikTokLiveTranslate-1.0.0.apk`、`TikTokLiveTranslate-1.0.0-source.zip` 和 `SHA256SUMS`，下载到同一目录后可使用 `shasum -a256 -c SHA256SUMS` 校验。

需要 Android 8.1 / API 27 以上和已配置的 Xposed 兼容框架。安装 Release APK 后，在框架中启用本模块并勾选所用 TikTok 作用域，然后彻底退出并重开 TikTok。

设置入口：**TikTok 个人页 → 右上角菜单 → 设置与隐私 → 直播翻译**。首次使用请添加模型与 API Key，保存后完成「测试翻译」，再开启接收或发送翻译。

包名为 **`com.huayu.tiktoklivetranslate`**。本模块使用独立配置与密钥存储，不会自动迁移原模块的数据。正式版由 Ssrtvb 的独立发布证书签名，与早期 Debug 测试包证书不同。已安装同包名 Debug 包时需先卸载本模块才能安装正式版；保留 TikTok 应用和数据，TikTok 宿主内配置不随卸载模块 APK 移除。后续原位升级需要证书一致；证书指纹和发布产物校验信息见 [验收记录](VERIFICATION.md)。

## 兼容与验证

实际适配依据为 **TikTok 47.7.3 / versionCode 2024707030 / ARM64**，框架实测为 **Vector 2.2**。其他 TikTok 版本、Trill 和 legacy 框架组合需分别验证。

本轮 JVM 使用 `-PskipRetryTests=true`、Android 使用 `--skip-retry` 排除重试场景。自动化使用本地 HTTP mock 和独立 Debug 沙箱，真实 TikTok 与外部 API 测试的范围单独记录。失败重试未纳入本轮真实 API 验证。完整结果、设备信息、签名和校验和见 [验收记录](VERIFICATION.md)。

使用配置见 [使用说明](LIVE_TRANSLATION.md)，构建与许可见 [README](../README.md)。
