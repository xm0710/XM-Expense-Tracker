package com.xm.expense.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Budget
import com.xm.expense.domain.Dates
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 桌面小组件：每日视图。
 *
 * 只回答一个问题——**今天还能花多少**。三池的具体分配在应用里看，
 * 桌面上塞太多数字等于什么都看不清；要的是扫一眼就知道「今天还能不能吃顿好的」。
 *
 * 数据直接从库里算（不在组件里缓存）：账本变了立刻反映，不会出现
 * 「组件上说还能花 80，点进去发现已经透支」这种账本两套口径的事。
 */
class DailyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val views = render(context)
        appWidgetIds.forEach { id ->
            // 点击整块打开应用：组件的价值一半在「一键回到账本」
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    companion object {
        /** 账本变动后由 App 主动推一次；不用等系统的 onUpdate 周期。 */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, DailyWidgetProvider::class.java))
            }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            val views = render(context)
            ids.forEach { id ->
                views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
                runCatching { manager.updateAppWidget(id, views) }
            }
        }

        private fun openApp(context: Context): PendingIntent? {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            return runCatching {
                PendingIntent.getActivity(
                    context,
                    7001,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }.getOrNull()
        }

        /**
         * 渲染一屏。
         *
         * 任何一步失败都降级成「先建账期」，绝不抛异常——
         * 小组件崩了的表现是桌面上留一块空白，比数字不准更糟。
         */
        private fun render(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_daily)
            val data = runCatching { load(context) }.getOrNull()
            if (data == null) {
                views.setTextViewText(R.id.widget_period, context.getString(R.string.widget_no_period))
                views.setTextViewText(R.id.widget_days, "")
                views.setTextViewText(R.id.widget_amount, "—")
                views.setTextViewText(R.id.widget_base, "")
                views.setTextViewText(R.id.widget_flex, "")
                views.setTextViewText(R.id.widget_pleasure, "")
                views.setTextViewText(R.id.widget_pleasure_hint, "")
                views.setTextViewText(R.id.widget_foot, context.getString(R.string.widget_no_period_hint))
                return views
            }
            views.setTextViewText(R.id.widget_period, data.periodName)
            views.setTextViewText(R.id.widget_days, context.getString(R.string.widget_days_left, data.daysRemaining))
            views.setTextViewText(
                R.id.widget_amount,
                if (data.over) "-${Money.formatYuan(-data.available)}" else Money.formatYuan(data.available)
            )
            views.setTextColor(
                R.id.widget_amount,
                if (data.over) 0xFFB3261E.toInt() else 0xFF1C1B19.toInt()
            )
            views.setTextViewText(
                R.id.widget_base,
                context.getString(R.string.widget_base_left, Money.formatYuan(data.baseRemaining))
            )
            views.setTextColor(
                R.id.widget_base,
                if (data.baseRemaining < 0L) 0xFFB3261E.toInt() else 0xFF3E6E8E.toInt()
            )
            views.setTextViewText(
                R.id.widget_flex,
                context.getString(R.string.widget_flex_left, Money.formatYuan(data.dailyRemaining))
            )
            views.setTextColor(
                R.id.widget_flex,
                if (data.dailyRemaining < 0L) 0xFFB3261E.toInt() else 0xFFE5653A.toInt()
            )
            // 享乐池独立一行：金额 + 「日常额度耗尽后方可使用」，这是需求里点名要的文案
            views.setTextViewText(
                R.id.widget_pleasure,
                context.getString(R.string.widget_pleasure_left, Money.formatYuan(data.pleasureRemaining))
            )
            views.setTextColor(
                R.id.widget_pleasure,
                if (data.pleasureRemaining < 0L) 0xFFB3261E.toInt() else 0xFF7A5AA8.toInt()
            )
            views.setTextViewText(
                R.id.widget_pleasure_hint,
                if (data.dailyRemaining > 0L) context.getString(R.string.widget_pleasure_hint) else ""
            )
            views.setTextViewText(
                R.id.widget_foot,
                context.getString(R.string.widget_daily_foot, data.dailyAvg)
            )
            return views
        }

        private data class Data(
            val periodName: String,
            val daysRemaining: Int,
            val available: Long,
            val baseRemaining: Long,
            val dailyRemaining: Long,
            val pleasureRemaining: Long,
            val dailyAvg: Long,
            val over: Boolean
        )

        private fun load(context: Context): Data? {
            val app = context.applicationContext
            val repo = Repo.get(app)
            val prefs = Prefs(app)
            val periods = runCatching { repo.periods() }.getOrDefault(emptyList())
                .filter { it.hasUsableDates() }
            val cur = periods.firstOrNull { it.id == prefs.currentPeriodId }
                ?: periods.firstOrNull()
                ?: return null
            val bills = runCatching { repo.bills(cur.id) }.getOrDefault(emptyList())
            val snap = runCatching { Budget.snapshot(cur, bills, Dates.today()) }.getOrNull() ?: return null
            return Data(
                periodName = cur.name,
                daysRemaining = snap.daysRemaining,
                available = snap.todayAvailable,
                baseRemaining = snap.base.remaining,
                dailyRemaining = snap.daily.remaining,
                pleasureRemaining = snap.pleasure.remaining,
                dailyAvg = snap.baseDaily,
                over = snap.todayAvailable < 0L
            )
        }
    }
}
