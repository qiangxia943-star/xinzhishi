package com.xinzhishi.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xinzhishi.app.data.AddResult
import com.xinzhishi.app.data.AppDatabase
import com.xinzhishi.app.data.Article
import com.xinzhishi.app.data.ArticleFilter
import com.xinzhishi.app.data.ArticleRepository
import com.xinzhishi.app.data.DataRefreshBus
import com.xinzhishi.app.data.Folder
import com.xinzhishi.app.data.LibraryCounts
import com.xinzhishi.app.data.LibraryViewMode
import com.xinzhishi.app.data.MessageKind
import com.xinzhishi.app.data.ItemType
import com.xinzhishi.app.data.MainTab
import com.xinzhishi.app.data.RestoreOutcome
import com.xinzhishi.app.data.VideoUrlPolicy
import com.xinzhishi.app.data.ViewModeStore
import com.xinzhishi.app.data.WeChatParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayDeque

data class UiMessage(
    val id: Long,
    val text: String,
    val kind: MessageKind = MessageKind.INFO,
    val actionLabel: String? = null,
    val action: String? = null,
    val actionToken: Long? = null,
)

data class MainUiState(
    val folders: List<Folder> = emptyList(),
    val articles: List<Article> = emptyList(),
    /** 当前列表文章 id 集合（在 ViewModel 维护，供 UI 多选校验使用，避免每次重组 map 全部 id） */
    val articleIds: Set<Long> = emptySet(),
    val allArticles: List<Article> = emptyList(),
    val tab: MainTab = MainTab.LIBRARY,
    val selectedFolderId: Long? = null,
    val filter: ArticleFilter = ArticleFilter.ALL,
    val query: String = "",
    val busyMessage: String? = null,
    val message: UiMessage? = null,
    val counts: LibraryCounts = LibraryCounts(),
    val scrollToTopTick: Long = 0L,
    val viewMode: LibraryViewMode = LibraryViewMode.LIST,
    /** 每日推荐开关（recommendations_enabled，默认开启，控制 Dock 是否显示「推荐」） */
    val recommendationsEnabled: Boolean = true,
) {
    val defaultFolderId: Long?
        get() = folders.firstOrNull { it.name == AppDatabase.DEFAULT_FOLDER_NAME }?.id

    val currentFolder: Folder?
        get() = folders.firstOrNull { it.id == selectedFolderId }

    val currentFolderName: String
        get() = currentFolder?.name ?: "全部"
}

private data class QueuedArticle(
    val url: String,
    val busyLabel: String,
    val dataVersion: Long,
    val kind: QueueKind = QueueKind.ARTICLE,
)

