# 开发与验证

## 构建环境

- JDK 17
- Android SDK Platform 36
- Python 3.9 或更新版本，用于 Android 场景测试

CI 使用 JDK 17、Android SDK Platform 36 和 Build-Tools 36.0.0。Gradle Wrapper 位于项目根目录。Android SDK 未被 Gradle 自动发现时，设置 `ANDROID_SDK_ROOT` 后再运行任务。

## 单元测试与构建

    ./gradlew test
    ./gradlew lintDebug lintRelease assembleDebug assembleDebugAndroidTest assembleRelease

未提供发布签名配置时，release APK 是 unsigned APK。Debug APK 输出在 `app/build/outputs/apk/debug/`。

## Android 场景测试

Debug 测试 APK 使用独立包名 `com.ssrtvb.tiktoklivetranslate.debug`，与正式模块隔离。HTTP 请求由测试 APK 中的本地 mock 服务处理，使用测试假凭据，不需要 TikTok、Xposed 框架、真实 API 或账号。

设备启动并连接 adb 后，运行：

    ./gradlew assembleDebug assembleDebugAndroidTest
    python3 scripts/verify-android.py --serial DEVICE_SERIAL

默认运行 141 个通用 Android 场景并检查截图。`--skip-retry` 跳过 25 个重试相关场景，运行其余 116 项并校验跳过数量。需要定向排查时，可通过 `--only-scenario exactScenarioName` 运行一个场景。脚本也支持 `--adb` 指定 adb，或省略 `--serial` 让它选择唯一在线设备。脚本不会启动或关闭模拟器。日志、结果和截图写入 `build/verification/android/`。

通用测试不覆盖 TikTok 私有资源和运行时 Hook。针对当前适配版本的真实环境验证应使用 README 兼容性章节列出的 TikTok 版本，并在有 Xposed 兼容框架的设备上检查直播字幕、说话人、评论翻译、置顶评论和草稿恢复。

## 正式签名

发布签名配置应保存在仓库外，并通过 `TLT_SIGNING_PROPERTIES` 指向 properties 文件。该文件中的 `storeFile` 路径相对于 properties 文件所在目录解析：

    TLT_SIGNING_PROPERTIES=/path/to/release.properties ./gradlew assembleRelease

不要把 keystore、签名配置或正式签名 APK 加入 Git。
