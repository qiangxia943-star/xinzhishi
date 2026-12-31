# 架构与安全模型

> 对应版本：微信公众号科研（新知识）v3.3.0（versionCode 22，数据库 v9，备份 JSON v3）

## 1. 总体结构

- 技术栈：Kotlin 2.0.21、Jetpack Compose + Material3、Android SDK（compileSdk 35 / targetSdk 34 / minSdk 26）、OkHttp 4.12、Jsoup 1.18、Coil 2.7、AndroidX Security Crypto、AndroidX WebKit、SQLiteOpenHelper（WAL）。
- 单模块 Android App（`:app`），无项目服务端、无云同步；手机独立运行，电脑只用于构建与可选的本地更新投送。
- 入口 Activity：
  - `MainActivity`：收藏 / 时间 / 推荐 / 星图 / 设置 五个底部标签；剪贴板识别、系统分享、手动收藏、搜索 / 筛选、左滑与长按操作、多选导出、本地升级入口。
  - `ArticleViewActivity`：微信原文 WebView 阅读，离线正文快照、4 色划线高亮与批注、重叠高亮详情、批注列表跳转、阅读进度恢复；退出时释放 WebView 与缓存状态。
  - `ImageViewerActivity`：正文图片全屏查看，支持缩放、翻页与长图适配。
  - `SettingsActivity`：AI 配置、主题外观、备份与恢复、清空数据、推荐源与中文源目录、版本与本地升级。
- 主要 UI 文件：`ui/` 下 `TimelineScreen`、`RecommendScreen`、`StarMapScreen`、`PeekDrawer`、`ReadingAidSheet`、`ExportSheet`、`HighlightOverlays`、`UpdateDialog`、`Components`、`NavigationBar`、`Theme`。

## 2. 数据层（SQLite v9）

数据库文件：`databases/xinzhishi.db`，`DatabaseSchema.VERSION = 9`，启用 WAL 与 `busy_timeout`。

表：

- `folders`：收藏文件夹，默认「未分类」。
- `articles`：统一资料条目（`item_type = article / pdf / word / video`），包含标题、来源、发布时间、封面、摘要、标签 JSON、文件夹、导入时间 `created_at`、已读 / 星标、`local_file_path`、阅读进度（`progress_percent` / `progress_page` / `progress_seconds` / `last_read_at`）。
- `annotations`：文章划线高亮与批注（v9 新增），包含文章 ID、原文 / 规范化偏移、摘录、颜色、批注、锚点上下文与正文指纹、修订号与创建 / 更新时间。
- `article_snapshots`：微信文章离线正文快照（v9 新增），保存正文 HTML、内容哈希、字节数与保存时间。
- `reading_aids`：AI 帮读缓存（摘要、要点、引用、建议问题、追问记录、过期时间）。
- `summaries`：周 / 月汇总缓存及内容指纹。
- `star_graph_cache`、`timeline_cache`：星图与时间线缓存。
- `feed_sources`、`recommendations`、`tag_weights`：推荐源、推荐条目（含中文字段 `title_zh` / `summary_zh` / `zh_kind` / `lang`）与标签权重。

迁移策略（v1 → v9）：全部为 `ALTER TABLE ADD COLUMN`、`CREATE TABLE/INDEX IF NOT EXISTS` 与 `INSERT OR IGNORE` 增量语句，不含 `DROP` / `DELETE` / `UPDATE` 旧数据；迁移按版本逐级补齐，升级不丢旧收藏、文件夹、摘要、AI 配置与本地文件记录。v8 → v9 仅新增 `annotations` 与 `article_snapshots` 两张表及索引。

`SettingsStore` 使用 Android Keystore 加持的 `EncryptedSharedPreferences`（AES256-GCM / AES256-SIV）保存 AI Base URL、API Key 与模型名；加密组件不可用或读取异常时不在明文 `SharedPreferences` 中保存 / 回退 Key，旧版明文配置仅在加密写入并回读一致后才清理。

## 3. 收藏与内容抓取

