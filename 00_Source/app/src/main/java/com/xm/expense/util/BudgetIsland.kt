package com.xm.expense.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity
import com.xm.expense.util.island.SuperxIsland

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
 * 上岛通道（v0.13.13 起）：走 [SuperxIsland] 的 superx 新协议。
 *
 * 这条路的依据不是猜的：逆向用户的灵动蓝盒 1.7.1 拿到它那条能出岛通知的完整挂法
 * （`notification.superx.*` + `island_data` + Android 16 提升通道），v0.13.11/12 在真机上复刻验证——
 * 「灵动复刻」与「灵动·前台服务」两条实验都成功上岛，媒体借道反而只是能上岛的旧路。
 * 所以生产直接走 superx，不再把 App 伪装成播放器（[MediaIsland] 保留作回滚，不再被调用）。
 *
 * 用完就收：卡片是 ongoing（划不掉），[SuperxIsland.HOLD_MS] 到点自动 cancel，腾出岛位。
 * 没权限 / 开关关掉时什么都不做，账本照记，通知不弹。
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

    /** 用户回到 App 时把这张卡收掉：提醒已经送达，不该继续占着岛位。 */
    fun dismiss(context: Context) {
        SuperxIsland.dismiss(context.applicationContext, NOTIFY_ID)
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

            val body = listOf(text, riskText).filter { it.isNotBlank() }.joinToString(" · ")

            // v0.13.13：改走 superx 新协议（真机已验证能上岛），不再借媒体岛。
            // 实况短文案取金额，岛收起时状态栏显示的就是这一小段。
            val shortCritical = Money.formatYuan(amountCents)
            SuperxIsland.ensureChannel(app)
            SuperxIsland.post(app, NOTIFY_ID, title, body, shortCritical, pi)
        }.getOrDefault(false)
    }
}
