package com.xm.expense.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xm.expense.data.Repo
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.util.CaptureChangeBus
import com.xm.expense.util.PendingCaptureNotifier

/**
 * 待核对通知上的快捷操作。
 *
 * 只做无表单、无金额判断的“忽略本笔”；确认入账仍需打开 App 补充分类和刚需/弹性。
 */
class CaptureActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != PendingCaptureNotifier.ACTION_IGNORE) return
        val captureId = intent.getStringExtra(PendingCaptureNotifier.EXTRA_CAPTURE_ID).orEmpty()
        if (captureId.isBlank()) return

        val pendingResult = goAsync()
        Thread {
            try {
                val app = context.applicationContext
                Repo.get(app).updateCaptureStatus(captureId, CaptureStatus.IGNORED)
                PendingCaptureNotifier.syncAfterDataChange(app)
                CaptureChangeBus.notifyChanged()
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
