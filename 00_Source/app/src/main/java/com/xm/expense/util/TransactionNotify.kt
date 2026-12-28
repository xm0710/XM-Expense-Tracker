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
 * 收支回执：每笔收入/支出/退款入账后推**一条通知**。
 *
 * 三类通知卡片里的第一类（另外两类见 [CaptureNotify] 与 [CheckReminder]）。
 * v0.16 起总开关仍是总闸，另加一道本类开关：`有效 = [Prefs.notifyEnabled] && [Prefs.notifyTransaction]`，
 * 用户想「记账回执照推、每日核对比安静」时不必把三类一起关掉。
 *
 * 展示方式：标准普通通知，不依赖厂商私有焦点通知协议；手动记账的即时反馈优先走应用内提示。
 *
 * 内容：收支类型 + 金额、余额、安全底线、可自由支配；触线时多说一句。
 * 行为：固定 id，后一笔覆盖前一笔，不在通知栏堆一串；点开进首页。
 *
 * 所有系统调用都包 runCatching——通知失败绝不能影响记账本身。
 */
object TransactionNotify {

    /**
     * 渠道 id。v0.14 及以前叫 `budget_island`（旧链路的遗留名），v0.15 改成中性名。
     *
     * 旧渠道会在 [ensureChannel] 里删掉，避免系统设置里留下一个用户永远看不懂、
     * 又关不掉的空渠道。
     */
    const val CHANNEL = "xm_transaction"

    /** 旧渠道 id，只用于清理。 */
    private const val LEGACY_CHANNEL = "budget_island"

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
        // 旧渠道先清掉：它只是一个改名前的壳子，留着只会让系统设置里多一条用户看不懂的条目。
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL) }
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
        val prefs = Prefs(app)
        // 总闸 + 本类开关：两道都得开，缺一条就不发（总闸关掉时用户期待的是「全都别响」）
        if (!prefs.notifyEnabled || !prefs.notifyTransaction) return false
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

            val n = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(openApp(app, NOTIFY_ID))
                .build()

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFY_ID, n)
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
