package com.xm.expense.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 预算提醒上岛（v0.10）：收支发生时推一次超级岛。
 *
 * 触发时机与内容（产品拍板）：
 *  - 识别到一笔收入 / 支出（入账成功即推，捕获确认与手动记账同一条路）；
 *  - 展示：收支类型、金额、当前安全底线、可自由支配额度；
 *  - 非吃饭消费触线 / 余额已在底线以下时，额外标注风险提示；
 *  - 行为：收支发生时刷新一次（固定 notify id，后一次覆盖前一次），
 *    **无持续常驻告警**，点击通知进 App 看明细。
 *
 * 总开关是 Prefs.budgetIslandEnabled（【预算提醒上岛】），独立于底线保护开关。
 * 关闭时不推送任何通知，仅内部记录（账本本身就是记录）。
 *
 * 降级：FocusNotification.attach 是尽力而为——没有超级岛权限的机型
 * 不上参数、通知照常以普通通知弹出；焦点权限缺失也绝不吞通知
 * （filterWhenNoPermission = false 是硬约定）。POST_NOTIFICATIONS
 * 运行时权限没给时直接不推（系统会拦，我们也不硬试）。
 *
 * 所有系统调用都包 runCatching：通知失败绝不能影响记账本身。
 */
object BudgetIsland {

    const val CHANNEL = "budget_island"

    /** 固定通知 id：每笔收支刷新同一条，不在通知栏堆一串。 */
    private const val NOTIFY_ID = 4301

    enum class Kind(val label: String) {
        EXPENSE("支出"),
        INCOME("收入"),
        REFUND("退款")
    }

    fun ensureChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.budget_island_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.budget_island_channel_desc)
            }
        )
    }

    /** 是否真的能弹通知（Android 13+ 需要运行时权限）。 */
    fun canPost(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /**
     * 收支入账后推一次。
     *
     * @param kind 收支类型（收入 / 支出 / 退款）
     * @param amountCents 这笔的金额（恒为正）
     * @param snap 入账**之后**的底线快照（余额已含本笔影响）
     * @param risk true = 触线风险（非吃饭消费压穿底线 / 余额已在底线以下）
     * @return true = 已尝试推送（不代表一定上岛）；false = 开关关闭或无权限，未推送
     */
    fun notifyTransaction(
        context: Context,
        kind: Kind,
        amountCents: Long,
        snap: FloorBudget.Snapshot,
        risk: Boolean
    ): Boolean {
        val app = context.applicationContext
        if (!Prefs(app).budgetIslandEnabled) return false
        if (!canPost(app)) return false

        return runCatching {
            ensureChannel(app)

            val title = app.getString(
                R.string.budget_island_title,
                kind.label,
                Money.formatYuan(amountCents)
            )
            val text = if (snap.protectEnabled) {
                app.getString(
                    R.string.budget_island_text,
                    Money.formatYuan(snap.balanceCents),
                    Money.formatYuan(snap.safeFloorCents),
                    Money.formatYuan(snap.freeCents)
                )
            } else {
                app.getString(R.string.budget_island_text_no_floor, Money.formatYuan(snap.balanceCents))
            }
            val riskText = if (risk) app.getString(R.string.budget_island_risk) else ""

            val intent = Intent(app, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pi = PendingIntent.getActivity(
                app,
                NOTIFY_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_myplaces)
                .setContentTitle(title)
                .setContentText(listOf(text, riskText).filter { it.isNotBlank() }.joinToString(" · "))
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(listOf(title, text, riskText).filter { it.isNotBlank() }.joinToString("\n"))
                )
                .setContentIntent(pi)
                .setAutoCancel(true)
            val notification: Notification = builder.build()

            // 澎湃 OS 上顺手上岛；不支持的机型这里什么都不做，通知照旧
            if (Prefs(app).islandEnabled) {
                FocusNotification.attach(
                    app,
                    notification,
                    title = title,
                    content = listOf(text, riskText).filter { it.isNotBlank() }.joinToString(" · "),
                    ticker = title
                )
            }

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFY_ID, notification)
            true
        }.getOrDefault(false)
    }
}
