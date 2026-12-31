# 微信公众号科研（新知识）

把微信公众号文章、PDF、Word 与视频链接收进手机，统一完成**离线阅读、划线高亮与批注、整理、每日推荐、可选 AI 摘要、导出与本地备份**。所有数据保存在手机本地 SQLite 与私有目录中，不依赖项目服务端，也不要求注册账号。

**当前版本：v3.3.0**（versionCode **22** / 数据库 **v9** / 备份 JSON **v3**，minSdk 26 / targetSdk 34 / compileSdk 35）

[![Release](https://img.shields.io/github/v/release/qiangxia943-star/xinzhishi?label=Release)](https://github.com/qiangxia943-star/xinzhishi/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3ddc84)

## ⬇️ 下载 v3.3.0

| 项目 | 值 |
| --- | --- |
| **直接下载** | **[xinzhishi-v3.3.0.apk](https://github.com/qiangxia943-star/xinzhishi/releases/download/v3.3.0/xinzhishi-v3.3.0.apk)**（即本地 `新知识.apk`） |
| Release 页面 | <https://github.com/qiangxia943-star/xinzhishi/releases/tag/v3.3.0> |
| 备用下载仓库 | <https://github.com/qiangxia943-star/xinzhishi-downloads/releases/latest> |
| 附件文件名 | `xinzhishi-v3.3.0.apk`（GitHub Release 附件名仅支持 ASCII，Release 页面标签显示为「新知识.apk」；文件内容与本地 `新知识.apk` 完全一致） |
| 文件大小 | **13,518,255 字节** |
| SHA-256 | `93074698721F89BB99A96B2C86D95AE2CFE610E1A25C5869EDD633D3A172C831` |
| 包名 / 版本 | `com.xinzhishi.app` / `3.3.0`（versionCode 22） |
| 系统要求 | Android 8.0+（API 26） |
| 签名 | Android Debug 证书（APK Signature Scheme v2），适合侧载与覆盖升级；上架应用商店前请使用自有 release keystore 重新签名 |

校验安装包：

```powershell
Get-FileHash -Algorithm SHA256 ".\xinzhishi-v3.3.0.apk"
# 或 Linux / macOS
sha256sum xinzhishi-v3.3.0.apk
```

应得到 `93074698721F89BB99A96B2C86D95AE2CFE610E1A25C5869EDD633D3A172C831`。

> 安装包仅作为 GitHub Release 附件发布，**不提交到源码仓库**；`.gitignore` 已排除 `*.apk`、`*.db`、`*.keystore`、`local.properties` 等本地产物。

## 界面预览

| 阅读页：4 色划线高亮 | 重叠高亮详情 |
| --- | --- |
| ![阅读页划线高亮](docs/screenshots/01_reader_highlights.png) | ![重叠高亮详情](docs/screenshots/02_overlap_highlight_detail.png) |
| **批注编辑（4 色可选）** | **导出 Markdown / HTML / PDF / 长图 PNG** |
| ![批注编辑](docs/screenshots/03_annotation_editor.png) | ![导出格式](docs/screenshots/04_export_formats.png) |
| **离线正文快照** | **每日科研推荐** |
| ![离线阅读](docs/screenshots/05_offline_reader.png) | ![每日推荐](docs/screenshots/06_daily_recommend.png) |
| **设置与本地备份** | **阅读进度恢复** |
| ![设置与备份](docs/screenshots/07_settings_backup.png) | ![阅读进度](docs/screenshots/08_reading_progress.png) |

## 核心功能

### 📥 微信文章收藏与整理

- **多种收藏入口**：剪贴板自动识别 `mp.weixin.qq.com` 链接、系统分享 / 打开方式、手动粘贴链接；同一链接自动去重，重复收藏会复用已有条目。
- **文件夹与标签**：默认「未分类」+ 自定义文件夹，长按 / 左滑快速移动、星标、已读、删除；删除支持 Snackbar 撤销与事务回滚。
- **搜索与筛选**：按标题、公众号、摘要、标签搜索；全部 / 未读 / 星标 / 文件夹组合筛选；列表 / 相册双视图与时间线按导入日期分组。
- **统一资料库**：微信文章、PDF、Word `.docx`、视频链接统一进入收藏库，记录阅读进度、导入时间与来源。

### 📖 离线阅读与正文快照

- 打开微信文章时自动保存一份**本地正文快照**；断网或原文不可访问时自动回退离线正文，顶部明确提示「离线正文 · 保存于 …」，可一键重新加载原文。
- 原文页支持主题同步、子页导航、阅读进度记忆与「回到上次阅读位置」。
- 离线快照只保存在 App 私有目录；删除文章时可一并清理，撤销删除时事务性恢复。

### ✍️ 4 色划线高亮与批注（v3.3.0 核心）

- 阅读页长按 / 选择正文后，在浮动工具条中选择 **暖黄 / 青绿 / 天蓝 / 柔粉** 4 种颜色创建高亮，并可添加、编辑、清空最长 4000 字批注。
- 支持**重叠高亮**：同一处有多条高亮时弹出「高亮详情」面板，可逐条查看、改色、编辑批注、复制摘录、删除。
- 高亮列表按正文顺序排列并标注「已定位 / 未定位」；点击条目自动滚动到对应段落并闪烁提示，长文跳转更省力。
- **锚点安全重定位**：正文局部编辑后尽量自动找回原位置；无法可靠定位时诚实标记「原文已变化，暂无法定位」，不会把批注错贴到相似句子上。
- 导出 Markdown / HTML / PDF / 长图 PNG 时可选择是否包含划线高亮与批注；备份 JSON v3 包含批注、阅读进度与状态。

### 📄 PDF / Word 资料阅读

- **PDF**：本地导入分页阅读、缩放、页码 / 百分比进度记忆与续读；支持从系统分享直接导入。
- **Word `.docx`**：内置离线 `docx-preview` + `jszip` 预览引擎，优先保留表格、图片、上下标、列表与分页版式；在受限 WebView 沙箱中渲染，无外部请求、不修改原件；失败自动降级到富 HTML / 纯文本并明确提示。`.doc` 提供外部应用打开指引。
- 本地附件复制到 App 私有目录，卸载前请保留原件或使用导出功能。

### 🔬 每日科研推荐

- 预置 **arXiv、OpenAlex、Crossref** 学术源与 **量子位、少数派** 中文源；中文源目录可一键订阅 Solidot、IT之家、InfoQ 中文、爱范儿；支持自定义 HTTPS RSS / Atom 源。
- 按收藏标签与兴趣计算推荐理由，可一键「转入收藏」或标记未读 / 星标。
- 中文信息按来源诚实标注：原生中文（native）、AI 翻译标题（ai）、规则导读（rule，明确标注「非翻译」）；无 AI Key 时仍可用领域词表生成中文规则导读。
- 刷新按源独立处理错误，单源失败不影响其他源；支持手动刷新与后台定时刷新。

### 🤖 AI 可选摘要（BYOK，不配置也能用）

- 支持任意 OpenAI 兼容接口，自行填写 Base URL、API Key 与模型名；可从上游 `/models` 拉取并搜索模型。
- 功能包括：收藏时自动摘要与标签、AI 帮读（要点 / 引用 / 问答）、周 / 月汇总、推荐标题中文化。
- API Key 使用 Android Keystore 加持的 `EncryptedSharedPreferences` 加密存储，不写入日志、导出文件或仓库；无 Key 或 AI 失败时自动使用本地摘要 / 规则导读兜底。
- 应用内无任何硬编码 API Key，克隆源码后无需私有配置即可构建。

### 💾 本地备份与导出

- **JSON 备份 v3**：导出 / 导入文件夹、文章、摘要、标签、已读 / 星标、阅读进度与划线批注；按链接去重、文件夹按名称合并；不含封面与本地附件文件本体。
- **导出与分享**：单篇或多选导出 **Markdown（.md）/ HTML（.html）/ PDF（.pdf）/ 分享长图 PNG（.png）**；可关闭个人笔记、划线批注或隐藏原始链接，全部在本地生成，不上传网络。
- **清空数据**：二次确认，保留 AI 配置；清空后撤销令牌自动失效，避免旧操作误恢复。

### 🎨 界面与阅读体验

- 三态主题（跟随系统 / 浅色 / 深色），适配 360 / 390 / 440dp 屏宽与 1.5× 字体。
- 时间线按导入时间分组，支持列表 / 相册切换、月份索引与跨月跳转；知识星图梳理收藏关系。
- 本地更新投送：`scripts/serve_update.ps1` 可在电脑上启动仅监听 `127.0.0.1` 的更新服务，供模拟器 / USB 真机本地升级（下载后校验 SHA-256、包名、版本与签名证书指纹）。

## 版本更新摘要（v3.1.0 → v3.3.0）

### v3.3.0（versionCode 22 / DB v9 / 备份 v3）

- 新增 **4 色划线高亮与批注**：选择正文 → 浮动工具条 → 选色 → 写批注；支持改色、编辑、删除、复制摘录。
- 新增 **重叠高亮详情**：同一处多条高亮可逐条查看与操作。
- 新增 **高亮与批注列表**：按正文顺序排序，点击跳转到对应段落并闪烁定位；原文变化时标记「未定位」。
- 新增 **离线正文快照**：断网 / 原文失效时回退本地快照阅读，支持重新加载。
- 导出 Markdown / HTML / PDF / PNG 支持包含或排除划线批注；JSON 备份升级到 v3，包含批注与阅读进度。
- 高亮锚点安全重定位、事务性撤销、数据库 v8 → v9 增量迁移、长文性能与退出内存优化。
- 回归覆盖 PDF / Word 阅读、每日推荐、图片查看器与本地升级。

### v3.2.x（versionCode 20 / 21，DB v8）

- 全新视觉与交互改版：收藏 / 时间 / 推荐 / 星图 / 设置五标签导航，浅深主题、卡片与排版全面优化。
- 新增图片查看器（缩放、翻页、长图适配）、阅读进度条与恢复、时间线月份索引与跨月跳转。
- 适配 360 / 390 / 440dp 屏宽与 1.5× 字体，修复大字号截断与布局溢出。

### v3.1.0（versionCode 16，DB v7）

- Word `.docx` 本地离线预览，保留表格、图片、上下标、列表与分页版式。
- 全局主题（跟随系统 / 浅色 / 深色）与对比度适配。
- 中文推荐与中文源目录，按 native / ai / rule 诚实标注中文来源。
- 时间线按导入时间展示，新增列表 / 相册视图与月份索引。

完整发布说明见 [docs/RELEASE_NOTES_v3.3.0.md](docs/RELEASE_NOTES_v3.3.0.md)。

## 构建

环境要求：

- **JDK 17**
- **Android SDK Platform 35**（Build-Tools 35.x）
- **Gradle 8.9**（仓库自带 Wrapper，无需手动安装）
- Android Studio（可选，推荐 Ladybug / 2024.2 及以上）

命令行构建（无任何私有依赖，全部来自 Google Maven / Maven Central）：

```bash
cd android

# Linux / macOS
./gradlew assembleDebug

# Windows
gradlew.bat assembleDebug
```

构建产物位于 `android/app/build/outputs/apk/debug/app-debug.apk`。运行单元测试：

```bash
cd android
./gradlew testDebugUnitTest
```

说明：

- `android/local.properties` 不纳入仓库，请用 Android Studio 打开 `android/` 自动生成，或手动写入 `sdk.dir=<你的 Android SDK 路径>`。
- 单元测试夹具位于 `android/app/src/test/resources/fixtures/v31/`，均为合成 DOCX / JSON 与恶意样本；真实个人文档、个人数据库与验收截图不纳入仓库。
- 如需复现与 Release 附件一致的安装包，请使用同一套 JDK 17 / Gradle 8.9 / AGP 8.7.3 工具链；Debug 构建的签名证书为 Android Debug 证书。

## 项目结构

```
.
├── android/
│   ├── app/
│   │   ├── build.gradle.kts
│   │   └── src/
│   │       ├── main/          # Kotlin 源码、Compose UI、资源与 docx_viewer 离线资产
│   │       └── test/          # JVM 单元测试与合成测试夹具
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradlew / gradlew.bat
├── docs/
│   ├── ARCHITECTURE.md        # 架构、数据层、阅读器与安全模型
│   ├── RELEASE_NOTES_v3.3.0.md
│   └── screenshots/           # 精选脱敏界面截图
├── scripts/
│   └── serve_update.ps1       # 本地更新投送脚本（仅监听回环地址）
├── THIRD_PARTY_NOTICES.md     # 第三方依赖与许可清单
├── LICENSE                    # MIT License
└── README.md
```

## 隐私与安全

- 所有收藏、批注、阅读进度、封面与离线快照均保存在手机本地；项目没有服务端、没有统计 SDK、没有广告 SDK。
- 仅申请联网权限；封面缓存、JSON 备份 / 导入与导出均使用 App 私有目录或系统文件选择器（SAF），不申请存储权限。
- AI 功能为可选 BYOK：Key 加密保存在本机，只发送到用户自己配置的接口；不配置 AI 时收藏、阅读、高亮、推荐均可正常使用。
- 网络安全策略默认禁止明文 HTTP，仅对 `localhost` / `127.0.0.1` / `10.0.2.2` / `*.local` 放行本地调试；通用网络策略拒绝内网 / 回环 / 保留地址与危险重定向。
- 本仓库已脱敏：不含个人邮箱、本机路径、API Key、个人数据库、真实个人文档、签名文件或验收过程记录。

## 参与贡献

欢迎 Fork、提 Issue 与 Pull Request：

1. Fork 本仓库并创建分支（例如 `feat/xxx` 或 `fix/xxx`）。
2. 保持改动聚焦；涉及 Kotlin 逻辑时请补充或更新 `android/app/src/test` 下的 JVM 单测。
3. 提交前运行 `cd android && ./gradlew testDebugUnitTest`，确保测试通过。
4. 提交 Pull Request 并说明改动目的、验证方式与影响的模块。

> 请勿在 Issue / PR 中粘贴 API Key、个人邮箱、真实个人文档或数据库。安全问题请通过 GitHub 私下联系维护者。

## 许可证

本项目以 [MIT License](LICENSE) 开源，版权人 `qiangxia943-star`。第三方依赖与内置前端资产的许可信息见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
