package com.xm.expense.util

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Shizuku 辅助授权（可选）。
 *
 * Shizuku 本身不提供「读通知」的能力——读通知仍然靠通知使用权。
 * 它唯一的作用是免去用户手动去系统设置里勾选：
 * 用 Shizuku 的 shell 权限执行 `cmd notification allow_listener`。
 *
 * 所有调用都包在 runCatching 里：没装 Shizuku、没授权、服务没起来，
 * 都只是「这条路走不通」，不能让应用崩。
 */
object ShizukuGrant {

    const val REQUEST_CODE = 4107

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** Shizuku 服务是否在运行（binder 可达）。 */
    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isInstalled(context: android.content.Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun hasPermission(): Boolean = runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    fun addPermissionListener(listener: Shizuku.OnRequestPermissionResultListener) {
        runCatching { Shizuku.addRequestPermissionResultListener(listener) }
    }

    fun removePermissionListener(listener: Shizuku.OnRequestPermissionResultListener) {
        runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    /**
     * 用 Shizuku 的 shell 授予通知使用权。
     *
     * `Shizuku.newProcess` 在 13.x 里是 private（官方引导用 UserService），
     * 但它返回的 `ShizukuRemoteProcess` 就是标准 `Process`，
     * 反射调用一次是这里最省事的做法；失败就退回「手动去系统设置勾选」。
     */
    fun grantNotificationAccess(): Boolean = runCatching {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        val process = method.invoke(
            null,
            arrayOf("sh", "-c", NotificationAccess.grantCommand()),
            null,
            null
        ) as Process
        val code = process.waitFor()
        process.destroy()
        code == 0
    }.getOrDefault(false)
}
