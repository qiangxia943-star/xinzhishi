package com.xinzhishi.app.data

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 刷新触发来源：手动（force，无视 TTL/失败间隔，完成可提示）/ 前台静默 / 后台周期（绝不调 AI） */
enum class RefreshTrigger { MANUAL, FOREGROUND, BACKGROUND }

/** 推荐页顶部状态条 / 设置页消费的刷新与要点生成进度 */
data class RefreshProgress(
    val running: Boolean = false,
    val trigger: RefreshTrigger? = null,
    val done: Int = 0,
    val total: Int = 0,
    val currentSource: String? = null,
    val added: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val errors: List<String> = emptyList(),
    val aiRunning: Boolean = false,
    val aiDone: Int = 0,
    val aiTotal: Int = 0,
    val aiMessage: String? = null,
    val lastResult: RecommendRefreshResult? = null,
    val finishedAt: Long = 0L,
    val aiFinishedAt: Long = 0L,
)

/**
 * 应用级刷新协调器（单例，applicationScope + SupervisorJob，切走 Tab 不再取消刷新）：
 * - 四层触发：手动（按钮/设置/单源重试）、新加源立即单源刷新、冷启动/回前台/进推荐 Tab 自动静默刷新、
 *   JobScheduler 6h 周期后台刷新（后台绝不调用 AI）；
 * - 统一 6h TTL（按源 isAutoDue 判定），失败 30min 最小重试间隔（硬失败 24h）；
 * - 防抖：冷启动延迟 2s，回前台 30min 防抖，全局自动触发最小间隔 10min，单源手动 30s 去重；
 * - 与 RecommendManager.refreshLock 单飞；AI 要点独立 briefLock，不阻塞刷新。
 */
