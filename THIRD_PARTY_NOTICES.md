# 第三方依赖与许可清单

本文件记录仓库直接依赖、测试依赖、构建工具及内置前端资产的许可证核对结果。许可证名称取自各依赖随附 POM/许可文件或上游仓库；最终发布前请由项目作者确认是否需要补充完整的许可证原文或应用内「开源许可」页面。

## 运行时依赖（进入 APK）

| 组件 | 版本 | 许可证 | 用途/说明 |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.15.0 | Apache-2.0 | Kotlin 扩展 |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | Compose Activity 集成 |
| AndroidX Lifecycle Runtime Compose | 2.8.7 | Apache-2.0 | 生命周期与状态收集 |
| AndroidX Compose BOM | 2024.10.01 | Apache-2.0 | 统一管理 Compose 版本（UI / Foundation 1.7.5、Material3 1.3.1、material-icons-core 1.7.5 等） |
| AndroidX Compose UI / Foundation / Material3 / Material Icons Core | BOM 管理 | Apache-2.0 | Jetpack Compose UI |
| OkHttp | 4.12.0 | Apache-2.0 | 网络请求（含 Okio 等 Apache-2.0 传递依赖） |
| Jsoup | 1.18.1 | MIT | HTML 解析与清洗 |
| Coil Compose | 2.7.0 | Apache-2.0 | 图片加载与降采样 |
| AndroidX Security Crypto | 1.1.0-alpha06 | Apache-2.0 | EncryptedSharedPreferences / MasterKey |
| AndroidX WebKit | 1.12.1 | Apache-2.0 | WebViewAssetLoader 安全加载本地 Word 预览资源 |
| Kotlinx Coroutines Android | 1.9.0 | Apache-2.0 | 协程与主线程调度 |
| Kotlin Standard Library | 2.0.21 | Apache-2.0 | Kotlin 运行时 |

## 内置前端资产（`app/src/main/assets/docx_viewer/`）

| 组件 | 版本 | 许可证 | 说明 |
| --- | --- | --- | --- |
| docx-preview | 0.4.1 | Apache-2.0 | Word `.docx` 分页渲染；完整文本见 `assets/docx_viewer/LICENSES.txt` |
| JSZip | 3.10.2 | MIT（双许可 MIT / GPLv3，本项目选择 MIT） | DOCX ZIP 解包；版本与 tarball SHA-256 见 `assets/docx_viewer/VERSIONS.txt` |
| pako | 随 JSZip 3.10.2 打包 | MIT | JSZip 内部使用的压缩库；`jszip.min.js` 文件头保留其 MIT 声明与上游链接 |

> 结论：JSZip 的双许可证允许选择 MIT，因此没有引入 GPLv3 的源码分发义务。打包后的 `docx-preview.min.js` 与 `jszip.min.js` 文件头仍保留各自许可标识；`LICENSES.txt` 包含 docx-preview 与 JSZip 的许可文本。若需要更严格的合规包，建议在 `LICENSES.txt` 中补充 pako 的完整 MIT 文本（当前在 `jszip.min.js` 头部有引用链接）。

## 仅测试依赖（不进入 APK）

| 组件 | 版本 | 许可证 | 说明 |
| --- | --- | --- | --- |
| JUnit | 4.13.2 | EPL-1.0 | JVM 单元测试框架；测试期依赖，不随 APK 分发 |
| SQLite JDBC (`org.xerial:sqlite-jdbc`) | 3.46.1.3 | Apache-2.0 | 内存 SQLite 迁移/同步测试；测试期依赖，不随 APK 分发 |

## 构建工具（不随源码仓库分发，不进入 APK）

| 组件 | 版本 | 许可证 |
| --- | --- | --- |
| Android Gradle Plugin | 8.7.3 | Apache-2.0 |
| Kotlin Gradle Plugin | 2.0.21 | Apache-2.0 |
| Gradle Wrapper | 8.9 | Apache-2.0 |

## 复核说明

- 核对方式：读取 Gradle 缓存中各直接依赖 POM 的 `licenses` 字段，并检查 `app/build.gradle.kts`、`assets/docx_viewer/LICENSES.txt`、`VERSIONS.txt` 与 min.js 文件头。
- 直接运行时依赖均为 Apache-2.0 或 MIT；无 GPL/AGPL 运行时依赖。测试依赖 JUnit 为 EPL-1.0，不进入 APK；SQLite JDBC 为 Apache-2.0，仅测试期使用。
- 本项目自身以 MIT License 开源，见根目录 `LICENSE`。
- 建议：在 GitHub Release 或应用内「关于/开源许可」中同时提供本清单及 `assets/docx_viewer/LICENSES.txt` 的完整文本，以满足 Apache-2.0 等许可证的告知要求。
