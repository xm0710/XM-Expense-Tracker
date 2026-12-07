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
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 桌面小组件（v0.10）：余额 + 吃饭安全底线 + 可自由支配。
 *
 * 只回答两个问题——**还剩多少钱、其中多少能随便花**。
 * 数据直接从库里算（不在组件里缓存）：账本变了立刻反映，不会出现
 * 「组件上还能花 80，点进去已经触线」这种账本两套口径的事。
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
                views.setTextViewText(R.id.widget_floor, "")
                views.setTextViewText(R.id.widget_free, "")
                views.setTextViewText(R.id.widget_risk, "")
                views.setTextViewText(R.id.widget_foot, context.getString(R.string.widget_no_period_hint))
                return views
            }
            views.setTextViewText(R.id.widget_period, data.periodName)
            views.setTextViewText(R.id.widget_days, context.getString(R.string.widget_days_left, data.daysRemaining))
            views.setTextViewText(R.id.widget_amount, Money.formatYuan(data.balance))
            views.setTextViewText(
                R.id.widget_floor,
                context.getString(R.string.widget_floor_left, Money.formatYuan(data.floor))
            )
            views.setTextColor(
                R.id.widget_floor,
                if (data.below) 0xFFB3261E.toInt() else 0xFF3E6E8E.toInt()
            )
            views.setTextViewText(
                R.id.widget_free,
                context.getString(R.string.widget_free_left, Money.formatYuan(data.free))
            )
            views.setTextColor(
                R.id.widget_free,
                if (data.free < 0L) 0xFFB3261E.toInt() else 0xFF1C1B19.toInt()
            )
            views.setTextViewText(
                R.id.widget_risk,
                if (data.below) context.getString(R.string.widget_risk_below) else ""
            )
            views.setTextViewText(
                R.id.widget_foot,
                context.getString(R.string.widget_daily_foot, Money.formatYuan(data.floorDaily))
            )
            return views
        }

        private data class Data(
            val periodName: String,
            val daysRemaining: Int,
            val balance: Long,
            val floor: Long,
            val free: Long,
            val floorDaily: Long,
            val below: Boolean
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
            val snap = runCatching {
                FloorBudget.snapshot(cur, bills, Dates.today(), prefs.protectMealFloor)
            }.getOrNull() ?: return null
            return Data(
                periodName = cur.name,
                daysRemaining = snap.daysRemaining,
                balance = snap.balanceCents,
                floor = snap.safeFloorCents,
                free = snap.freeCents,
                floorDaily = snap.mealFloorDailyCents,
                below = snap.isBelowFloor
            )
        }
    }
}
