# 开发说明

这是独立 Android Gradle 工程，应用包名为 `com.huayu.tiktoklivetranslate`，由根目录 `./gradlew` 构建 `:app`。
目标 TikTok 包为 `com.zhiliaoapp.musically` 和 `com.ss.android.ugc.trill`。

## 源码职责

生产代码位于 `app/src/main/java/com/huayu/tiktoklivetranslate/`。

| 部分 | 职责 |
| --- | --- |
| `ModuleMain` / `MainHook` | 现代 libxposed API 102 与 legacy Xposed 入口；描述文件分别位于 `META-INF/xposed/` 和 `assets/xposed_init` |
| `Hooks` / `Module` | 统一 hook 语义、避免重复安装，限定目标包及直播功能的主进程启动 |
| `SettingsEntry` / `OpenInTikTok` | 向「设置与隐私」插入入口，处理框架的设置跳转 |
| `ModSettingsActivity` / `LiveTranslationSettingsPage` | 设置宿主、页面栈、键盘避让、主题及翻译选项 |
| `Discovery` / `DexFinder` / `Relocated` | 发现混淆宿主代码，按 TikTok 构建标识缓存索引并释放扫描资源 |
| `LiveTranslationHooks` / `LiveTranslationScanGate` | 连接房间、评论和原生输入窗口，限制输入树扫描频率 |
| `LiveTranslation` / `TranslationAppearance` / `TranslationReveal` | 评论展示状态、动画时序及字符边界、草稿翻译、原生 span 保留及译文颜色 |
| `LiveCommentIdentity` | 对比评论作者与宿主当前账号 ID，控制自己评论的自动翻译 |
| `LiveEmojiCodes` / `LiveEmojiSpans` | 识别并保护原生直播表情代码，从宿主图形 span 复制独立译文图形 |
| `LiveTranslationLanguagePolicy` / `OpenCcChineseScriptData` | 本地排除语言判断，区分简体与繁体；不执行简繁转换 |
| `TranslationDispatcher` | 并发、排队、取消、重复请求合并及成功缓存 |
| `AiTranslationClient` / `AiModelCatalog` | AI 协议请求、返回解析、@保护及模型列表 |
| `AiTranslationSettings` | 配置、密钥加密及公共配置导入导出接口 |
| `RuntimeLog` | 有界运行日志与启动日志轮换 |

`app/src/test/` 使用 JVM 逻辑和 HTTP mock；`app/src/androidTest/` 使用真实 Android View、Editable、窗口和本地 HTTP mock。
Debug manifest 提供独立设置及测试入口，不进入 Release。宿主适配依赖 TikTok 内部结构，升级 TikTok 后需要重新检查。

## 构建

准备 **JDK 17**、Android SDK Platform **36** 及可用构建工具。
通过 Android Studio、`ANDROID_HOME` 或本地 `local.properties` 配置 SDK，在项目根目录执行：

```bash
./gradlew test lintDebug lintRelease assembleDebug assembleDebugAndroidTest assembleRelease -PskipRetryTests=true --console=plain
```

`test` 检查 Debug 与 Release 的 JVM 测试，Lint 显式检查两种构建。`-PskipRetryTests=true` 排除名称匹配重试规则的 JVM 测试；移除该参数才会包含重试测试。
Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，测试 APK 位于 `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`。
未配置发布签名时，Release 输出 `app/build/outputs/apk/release/app-release-unsigned.apk`。

## Android 验证脚本

先完成上述构建，准备 Python 3.9+、`adb` 及已启动的测试设备，再执行：

```bash
python3 scripts/verify-android.py --serial emulator-5554 --skip-retry --output /tmp/tlt-android
```

脚本安装现有 Debug 与 androidTest APK，运行本地 mock 场景并收集日志、JSON 和截图；`--skip-retry` 排除重试相关场景。
脚本不会构建 APK、卸载应用、修改 TikTok 配置或框架模块开关，也不读取真实 API 配置。
Debug 与正式版包名相同、证书不同，不能直接覆盖安装；使用测试设备，或先卸载本模块。
卸载本模块不会清除 TikTok 数据，但会删除独立 Debug 沙箱；测试设置和密钥属于该 Debug 沙箱。
这些场景不依赖 TikTok，真实直播交互和外部服务需另行验证。

## 发布签名

