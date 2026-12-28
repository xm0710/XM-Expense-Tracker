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
import com.xm.expense.data.Repo
import com.xm.expense.domain.Capture
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.Money
import com.xm.expense.service.CaptureActionReceiver
import com.xm.expense.ui.MainActivity

/**
 * 待核对账单的唯一通知状态。
 *
 * 即时捕获和每日提醒都更新同一条通知：用户处理完最新一笔后，通知要么刷新成剩余数量，
 * 要么直接消失，避免两个入口各发一条、处理完还留在通知栏。
 */
object PendingCaptureNotifier {

    const val CHANNEL = "xm_capture"
    const val NOTIFY_ID = 4302

    /** 设置页手动测试通知使用独立 id，避免覆盖真实待核对卡片。 */
    private const val TEST_NOTIFY_ID = 4398

    /** 旧版每日提醒使用过的 id，升级后顺手撤掉残留通知。 */
    private const val LEGACY_REMINDER_ID = 4202

    internal const val ACTION_IGNORE = "com.xm.expense.action.IGNORE_CAPTURE"
    internal const val EXTRA_CAPTURE_ID = "capture_id"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.capture_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.capture_channel_desc)
            }
        )
    }

    fun canPost(context: Context): Boolean = TransactionNotify.canPost(context)

    /** 通知监听 / 无障碍服务落库一笔后调用。 */
    fun notifyCaptured(context: Context, capture: Capture, pendingCount: Int): Boolean {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (!prefs.notifyEnabled || !prefs.notifyCapture) return false
        if (!canPost(app)) return false

        val pending = runCatching {
            Repo.get(app).captures(CaptureStatus.PENDING)
        }.getOrDefault(listOf(capture))
        val effective = if (pending.isNotEmpty()) pending else listOf(capture)
        val count = maxOf(pendingCount, effective.size)
        val latest = effective.firstOrNull { it.id == capture.id } ?: effective.first()

        val amount = Money.formatYuan(latest.amountCents)
        val title = if (count > 1) {
            app.getString(R.string.capture_notify_many_title, count)
        } else {
            app.getString(R.string.capture_notify_title, latest.source, amount)
        }
        val detail = if (latest.merchant.isBlank()) {
            app.getString(R.string.capture_notify_text_plain)
        } else {
            app.getString(R.string.capture_notify_text, latest.merchant)
        }
        val more = if (count > 1) app.getString(R.string.capture_notify_more, count - 1) else ""
        val body = listOf(detail, more).filter { it.isNotBlank() }.joinToString(" · ")

        return post(app, title, body, latest.id)
    }

    /** 每日闹钟调用；[pending] 由闹钟线程查好后传入。 */
    fun notifyDaily(context: Context, pending: List<Capture>): Boolean {
        val app = context.applicationContext
        if (pending.isEmpty() || !canPost(app)) return false

        val latest = pending.first()
        val preview = listOf(latest.source, latest.merchant.ifBlank { "未识别商户" })
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val body = if (preview.isBlank()) {
            app.getString(R.string.remind_text_plain, pending.size)
        } else {
            app.getString(R.string.remind_text_detail, preview, pending.size)
        }
        val title = app.getString(R.string.remind_title, pending.size)
        return post(app, title, body, latest.id)
    }

    /** 设置页手动测试：没有具体账单时不提供“忽略本笔”。 */
    fun notifySample(context: Context, count: Int): Boolean {
        val app = context.applicationContext
        val title = app.getString(R.string.remind_title, count)
        val body = app.getString(R.string.remind_text_plain, count)
        return post(app, title, body, null)
    }

    /**
     * 设置页“发测试通知”。
     *
     * 这是用户主动点击的诊断动作，因此不检查待核对/每日提醒分开关；
     * 但仍检查系统通知权限，并使用与正式待核对通知相同的高优先级渠道。
     * 它不代表小米已经授予焦点通知/超级岛权益。
     */
    fun notifyTest(context: Context): Boolean {
        val app = context.applicationContext
        if (!canPost(app)) return false
        return post(
            context = app,
            title = "XM记账通知测试",
            text = "能看到这条，说明待核对通知渠道、通知权限和点击跳转正常。",
            captureId = null,
            notifyId = TEST_NOTIFY_ID,
            cancelLegacy = false
        )
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFY_ID)
        nm?.cancel(LEGACY_REMINDER_ID)
    }

    /**
     * App 内处理 / 忽略 / 删除后同步通知。
     *
     * 只更新当前仍在通知栏里的卡片；用户没收到通知或已经划掉时，不主动重新弹一条。
     */
    fun syncAfterDataChange(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val isActive = runCatching {
            nm.activeNotifications.any { it.id == NOTIFY_ID || it.id == LEGACY_REMINDER_ID }
        }.getOrDefault(false)
        if (!isActive) return

        val pending = runCatching {
            Repo.get(app).captures(CaptureStatus.PENDING)
        }.getOrDefault(emptyList())

        if (pending.isEmpty()) {
            cancel(app)
        } else {
            val prefs = Prefs(app)
            if (prefs.notifyEnabled && (prefs.notifyCapture || prefs.notifyCheck)) {
                notifyDaily(app, pending)
            } else {
                cancel(app)
            }
        }
    }

    private fun post(
        context: Context,
        title: String,
        text: String,
        captureId: String?,
        notifyId: Int = NOTIFY_ID,
        cancelLegacy: Boolean = true
    ): Boolean {
        return runCatching {
            ensureChannel(context)
            val builder = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openCaptures(context, notifyId))

            if (!captureId.isNullOrBlank()) {
                builder.addAction(
                    NotificationCompat.Action.Builder(
                        0,
                        context.getString(R.string.capture_action_ignore),
                        ignoreIntent(context, captureId)
                    ).build()
                )
            }

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (cancelLegacy) nm.cancel(LEGACY_REMINDER_ID)
            nm.notify(notifyId, builder.build())
            true
        }.getOrDefault(false)
    }

    private fun openCaptures(context: Context, requestCode: Int = NOTIFY_ID): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(CheckReminder.EXTRA_OPEN_CAPTURES, true)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ignoreIntent(context: Context, captureId: String): PendingIntent {
        val intent = Intent(context, CaptureActionReceiver::class.java).apply {
            action = ACTION_IGNORE
            putExtra(EXTRA_CAPTURE_ID, captureId)
        }
        return PendingIntent.getBroadcast(
            context,
            captureId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
