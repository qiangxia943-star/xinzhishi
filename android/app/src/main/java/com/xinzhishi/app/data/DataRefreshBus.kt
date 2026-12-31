package com.xinzhishi.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 全局数据版本（Repository 级刷新事件）：
 * 清空/导入等在 Repository 应用级作用域提交成功后递增，MainViewModel 监听并刷新全部 Tab，
 * 不依赖会随切页销毁的 Composable 回调/协程作用域。
 */
object DataRefreshBus {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.update { it + 1 }
    }
}
