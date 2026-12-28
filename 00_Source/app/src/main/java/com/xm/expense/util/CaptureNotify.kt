package com.xm.expense.util

import android.content.Context
import com.xm.expense.domain.Capture

/**
 * 捕获到支付后的待确认提醒入口。
 *
 * 实际通知构造、聚合和快捷操作统一放在 [PendingCaptureNotifier]，
 * 这样即时捕获与每日核对不会各维护一套通知样式。
 */
object CaptureNotify {

    const val CHANNEL = PendingCaptureNotifier.CHANNEL

    fun ensureChannel(context: Context) = PendingCaptureNotifier.ensureChannel(context)

    fun notifyCaptured(context: Context, capture: Capture, pendingCount: Int): Boolean =
        PendingCaptureNotifier.notifyCaptured(context, capture, pendingCount)
}
