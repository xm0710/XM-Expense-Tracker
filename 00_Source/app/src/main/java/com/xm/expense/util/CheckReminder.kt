package com.xm.expense.util

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.xm.expense.R
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.ReminderPlan
import com.xm.expense.service.ReminderReceiver
import com.xm.expense.ui.MainActivity
import com.xm.expense.util.island.PromotedIsland

/**
 * 每日「核对捕获记录」提醒——三类通知卡片的第三类。
 *
 * 开关不在这里：总闸是 [Prefs.notifyEnabled]，本类还有自己的 [Prefs.notifyCheck]（v0.16）。
 * 任一道关掉都连闹钟一起取消，所以不存在「开关关了但每天晚上还在排」的情况。
 *
 * 为什么用 AlarmManager 而不是 WorkManager：本项目一个依赖都不想多背，
 * 而且需求就是「每天固定时刻响一次」，闹钟本身就能做到。代价是要自己处理重启，
 * 所以有 [com.xm.expense.service.BootReceiver] 兜底重排。
 *
 * 刻意**不用精确闹钟**：`SCHEDULE_EXACT_ALARM` 在 Android 12+ 要么得跳设置页授权、
 * 要么得在商店里解释用途，为了「晚上九点半提醒一下」付这个代价不值得。
 * `setAndAllowWhileIdle` 在打盹模式下也会投递，偏差通常只有几分钟，够用。
 *
 * 另一条设计：**没有待核对记录就一声不响**。每天固定弹「你该核对了」而其实没事可做，
 * 三天就会被关掉通知；只在真有东西要确认时才说话，提醒才有信息量。
 */
object CheckReminder {

    /** 提醒渠道。和更新下载的渠道分开，用户可以单独关掉提醒而不影响更新提示。 */
    const val CHANNEL = "xm_check_reminder"

    /** 通知 id：固定值，后一次覆盖前一次，不在通知栏堆一串。 */
    private const val NOTIFY_ID = 4202

    /** 闹钟的 requestCode：换时间时要能取消旧的，必须用同一个。 */
    private const val ALARM_REQUEST = 4201

    /** 点通知落到「待核对」页用的 extra。 */
    const val EXTRA_OPEN_CAPTURES = "openCaptures"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.remind_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.remind_channel_desc)
            }
        )
    }

    /** 是否真的能弹通知（Android 13+ 需要运行时权限）。 */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun alarmIntent(context: Context): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_REMIND
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 按当前偏好重排下一次闹钟。
     *
     * 每次都先取消再排：改时间后旧闹钟必须消失，否则会在旧时刻多响一次。
     * 总开关关着就直接取消，连渠道都不建——关了通知还建渠道，系统设置里会凭空多一条。
     */
    fun schedule(context: Context, prefs: Prefs) {
        val app = context.applicationContext
        if (!prefs.notifyEnabled) {
            cancel(app)
            return
        }
        ensureChannel(app)
        val am = alarmManager(app) ?: return
        val pi = alarmIntent(app)
        runCatching { am.cancel(pi) }
        val at = ReminderPlan.nextTriggerMillis(
            System.currentTimeMillis(),
            prefs.remindHour,
            prefs.remindMinute
        )
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure {
            // 少数 ROM 会限制后台闹钟；失败也不能崩，用户下次打开 App 会再排一次
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        alarmManager(app)?.let { am -> runCatching { am.cancel(alarmIntent(app)) } }
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.let { runCatching { it.cancel(NOTIFY_ID) } }
    }

    /** 开机 / 更新后按偏好重排；App 冷启动也会调一次，兜住被系统清掉的闹钟。 */
    fun rescheduleFromPrefs(context: Context, prefs: Prefs) {
        // v0.16：每日核对有自己的开关，总闸关掉或本类关掉都不排闹钟（不然到点还得靠 onAlarm 二次拦截）
        if (prefs.notifyEnabled && prefs.notifyCheck) schedule(context, prefs) else cancel(context)
    }

    /**
     * 闹钟到点：数一下待核对记录，有才提醒，然后排明天的。
     *
     * @return 弹出的待核对笔数（0 = 没打扰用户）
     */
    fun onAlarm(context: Context): Int {
        val app = context.applicationContext
        val prefs = Prefs(app)
        // 总开关被关掉之后，残留的闹钟不能再响：一声不响地收摊，并把下一次也取消。
        // v0.16 再加一道本类开关：每日核对单独关掉时同样不响、也不再续排。
        if (!prefs.notifyEnabled || !prefs.notifyCheck) {
            cancel(app)
            return 0
        }
        val pending = runCatching {
            Repo.get(app).captures(CaptureStatus.PENDING)
        }.getOrDefault(emptyList())

        if (pending.isNotEmpty() && canPost(app)) {
            ensureChannel(app)
            notifyPending(app, pending.size, pending.firstOrNull()?.let {
                listOf(it.source, it.merchant.ifBlank { "未识别商户" })
                    .filter { s -> s.isNotBlank() }
                    .joinToString(" · ")
            }.orEmpty())
            prefs.remindLastAt = System.currentTimeMillis()
        }

        // 不管今天提没提醒，都要把明天的排上；否则响过一次就永久沉默
        schedule(app, prefs)
        return pending.size
    }

    /** 设置页「现在提醒一次」：用来确认通知权限和渠道都是通的。 */
    fun notifyNow(context: Context, pendingCount: Int): Boolean {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (!prefs.notifyEnabled || !prefs.notifyCheck) return false
        if (!canPost(app)) return false
        ensureChannel(app)
        notifyPending(app, pendingCount, "")
        return true
    }

    private fun notifyPending(context: Context, count: Int, preview: String) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_CAPTURES, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFY_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (preview.isBlank()) {
            context.getString(R.string.remind_text_plain, count)
        } else {
            context.getString(R.string.remind_text_detail, preview, count)
        }
        val title = context.getString(R.string.remind_title, count)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(PromotedIsland.iconChipColor(context))
            .setLargeIcon(PromotedIsland.largeIcon(context))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .build()
        // v0.15.1：三类通知统一经 PromotedIsland 投递（岛参数 + 20 秒收回）。
        // 岛参数只是「装饰层」：系统认就上岛，不认仍是一条普通提醒，不会像 v0.12 那样被吞掉。
        PromotedIsland.post(context, NOTIFY_ID, notification, title, text, "待核对 $count 笔")
    }
}
