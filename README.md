# TikTok LIVE Translate

TikTok 直播评论翻译 Xposed 模块。自动翻译收到的评论，也能在发送前翻译、编辑或恢复草稿，由你手动发送。

[下载最新版本](https://github.com/Ssrtvb/TikTokLiveTranslate/releases/latest)

## 功能

- 开启「自动翻译收到的评论」后，普通评论、进房时显示的主播介绍和普通置顶评论共用语言过滤和显示设置。
- 译文显示在原文下方，失败时可重试。译文完整显示后，点击末尾的同色双页图标即可复制译文正文。
- 支持流式传输和逐段显示动画；非流式 API 也可播放，可调整显示时机、时长和方式。
- 翻译输入框草稿，支持编辑、删除和恢复原文，保留回复人和上方引用。
- 翻译时保留 @用户名；接收和发送可分别选择目标语言。
- 可跳过自己的评论及指定语言，简体中文与繁体中文独立选择，支持自定义语言代码。
- 支持多个 API 配置、自定义模型、提示词、超时、并发数和译文颜色。
- 保留原生直播表情，提供设置导入、导出和重置。
- 同一直播间最多缓存 512 条成功译文，按最近使用顺序淘汰，不按时间过期；滚回已翻译评论时可复用仍在缓存中的结果。
- 启用逐段显示时，同文的新消息可复用译文并独立播放动画；动画展示记录默认 10000 条，可选预设或自定义 100–50000 条，并选择退出直播间时清空或保留到 TikTok 进程结束。

## 安装与配置

1. 下载并安装 Release 中的 APK；在框架中停用旧模块，再启用新模块并勾选 TikTok 作用域，重启 TikTok。设置保存在 TikTok 内，包名变更不会清除现有配置。
2. 打开 **TikTok 个人页 → 右上角菜单 → 设置与隐私 → 直播翻译**。
3. 添加模型配置，填写协议、API 地址、API Key 和模型，保存后点击「测试翻译」。
4. 选择接收／发送目标语言及不翻译语言，开启需要的翻译开关。

支持 OpenAI Chat Completions、OpenAI Responses、Claude 和 Gemini。详细设置及常见接口问题见 [使用说明](docs/LIVE_TRANSLATION.md)。

翻译正文会发送到你配置的服务，可能产生费用；API Key 在设备上加密保存。
「更多」页可备份设置，导出文件包含明文 API Key，请妥善保管。模块不显示桌面图标。

## 兼容性

- Android 8.1（API 27）及以上，需安装 Xposed 兼容框架。
- 当前适配：TikTok **47.7.3 / 2024707030 / ARM64**，使用 **Vector 2.2** 验证。
- 作用域：国际版 `com.zhiliaoapp.musically`、Trill `com.ss.android.ugc.trill`。其他版本、Trill 及框架组合需自行确认兼容性。

## 许可

项目采用 [MIT 许可证](LICENSE)，随 APK 保留 [MIT 版权与许可声明](app/src/main/assets/licenses/Extracted-code-MIT-LICENSE.txt)。OpenCC 派生字符数据及 Xposed 编译依赖的来源与许可见 [第三方说明](docs/THIRD_PARTY.md)。
