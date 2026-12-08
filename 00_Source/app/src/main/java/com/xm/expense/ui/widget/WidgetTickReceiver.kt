package com.xm.expense.ui.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 小组件的「每日重画」闹钟（v0.16）。
 *
 * 只干一件事：到点重画一次桌面卡片（换日期、推进「已过 N 天」与进度条），
 * 然后把下一次闹钟排上。为什么要自己排：`updatePeriodMillis` 只能按固定半小时以上的
 * 周期叫醒，换不来「零点刚过就翻篇」；而这个组件真正会变的只有日期与进度，
 * 一天一次足够，没必要让系统白天也来敲。
 *
 * 注册在清单里且不导出：只有本 App 的 PendingIntent 能触发它。
 */
class WidgetTickReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        DailyWidgetProvider.refreshAll(context)
        DailyWidgetProvider.scheduleDaily(context)
    }
}
