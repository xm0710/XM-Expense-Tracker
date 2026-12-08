package com.xm.expense.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xm.expense.data.Prefs
import com.xm.expense.ui.widget.DailyWidgetProvider
import com.xm.expense.util.CheckReminder

/**
 * 开机 / 覆盖安装后重排每日提醒。
 *
 * AlarmManager 里的闹钟**不会跨重启保留**，用户设了 21:30 的提醒，
 * 手机一重启就永久消失——这是这类功能最常见的「过两天就不提醒了」。
 * 覆盖安装同理：更新完进程被杀，闹钟一起没。
 *
 * v0.16 起小组件的「每天 00:05 重画」也是同一类闹钟，一并重排，
 * 否则组件上的日期和进度会停在上次重启那天。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                runCatching { CheckReminder.rescheduleFromPrefs(context, Prefs(context)) }
                runCatching { DailyWidgetProvider.scheduleDaily(context) }
                runCatching { DailyWidgetProvider.refreshAll(context) }
            }
        }
    }
}