private enum class QueueKind { ARTICLE, VIDEO }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val ACTION_UNDO_DELETE = "undo_delete"
    }

    private val repo = ArticleRepository(app)
    private val viewModeStore = ViewModeStore(app)
    private val _ui = MutableStateFlow(MainUiState(viewMode = viewModeStore.load()))
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    private var lastClipboardUrl: String? = null
    private var lastClipboardTimestamp: Long = 0L
    private val pendingQueue = ArrayDeque<QueuedArticle>()
    private var processing = false
    private var activeUrl: String? = null
    private var messageSeq = 0L
    private val messageQueue = ArrayDeque<UiMessage>()
    /** 加载代次：每次加载/刷新递增；旧代次在途结果到达时丢弃，避免清空/导入后旧列表回写覆盖 */
    private var loadSeq = 0L
    private var lastRefreshVersion = DataRefreshBus.version.value

    init {
        refresh()
        // Repository 级刷新事件：清空/导入即使发生在页面切换后也自动刷新全部 Tab
        viewModelScope.launch {
            DataRefreshBus.version.collect { version ->
                if (version != lastRefreshVersion) {
                    lastRefreshVersion = version
                    refresh()
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { loadData() }
    }

    /** 读取列表数据；读取失败时通过 ERROR Snackbar 上报并返回 false（不静默吞错、不清空 busyMessage） */
    private suspend fun loadData(): Boolean {
        val seq = ++loadSeq
        val versionAtStart = ArticleRepository.currentDataVersion()
        val snapshot = _ui.value
        try {
            val folders = withContext(Dispatchers.IO) { repo.listFolders() }
            val counts = withContext(Dispatchers.IO) { repo.getCounts() }
            val sel = snapshot.selectedFolderId?.takeIf { id -> folders.any { it.id == id } }
            val query = snapshot.query
            val filter = snapshot.filter
            val articles = withContext(Dispatchers.IO) { repo.listArticles(sel, query, filter) }
            val allArticles = withContext(Dispatchers.IO) { repo.listArticles(null) }
            val recommendEnabled = withContext(Dispatchers.IO) { repo.recommendationsEnabled() }
            // 过期代次/已清空或导入重载后的在途加载结果一律丢弃，不能覆盖新状态
            if (seq != loadSeq || versionAtStart != ArticleRepository.currentDataVersion()) {
                return false
            }
            _ui.update { state ->
                if (seq != loadSeq || versionAtStart != ArticleRepository.currentDataVersion()) {
                    state
                } else if (state.query != query || state.selectedFolderId != snapshot.selectedFolderId || state.filter != filter) {
                    state
                } else {
                    state.copy(
                        folders = folders,
                        articles = articles,
                        articleIds = articles.map { it.id }.toSet(),
                        allArticles = allArticles,
                        selectedFolderId = sel,
                        counts = counts,
                        recommendationsEnabled = recommendEnabled,
                        tab = if (!recommendEnabled && state.tab == MainTab.RECOMMEND) MainTab.LIBRARY else state.tab,
                    )
                }
            }
            return true
        } catch (e: Exception) {
            postMessage("读取数据失败：${friendlyError(e)}", MessageKind.ERROR)
            return false
        }
    }

    /** 视图切换：固定筛选（全部/未读/星标）与文件夹互斥，语义清晰 */
    fun setView(folderId: Long?, filter: ArticleFilter) {
        val s = _ui.value
        if (s.selectedFolderId == folderId && s.filter == filter) return
        _ui.update { it.copy(selectedFolderId = folderId, filter = filter) }
        viewModelScope.launch { loadData() }
    }

    fun selectFolder(folderId: Long?) {
        setView(folderId, ArticleFilter.ALL)
    }

    fun setFilter(filter: ArticleFilter) {
        setView(null, filter)
    }

    fun setSearchQuery(query: String) {
        if (_ui.value.query == query) return
        _ui.update { it.copy(query = query) }
        viewModelScope.launch { loadData() }
    }

    fun setTab(tab: MainTab) {
        if (_ui.value.tab == tab) return
        if (tab == MainTab.RECOMMEND && !_ui.value.recommendationsEnabled) return
        _ui.update { it.copy(tab = tab) }
    }

    /** 切换首页横条/卡片视图并持久化偏好（重启后保持） */
    fun setViewMode(mode: LibraryViewMode) {
        if (_ui.value.viewMode == mode) return
        viewModeStore.save(mode)
        _ui.update { it.copy(viewMode = mode) }
    }

    /** 公共消息入口（供星图/汇总等页面使用统一 Snackbar 提示） */
    fun notify(text: String, kind: MessageKind = MessageKind.INFO) {
        postMessage(text, kind)
    }

    fun handleClipboardText(text: String?, timestamp: Long = 0L) {
        val url = WeChatParser.normalizeLink(text ?: return) ?: return
        if (url == lastClipboardUrl && timestamp == lastClipboardTimestamp) return
        lastClipboardUrl = url
        lastClipboardTimestamp = timestamp
        enqueueArticle(url, "发现剪贴板公众号链接，正在收藏…")
    }

    fun handleSharedText(text: String?, fromWeChat: Boolean = false) {
        val url = WeChatParser.normalizeLink(text ?: "")
        if (url != null) {
            lastClipboardUrl = url
            if (url == activeUrl || pendingQueue.any { it.url == url }) {
                postMessage("该链接正在收藏中", MessageKind.INFO)
                return
            }
            enqueueArticle(
                url,
                if (fromWeChat) "收到微信分享，正在解析并收藏…" else "正在收藏分享的公众号链接…",
                QueueKind.ARTICLE,
            )
            return
        }
        val videoUrl = VideoUrlPolicy.extractFromText(text)
        if (videoUrl != null) {
            if (videoUrl == activeUrl || pendingQueue.any { it.url == videoUrl }) {
                postMessage("该视频正在收藏中", MessageKind.INFO)
                return
            }
            enqueueArticle(
                videoUrl,
                if (fromWeChat) "收到微信分享的视频，正在收藏…" else "收到视频链接，正在获取视频信息…",
                QueueKind.VIDEO,
            )
            return
        }
        postMessage("分享内容里没有可识别的公众号文章或视频链接", MessageKind.WARNING)
    }

    fun addArticle(rawUrl: String) {
        val url = WeChatParser.normalizeLink(rawUrl)
        if (url == null) {
            postMessage("请输入 mp.weixin.qq.com 的公众号文章链接", MessageKind.ERROR)
            return
        }
        if (url == activeUrl || pendingQueue.any { it.url == url }) {
            postMessage("该链接正在收藏中", MessageKind.INFO)
            return
        }
        lastClipboardUrl = url
        enqueueArticle(url, "正在抓取文章并生成摘要…", QueueKind.ARTICLE)
    }

    fun addVideo(rawUrl: String) {
        val url = VideoUrlPolicy.normalizeLink(rawUrl)
        if (url == null) {
            postMessage("请输入支持的视频链接（B 站 / YouTube / 微信视频 / 抖音等）", MessageKind.ERROR)
            return
        }
        if (url == activeUrl || pendingQueue.any { it.url == url }) {
            postMessage("该视频正在收藏中", MessageKind.INFO)
            return
        }
        enqueueArticle(url, "正在获取视频信息并收藏…", QueueKind.VIDEO)
    }

    /** 导入系统文件选择器 / 系统分享传入的 PDF 或 Word 文档 */
    fun importDocument(uri: Uri, displayName: String? = null) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "正在校验并导入文档…") }
            try {
                val version = ArticleRepository.currentDataVersion()
                val result = withContext(Dispatchers.IO) { repo.importDocument(uri, displayName, version) }
                when (result) {
                    is AddResult.Added -> {
                        _ui.update { it.copy(selectedFolderId = null, filter = ArticleFilter.ALL) }
                        val label = if (result.article.itemTypeEnum == ItemType.PDF) "PDF" else "Word"
                        postMessage("已导入 $label：${result.article.title.take(18)}", MessageKind.SUCCESS)
                    }
                    is AddResult.Exists -> {
                        _ui.update { it.copy(selectedFolderId = null, filter = ArticleFilter.ALL) }
                        postMessage("这份文档已经在收藏里了", MessageKind.INFO)
                    }
                    is AddResult.Error -> postMessage(result.message, MessageKind.ERROR)
                }
            } catch (e: Exception) {
                postMessage("导入失败：${friendlyError(e)}", MessageKind.ERROR)
            } finally {
                _ui.update { it.copy(busyMessage = null) }
                loadData()
            }
        }
    }

    private fun enqueueArticle(url: String, busyLabel: String, kind: QueueKind = QueueKind.ARTICLE) {
        if (url == activeUrl || pendingQueue.any { it.url == url }) return
        // 入队时记录数据代次：若排队期间发生清空/导入，旧任务将被取消，不会把文章写回已清空的库
        pendingQueue.addLast(QueuedArticle(url, busyLabel, ArticleRepository.currentDataVersion(), kind))
        if (processing) {
            postMessage("已加入收藏队列，当前文章完成后自动收藏", MessageKind.INFO)
            return
        }
        processing = true
        viewModelScope.launch {
            try {
                while (pendingQueue.isNotEmpty()) {
                    val next = pendingQueue.removeFirst()
                    activeUrl = next.url
                    _ui.update { it.copy(busyMessage = next.busyLabel) }
                    try {
                        processOne(next.url, next.dataVersion, next.kind)
                    } catch (e: Exception) {
                        _ui.update { it.copy(busyMessage = null) }
                        postMessage("收藏失败：${friendlyError(e)}", MessageKind.ERROR)
                    } finally {
                        activeUrl = null
                    }
                }
            } finally {
                processing = false
                _ui.update { it.copy(busyMessage = null) }
                loadData()
            }
        }
    }

    private suspend fun processOne(url: String, expectedVersion: Long, kind: QueueKind) {
        val result = when (kind) {
            QueueKind.ARTICLE -> repo.addArticle(url, expectedVersion)
            QueueKind.VIDEO -> repo.addVideo(url, expectedVersion)
        }
        when (result) {
            is AddResult.Added -> {
                _ui.update { it.copy(selectedFolderId = null, filter = ArticleFilter.ALL) }
                if (kind == QueueKind.VIDEO) {
                    val base = "已收藏视频：${result.article.title.take(18)}"
                    when {
                        result.fetchFailed -> postMessage("未能获取视频元信息，已保存链接，可打开播放页观看", MessageKind.WARNING)
                        else -> postMessage(base, MessageKind.SUCCESS)
                    }
                } else {
                    val base = "已收藏：${result.article.title.take(18)}"
                    when {
                        result.fetchFailed -> postMessage("原文抓取失败，已保存链接，可点开原文查看", MessageKind.WARNING)
                        result.aiWarning != null -> postMessage("$base（AI 摘要失败，已用本地摘要）", MessageKind.WARNING)
                        else -> postMessage(base, MessageKind.SUCCESS)
                    }
                }
            }
            is AddResult.Exists -> {
                _ui.update { it.copy(selectedFolderId = null, filter = ArticleFilter.ALL) }
                postMessage(if (kind == QueueKind.VIDEO) "该视频已经在收藏里了" else "这篇已经在收藏里了", MessageKind.INFO)
            }
            is AddResult.Error -> {
                _ui.update { it.copy(busyMessage = null) }
                postMessage(result.message, MessageKind.ERROR)
            }
        }
    }

    fun moveArticle(articleId: Long, folderId: Long, folderName: String? = null) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.moveArticle(articleId, folderId) }
                loadData()
                postMessage(
                    if (!folderName.isNullOrBlank()) "已移到「$folderName」" else "已移到文件夹",
                    MessageKind.SUCCESS,
                )
            } catch (e: Exception) {
                postMessage("移动失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    /**
     * 快速编辑保存：仅在数据库实际更新行数 > 0 时回调成功并关闭弹窗；
     * 失败时给出错误信息并保留弹窗，避免静默吞错或假成功。
     */
    fun updateArticle(
        articleId: Long,
        folderId: Long,
        summary: String,
        tags: List<String>,
        onResult: (Boolean, String?) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) { repo.updateArticle(articleId, folderId, summary, tags) }
                if (rows > 0) {
                    if (loadData()) {
                        postMessage("已保存修改", MessageKind.SUCCESS)
                        onResult(true, null)
                    } else {
                        // 已写入数据库但列表刷新失败：保留弹窗并提示重试（loadData 已上报读取错误）
                        onResult(false, "已保存修改，但刷新列表失败，请重试")
                    }
                } else {
                    val err = "保存失败：文章不存在或未更新"
                    postMessage(err, MessageKind.ERROR)
                    onResult(false, err)
                }
            } catch (e: Exception) {
                val err = "保存失败：${friendlyError(e)}"
                postMessage(err, MessageKind.ERROR)
                onResult(false, err)
            }
        }
    }

    fun deleteArticle(articleId: Long) {
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { repo.deleteArticleWithUndo(articleId) }
                if (result == null) {
                    postMessage("文章已不存在", MessageKind.INFO)
                    return@launch
                }
                // 每个删除快照绑定独立 token 与当前清空代次（存储在仓库共享 UndoManager 中），
                // 连续删除互不覆盖，清空后旧代次撤销会被拒绝
                loadData()
                val title = result.article.title.ifBlank { "文章" }.take(10)
                postMessage(
                    text = "已删除「$title」",
                    kind = MessageKind.SUCCESS,
                    actionLabel = "撤销",
                    action = ACTION_UNDO_DELETE,
                    actionToken = result.token,
                )
            } catch (e: Exception) {
                postMessage("删除失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    /** 消息处理完成（由界面在 Snackbar 消失/点击操作后回调） */
    fun onMessageFinished(id: Long, actionPerformed: Boolean) {
        val finished = messageQueue.firstOrNull { it.id == id } ?: return
        messageQueue.removeAll { it.id == id }
        _ui.update { it.copy(message = messageQueue.firstOrNull()) }
        if (finished.action == ACTION_UNDO_DELETE && finished.actionToken != null) {
            if (actionPerformed) {
                undoDelete(finished.actionToken)
            } else {
                expireUndo(finished.actionToken)
            }
        }
    }

    private fun undoDelete(token: Long) {
        viewModelScope.launch {
            try {
                when (withContext(Dispatchers.IO) { repo.restoreDeleted(token) }) {
                    RestoreOutcome.RESTORED -> {
                        // 保持当前筛选/文件夹/搜索上下文，仅回到列表顶部让恢复的文章可见
                        _ui.update { it.copy(scrollToTopTick = it.scrollToTopTick + 1) }
                        loadData()
                        postMessage("已恢复文章", MessageKind.SUCCESS)
                    }
                    RestoreOutcome.EXISTS -> postMessage("文章已存在，无需恢复", MessageKind.INFO)
                    RestoreOutcome.STALE -> postMessage("数据已清空，撤销已失效", MessageKind.WARNING)
                    RestoreOutcome.MISSING -> postMessage("撤销已失效（已过期或已处理）", MessageKind.WARNING)
                    RestoreOutcome.FAILED -> postMessage(
                        text = "撤销失败，数据未改动，可重试",
                        kind = MessageKind.ERROR,
                        actionLabel = "重试",
                        action = ACTION_UNDO_DELETE,
                        actionToken = token,
                    )
                }
            } catch (e: Exception) {
                postMessage("撤销失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    /** 撤销窗口过期/不再可撤销：移除快照并清理孤立封面文件 */
    private fun expireUndo(token: Long) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.expireUndo(token) }
            } catch (_: Exception) {
                // 清理失败不影响主流程（快照已移除，封面文件可在后续清理中释放）
            }
        }
    }

    fun markRead(articleId: Long, read: Boolean = true, notify: Boolean = false) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.markRead(articleId, read) }
                loadData()
                if (!read) {
                    postMessage("已标为未读", MessageKind.INFO)
                } else if (notify) {
                    postMessage("已标为已读", MessageKind.INFO)
                }
            } catch (e: Exception) {
                postMessage("更新已读状态失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    /**
     * 原子翻转已读/未读：仓库内单条 UPDATE `is_read = 1 - is_read`（串行锁）并回读最终状态，
     * 快速双击/并发点击不会读改分离丢失一次切换。
     */
    fun toggleRead(articleId: Long, notify: Boolean = true) {
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { repo.flipRead(articleId) }
                if (result == null) {
                    postMessage("文章已不存在", MessageKind.WARNING)
                    loadData()
                    return@launch
                }
                loadData()
                if (notify) {
                    postMessage(if (result.isRead) "已标为已读" else "已标为未读", MessageKind.INFO)
                }
            } catch (e: Exception) {
                postMessage("更新已读状态失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    fun setStarred(articleId: Long, starred: Boolean) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.setStarred(articleId, starred) }
                loadData()
                postMessage(if (starred) "已加星标" else "已取消星标", MessageKind.SUCCESS)
            } catch (e: Exception) {
                postMessage("更新星标失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    /**
     * 原子翻转星标：仓库内单条 UPDATE `is_starred = 1 - is_starred`（串行锁）并回读最终状态，
     * 快速双击/并发点击不会丢失一次切换。
     */
    fun toggleStar(articleId: Long, notify: Boolean = true) {
        viewModelScope.launch {
            try {
                val nextStarred = withContext(Dispatchers.IO) { repo.flipStarred(articleId) }
                if (nextStarred == null) {
                    postMessage("文章已不存在", MessageKind.WARNING)
                    loadData()
                    return@launch
                }
                loadData()
                if (notify) {
                    postMessage(if (nextStarred) "已加星标" else "已取消星标", MessageKind.SUCCESS)
                }
            } catch (e: Exception) {
                postMessage("更新星标失败：${friendlyError(e)}", MessageKind.ERROR)
            }
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.createFolder(name) }
                loadData()
                postMessage("文件夹已创建", MessageKind.SUCCESS)
            } catch (e: Exception) {
                postMessage(e.message ?: "创建失败", MessageKind.ERROR)
            }
        }
    }

    fun renameFolder(folderId: Long, name: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.renameFolder(folderId, name) }
                loadData()
                postMessage("文件夹已重命名", MessageKind.SUCCESS)
            } catch (e: Exception) {
                postMessage(e.message ?: "重命名失败", MessageKind.ERROR)
            }
        }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.deleteFolder(folderId) }
                if (_ui.value.selectedFolderId == folderId) {
                    _ui.update { it.copy(selectedFolderId = null) }
                }
                loadData()
                postMessage("文件夹已删除，文章已移到未分类", MessageKind.SUCCESS)
            } catch (e: Exception) {
                postMessage(e.message ?: "删除失败", MessageKind.ERROR)
            }
        }
    }

    private fun postMessage(
        text: String,
        kind: MessageKind = MessageKind.INFO,
        actionLabel: String? = null,
        action: String? = null,
        actionToken: Long? = null,
    ) {
        messageSeq += 1
        val msg = UiMessage(
            id = messageSeq,
            text = text,
            kind = kind,
            actionLabel = actionLabel,
            action = action,
            actionToken = actionToken,
        )
        messageQueue.addLast(msg)
        _ui.update { it.copy(message = messageQueue.firstOrNull()) }
    }

    private fun friendlyError(e: Exception): String {
        val raw = e.message ?: return "请重试"
        return raw.replace(Regex("(?i)\\bSQLite\\w*Exception\\b:?\\s*"), "").take(80).ifBlank { "请重试" }
    }
}
