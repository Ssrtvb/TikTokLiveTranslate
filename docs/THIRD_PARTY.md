# 第三方来源与许可

本项目源码中的原模块代码保留 MIT 声明，OpenCC 派生字符数据保留 Apache License 2.0 与修改说明，入口见 [README 的来源与许可](../README.md#来源与许可)。本文件补充随源码分发、仅用于编译的 legacy Xposed API JAR。

## Xposed Framework API 82

| 项目 | 核对结果 |
| --- | --- |
| Maven 坐标 | `de.robv.android.xposed:api:82` |
| 仓库内文件 | [`app/libs/xposed-api-82.jar`](../app/libs/xposed-api-82.jar) |
| 上游发布文件 | [官方 API 82 JAR](https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar) |
| 上游发布元数据 | [官方 POM](https://api.xposed.info/de/robv/android/xposed/api/82/api-82.pom)，本地保留[原始副本](licenses/Xposed-api-82.pom) |
| 对应源码发布物 | [官方 sources JAR](https://api.xposed.info/de/robv/android/xposed/api/82/api-82-sources.jar) |
| 许可 | POM 明确声明 Apache Software License, Version 2.0；保留[许可全文](licenses/Xposed-API-LICENSE.txt) |
| 上游版权声明 | Copyright 2013 rovo89, Tungstwenty，见[保留的上游 NOTICE](licenses/XposedBridge-NOTICE.txt) |

2026-12-11 核对时，本地 JAR 为 **25,478 bytes**，与上述官方 API 82 JAR 的字节和 SHA-256 完全相同，未作修改：

```text
f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25
```

POM 与 sources JAR 的 SHA-256 分别为：

```text
0e0daea8a0f99e385d9027bfe000528ec28a88008867f8e27b6baef2d3184bf4  api-82.pom
d5ac18df47e6c4cfc5f5ec9ee76a3b47982281d3c562bc89889d732571a48a4f  api-82-sources.jar
```

上游当前可用发布路径为 `https://api.xposed.info/de/robv/android/xposed/api/82/` 下的文件地址；带 `/repo/` 的旧路径在本次核对时返回 404。

本项目通过 [`compileOnly(files("libs/xposed-api-82.jar"))`](../app/build.gradle.kts) 引用该 JAR，作为 legacy Xposed 接口的编译依赖。JAR 随源码仓库和源码归档分发，**不打包进模块 APK**；设备上的实际 Xposed 实现由用户安装的框架提供。

[XposedBridge 上游 NOTICE](https://github.com/rovo89/XposedBridge/blob/art/NOTICE.txt) 在此按原文保存，未修改。其中的 “INCLUDED LIBRARIES” 段落描述完整 XposedBridge 上游产品的 Apache Commons Lang／Spring 来源，并不表示本项目的编译 API JAR 或模块 APK另外捆绑了这些库。本地 API JAR 的条目中没有这些库的类；本项目也未复制这些库的源码或运行实现。

上述来源与校验说明针对本仓库直接分发的 API 82 JAR；其他通过 Gradle 下载的构建工具和依赖仍适用各自上游许可。
