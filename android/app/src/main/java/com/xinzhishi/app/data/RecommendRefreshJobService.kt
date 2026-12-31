package com.xinzhishi.app.data

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 零依赖后台周期刷新（minSdk 26 原生 JobScheduler）：
 * 由 RecommendRefreshCoordinator 每 6h（flex 1h，网络 + 电量不低约束）调度；
 * 只刷到期源，绝不调用 AI，不弹通知；与前台刷新共用单飞锁与代次保护。
 */
class RecommendRefreshJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        scope.launch {
            var needsReschedule = false
            try {
                val result = RecommendRefreshCoordinator.get(applicationContext).runBackgroundRefresh()
                needsReschedule = RecommendRefreshPolicy.shouldRetryBackground(result)
            } catch (_: Exception) {
            } finally {
                if (params != null) {
                    try {
                        // 全部到期源失败 → 触发 JobScheduler 30min 指数退避；有成功/无需刷新 → false
                        jobFinished(params, needsReschedule)
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
