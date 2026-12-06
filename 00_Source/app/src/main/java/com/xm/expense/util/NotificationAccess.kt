package com.xm.expense.util

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * 通知使用权（NotificationListenerService）的状态与入口。
 *
 * 为什么是它而不是无障碍：
 *  - 无障碍能读屏幕内容、能模拟点击，权限面远大于「读支付通知」这件事；
 *  - 通知使用权只给通知本身，正好够用，是系统为这个场景准备的能力。
 * 所以本应用不申请无障碍权限。
 */
object NotificationAccess {

    /** 监听服务组件名，Shizuku / adb 授权命令要用。 */
    const val SERVICE_COMPONENT = "com.xm.expense/com.xm.expense.service.PaymentNotificationListener"

    fun isGranted(context: Context): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
    }.getOrDefault(false)

    /** 跳系统「通知使用权」列表页，由用户自己勾选——这类权限系统不允许应用代授。 */
    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 免手动勾选的授权命令（需 Shizuku 或 adb）。 */
    fun grantCommand(): String = "cmd notification allow_listener $SERVICE_COMPONENT"
}
