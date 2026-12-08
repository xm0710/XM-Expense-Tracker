package com.xm.expense.ui.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.BillType
import com.xm.expense.domain.Dates
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Ledger
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity
import java.time.LocalDate
import java.util.Calendar

/**
 * 桌面小组件「XM·今日」（v0.16 重做，按交接包方案 A · 今日视角）。
 *
 * 主数字换成**今日支出**：余额那个问题在 App 里随时能看，桌面上更想知道的其实是
 * 「我今天花得凶不凶」。下面一行带出本期全貌（本期支出 / 结余），
 * 再下面是账期进度（条 + 已过 N/总 N 天）与日均，最后一行是待还（没欠款就整行隐藏）。
 *
 * 数据全部现算、不缓存：账本一变立刻重渲染，不会出现「桌面显示 80、点进去已经触线」。
 *
 * 三个点按区，各自去该去的地方：
 *  - 整卡 → 首页（[MainActivity]）；
 *  - 「+」→ 直接拉起来记一笔（[MainActivity.EXTRA_OPEN_ADD]）；
 *  - 待还行 → 账本页看欠款明细（[MainActivity.EXTRA_OPEN_LEDGER]）。
 *
 * 刷新时机：记账/改账后由 [com.xm.expense.ui.AppState] 推一次；每天 00:05 自己刷一次
 * 换日期与进度（自调度，不依赖系统轮询）；深色模式靠资源限定符，不需要额外代码。
 *
 * 任何一步失败都降级成「先建账期」，绝不抛异常——
 * 组件崩了的表现是桌面上留一块空白，比数字不准更糟。
 */
class DailyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, render(context, compactFor(appWidgetManager, id))) }
        }
        scheduleDaily(context)
    }

    /** 用户拉大/拉小之后立刻按新尺寸重画（否则要等下一次刷新才改版式）。 */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        runCatching { appWidgetManager.updateAppWidget(appWidgetId, render(context, compactFor(appWidgetManager, appWidgetId))) }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleDaily(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelDaily(context)
    }

    companion object {

        /** 每天刷新的时刻：00:05。挑这个点是因为日期与「已过天数」在零点翻篇。 */
        private const val DAILY_HOUR = 0
        private const val DAILY_MINUTE = 5

        /** 自调度用的闹钟 requestCode。 */
        private const val TICK_REQUEST = 7100

        /**
         * 「矮版」的高度门槛（dp）。
         *
         * 2×2 在不同桌面能差出 40dp：样机按 200dp 画，实际常见 150~170dp。
         * 低于这个值就把「已过 N 天 · 日均」那一行收起来——
         * 宁可少一项，也不能把待还那行顶出卡片（v0.16 在小米 4×7 上就是这样缺一块的）。
         */
        private const val COMPACT_MAX_HEIGHT_DP = 172

        /** 读这个组件当前的实际可用高度，决定要不要走矮版。 */
        private fun compactFor(manager: AppWidgetManager, id: Int): Boolean {
            val h = runCatching {
                manager.getAppWidgetOptions(id)
                    .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            }.getOrDefault(0)
            // 0 = 宿主没给（少数桌面），按正常版走；只有明确偏矮才收
            return h in 1 until COMPACT_MAX_HEIGHT_DP
        }

        /** 账本变动后由 App 主动推一次；不用等系统的 onUpdate 周期。 */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, DailyWidgetProvider::class.java))
            }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            ids.forEach { id ->
                runCatching {
                    manager.updateAppWidget(id, render(context, compactFor(manager, id)))
                }
            }
        }

        /** 排下一次 00:05 的刷新（每次触发后再排下一次，不做 repeating）。 */
        fun scheduleDaily(context: Context) {
            val app = context.applicationContext
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, DAILY_HOUR)
                set(Calendar.MINUTE, DAILY_MINUTE)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            runCatching {
                // 不用精确闹钟：差几分钟换日期没有任何后果，不值得为它申请精确闹钟权限
                val pi = tickIntent(app) ?: return@runCatching
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        }

        fun cancelDaily(context: Context) {
            val app = context.applicationContext
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = tickIntent(app) ?: return
            runCatching { am.cancel(pi) }
        }

        private fun tickIntent(context: Context): PendingIntent? = runCatching {
            PendingIntent.getBroadcast(
                context,
                TICK_REQUEST,
                Intent(context, WidgetTickReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()

        /** 整卡 → 首页。 */
        private fun openApp(context: Context): PendingIntent? = activityIntent(context, 7001, null)

        /** 「+」→ 首页并直接弹出记一笔。 */
        private fun openAdd(context: Context): PendingIntent? =
            activityIntent(context, 7002, MainActivity.EXTRA_OPEN_ADD)

        /** 待还行 → 账本页（账户与待还都在那一页）。 */
        private fun openLedger(context: Context): PendingIntent? =
            activityIntent(context, 7003, MainActivity.EXTRA_OPEN_LEDGER)

        private fun activityIntent(context: Context, code: Int, extra: String?): PendingIntent? {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (extra != null) putExtra(extra, true)
            }
            return runCatching {
                PendingIntent.getActivity(
                    context,
                    code,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }.getOrNull()
        }

        /**
         * 渲染一屏（2×2）。
         *
         * @param compact true = 桌面给的高度偏矮，收起「已过 N 天 · 日均」那一行，
         *                保证主数字、进度条和待还行都完整露出来
         */
        internal fun render(context: Context, compact: Boolean = false): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_daily)
            val app = context.applicationContext

            views.setOnClickPendingIntent(R.id.widget_root, openApp(app))
            views.setOnClickPendingIntent(R.id.widget_plus, openAdd(app))
            // 矮版：少一行说明，别把待还那行顶出去
            views.setViewVisibility(R.id.widget_capline, if (compact) View.GONE else View.VISIBLE)

            views.setTextViewText(R.id.widget_date, dateLabel(Dates.today()))

            val data = runCatching { load(app) }.getOrNull()
            if (data == null) {
                // 没有账期：主数字位置给一句人话，其余清空，待还整行隐藏
                views.setTextViewText(R.id.widget_hero, app.getString(R.string.widget_no_period))
                views.setTextViewText(R.id.widget_period_value, "—")
                views.setTextViewText(R.id.widget_balance_value, "—")
                views.setTextViewText(R.id.widget_elapsed, app.getString(R.string.widget_no_period_hint))
                views.setTextViewText(R.id.widget_daily, "—")
                views.setProgressBar(R.id.widget_bar, 100, 0, false)
                views.setViewVisibility(R.id.widget_alert, View.GONE)
                return views
            }

            views.setTextViewText(R.id.widget_hero, Money.formatYuan(data.todaySpent))
            views.setTextColor(R.id.widget_hero, color(app, if (data.warn) R.color.widget_alert_border else R.color.widget_ink))

            views.setTextViewText(R.id.widget_period_value, Money.formatYuan(data.periodSpent))
            views.setTextViewText(R.id.widget_balance_value, Money.formatYuan(data.balance))

            views.setTextViewText(
                R.id.widget_elapsed,
                app.getString(R.string.widget_elapsed, data.daysElapsed, data.totalDays)
            )
            views.setTextViewText(R.id.widget_daily, Money.formatYuan(data.dailyAvg))
            views.setProgressBar(R.id.widget_bar, 100, data.progressPercent(), false)

            // 没欠款就整行隐藏：留一条「待还 ¥0.00」等于每天提醒用户「你没欠钱」
            if (data.debt > 0L) {
                views.setViewVisibility(R.id.widget_alert, View.VISIBLE)
                views.setTextViewText(R.id.widget_alert_value, Money.formatYuan(data.debt))
                views.setOnClickPendingIntent(R.id.widget_alert, openLedger(app))
            } else {
                views.setViewVisibility(R.id.widget_alert, View.GONE)
            }
            return views
        }

        /** 日期标签：`12-08 周二`。解析失败就只显示原始串，不让组件崩。 */
        private fun dateLabel(today: String): String {
            val date = runCatching { LocalDate.parse(today) }.getOrNull() ?: return today
            val week = when (date.dayOfWeek.value) {
                1 -> "周一"
                2 -> "周二"
                3 -> "周三"
                4 -> "周四"
                5 -> "周五"
                6 -> "周六"
                else -> "周日"
            }
            return "%02d-%02d %s".format(date.monthValue, date.dayOfMonth, week)
        }

        private fun color(context: Context, id: Int): Int = context.getColor(id)

        private data class Data(
            /** 今日支出（退款已冲减） */
            val todaySpent: Long,
            /** 本期支出 = 到账 − 余额 */
            val periodSpent: Long,
            val balance: Long,
            val daysElapsed: Int,
            val totalDays: Int,
            val dailyAvg: Long,
            /** 全部负债账户欠款合计（>0 才显示警示行） */
            val debt: Long,
            /** 今日花得超过日均 1.5 倍，或可支配已低于底线两倍 → 主数字转橙 */
            val warn: Boolean
        ) {
            /** 账期走了多少（0..100）。 */
            fun progressPercent(): Int {
                if (totalDays <= 0) return 0
                return (daysElapsed.toLong() * 100 / totalDays).toInt().coerceIn(0, 100)
            }
        }

        private fun load(context: Context): Data? {
            val repo = Repo.get(context)
            val prefs = Prefs(context)
            val periods = runCatching { repo.periods() }.getOrDefault(emptyList())
                .filter { it.hasUsableDates() }
            val cur = periods.firstOrNull { it.id == prefs.currentPeriodId }
                ?: periods.firstOrNull()
                ?: return null
            val bills = runCatching { repo.bills(cur.id) }.getOrDefault(emptyList())
            val today = Dates.today()
            val snap = runCatching {
                FloorBudget.snapshot(cur, bills, today, prefs.protectMealFloor)
            }.getOrNull() ?: return null

            // 今日支出：只算今天、只算真的花了（退款冲减），与余额口径同一套过滤
            val todaySpent = bills.asSequence()
                .filter { it.date == today }
                .filter { !it.imported && !it.excludedFromPeriod }
                .sumOf { b ->
                    when (b.type) {
                        BillType.EXPENSE -> b.amountCents
                        BillType.REFUND -> -b.amountCents
                        BillType.INCOME -> 0L
                    }
                }

            val periodSpent = (cur.incomeCents - snap.balanceCents).coerceAtLeast(0L)
            val dailyAvg = if (snap.daysElapsed > 0) periodSpent / snap.daysElapsed else 0L
            val debt = runCatching {
                Ledger.totalDebt(
                    repo.accounts(),
                    repo.allBills(),
                    repo.repayments()
                )
            }.getOrDefault(0L)

            val overDaily = dailyAvg > 0L && todaySpent > dailyAvg * 3 / 2
            val thinFree = snap.safeFloorCents > 0L && snap.freeCents < snap.safeFloorCents * 2

            return Data(
                todaySpent = todaySpent,
                periodSpent = periodSpent,
                balance = snap.balanceCents,
                daysElapsed = snap.daysElapsed,
                totalDays = snap.totalDays,
                dailyAvg = dailyAvg,
                debt = debt,
                warn = overDaily || thinFree
            )
        }
    }
}
