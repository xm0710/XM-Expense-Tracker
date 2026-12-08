package com.xm.expense.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.widget.RemoteViews
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 桌面小组件（v0.14 重做）：深色圆角 2×2，余额是主角，一条进度表示可自由支配。
 *
 * 只回答两个问题——**还剩多少钱、其中多少能随便花**。
 * 数据直接从库里算（不在组件里缓存）：账本变了立刻反映，不会出现
 * 「组件上还能花 80，点进去已经触线」这种账本两套口径的事。
 *
 * 版面取舍：2×2 可用宽度只有约 82dp，所以额度用两行单列而不是两列并排（并排会被金额挤断）；
 * 主数字吃掉大半视觉重量，其余三项压到 9sp 辅助位；风险靠颜色表达，不额外占一行文案。
 *
 * 进度条 = 可自由支配 / 余额。它比再多一个数字更快被理解：
 * 条子贴底就是「能自由动的部分快没了」，不需要读金额。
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

        /** 深色卡片上的一套色值（与 layout / drawable 逐处对齐）。 */
        private const val WHITE = 0xFFF5F5F7.toInt()     // 主数字：近白
        private const val MUTED = 0xFF8E8E93.toInt()    // 辅助文字：中灰
        private const val GREEN = 0xFF8BE04E.toInt()    // 可自由支配：浅绿
        private const val RISK = 0xFFFF5A52.toInt()     // 触线：浅红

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
         * 渲染一屏（深色 2×2）。
         *
         * 触线不额外占一行文案：余额、进度条、右上角标签三处同时转红，
         * 右上角从「剩 N 天」换成「已触线」。
         *
         * 任何一步失败都降级成「先建账期」，绝不抛异常——
         * 小组件崩了的表现是桌面上留一块空白，比数字不准更糟。
         */
        internal fun render(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_daily)
            val data = runCatching { load(context) }.getOrNull()
            if (data == null) {
                views.setTextViewText(R.id.widget_period, context.getString(R.string.widget_no_period))
                views.setTextViewText(R.id.widget_days, "")
                views.setTextViewText(R.id.widget_amount, "—")
                views.setTextColor(R.id.widget_amount, MUTED)
                views.setTextViewText(R.id.widget_floor, "")
                views.setTextViewText(R.id.widget_free, context.getString(R.string.widget_tap_start))
                views.setTextColor(R.id.widget_free, MUTED)
                views.setProgressBar(R.id.widget_bar, 100, 0, false)
                return views
            }

            views.setTextViewText(R.id.widget_period, data.periodName)
            // 右上角：平时是剩余天数，触线时换成风险词——省一整行文案
            views.setTextViewText(
                R.id.widget_days,
                if (data.below) context.getString(R.string.widget_over_floor)
                else context.getString(R.string.widget_days_left, data.daysRemaining)
            )
            views.setTextColor(R.id.widget_days, if (data.below) RISK else MUTED)

            views.setTextViewText(R.id.widget_amount, Money.formatYuan(data.balance))
            views.setTextColor(R.id.widget_amount, if (data.below) RISK else WHITE)

            views.setTextViewText(
                R.id.widget_floor,
                context.getString(R.string.widget_floor_short, Money.formatYuan(data.floor))
            )
            views.setTextColor(R.id.widget_floor, if (data.below) RISK else MUTED)

            views.setTextViewText(
                R.id.widget_free,
                context.getString(R.string.widget_free_short, Money.formatYuan(data.free))
            )
            views.setTextColor(
                R.id.widget_free,
                when {
                    data.below || data.free < 0L -> RISK
                    else -> GREEN
                }
            )

            views.setProgressBar(R.id.widget_bar, 100, data.freeRatioPercent(), false)
            // 触线把进度条染红：Android 12 起 RemoteViews 才有 setColorStateList，
            // 更低版本保持默认绿——只少一层颜色信息，不影响读数。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    views.setColorStateList(
                        R.id.widget_bar,
                        "setProgressTintList",
                        ColorStateList.valueOf(if (data.below) RISK else GREEN)
                    )
                }
            }
            return views
        }

        private data class Data(
            val periodName: String,
            val daysRemaining: Int,
            val balance: Long,
            val floor: Long,
            val free: Long,
            val below: Boolean
        ) {
            /**
             * 可自由支配占余额的比例（0..100）。
             *
             * 余额 ≤ 0 时给 0：这时候「还能自由花多少」这个问题的答案本来就是零，
             * 让进度条空着比让它满着更诚实。
             */
            fun freeRatioPercent(): Int {
                if (balance <= 0L) return 0
                val safeFree = free.coerceIn(0L, balance)
                return (safeFree * 100 / balance).toInt().coerceIn(0, 100)
            }
        }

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
                below = snap.isBelowFloor
            )
        }
    }
}