Release 从环境变量 `TLT_SIGNING_PROPERTIES` 指向的外部 properties 文件读取签名配置：

| 字段 | 含义 |
| --- | --- |
| `storeFile` | 发布 keystore 文件路径，建议使用绝对路径 |
| `storePassword` | keystore 密码 |
| `keyAlias` | 签名密钥别名 |
| `keyPassword` | 对应密钥密码 |

设置该环境变量后重新执行 `assembleRelease`，输出 `app/build/outputs/apk/release/app-release.apk`。
签名文件和 keystore 均保存在检出目录之外，不进入 Git 或源码归档。
未配置时只生成未签名 Release，不回退到 Debug 签名；安装升级必须使用相同证书。
GitHub Actions 验证测试、Lint、Debug 和未签名 Release，不需要发布私钥。

## 核心数据边界

- 接收翻译仅修改可见 `TextView` 展示，不修改评论消息模型；迟到结果须匹配绑定对象、原文、房间及配置版本。
- 发送翻译在原 `Editable` 上替换正文，保留原生回复、@及有效 span；用户继续编辑会使旧结果失效，发送仍由用户操作原生按钮。
- 客户端使用临时标记保护普通 @用户名，完整校验后恢复；仅 mention、emoji 或空白的正文不请求服务。
- 原生表情按已知代码及宿主已渲染的图形 span 识别，保留代码并为译文创建独立图形，不移动原文 span 或共享可变尺寸；普通方括号内容继续翻译。
- 排除语言在本地判断，简体与繁体独立；勾选列表直接复用目标语言的代码、名称与顺序，其余受支持语言回填自定义代码。全部选择共用备份字段，新增可排除代码必须同时提供实际识别规则。混合或证据不足时继续翻译；该规则只影响自动接收翻译，不影响手动草稿翻译。
- 待译正文交给用户所选 AI 服务；请求创建时快照模型、提示词、超时和目标语言，不依赖后续配置变化。
- 流式传输按 API 配置保存；收到评论可合并刷新进度预览，非流式在成功后播放逐段动画，中断预览标记未完成。只缓存完整成功结果，草稿仍完整回填，不自动切换传输方式。
- 显示时机、时长和逐字／小段方式独立于 API 传输；完整后播放模式不会显示尚未成功的片段。播放按经过时间推进，缓存命中直接显示，展示设置不清缓存或重新请求。
- 默认跳过自己发送的评论，沿用宿主账号服务与消息作者 ID 比较；无法确认身份时仍按普通评论处理。开关只影响接收，不影响输入框手动翻译，变化不清除其他评论的成功缓存。
- 相同配置和原文可合并请求；成功缓存最多 512 项，自成功起保留 10 分钟。离开或切换房间、修改影响翻译的配置会清空缓存与队列。
- 并发和译文颜色变化保留成功工作；失败不立即自动重试，手动草稿优先于接收队列。

`AiTranslationSettings` 使用 SharedPreferences `tlt_live_translation`。生产 hook 运行在 TikTok 沙箱，独立 Debug 入口使用模块沙箱，两者配置各自独立。
API Key 使用 Android Keystore alias `tiktoklivetranslate.liveTranslation.v1` 和 AES-GCM 加密保存；生产配置仍遵循宿主进程和沙箱的信任边界。

「更多」页通过 Android 文档选择器调用 `exportBackup()` / `importBackup()`，不申请广泛存储权限。备份为 version 2，包含明文 API Key，导出前必须在界面确认；文件读写在后台执行，UTF-8 JSON 限制为 1 MiB。
导入先完整验证并准备加密密钥，再一次提交；取消、无效格式及读取失败不修改配置。只接受 version 2，每个配置必须明确提供字符串 `api_key`，使用文件中的密钥，空值清除该配置密钥。
`exportPublic()` / `importPublic()` 继续用于不含密钥的 version 1 公共快照，不导出或导入密钥。备份内容不得写入日志或 Activity 保存状态。
`reset()` 清空专用偏好文件、模型及加密密钥条目，再统一通知刷新。界面要求确认；导入／导出正在处理时不能重置。

`RuntimeLog` 写入框架日志及宿主缓存 `tlt-runtime.log`，启动时轮换上一份，当前日志上限 256 KiB。
日志用于诊断，不作为评论或密钥备份；构建和验证产物不应混入生产源码。
