package com.xm.expense.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.domain.FloorBudget
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 收支提醒：每笔收入/支出/退款入账后推**一条普通通知**。
 *
 * 定位（v0.14 拍板）：这就是一条通知，不带任何厂商私有参数。
 * 系统怎么展示由系统决定——支持花样的机型自己会把普通通知渲染成更醒目的样子，
 * 系统认不认某种样式，由系统决定；App 侧不判断、也不为某个 ROM 的私有协议写分支。
 * 上一版为了适配一套私有字段付出的代价是「字段没生效、通知也被吞掉」，
 * 这个教训不该再来一次。
 *
 * 内容：收支类型 + 金额、余额、安全底线、可自由支配；触线时多说一句。
 * 行为：固定 id，后一笔覆盖前一笔，不在通知栏堆一串；点开进首页。
 *
 * 开关：Prefs.transactionNotifyEnabled（设置页「预算提醒」），关闭后完全不推。
 * 所有系统调用都包 runCatching——通知失败绝不能影响记账本身。
 */
object TransactionNotify {

    /**
     * 渠道 id 沿用旧值：这样老用户在这个渠道上做过的静音/横幅设置能延续下来，
     * 不会因为换名字凭空多出一个"新渠道"再把通知响一次。
     */
    const val CHANNEL = "budget_island"

    /** 固定通知 id：每笔收支刷新同一条。 */
    private const val NOTIFY_ID = 4301

    enum class Kind(val label: String) {
        EXPENSE("支出"),
        INCOME("收入"),
        REFUND("退款")
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // 渠道一旦建过，名字和描述就归用户所有，这里不覆盖用户改过的设置；
        // 只在不存在时按当前文案建一次。
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.transaction_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.transaction_channel_desc)
            }
        )
    }

    /** 是否真的能弹通知（Android 13+ 需要运行时权限）。 */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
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
     * @return true = 已推送；false = 开关关闭或无通知权限
     */
    fun notifyTransaction(
        context: Context,
        kind: Kind,
        amountCents: Long,
        snap: FloorBudget.Snapshot,
        risk: Boolean
    ): Boolean {
        val app = context.applicationContext
        if (!Prefs(app).transactionNotifyEnabled) return false
        if (!canPost(app)) return false

        return runCatching {
            ensureChannel(app)

            val title = app.getString(
                R.string.transaction_title,
                kind.label,
                Money.formatYuan(amountCents)
            )
            val money = if (snap.protectEnabled) {
                app.getString(
                    R.string.transaction_text,
                    Money.formatYuan(snap.balanceCents),
                    Money.formatYuan(snap.safeFloorCents),
                    Money.formatYuan(snap.freeCents)
                )
            } else {
                app.getString(
                    R.string.transaction_text_no_floor,
                    Money.formatYuan(snap.balanceCents)
                )
            }
            val body = if (risk) {
                money + " · " + app.getString(R.string.transaction_risk)
            } else {
                money
            }

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                NOTIFY_ID,
                NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(title)
                    .setContentText(body)
                    // 正文比一行长：折叠态给摘要，展开态给全句，不让关键数字被省略号吃掉
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(app, NOTIFY_ID))
                    .build()
            )
            true
        }.getOrDefault(false)
    }

    internal fun openApp(context: Context, requestCode: Int): PendingIntent? {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return runCatching {
            PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()
    }
}
