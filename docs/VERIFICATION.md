# 1.0.0 验收记录

日期：2026-12-11，北京时间。版本 **1.0.0 / versionCode 1**，包名 **`com.huayu.tiktoklivetranslate`**。

本记录区分最终源码与正式 APK 的验证、独立构建证明，以及新增设置之前的独立版本真实 API 实测。原 TiktokPatchXposed 工程的测试不计入本项目通过数量。按用户要求，**本轮跳过重试功能测试**。

发布入口：[源码仓库](https://github.com/Ssrtvb/TikTokLiveTranslate) · [v1.0.0 Release](https://github.com/Ssrtvb/TikTokLiveTranslate/releases/tag/v1.0.0)。使用和构建说明见 [README](../README.md)。

## 正式 APK 与签名

| 项目 | 结果 |
| --- | --- |
| 资产名 | `TikTokLiveTranslate-1.0.0.apk` |
| 文件大小 | **121,600 bytes** |
| APK SHA-256 | `48bd140a2c1974ed463d4625a6804134fd245f58a091205f24e31a589ff0e7dc` |
| 包名、版本 | `com.huayu.tiktoklivetranslate`，1.0.0 / 1 |
| Android 要求 | minSdk 27，targetSdk 36 |
| 启动桥接 | `com.huayu.tiktoklivetranslate.OpenInTikTok` |
| 签名验证 | `apksigner verify --verbose --print-certs` 通过，v2，1 个 signer |
| 证书 DN | `CN=Ssrtvb, OU=TikTok LIVE Translate` |
| 证书 SHA-256 | `785672fb4a92f05a22729ebb005b9a326d30790825fd6290111c1141a86d03ec` |
| 签名密钥 | RSA 4096 bit |

正式版使用独立发布证书，与早期 Debug 测试包不同。发布签名材料位于源码检出目录之外，通过 `TLT_SIGNING_PROPERTIES` 引用，不包含在仓库或源码归档中。未配置该环境变量时，`assembleRelease` 输出未签名 APK。

发布资产还包括 `TikTokLiveTranslate-1.0.0-source.zip` 和 `SHA256SUMS`。下载到同一目录后，可运行：

```sh
shasum -a256 -c SHA256SUMS
```

## 最终源码自动化与构建

实际执行的构建命令：

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease -PskipRetryTests=true --console=plain
```

结果为 **BUILD SUCCESSFUL in 43s**，115 个任务：26 executed、89 up-to-date。

| 检查 | 本轮结果 |
| --- | --- |
| JVM | **122 tests / 7 suites，0 failures，0 errors** |
| JVM 重试筛选 | `-PskipRetryTests=true` 排除名称匹配 `Retry`、`retry`、`Retried` 的测试，不计入 122 项 |
| Lint Debug | **0 errors，11 warnings** |
| Android instrumentation | **34 passed，0 failed，7 skipped** |
| Android 执行与截图 | **18.33 秒，20 张截图** |
| APK 构建 | Debug、androidTest、正式签名 Release 均成功 |

JVM 7 个 suite 分别为设置 22、语言策略 12、翻译客户端 49、模型列表 8、草稿策略 8、调度器 21、扫描节流 2。JVM 报告中的 skipped 为 0；重试用例由 Gradle 在执行前过滤，这不代表重试已通过。

Android 验证使用以下命令：

```sh
python3 scripts/verify-android.py --serial emulator-5554 --skip-retry --output <evidence-directory>
```

脚本核对结果数、7 项跳过记录及最终 instrumentation 完成状态；退出码为 0，未超时。Debug 与正式版使用同包名、不同证书，不能直接覆盖安装正式版；脚本在正式版安装前的 Debug 测试环境中执行，本身不卸载应用，也不修改 TikTok 内配置或框架开关。

自动化采用本地 HTTP mock、dummy 配置和真实 Android View、Editable、窗口，覆盖：

- 四种接口请求和响应、提示词变量与固定规则、@标记校验、配置保存与旧公共配置兼容、超时预算和调度隔离。
- 接收翻译进度、成功显示、简繁独立跳过、隐藏／回收／切房后拒绝旧结果。
- 译文颜色更改即时重绘且不增加请求，昵称与原文颜色保持。
- 草稿翻译、恢复、删除、编辑后作废迟到结果，原生回复 Editable、收件人 span、引用与输入过滤器。
- 工具条位置、引用可见性、窗口关闭／重挂、布局扫描节流，以及浅／深色设置、提示词、超时、颜色与键盘交互。

Android 的 7 项失败／重试相关场景明确跳过；本轮没有将失败重试计为通过项。上述测试不依赖真实服务，也不等同于全部 TikTok 版本的 hook 验证。

## 新设置界面

以下截图来自本轮独立 Debug instrumentation，模型为本地 `Android view mock`；页面数值用于测试，不代表 TikTok 内的实际配置。截图已检查可见文字、卡片、底部面板和新设置布局。

| 浅色根设置 | 深色根设置 |
| --- | --- |
| ![浅色根设置](images/release-1.0.0-live-settings-light-page.png) | ![深色根设置](images/release-1.0.0-live-settings-dark-page.png) |

| 提示词浅色编辑 | 提示词深色编辑 |
| --- | --- |
| ![提示词浅色编辑](images/release-1.0.0-live-settings-light-prompt.png) | ![提示词深色编辑](images/release-1.0.0-live-settings-dark-prompt.png) |

| 翻译超时时间 | 译文颜色预览 |
| --- | --- |
| ![翻译超时时间](images/release-1.0.0-live-settings-light-timeout.png) | ![译文颜色预览](images/release-1.0.0-live-settings-light-translation-color.png) |

## 工程独立性

将源码、构建文件与文档复制到工作区之外的临时目录，排除 `local.properties`、构建产物和本地缓存；不提供发布签名文件。使用 JDK 17、Android SDK 及项目自己的 Wrapper 执行：

```sh
./gradlew assembleRelease --console=plain
```

结果为 **BUILD SUCCESSFUL in 4s**，**43 个任务全部执行**，证明该工程可独立构建未签名 Release。临时工程包含本项目的独立依赖与构建配置，不需要原项目或其 APK。后续更新的本验收文档与展示截图不参与编译。

独立构建证明可构建性，不声称不同环境中的 APK 字节完全可复现。配置文件 `tlt_live_translation`、Keystore alias `tiktoklivetranslate.liveTranslation.v1`、hook 标识、日志、dex 索引与缓存采用独立命名；本模块不自动读取原模块配置或密钥。

## 最终正式 APK 设备确认

设备为 `emulator-5554`，Android 14 / API 34 / ARM64，TikTok **47.7.3 / 2024707030**，Vector **2.2**。

1. 卸载同包名 Debug 模块后安装正式签名 APK；未卸载或清除 TikTok，保留宿主内已有模型和 API 配置。读取设备当前安装的 `base.apk` 与发布 APK 逐字节比较一致，大小与 SHA-256 均为上表所列值。
2. 通过 Vector 管理器重新启用新模块，并勾选 `com.zhiliaoapp.musically / user 0`；框架记录确认新模块启用、作用域正确。旧模块 `com.golda.patchertiktok` 保留安装，仍为禁用状态。
3. 重启 TikTok 后，运行日志确认设置行、`X.13tI#g6` 评论绑定以及 `LiveEmojiInputDialogFragment` 输入窗口 hook 安装成功。
4. 从个人页右上角菜单进入「设置与隐私」，页面顶部只有一项「直播翻译」。桌面桥接也能打开宿主内同一设置页。正式 APK 的提示词、超时、颜色页面均可打开；默认长提示词全文、15 秒默认值、浅蓝色默认预览与保存控件完整可见。
5. 使用保留的真实服务配置，在**默认提示词、15 秒超时**下执行一次「测试翻译」：`Hello, welcome to the live room.` 返回 **「大家好，欢迎来到直播间。」**。没有打开密钥编辑页或读取密钥；没有修改宿主翻译配置，没有测试重试。
6. 验证结束 TikTok PID 为 `678`。crash buffer 与安装前基线逐字相同，`lastanr` 同样未变化，仍为 `<no ANR has occurred since boot>`。没有发送评论或回复，也没有点赞、关注或送礼。

本轮正式宿主截图为浅色、未展开键盘状态；超时面板下方的自定义项未在这批截图中显示。深色、新设置保存校验与键盘交互由前述 Debug instrumentation 覆盖。最终正式 APK 本轮只重新执行了设置入口、新设置展示及一次真实 API 测试；LIVE 接收、草稿和原生回复的真实场景见下一节历史验证，不重复计为最终 APK 实测。

## 新设置加入前的独立版本真实 API 实测

本机 `real-api-2026-12-11/` 记录了同日较早一次独立 1.0.0 构建的真实服务验证，发生在本轮新增提示词、超时和颜色设置之前，**不是上述正式签名 APK 的再次实测**。设备为 `emulator-5554`，Android 14 / API 34 / ARM64，TikTok 47.7.3 / 2024707030，Vector 2.2。

| 真实场景 | 当时确认的行为 |
| --- | --- |
| 已配置服务 | 「测试翻译」返回「你好，欢迎来到直播间。」 |
| LIVE 接收评论 | 多条英语评论下方显示实际中文译文 |
| 草稿回填 | 中文正文变为 `Hello, welcome to the livestream.`，普通 @用户名原样保留 |
| 接收评论的 @保护 | 原文和译文中的普通 @用户名逐字一致 |
| 恢复和删除 | 恢复后整稿逐字一致；退格立即改变可见字符，最终 EditText 为空 |
| 原生回复 | emoji 显示名的原生 @收件人保留，上方引用在翻译及恢复后逐字一致 |
| 关闭输入窗口 | 普通与原生回复输入均可关闭并回到同一直播间 |
| 简繁选项 | 简体中文与繁体中文为两个独立开关 |

该次开始与结束 TikTok PID 均为 24387，crash buffer 和 `lastanr` 与基线相同。没有发送评论或回复，没有读取、复制或修改 API Key。草稿已清空，网络状态已恢复；重试按用户要求停止，没有点击重试。

当时点击翻译后追加文字，等待超过旧默认时限后新草稿保持，但未捕获编辑前的「翻译中」状态，因此不能单独证明编辑发生在哪个网络阶段。滚回后看到旧译文，也不能精确证明没有新增网络请求；生产日志没有逐请求、缓存命中或本地语言跳过计数。缓存与语言策略的精确逻辑由本项目自动化验证，真实 API 记录仅证明对应界面现象。

## 证据索引与范围

本机原始证据位于工作区 `.setup/live-translation-verification/`，不作为仓库必需文件或源码 ZIP 内容：

| 目录 | 关键证据 |
| --- | --- |
| `release-1.0.0/` | `build.log`、`test-summary.json`、`package.txt`、`signature.txt` |
| `release-1.0.0/android/` | `result.json`、`instrumentation.log`、安装日志、20 张截图 |
| `release-1.0.0/` 独立构建 | `independent-copy.json`、`independent-build.log` |
| `release-1.0.0/` 正式设备 | `installed-official.json`、`modules-final.txt`、`official-host-summary.json`、`official-host-runtime.log`、`official-host-*.xml/png`、`official-api-test-result.xml/png`、`official-secondary-settings.xml/png`、crash／ANR 前后记录 |
| `real-api-2026-12-11/` | `VERIFICATION.md`、`verification-summary.json`、对应草稿与原生回复 XML／截图、crash／ANR 前后记录 |

真实 API 摘要的 19 项证据一致性检查是采集材料核对，不是新增 19 项生产测试。其他 TikTok 版本、Trill、legacy 框架组合、所有用户名形态、真实发送路径及全部卡死路径未作穷举验证。
