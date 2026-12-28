package com.xm.expense.util

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * 通知使用权（NotificationListenerService）的状态与入口。
 *
 * 它在当前版本中是无障碍读屏主路径之外的占位补充：
 *  - 通知使用权只给通知本身，可先落占位记录；
 *  - 支付结果页信息更完整时，由无障碍服务就地补全。
 * 两类权限分别申请、分别开关。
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
