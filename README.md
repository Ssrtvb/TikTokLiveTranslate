# TikTok LIVE Translate

TikTok 直播评论翻译 Xposed 模块。收到的评论自动显示译文，发送前可以翻译草稿、继续编辑或恢复原文。模块只负责翻译，评论仍由你手动发送。

**版本：1.0.0** · **包名：`com.huayu.tiktoklivetranslate`** · **最低系统：Android 8.1 / API 27**

发布入口：[GitHub 源码仓库](https://github.com/Ssrtvb/TikTokLiveTranslate) · [1.0.0 Release](https://github.com/Ssrtvb/TikTokLiveTranslate/releases/tag/v1.0.0) · [所有版本](https://github.com/Ssrtvb/TikTokLiveTranslate/releases)

这是可独立构建和安装的完整项目。翻译功能及部分设置、hook 基础代码由 [TiktokPatchXposed](https://github.com/hik0w/TiktokPatchXposed) 抽取并整理；构建和运行均不依赖原项目或其 APK，原作者版权与第三方许可继续保留。

## 功能

- **接收评论翻译**：译文显示在原评论下方，保留昵称、原文和原有样式；翻译失败时显示状态及「重试」。
- **发送前翻译**：译文回填原生输入框，支持编辑、删除、恢复原文；保留原生回复的完整 @收件人和上方引用。
- **保护 @用户名**：普通 @用户名先替换为临时标记，返回后校验并还原；原生回复收件人不作为正文发送。
- **不翻译语言**：按接收评论的语言跳过，简体中文与繁体中文独立选择，默认跟随接收目标语言。
- **提示词设置**：内置面向直播短评论的提示词，可编辑、保存和恢复默认；支持 `{targetLanguage}` 目标语言变量。
- **翻译超时设置**：默认 15 秒，可调整到 5–120 秒。
- **译文颜色设置**：保留原有浅蓝色，可为收到评论的成功译文选择预置色或自定义 `#RRGGBB`。
- **多接口、多模型**：OpenAI Chat Completions、OpenAI Responses、Claude、Gemini；支持模型列表、自定义模型 ID、思考参数和 User-Agent。
- **请求调度与缓存**：并发数 1–10，默认 2；手动翻译优先；同一直播间成功译文缓存最多 512 条，保留 10 分钟。

接收和发送翻译默认关闭。先保存一个可用模型，完成「测试翻译」，再按需要开启。

## 安装与首次配置

1. 从发布入口下载 `TikTokLiveTranslate-1.0.0.apk`，在已配置 Xposed 兼容框架的设备上安装。
2. 在框架管理器中启用本模块，勾选所用 TikTok 的作用域，彻底退出并重开 TikTok。
3. 打开 **TikTok 个人页 → 右上角菜单 → 设置与隐私 → 直播翻译**。入口位于「设置与隐私」页面内顶部。桌面或框架管理器的模块设置入口也会打开 TikTok 内的该页面。
4. 选择「添加模型配置」，填写协议、API 地址、API Key 和模型，保存后点击该配置的「测试翻译」。模型列表获取成功不代表翻译端点已经可用。
5. 设置接收／发送目标语言、不翻译语言、提示词、超时和译文颜色，开启需要的翻译开关。

正式版使用独立发布证书，与早期 Debug 签名测试包不同。若设备已安装同包名测试包，无法直接覆盖安装；可先卸载本模块 APK 再安装正式版，保留 TikTok 应用和数据。在 TikTok 宿主中保存的翻译配置不属于本模块 APK 的应用数据；本模块独立 Debug 沙箱的数据则会随卸载移除。

从原模块迁移时需要重新添加配置与密钥，本模块不会自动读取原模块数据。使用方式及接口示例见 [使用与接口配置](docs/LIVE_TRANSLATION.md)。

## 兼容范围

模块包含 modern libxposed API 102 和 legacy Xposed 入口，作用域限定为：

| TikTok 分支 | 包名 |
| --- | --- |
| 国际版 | `com.zhiliaoapp.musically` |
| Trill | `com.ss.android.ugc.trill` |

实际适配依据为 **TikTok 47.7.3 / versionCode 2024707030 / ARM64**，框架实测使用 **Vector 2.2**。其他 TikTok 版本、Trill 和框架组合需分别验证。具体构建、设备和真实 API 验证范围见 [验收记录](docs/VERIFICATION.md)。

## 使用要点

收到评论时，模块在原文下方显示「翻译中…」并在完成后替换为译文。仅翻译可见评论；纯表情、纯数字、只有 @用户名或被排除的语言不会为此请求 AI。无法可靠识别的语言、混合语言及简繁混用内容仍会翻译。

输入框翻译完成后可以继续输入、逐字删除或恢复原文。翻译期间继续编辑会使旧结果失效，避免迟到的译文覆盖新草稿。翻译不会替你点击发送。

同一房间内滚回已经翻译过的评论，只要配置、目标语言与原文相同，且译文仍在缓存有效期和容量内，就会复用结果。缓存从成功完成起保留 10 分钟，命中不续期；切换／离开直播间或修改影响翻译的配置会清空。调整并发或译文颜色不需要重新翻译。

「不翻译语言」仅影响接收评论。简体、繁体独立判断；「你好」这类共享中文在任一中文项被选中时跳过，其他识别边界见 [语言设置说明](docs/LIVE_TRANSLATION.md#不翻译语言与用户名)。译文颜色只改变成功的接收译文，不改变昵称、原文或原生输入框文本。

## 隐私与配置

需要翻译的正文会发送到你选择的服务，服务可能收费。普通 @用户名使用随机临时标记替代，原生回复前缀在请求前剥离。自定义提示词也会作为请求内容发送，请勿在其中填写密钥。

实际直播配置位于 TikTok 宿主的私有存储中；API Key 使用 Android Keystore 和 AES-GCM 加密保存。Debug 独立设置页使用模块自身沙箱，与 TikTok 内配置分开。本模块有独立设置文件和 Keystore alias。

核心提供不含 API Key 字段的 `exportPublic()` / `importPublic()` 开发接口，**当前界面没有导入导出按钮**。公共配置仍会包含提示词、地址、User-Agent 和自定义 JSON 等用户输入内容，不应在这些字段中放入秘密。更多数据边界见 [架构说明](docs/ARCHITECTURE.md)。

## 从源码构建

准备 **JDK 17**、Android SDK Platform **36** 及可用的构建工具。通过 Android Studio、`ANDROID_HOME` 或本地 `local.properties` 配置 SDK，然后在项目根目录执行：

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease -PskipRetryTests=true
```

工程自带 Gradle Wrapper、版本目录和 legacy API 编译依赖，无需原项目。构建使用 Gradle **8.13**、Android Gradle Plugin **8.12.1**；`compileSdk` / `targetSdk` 为 **36**，`minSdk` 为 **27**，Java 编译目标为 **11**。

输出文件：

- Debug：`app/build/outputs/apk/debug/app-debug.apk`
- 未配置签名的 Release：`app/build/outputs/apk/release/app-release-unsigned.apk`
- 配置发布签名后的 Release：`app/build/outputs/apk/release/app-release.apk`

`-PskipRetryTests=true` 排除名称匹配 `Retry`、`retry`、`Retried` 的 JVM 测试，用于本轮不测试重试功能；省略该参数可运行完整测试集。仓库的 GitHub Actions 执行 JVM、Lint、Debug 和未签名 Release 构建，同样使用此排除参数。

发布签名通过环境变量 `TLT_SIGNING_PROPERTIES` 指向**项目目录之外**的 properties 文件；文件需包含以下四个字段：

```properties
storeFile=/absolute/path/to/release.jks
storePassword=your-local-store-password
keyAlias=your-key-alias
keyPassword=your-local-key-password
```

```sh
TLT_SIGNING_PROPERTIES=/absolute/path/to/release.properties ./gradlew assembleRelease
```

未设置环境变量时不使用 Debug 证书替代，而是输出未签名 APK。密钥库、密码文件均不提交仓库。正式版使用发布者 Ssrtvb 的独立证书，签名指纹与产物校验信息见 [验收记录](docs/VERIFICATION.md)；自行构建请保管自己的签名材料，后续原位升级需要使用相同证书。

Android 视图、输入框和本地 HTTP mock 的验证可使用 [验证脚本](scripts/verify-android.py)：

```sh
./gradlew assembleDebug assembleDebugAndroidTest
python3 scripts/verify-android.py --serial emulator-5554 --skip-retry --output /tmp/tlt-android
```

脚本需要 Python 3.9+ 和 `adb`，安装已构建的 Debug 与测试 APK 并收集日志、JSON 和截图。`--skip-retry` 跳过重试相关 Android 场景；省略该参数运行完整场景。

Debug 与正式版包名相同、证书不同，脚本的覆盖安装不能替换正式版。建议在测试设备上运行；若测试设备已有正式版，需要先卸载本模块 APK，再装 Debug，测试后安装正式版也需相同处理。脚本自身不卸载应用、不改 TikTok 内配置或框架开关。卸载本模块不卸载 TikTok，也不清 TikTok 数据，但会移除模块自身的 Debug 沙箱。这些测试在独立 Debug 沙箱和本地 mock 中运行，不能替代真实宿主和外部服务验证。

发布资产包括 `TikTokLiveTranslate-1.0.0.apk`、`TikTokLiveTranslate-1.0.0-source.zip` 和 `SHA256SUMS`；下载到同一目录后可运行 `shasum -a256 -c SHA256SUMS` 核对。

测试结果、验收范围和已知限制集中记录在 [验收记录](docs/VERIFICATION.md)，版本变更见 [CHANGELOG](CHANGELOG.md) 和 [1.0.0 发布说明](docs/RELEASE_NOTES_1.0.0.md)。

## 来源与许可

项目保留 MIT 版权声明 **Copyright (c) 2026 krolchonok** 和 **Copyright (c) 2026 hik0w**，详见 [LICENSE](LICENSE) 及打包的 [原代码 MIT 声明](app/src/main/assets/licenses/Extracted-code-MIT-LICENSE.txt)。

简繁识别使用由 **OpenCC 1.1.9** 字符数据派生的本地判定集合，按 Apache License 2.0 保留 [OpenCC 许可](app/src/main/assets/licenses/OpenCC-LICENSE.txt) 和 [来源／修改说明](app/src/main/assets/licenses/OpenCC-NOTICE.txt)。该数据仅用于判断字符证据，不执行简繁转换，也未捆绑 OpenCC 可执行程序或运行库。

源码随附的 legacy Xposed API 82 JAR 来自官方发布，按 Apache License 2.0 分发，仅用于编译，不进入模块 APK；官方来源、SHA-256、许可全文与上游 NOTICE 见 [第三方来源与许可](docs/THIRD_PARTY.md)。
