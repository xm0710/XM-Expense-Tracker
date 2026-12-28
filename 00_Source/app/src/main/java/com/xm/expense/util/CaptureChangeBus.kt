package com.xm.expense.util

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 捕获表的跨组件变更通知。
 *
 * 无障碍服务、通知监听和通知栏快捷操作都可能在 App 处于前台时改库；
 * 仅靠 Activity onResume 无法覆盖通知栏操作和分屏场景。这里只发“捕获数据变了”
 * 的轻量信号，不传递实体，界面收到后仍走自己的全量 refresh，避免两处状态合并。
 */
object CaptureChangeBus {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }
}
