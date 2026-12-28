# TikTok LIVE Translate

在 TikTok 直播间看懂评论和主播发言，也能把自己的草稿翻译成对方的语言。模块通过 Xposed 在 TikTok 内运行，草稿由你确认后手动发送。

[下载最新 APK](https://github.com/Ssrtvb/TikTokLiveTranslate/releases/latest) · [使用指南](docs/GUIDE.md) · [开发与构建](docs/DEVELOPMENT.md)

## 兼容性

- Android 8.1（API 27）及以上，需安装 Xposed 兼容框架。
- 项目验证过的组合为 TikTok **48.3.3 / 2024803030 / ARM64** 与 **Vector 2.2**。
- 声明的作用域包括国际版 `com.zhiliaoapp.musically` 和 Trill `com.ss.android.ugc.trill`。Trill、其他 TikTok 版本和框架组合的兼容性需在对应设备上确认。

## 功能

| 功能 | 在直播间可以做什么 |
| --- | --- |
| [评论翻译](docs/GUIDE.md#评论翻译) | 在普通评论、主播介绍和普通置顶评论下方看译文。可跳过指定语言和自己的评论，也可手动翻译、重试、重译或复制。 |
| [输入框翻译](docs/GUIDE.md#输入框翻译) | 快速切换目标语言，翻译后继续编辑或恢复原文。保留回复对象、引用和原生直播表情。 |
| [直播音频字幕](docs/GUIDE.md#直播音频字幕) | 选择双语、仅原文或仅译文，拖动字幕、调整历史卡片大小或回看发言。PK 和连麦支持实验性说话人标签。 |
| [功能状态](docs/GUIDE.md#功能状态) | 查看当前 TikTok 识别到的功能入口和受限原因，关闭功能后也能查看检测结果。 |

评论和草稿可分别选择语言与模型。支持 OpenAI Chat Completions、OpenAI Responses、Claude 和 Gemini。可调整翻译动画、评论外观以及实时字幕和历史记录的样式。

## 安装与配置

1. 安装发布版 APK，在框架中启用模块，勾选已安装的 TikTok 作用域，然后重启 TikTok。模块没有独立的桌面图标。
2. 打开 **TikTok 个人页 → 右上角菜单 → 设置与隐私 → 直播翻译**。支持模块设置入口的框架也可从管理器打开此页。
3. 在「翻译模型 → 添加模型配置」填写协议、API 地址、模型和服务所需的 API Key。保存后点选配置，运行「测试翻译」。
4. 在「评论翻译」或「输入框翻译」选择目标语言和模型，返回首页打开对应开关。
5. 使用字幕时，在「语音识别模型」添加语音转文字服务并测试，在「直播音频字幕」选择模型和显示模式，再回到首页开启字幕。只看原文时，可跳过第 3、4 步。

进入直播间后，可在「其他 → 功能状态」查看组件识别结果和受限原因。[功能状态说明](docs/GUIDE.md#功能状态) · [常见问题](docs/GUIDE.md#常见问题)

## 权限与隐私

模块清单声明联网权限 `INTERNET`。字幕直接读取当前直播流的音轨，无需麦克风权限。翻译服务会收到待译正文，语音识别服务会收到直播音频片段。双语和仅译文模式还会把识别文本和近期上下文发给翻译服务。两项服务可能分别计费。

API Key 在设备上加密保存。**导出的设置备份包含明文 API Key**，请保存在只有你能访问的位置。[数据处理与备份](docs/GUIDE.md#权限与隐私)

## 许可

项目采用 MIT 许可证，APK 随附版权与许可声明。[项目许可证](LICENSE) · [随包声明](app/src/main/assets/licenses/Extracted-code-MIT-LICENSE.txt) · [第三方来源与许可](docs/THIRD_PARTY.md)
