package com.xm.expense.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.domain.Capture
import com.xm.expense.domain.Money
import com.xm.expense.ui.MainActivity

/**
 * 待确认提醒：捕获到一笔支付、落进「待确认」表之后立刻推一条普通通知。
 *
 * 和 [TransactionNotify] 的分工：
 *  - [TransactionNotify] 是「已经入账」的回执，点开进首页看余额；
 *  - 这里是「还没入账」的待办，点开要直达待核对页，所以复用
 *    [CheckReminder.EXTRA_OPEN_CAPTURES] 这个既有入口，不另造一套跳转。
 *
 * 通知 id 必须与收支提醒的 4301 不同：共用一个 id 会被系统当成同一条通知刷新，
 * 两类消息会互相顶掉，用户永远只看到最后来的那一种。
 *
 * 不受「预算提醒」总开关约束——那是收支回执的开关；待确认是待办，
 * 只要捕获开着、通知权限有，就该提醒。关掉的办法是把通知捕获本身关掉。
 */
object CaptureNotify {

    const val CHANNEL = "xm_capture"

    /** 独立通知 id：绝不与收支提醒的 4301 冲突。 */
    private const val NOTIFY_ID = 4302

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.capture_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.capture_channel_desc)
            }
        )
    }

    /**
     * 推一条「待确认」通知。
     *
     * @param capture 刚入库的那条捕获记录
     * @param pendingCount 当前待核对总笔数（>1 时补一句「另有 N 笔」）
     * @return true = 已推送
     */
    fun notifyCaptured(context: Context, capture: Capture, pendingCount: Int): Boolean {
        val app = context.applicationContext
        if (!TransactionNotify.canPost(app)) return false

        return runCatching {
            ensureChannel(app)
            val amount = Money.formatYuan(capture.amountCents)
            val title = app.getString(R.string.capture_notify_title, capture.source, amount)
            val detail = if (capture.merchant.isBlank()) {
                app.getString(R.string.capture_notify_text_plain)
            } else {
                app.getString(R.string.capture_notify_text, capture.merchant)
            }
            val more = if (pendingCount > 1) {
                app.getString(R.string.capture_notify_more, pendingCount - 1)
            } else {
                ""
            }
            val body = listOf(detail, more).filter { it.isNotBlank() }.joinToString(" · ")

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                NOTIFY_ID,
                NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setAutoCancel(true)
                    .setContentIntent(openCaptures(app))
                    .build()
            )
            true
        }.getOrDefault(false)
    }

    private fun openCaptures(context: Context): PendingIntent? {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(CheckReminder.EXTRA_OPEN_CAPTURES, true)
        }
        return runCatching {
            PendingIntent.getActivity(
                context,
                NOTIFY_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()
    }
}
