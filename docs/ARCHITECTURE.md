# 架构与数据边界

本项目是包名 `com.huayu.tiktoklivetranslate`、版本 1.0.0 的独立 Android Gradle 工程。根目录的 `./gradlew` 构建 `:app`，不引用原 `TiktokPatchXposed` 工程，也不需要其 APK、设置或运行时组件。独立性检查、当前构建与交付产物见 [验收记录](VERIFICATION.md)。翻译及必要基础代码由原项目抽取，来源与许可见 [README](../README.md#来源与许可)。

## 运行入口

模块同时打包两套 Xposed 入口，功能代码共用同一层 hook 抽象。

| 部分 | 职责 |
| --- | --- |
| `ModuleMain` | 现代 libxposed 入口，依赖编译期 API 102；通过 `META-INF/xposed/java_init.list` 声明 |
| `MainHook` | legacy Xposed 入口，通过 `assets/xposed_init` 声明；legacy API JAR 仅用于编译 |
| `Hooks` | 将两种框架的 before／after、结果和异常语义转成统一接口；进程内只接受第一个后端，避免重复安装 |
| `Module` | 限定目标 TikTok 包，安装设置宿主桥接；仅在 TikTok 主进程的 Application attach 后启动直播功能 |

现代描述文件声明最低 API 101、目标 API 102，项目面向 Vector 2.2 的现代 API 102 和兼容的 legacy 框架。独立 Release 已在 TikTok 47.7.3／Vector 2.2 中加载；legacy 入口及其他宿主组合仍需各自验证，不能仅凭 APK 中存在描述文件判断实际兼容。

目标包固定为 `com.zhiliaoapp.musically` 与 `com.ss.android.ugc.trill`。`Module` 将设置入口、代码索引和翻译安装分开处理，一项发现失败时记录状态，其他项仍可继续安装。

## 设置宿主与界面

`SettingsEntry` 在「设置与隐私」页面内顶部插入「直播翻译／LIVE translation」。用户路径为个人页右上菜单 → 设置与隐私 → 直播翻译，点击后直接打开翻译根设置页；最终入口与原生间距验收见 [验收记录](VERIFICATION.md)。`OpenInTikTok` 是安装 APK 的启动器及框架设置按钮桥接，它只负责启动可用的目标 TikTok 并附带本模块的打开标记。

`SettingsEntry.installHost()` 通过本模块专属 Intent extra 将 TikTok 的设置 Activity 实例替换为 `ModSettingsActivity`。设置页运行在 TikTok 进程中，使用宿主资源与上下文；其根页面直接加载 `LiveTranslationSettingsPage`，无需经过原项目的功能分类。

`ModSettingsActivity` 保留页面栈、底部面板、窗口 insets、键盘避让、浅／深色和返回行为。`LiveTranslationSettingsPage` 管理接收／发送开关、目标语言、排除语言、并发数、提示词、翻译超时、译文颜色及模型配置。模型编辑采用暂存草稿，保存前修改不会覆盖已保存配置。

Debug manifest 额外声明可直接打开的设置 Activity 及 `LiveTranslationTestActivity`。这些入口只用于独立 Debug 检查，不进入 Release。

## 翻译流程

```mermaid
flowchart TD
    E[现代或 legacy 框架入口] --> H[Hooks 与 Module]
    H --> S[SettingsEntry 与设置页面]
    H --> L[LiveTranslationHooks]
    S --> C[AiTranslationSettings]
    L --> P[LiveTranslation 展示与输入状态]
    C --> P
    P --> Q[TranslationDispatcher]
    Q --> A[AiTranslationClient]
    A --> R[所选 AI 服务]
    R --> A
    A --> Q
    Q --> P
```

### 宿主发现

`Discovery`／`DexFinder` 根据稳定类名、字符串指纹、方法调用与类型结构查找混淆代码，结果按 TikTok 构建标识缓存在 `tlt_index`。`Relocated` 处理宿主实际加载的代码路径。解包扫描使用缓存目录中的 `tlt_dex` 临时文件，初始化结束后释放索引资源。

`LiveTranslationHooks` 连接直播房间可见性、评论 holder 绑定和原生输入窗口。房间 ID、当前 Activity 和可见 View 共同限定结果归属；扫描输入树使用 `LiveTranslationScanGate` 节流，减少布局回调中的重复工作。

现有适配依据是 TikTok 47.7.3／versionCode 2024707030／ARM64。稳定入口包括 `LivePlayFragment`、`LiveEmojiInputDialogFragment`，评论 holder 从 `ChatViewHolder` 指纹和消息结构发现。混淆类名是调试线索，其他版本仍需验证。

### 接收评论

`LiveTranslation` 为可见 `TextView` 建立展示状态，保留原文、span 及原生展示属性，在尾部追加翻译中、译文或失败提示。译文不修改评论消息模型。`TranslationAppearance` 规范化用户选择的颜色，只有成功译文使用该色；默认保持原有浅蓝。颜色变化重新绘制现有译文，不触发翻译请求，不改变原文、昵称及进度／失败状态。

失败状态包含独立「重试」点击区；正文仍保持原生触摸与长按行为。重复点击不增加并发请求，隐藏／回收会取消请求并清理临时状态。迟到结果须通过绑定对象、原文、房间和配置版本检查才能显示。

`LiveTranslationLanguagePolicy` 在本地判断是否跳过。简体与繁体独立，默认排除项跟随接收目标；共享中文在任一中文项被选中时跳过，有明确简繁证据则分别判断，混用或不确定仍翻译。字符证据来自 `OpenCcChineseScriptData` 的派生集合；不执行简繁转换。此策略不影响手动翻译输入框。

### 发送前草稿

Composer 通过原生回复 `CharacterStyle` span 确定完整回复人范围，包括带空格、emoji 的显示名；只把正文交给客户端。译文及恢复原文在原 `Editable` 上替换最小正文范围，保留原生 span、引用与选择区的有效边界。输入过滤器预检一次，拒绝或截断时保留原输入；修改保护 UTF-16 surrogate 边界。

工具条跟随输入和引用位置变化，统一窗口坐标，留出引用上方间隙。输入框 detach 时立即取消请求和监听，将 decor 工具条移除延后到下一条主线程消息，避免在 Android 正在遍历窗口子 View 时同步改动数组；移除前检查 parent 和重新 attach 状态。

翻译期间用户继续编辑会使旧结果失效。工具条不触发 TikTok 发送动作，发送由用户操作原生按钮完成。

### 客户端与调度

`AiTranslationClient` 封装 OpenAI Chat Completions、OpenAI Responses、Claude Messages 与 Gemini GenerateContent；`AiModelCatalog` 负责模型列表。Responses 接受完整 JSON 或 SSE，并在完整成功结果后交付译文。翻译选项在创建任务时快照，包含提示词和超时。内置提示词针对直播口语，用户可编辑模板；`{targetLanguage}` 替换为当前 BCP 47 目标。实际请求始终追加目标语言、仅返回译文、将待译内容视为数据及完整保留临时 @标记等固定规则，不依赖自定义模板是否包含这些约束。

客户端将普通 @用户名替换为随机临时标记，校验返回结果中标记是否完整且唯一后恢复。原生回复前缀在进入客户端前已被剥离。只包含 mention／emoji／空白的正文不请求服务。特定 U+2063 分隔、内部至少 16 个 U+200B／U+200C 的二进制异常块在交付前移除；正常 ZWJ emoji、语言 ZWNJ 等字符保留。

`TranslationDispatcher` 统一处理并发、取消、重复请求合并与缓存：

- 并发 1–10，默认 2；手动草稿优先于接收队列。
- 接收队列上限 32，手动队列上限 8。
- 相同模型配置、提示词、超时、目标语言和原文共用请求；成功缓存最多 512 项，从请求成功完成时起保留 10 分钟，命中只更新淘汰顺序，不延长有效期。
- 降低并发不打断已运行任务；离开或切换房间，以及影响翻译的配置变化，都会清空缓存与队列并使旧订阅失效，仅改并发或译文颜色不清空。
- 翻译整体预算从入队起算，默认 15 秒，可配置为 5–120 秒；HTTP 连接、读取及总 deadline 使用排队后的剩余时间。测试翻译走相同预算，模型列表使用独立时限。
- 服务限流会暂缓自动队列；失败不立即自动重试。

## 配置和密钥

`AiTranslationSettings` 通过传入的 application context 访问独立 SharedPreferences **`tlt_live_translation`**。生产路径使用 TikTok 沙箱，Debug 独立入口使用模块应用沙箱。两者各自拥有数据；独立包名不代表生产 hook 在另一个 UID 中执行。

API Key 使用 Android Keystore 的 **`tiktoklivetranslate.liveTranslation.v1`** alias 和 AES-GCM 加密后保存。本模块不打开旧项目的设置文件、不查询旧 alias，也不自动导入旧凭据。独立命名避免混用原模块配置，不改变 Android 对宿主进程和沙箱的信任边界。

公共配置仅通过核心 `exportPublic()`／`importPublic()` API 提供，当前设置界面没有导入导出按钮。JSON 包含模型公开字段、当前选择、开关、目标／排除语言、并发数、`prompt_template`、`timeout_seconds` 和 `translation_color`，导出不含 API Key；自定义思考 JSON 也会导出，调用方不能把它当作秘密存储。

`importPublic()` 先解析和验证，再提交整组公共设置；同一模块内已有配置只有在 ID、协议和地址相同的情况下保留其现存密钥，导入其他端点不会借用旧凭据。旧泛中文 `zh` 排除项规范化为简／繁两项；缺省与显式空列表分别表示跟随目标、允许全部语言。缺少新增字段的旧公共 JSON 仍可导入，提示词、超时和颜色使用默认值；公共格式版本仍为 1。提示词会 trim，空白恢复默认，超过 8000 个 UTF-16 code unit 时拒绝；超时范围 5–120 秒。颜色空字符串表示原有浅蓝，显式颜色规范化为不透明 `#RRGGBB`。reset 同时恢复这些字段。

配置监听会刷新设置页和翻译状态。仅改并发不丢弃成功工作，颜色只更新展示；影响模型、提示词、超时、目标或排除规则的改动会使旧结果失效。

## 日志与验证边界

`RuntimeLog` 将模块诊断写入框架日志及宿主缓存中的 `tlt-runtime.log`，每次启动轮换上一份为 `tlt-runtime-prev.log`，当前日志上限 256 KiB。`FeatureStatus` 记录安装步骤状态。日志不构成评论或密钥备份。

测试源码分为 JVM 逻辑／HTTP mock，以及使用真实 Android View、Editable、窗口和本地 HTTP mock 的 instrumentation。真实 TikTok 和外部 API 验证单独记录，原工程的测试或真实 TikTok 记录不自动成为本项目的通过证据。当前版本的通过数量、构建、签名、交付产物及直播交互范围见 [验收记录](VERIFICATION.md)。失败重试未纳入本轮真实 API 验证。

可复用的 `scripts/verify-android.py` 安装已构建的 Debug 与 androidTest APK、运行 instrumentation 场景，并收集日志、结果 JSON 和截图，使用方法见 [README](../README.md#从源码构建)。脚本支持 `--skip-retry` 排除重试场景；JVM 通过 `-PskipRetryTests=true` 排除相应测试。Debug 与正式版包名相同、证书不同，脚本不能直接覆盖已安装的正式版，应使用测试设备或先卸载本模块。脚本本身不卸载包、不修改 TikTok 配置或框架模块开关；卸载本模块不会清除 TikTok 数据，独立 Debug 沙箱则随卸载移除。测试的设置与密钥属于该 Debug 沙箱。

## 构建与发布签名

Release 构建从 `TLT_SIGNING_PROPERTIES` 指向的外部 properties 文件读取 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。未设置时输出 `app-release-unsigned.apk`，配置后输出 `app-release.apk`，不再使用 Debug 签名作为发布回退。签名材料保存在检出目录之外，不进入源码归档。正式发布证书与 Debug 证书不同，安装升级需要相同证书。GitHub Actions 只验证测试、Lint、Debug 和未签名 Release，不需要发布私钥。