```
剪贴板 / 系统分享 / ACTION_VIEW / 手动粘贴 / 推荐转入收藏
  -> 链接识别与规范化（mp.weixin.qq.com 等）
  -> 按 URL 去重；串行收藏队列与忙碌状态提示
  -> OkHttp GET（移动端 UA）-> Jsoup 解析标题 / 公众号 / 时间 / 封面 / 正文 / 描述
     - 微信错误页识别（缺 #js_content、默认标题、参数错误 / 环境异常等）
  -> 封面带 Referer 下载，临时文件写入后 rename 到私有 covers 目录
  -> 可选 AI 摘要与标签（失败回退网页描述 / 正文前 100 字）
  -> 写入 SQLite；支持删除撤销、连续删除与清空代次隔离
```

- PDF / Word 通过系统文件选择器或分享 Intent 导入，复制到 App 私有目录后建立条目；`.doc` 不内置解析，交由外部应用或提供应用内提示 / 分享原件。
- 视频链接识别 B 站、YouTube、视频号、抖音、西瓜、腾讯视频、快手、Vimeo 等，获取 oEmbed 元数据（可用时）并记录续播进度。
- JSON 备份 v3 包含文件夹、文章元信息 / 摘要 / 标签 / 状态 / 进度与划线批注；不包含封面、离线快照与本地附件文件本体。
- 删除文章与撤销恢复使用数据库事务：文章、批注、快照、推荐同步与撤销令牌在同一事务内提交或回滚；清空数据通过代次门控使旧撤销令牌失效。

## 4. 阅读器与划线批注

- **微信原文**：WebView 开启受限 JS / DOM Storage，`MIXED_CONTENT_NEVER_ALLOW`；拦截非 http(s) 外链，主文档错误显示重试；子页导航保留历史与进度；根据主题同步 `prefers-color-scheme`。
- **离线正文快照**：打开原文时提取正文 HTML 并保存到 `article_snapshots`；离线或加载失败时回退本地快照并显示保存时间与「重新加载原文」；快照保留原批注与高亮。
- **划线高亮与批注**：
  - 选区由注入的受限 JS 引擎采集，按 UTF-16 安全边界对齐代理对、组合符与 Emoji 修饰序列；保存摘录、前后邻域窗口与正文指纹。
  - 支持 4 种颜色（暖黄 / 青绿 / 天蓝 / 柔粉），批注最长 4000 字；同位置多条高亮合并为重叠详情面板。
  - 锚点重定位由 `HighlightAnchorEngine` 完成：局部编辑后按上下文与指纹重算偏移；重复句 / 组名冲突 / 无法验证时返回未定位，不猜测错贴。
  - JS 渲染前校验正文长度与 FNV-1a 指纹；DOM 变更、正文根替换或导航代次变化时使旧标记失效并重算。
  - 高亮与批注列表按正文顺序排序，点击跳转并闪烁定位；导出前按实时正文版本核验位置。
- **PDF**：本地分页渲染、缩放与页码 / 百分比进度记忆；DPI 与字体缩放适配。
- **Word `.docx`**：优先使用打包在 `assets/docx_viewer/` 的 `docx-preview@0.4.1` + `jszip@3.10.2` 在 WebView 中离线渲染，按分页白纸卡片展示表格、图片、上下标、列表与页眉页脚；文档纸面保持白纸黑字，外围跟随 App 主题。
  - 安全沙箱：先经 `DocxReader` ZIP/XML 预算、XXE、Zip Bomb 预检；WebViewAssetLoader 仅提供 `/assets/` 与 `/doc/current.docx`；CSP 禁止外部资源；无 `@JavascriptInterface`；拦截外部导航（http/https 仅确认后交外部浏览器）。
  - 降级链：分页渲染失败 / 超时 → Kotlin 富 HTML（表格合并、图片、上下标、列表、对齐、分页）→ 纯文本；UI 明确提示已降级。
  - 原件只读，预览前后不修改源文件。
- **视频**：内置 / 外部播放由系统或 WebView 处理，记录播放位置。

## 5. AI（BYOK，可选）

