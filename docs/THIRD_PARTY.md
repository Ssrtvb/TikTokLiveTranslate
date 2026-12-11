# 第三方来源与许可

## MIT 许可代码

项目及复用代码的版权与许可声明保留在 [LICENSE](../LICENSE) 和随 APK 分发的 [MIT 许可声明](../app/src/main/assets/licenses/Extracted-code-MIT-LICENSE.txt) 中。

## OpenCC 字符数据

简繁识别使用由 [OpenCC 1.1.9](https://github.com/BYVoid/OpenCC/tree/ver.1.1.9) 字符数据派生的本地判定集合，仅判断字符证据，不执行简繁转换，也未捆绑 OpenCC 可执行程序或运行库。

保留 [Apache License 2.0](../app/src/main/assets/licenses/OpenCC-LICENSE.txt) 及 [来源、修改说明和原始数据 SHA-256](../app/src/main/assets/licenses/OpenCC-NOTICE.txt)。

## Xposed Framework API 82

[`app/libs/xposed-api-82.jar`](../app/libs/xposed-api-82.jar) 对应 `de.robv.android.xposed:api:82`，取自 [官方 JAR](https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar)，未作修改。仅通过 `compileOnly` 编译，不进入模块 APK；实际运行实现由设备上的框架提供。

| 文件 | SHA-256 |
| --- | --- |
| [API JAR](https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar)（25,478 bytes） | `f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25` |
| [POM](https://api.xposed.info/de/robv/android/xposed/api/82/api-82.pom) | `0e0daea8a0f99e385d9027bfe000528ec28a88008867f8e27b6baef2d3184bf4` |
| [Sources JAR](https://api.xposed.info/de/robv/android/xposed/api/82/api-82-sources.jar) | `d5ac18df47e6c4cfc5f5ec9ee76a3b47982281d3c562bc89889d732571a48a4f` |

POM 声明 Apache License 2.0；仓库保留 [原始 POM](licenses/Xposed-api-82.pom)、[许可全文](licenses/Xposed-API-LICENSE.txt) 和 [上游 NOTICE](licenses/XposedBridge-NOTICE.txt)（Copyright 2013 rovo89, Tungstwenty）。NOTICE 的 “INCLUDED LIBRARIES” 段落描述完整上游 XposedBridge 产品，不代表本模块另外捆绑这些库。

其他通过 Gradle 获取的构建工具和依赖适用各自上游许可。
