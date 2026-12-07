package com.xm.expense.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xm.expense.util.CheckReminder

/**
 * 每日核对提醒的闹钟接收器。
 *
 * 只做一件事：把活交给 [CheckReminder.onAlarm]，那里数一遍待核对、该响就响、
 * 再把明天的闹钟排上。接收器里不写业务逻辑，是因为它可能在进程刚起来、
 * App 完全没界面的时候被调用，任何一处抛异常都会变成「提醒静默失效」。
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_REMIND) return
        // 查询 + 发通知都在主线程可接受：只查一张小表，且必须在本方法返回前完成，
        // 用 goAsync 反而不小心就会让进程被回收掉。
        runCatching { CheckReminder.onAlarm(context) }
    }

    companion object {
        const val ACTION_REMIND = "com.xm.expense.action.CHECK_REMIND"
    }
}
