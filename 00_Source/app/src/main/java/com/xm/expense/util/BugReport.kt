package com.xm.expense.util

import android.content.Context
import android.os.Build
import com.xm.expense.data.Prefs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 故障报告：一段可以直接发给开发者的纯文本。
 *
 * 内容边界（重要）：
 *  - ✅ 崩溃堆栈、设备型号、系统版本、数据库结构健康度
 *  - ❌ 账本金额、账单明细、分类、备注 —— 一律不含
 *
 * 用户愿意导出报告是为了修 bug，不是为了把账本交出去。
 * 报告里只给「结构信息」：有几个账期、几个账单、有没有坏数据。
 */
object BugReport {

    private const val MAX_LOGS = 5
    private const val MAX_LOG_CHARS = 4000

    fun build(
        context: Context,
        prefs: Prefs,
        stats: Map<String, String>
    ): String = buildString {
        appendLine("=== XM记账 故障报告 ===")
        appendLine("生成时间：${now()}")
        appendLine()

        appendLine("【应用】")
        appendLine("  版本：${versionOf(context)}")
        appendLine("  包名：${context.packageName}")
        appendLine()

        appendLine("【设备】")
        appendLine("  型号：${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("  系统：Android ${Build.VERSION.RELEASE}（SDK ${Build.VERSION.SDK_INT}）")
        appendLine("  ABI：${Build.SUPPORTED_ABIS.joinToString(", ")}")
        appendLine()

        appendLine("【数据健康度】")
        if (stats.isEmpty()) appendLine("  （无）")
        stats.forEach { (k, v) -> appendLine("  $k：$v") }
        appendLine()

        appendLine("【设置】")
        appendLine("  通知捕获：${if (prefs.captureEnabled) "开" else "关"}")
        appendLine("  通知使用权：${if (NotificationAccess.isGranted(context)) "已授予" else "未授予"}")
        appendLine("  自动检查更新：${if (prefs.autoCheckUpdate) "开" else "关"}")
        appendLine("  下载源：${prefs.updateSource}")
        appendLine()

        val logs = CrashLogger.logs(context)
        appendLine("【崩溃记录】共 ${logs.size} 条")
        if (logs.isEmpty()) {
            appendLine("  没有崩溃记录。如果 App 打不开但这里为空，")
            appendLine("  说明崩溃发生在 Application 初始化之前。")
        } else {
            logs.take(MAX_LOGS).forEachIndexed { i, f ->
                appendLine()
                appendLine("--- 记录 ${i + 1}：${f.name} ---")
                appendLine(readTrimmed(f))
            }
        }
    }

    private fun readTrimmed(f: File): String = runCatching {
        val s = f.readText()
        if (s.length > MAX_LOG_CHARS) s.take(MAX_LOG_CHARS) + "\n…（已截断）" else s
    }.getOrDefault("（读取失败）")

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())

    private fun versionOf(context: Context): String = runCatching {
        val p = context.packageManager.getPackageInfo(context.packageName, 0)
        "${p.versionName} (code ${p.longVersionCode})"
    }.getOrDefault("未知")
}