class RecommendRefreshCoordinator private constructor(private val appContext: Context) {
    private val repo: ArticleRepository by lazy { ArticleRepository(appContext) }
    private val manager: RecommendManager by lazy { repo.newRecommendManager() }
    private val settings by lazy { RecommendSettingsStore(appContext) }
    private val viewModeStore by lazy { ViewModeStore(appContext) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(RefreshProgress())
    val progress: StateFlow<RefreshProgress> = _progress.asStateFlow()

    private val refreshMutex = Mutex()
    private val aiGuard = AtomicBoolean(false)
    @Volatile private var lastAutoTriggerAt = 0L
    @Volatile private var lastForegroundCheckAt = 0L
    @Volatile private var coldStartHandled = false
    private val lastManualSourceAt = ConcurrentHashMap<Long, Long>()

    companion object {
        const val JOB_ID = 5201

        @Volatile
        private var instance: RecommendRefreshCoordinator? = null

        fun get(context: Context): RecommendRefreshCoordinator {
            val existing = instance
            if (existing != null) return existing
            return synchronized(this) {
                instance ?: RecommendRefreshCoordinator(context.applicationContext).also { instance = it }
            }
        }

        /** MainActivity.onStart 钩子：同步后台周期任务 + 冷启动/回前台自动静默刷新 */
        fun onAppStart(context: Context) {
            val coordinator = get(context)
            coordinator.syncBackgroundSchedule()
            val now = System.currentTimeMillis()
            if (!coordinator.coldStartHandled) {
                coordinator.coldStartHandled = true
                coordinator.lastForegroundCheckAt = now
                coordinator.maybeAutoRefresh(delayMs = RecommendRefreshPolicy.COLD_START_DELAY_MS)
            } else if (now - coordinator.lastForegroundCheckAt >= RecommendRefreshPolicy.FOREGROUND_DEBOUNCE_MS) {
                coordinator.lastForegroundCheckAt = now
                coordinator.maybeAutoRefresh(delayMs = 0L)
            }
        }
    }

    private fun aiReady(): Boolean = try {
        repo.loadAiConfig().isReady
    } catch (_: Exception) {
        false
    }

    private fun autoBriefEnabled(): Boolean = try {
        viewModeStore.loadAutoBrief()
    } catch (_: Exception) {
        true
    }

    /**
     * 自动静默刷新（冷启动延迟/回前台防抖后/进推荐 Tab）：
     * 不弹窗不吐司，仅更新 progress StateFlow；无到期源/开关关闭/正在刷新/10min 内已自动触发 → 直接跳过。
     */
    fun maybeAutoRefresh(delayMs: Long = 0L): Boolean {
        if (!settings.isEnabled() || !settings.isAutoRefreshEnabled()) return false
        val now = System.currentTimeMillis()
        if (now - lastAutoTriggerAt < RecommendRefreshPolicy.AUTO_MIN_INTERVAL_MS) return false
        if (_progress.value.running || refreshMutex.isLocked) return false
        val hasDue = try {
            repo.listFeedSources().any { RecommendRefreshPolicy.isAutoDue(it, now) }
        } catch (_: Exception) {
            false
        }
        if (!hasDue) return false
        lastAutoTriggerAt = now
        scope.launch {
            if (delayMs > 0L) {
                try {
                    delay(delayMs)
                } catch (_: CancellationException) {
                    return@launch
                }
            }
            performRefresh(
                trigger = RefreshTrigger.FOREGROUND,
                force = false,
                sourceIds = null,
                allowAi = true,
            )
        }
        return true
    }

    /** 手动刷新全部启用源（或指定源），在 appScope 独立执行；返回 Deferred 供 UI 提示结果 */
    fun refreshAsync(
        sourceIds: Set<Long>? = null,
        allowAi: Boolean = true,
    ): Deferred<RecommendRefreshResult?> = scope.async {
        performRefresh(
            trigger = RefreshTrigger.MANUAL,
            force = true,
            sourceIds = sourceIds,
            allowAi = allowAi,
        )
    }

    /** 单源立即刷新 / 重试 / 新添加源立即刷新 */
    fun refreshSourceAsync(sourceId: Long, allowAi: Boolean = true): Deferred<RecommendRefreshResult?> =
        refreshAsync(sourceIds = setOf(sourceId), allowAi = allowAi)

    private suspend fun performRefresh(
        trigger: RefreshTrigger,
        force: Boolean,
        sourceIds: Set<Long>?,
        allowAi: Boolean,
    ): RecommendRefreshResult? {
        val isManual = trigger == RefreshTrigger.MANUAL
        val acquired = if (isManual) {
            refreshMutex.lock()
            true
        } else {
            refreshMutex.tryLock()
        }
        if (!acquired) return null
        val result: RecommendRefreshResult
        try {
            val now = System.currentTimeMillis()
            val allEnabled = repo.listFeedSources().filter { it.enabled }
            var targets = if (sourceIds == null) allEnabled else allEnabled.filter { it.id in sourceIds }
            if (targets.isEmpty()) {
                return RecommendRefreshResult(
                    0, 0, 0, 0, emptyList(), emptyList(),
                    notice = if (sourceIds != null) "该推荐源未启用或不存在" else null,
                )
            }
            if (isManual && force) {
                val usable = targets.filter { source ->
                    val last = lastManualSourceAt[source.id] ?: 0L
                    now - last >= RecommendRefreshPolicy.MANUAL_DEDUP_MS
                }
                if (usable.isEmpty()) {
                    return RecommendRefreshResult(
                        0, 0, 0, 0, emptyList(), emptyList(), notice = "刚刚已刷新，请稍后再试",
                    )
                }
                targets = usable
                for (source in targets) lastManualSourceAt[source.id] = now
            }
            val targetIds: Set<Long> = if (isManual) {
                targets.map { it.id }.toSet()
            } else {
                val due = targets.filter { RecommendRefreshPolicy.isAutoDue(it, now) }.map { it.id }.toSet()
                if (due.isEmpty()) return null
                due
            }
            _progress.update {
                it.copy(
                    running = true,
                    trigger = trigger,
                    done = 0,
                    total = targetIds.size,
                    currentSource = null,
                )
            }
            result = manager.refreshEnabled(
                sourceIds = targetIds,
                onProgress = { done, total, name ->
                    _progress.update { p ->
                        if (!p.running) p else p.copy(
                            done = done.coerceAtMost(total), total = total, currentSource = name,
                        )
                    }
                },
            )
            if (result.added > 0) DataRefreshBus.notifyChanged()
            val finished = System.currentTimeMillis()
            _progress.update {
                it.copy(
                    running = false,
                    trigger = trigger,
                    done = result.succeededSources + result.failedSources,
                    total = result.succeededSources + result.failedSources,
                    added = result.added,
                    succeeded = result.succeededSources,
                    failed = result.failedSources,
                    errors = result.errors,
                    lastResult = result,
                    finishedAt = finished,
                )
            }
        } catch (e: CancellationException) {
            _progress.update { it.copy(running = false) }
            throw e
        } catch (e: Exception) {
            val message = e.message ?: "刷新失败"
            val errorResult = RecommendRefreshResult(0, 0, 0, 0, listOf(message), emptyList())
            _progress.update {
                it.copy(
                    running = false, trigger = trigger, errors = listOf(message),
                    lastResult = errorResult, finishedAt = System.currentTimeMillis(),
                )
            }
            return errorResult
        } finally {
            refreshMutex.unlock()
        }
        // 网络刷新完成后再释放 refreshMutex；AI 要点在锁外独立执行，不再阻塞手动/自动刷新
        if (allowAi && trigger != RefreshTrigger.BACKGROUND && !result.cleared &&
            aiReady() && autoBriefEnabled()
        ) {
            launchPendingBriefs(RecommendBrief.MAX_AUTO_AI_BATCH_TOTAL)
        }
        return result
    }

    /** 进推荐页/手动触发后续跑待生成 AI 要点（幂等；无 Key/关开关/无待处理 → 0 请求） */
    fun generatePendingBriefsAsync(
        limit: Int = RecommendBrief.MAX_AUTO_AI_BATCH_TOTAL,
    ): Deferred<BriefGenerationResult?>? = launchPendingBriefs(limit)

    /** 独立 aiGuard + ai 进度字段保护：可与网络刷新并行，不持 refreshMutex */
    private fun launchPendingBriefs(limit: Int): Deferred<BriefGenerationResult?>? {
        if (!aiReady() || !autoBriefEnabled()) return null
        if (!aiGuard.compareAndSet(false, true)) return null
        return scope.async {
            try {
                _progress.update { it.copy(aiRunning = true, aiDone = 0, aiTotal = 0, aiMessage = null) }
                val res = manager.generatePendingBriefs(limit) { done, total ->
                    _progress.update { p -> p.copy(aiDone = done, aiTotal = total) }
                }
                _progress.update {
                    it.copy(
                        aiRunning = false,
                        aiDone = res.succeeded,
                        aiTotal = res.attempted,
                        aiMessage = res.message,
                        aiFinishedAt = System.currentTimeMillis(),
                    )
                }
                res
            } catch (e: CancellationException) {
                _progress.update { it.copy(aiRunning = false) }
                throw e
            } catch (_: Exception) {
                _progress.update { it.copy(aiRunning = false) }
                null
            } finally {
                aiGuard.set(false)
            }
        }
    }

    /** 单条手动生成/重新生成中文要点（在 applicationScope 独立执行，切走 Tab 不取消） */
    fun generateBriefAsync(recommendationId: Long): Deferred<AiSummaryOutcome> = scope.async {
        try {
            manager.generateBrief(recommendationId, force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AiSummaryOutcome(null, "中文要点生成失败：${e.message ?: "未知错误"}", MessageKind.ERROR)
        }
    }

    /** JobScheduler 6h 周期任务（零依赖降级；关闭推荐/自动刷新/后台刷新时取消） */
    fun syncBackgroundSchedule() {
        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val shouldSchedule = settings.isEnabled() && settings.isAutoRefreshEnabled() &&
            settings.isBackgroundRefreshEnabled()
        if (!shouldSchedule) {
            try {
                scheduler.cancel(JOB_ID)
            } catch (_: Exception) {
            }
            return
        }
        val network = if (settings.isWifiOnlyBackground()) {
            JobInfo.NETWORK_TYPE_UNMETERED
        } else {
            JobInfo.NETWORK_TYPE_ANY
        }
        val component = ComponentName(appContext, RecommendRefreshJobService::class.java)
        val job = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(RecommendRefreshPolicy.PERIODIC_INTERVAL_MS, RecommendRefreshPolicy.PERIODIC_FLEX_MS)
            .setRequiredNetworkType(network)
            .setRequiresBatteryNotLow(true)
            .setBackoffCriteria(30L * 60 * 1000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        try {
            scheduler.schedule(job)
        } catch (_: Exception) {
        }
    }

    /** 后台周期刷新入口（JobService 调用）：只刷到期源，绝不调用 AI */
    suspend fun runBackgroundRefresh(): RecommendRefreshResult? {
        if (!settings.isEnabled() || !settings.isAutoRefreshEnabled()) return null
        return performRefresh(
            trigger = RefreshTrigger.BACKGROUND,
            force = false,
            sourceIds = null,
            allowAi = false,
        )
    }
}
