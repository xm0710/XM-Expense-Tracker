package com.xm.expense.util

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 无障碍服务状态与入口。
 *
 * 与 [NotificationAccess] 的区别要讲清楚，因为这两个权限经常被混为一谈：
 *  - **通知使用权**：只能读到通知本身，入口在系统「通知使用权」列表里；
 *  - **无障碍**：能读到当前窗口的文字，入口在系统「无障碍 → 已下载的服务」里。
 *
 * 本应用的无障碍是可选的、默认关闭的——它的能力更强，也就更需要用户自己决定。
 */
object A11yAccess {

    const val SERVICE_COMPONENT =
        "com.xm.expense/com.xm.expense.service.PaymentAccessibilityService"

    /**
     * 服务是否已被系统启用。
     *
     * 没有直接 API 可以查，只能读 `ENABLED_ACCESSIBILITY_SERVICES` 这条系统设置。
     * 它的格式是 `包名/类名:包名/类名:...`，注意某些 ROM 会写成
     * `包名/包名.类名` 的短形式，所以按后缀比对而不是整串相等。
     */
    fun isGranted(context: Context): Boolean = runCatching {
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        raw.split(':').any { entry ->
            val e = entry.trim()
            e.equals(SERVICE_COMPONENT, ignoreCase = true) || e.endsWith("/PaymentAccessibilityService")
        }
    }.getOrDefault(false)

    /** 跳系统无障碍设置页。系统不允许应用代授这个权限，只能用户自己勾。 */
    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