- 仅支持用户自行配置的 OpenAI 兼容端点；强制 HTTPS，受控本地调试地址（`localhost` / `127.0.0.1` / `::1` / `10.0.2.2` 及 Debug 构建下私有局域网调试例外）可使用 `http://`。
- 收藏摘要：向用户配置端点发送最多约 6000 字正文，返回摘要与最多 3 个标签；未配置或失败时使用本地摘要，不影响收藏。
- AI 帮读：按文章标题、摘要、标签与提问生成结构化要点 / 问答并缓存。
- 定期汇总：生成周 / 月总结；内容变化通过指纹失效重建。
- 推荐中文：有 Key 时对新入库英文推荐批量翻译标题并缓存；失败或无 Key 回落规则导读。
- 无硬编码 API Key；Key 不出现在日志、导出内容或 Issue 模板中。

## 6. 每日推荐与中文信息

- 预置英文源：arXiv、OpenAlex、Crossref；预置中文源：量子位、少数派；中文源目录：Solidot、IT之家、InfoQ 中文、爱范儿；支持自定义 HTTPS RSS/Atom 源。
- 中文信息按三级来源诚实标注：`native`（中文原生源）、`ai`（AI 标题翻译）、`rule`（规则导读，界面标明「非翻译」）。
- 规则导读使用 `ZhGlossary` 领域词表（锂硫 / 锂电 / 电化学表征 / DFT / MD / 材料等 300+ 词条）与标题 / 摘要数值抽取。
- 刷新按源独立处理错误，不因单源失败阻塞；写库前校验数据代次与源启用状态，避免请求期间删源 / 清空后的陈旧写入；转入收藏按 URL 幂等并与收藏库状态同步。

## 7. 时间线、主题与导出

- 时间线按导入时间 `created_at` 分组（缺失时回退发布时间），卡片显示导入时间与发布日期；列表 / 相册双视图持久化；月份索引与跨年跳转。
- 三态主题 `SYSTEM / LIGHT / DARK` 存入本地偏好并通过 `StateFlow` 即时同步到各 Activity；状态栏 / 导航栏图标随之切换；Word / PDF 纸面在深色下保持可读。
- 导出支持单篇、多选、汇总；格式为 Markdown、HTML、PDF、分享长图 PNG；可选是否包含个人笔记 / 摘要与划线高亮 / 批注，并可隐藏原始链接。
- 导出内容按实时正文版本核验批注位置，输出已定位 / 未定位 / 未核验状态；全部在本地生成，不上传网络。

## 8. 网络安全与本地升级

- `network_security_config.xml` 默认 `cleartextTrafficPermitted=false`，仅 `localhost`、`127.0.0.1`、`10.0.2.2`、`*.local` 例外。
- 通用网络策略拒绝 `file:` / `content:` / 非 http(s) 协议、回环 / 私有 / 链路本地 / 保留 IP 与本地主机名、DNS 解析到内网地址、URL 用户信息与重定向到禁区；IPv4 / IPv6 均覆盖。
- 本地升级协议：`GET /version.json` 与同源 APK；清单字段校验（版本号、SHA-256、大小、URL 同源）；下载后校验 SHA-256、包名、版本与签名证书指纹，再交系统安装器。默认投送脚本只监听 `127.0.0.1`。

## 9. 构建与测试

- 构建：`android/` 下 `./gradlew assembleDebug`（Gradle 8.9 Wrapper，JDK 17，Android SDK Platform 35）。
- JVM 单测：`./gradlew testDebugUnitTest`；测试夹具位于 `app/src/test/resources/fixtures/v31/`，均为合成 DOCX / JSON 与恶意样本；真实个人文档、个人数据库、截图与临时证据目录不纳入仓库。
- 关键测试域：数据库迁移（v5→v6、v6→v7、v7→v8、v8→v9，真实内存 SQLite）、备份校验与 v3 合并、网络 / URL 安全策略、AI 配置加密与迁移、DOCX 解析与富 HTML 渲染、划线锚点引擎与 JS 策略、导出内容与位置状态、推荐与中文导读、时间线分组、阅读进度、星图、撤销事务与写入代次门控。
