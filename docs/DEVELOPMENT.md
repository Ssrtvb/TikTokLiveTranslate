# 开发与构建

[项目首页](../README.md) · [使用指南](GUIDE.md) · [第三方来源与许可](THIRD_PARTY.md)

## 构建环境

项目使用仓库根目录的 Gradle Wrapper。CI 采用 JDK 17、Android SDK Platform 36 和 Build-Tools 36.0.0。应用以 Java 11 为源码和字节码兼容级别，最低支持 API 27，编译和目标 API 均为 36。[应用构建配置](../app/build.gradle.kts) · [CI 配置](../.github/workflows/build.yml)

让 Gradle 通过环境变量 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 找到 Android SDK。使用 SDK 命令行工具时，可在项目根目录按 CI 的方式安装依赖并执行检查与构建。

```sh
sdkmanager 'platform-tools' 'platforms;android-36' 'build-tools;36.0.0'
./gradlew lintDebug lintRelease assembleDebug assembleRelease --console=plain
```

Windows 下使用 `gradlew.bat`。日常调试可单独运行 `./gradlew assembleDebug`。

| 产物 | 路径 | 说明 |
| --- | --- | --- |
| Debug | `app/build/outputs/apk/debug/` | 应用 ID 为 `com.ssrtvb.tiktoklivetranslate.debug`，可与发布版并存 |
| Release | `app/build/outputs/apk/release/` | 应用 ID 为 `com.ssrtvb.tiktoklivetranslate`，启用 R8 和资源压缩，默认产出未签名 APK |
| Android Lint | `app/build/reports/lint-results-*` | 分别查看 Debug 和 Release 的检查结果 |

推送到 `main` 或提交拉取请求会触发 CI。工作流将 Debug APK、未签名的 Release APK 和 Lint 报告汇总到 `unsigned-build-and-reports`。

## 源码与包职责

应用只有一个 Gradle 模块 `app`。根包 `com.ssrtvb.tiktoklivetranslate` 只保留四个入口类，其余代码按功能划分为九个子包。[Java 源码](../app/src/main/java/com/ssrtvb/tiktoklivetranslate/)

| 子包 | 职责 |
| --- | --- |
| `core` | 模块初始化、Hook 注册与协调 |
| `compat` | 识别宿主组件和可用入口，检测功能可用性 |
| `translation` | 翻译服务协议、文本保护、请求调度与响应解析 |
| `comment` | 识别直播评论和置顶内容，绑定评论行、显示译文与操作按钮 |
| `composer` | 输入框翻译、目标语言切换与草稿恢复 |
| `caption` | 读取直播音轨，分段识别语音，处理说话人、字幕和历史回看 |
| `settings` | 模型与配置管理、设置页面、备份与恢复 |
| `ui` | 通用界面组件、字体、图标和配色 |
| `util` | 跨功能共用的工具方法 |

### 入口与打包

| 根包入口 | 用途 | 声明位置 |
| --- | --- | --- |
| `MainHook` | 传统 Xposed 入口 | [assets/xposed_init](../app/src/main/assets/xposed_init) |
| `ModuleMain` | 现代 Xposed 入口 | [java_init.list](../app/src/main/resources/META-INF/xposed/java_init.list) |
| `OpenInTikTok` | 从框架管理器打开 TikTok 内的设置页 | [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) |
| `ModSettingsActivity` | 由 Hook 在 TikTok 进程中创建，承载设置页面 | [ModSettingsActivity.java](../app/src/main/java/com/ssrtvb/tiktoklivetranslate/ModSettingsActivity.java) |

两套 Xposed API 均作为 `compileOnly` 依赖，运行时由框架提供。改动入口或作用域时，同步核对入口类全名、两套作用域声明和 R8 保留规则。Release APK 需保留 `META-INF/xposed/` 内的模块描述文件。[传统作用域](../app/src/main/res/values/arrays.xml) · [现代作用域](../app/src/main/resources/META-INF/xposed/scope.list) · [模块描述](../app/src/main/resources/META-INF/xposed/module.prop) · [R8 规则](../app/proguard-rules.pro)

## Release 签名

将 keystore 和签名配置文件存放在仓库外的受限目录。Gradle 在配置阶段读取环境变量 `TLT_SIGNING_PROPERTIES`，请用绝对路径指向 Java Properties 文件。只在需要签名的构建中设置该变量。

| 属性名 | 内容 |
| --- | --- |
| `storeFile` | keystore 路径。相对路径从 **Properties 文件所在目录** 解析 |
| `storePassword` | keystore 密码 |
| `keyAlias` | 用于签名的密钥别名 |
| `keyPassword` | 该密钥的密码 |

在已获授权的发布环境中执行签名构建，按实际文件位置替换命令中的路径。

```sh
TLT_SIGNING_PROPERTIES=/path/to/release.properties ./gradlew assembleRelease
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

`apksigner` 随 Android SDK Build-Tools 提供。更新已有发布版时，核对应用 ID、版本号和签名证书 SHA-256 指纹，使用与已安装版本兼容的签名。将 keystore、签名配置和含密钥的设置备份保存在受限环境中。正式签名 APK 通过发布渠道分发，避免将这些文件提交到 Git。

## 设备验证

CI 检查代码和构建产物。运行时行为需要在启用 Xposed 兼容框架的设备上验证，建议先记录 TikTok、框架和模块版本。若同时安装了 Debug 与 Release，为同一 TikTok 作用域只启用其中一个版本，然后重启 TikTok。[兼容性](../README.md#兼容性)

1. 从 TikTok 和框架管理器分别打开设置页，在进入直播间后重新查看「功能状态」。
2. 用已授权的服务配置分别运行「测试翻译」和「测试语音识别」。测试会发出实际请求，可能计费。
3. 观察普通评论、主播介绍和置顶评论的翻译与滚动恢复。在输入框翻译草稿，检查原文恢复和重新打开输入框后的状态，完成后清空测试草稿。
4. 检查字幕三种显示模式、历史回看、CC 收起与恢复、拖动缩放及键盘避让。有 PK 或连麦时，观察说话人标签和麦位代号。[使用指南](GUIDE.md#直播音频字幕)
