package com.xm.expense.util

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.xm.expense.data.Prefs
import com.xm.expense.data.Repo
import com.xm.expense.domain.CaptureStatus
import com.xm.expense.domain.ReminderPlan
import com.xm.expense.service.ReminderReceiver

/**
 * 每日「核对捕获记录」提醒。
 *
 * 开关、闹钟和“没有待核对就不响”的规则仍在这里；通知展示统一交给
 * [PendingCaptureNotifier]，与即时捕获共用同一条待办状态。
 */
object CheckReminder {

    const val CHANNEL = PendingCaptureNotifier.CHANNEL

    /** 旧版每日提醒通知 id；新通知统一使用 [PendingCaptureNotifier.NOTIFY_ID]。 */
    private const val LEGACY_NOTIFY_ID = 4202

    private const val ALARM_REQUEST = 4201

    const val EXTRA_OPEN_CAPTURES = "openCaptures"

    fun ensureChannel(context: Context) = PendingCaptureNotifier.ensureChannel(context)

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

    fun schedule(context: Context, prefs: Prefs) {
        val app = context.applicationContext
        if (!prefs.notifyEnabled) {
            cancelAlarm(app)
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
        }
    }

    /** 取消闹钟和当前待核对通知。总通知开关关闭时使用。 */
    fun cancel(context: Context) {
        cancelAlarm(context)
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(LEGACY_NOTIFY_ID)
        PendingCaptureNotifier.cancel(app)
    }

    /** 只取消每日闹钟；关闭“每日核对”分开关时不应顺手撤掉即时捕获通知。 */
    fun cancelAlarm(context: Context) {
        val app = context.applicationContext
        alarmManager(app)?.let { am -> runCatching { am.cancel(alarmIntent(app)) } }
    }

    fun rescheduleFromPrefs(context: Context, prefs: Prefs) {
        if (prefs.notifyEnabled && prefs.notifyCheck) schedule(context, prefs) else cancelAlarm(context)
    }

    fun onAlarm(context: Context): Int {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (!prefs.notifyEnabled || !prefs.notifyCheck) {
            cancelAlarm(app)
            return 0
        }

        val pending = runCatching {
            Repo.get(app).captures(CaptureStatus.PENDING)
        }.getOrDefault(emptyList())

        if (pending.isNotEmpty() && canPost(app)) {
            ensureChannel(app)
            PendingCaptureNotifier.notifyDaily(app, pending)
            prefs.remindLastAt = System.currentTimeMillis()
        }

        schedule(app, prefs)
        return pending.size
    }

    /** 设置页「现在提醒一次」：没有待办时也发样本，用来验证通知权限和渠道。 */
    fun notifyNow(context: Context, pendingCount: Int): Boolean {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (!prefs.notifyEnabled || !prefs.notifyCheck) return false
        if (!canPost(app)) return false
        ensureChannel(app)
        val count = if (pendingCount > 0) pendingCount else 1
        return PendingCaptureNotifier.notifySample(app, count)
    }
}
