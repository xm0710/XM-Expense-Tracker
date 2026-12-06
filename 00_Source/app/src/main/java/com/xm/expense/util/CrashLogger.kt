package com.xm.expense.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志：把「App 崩了」变成一份可以导出的文本。
 *
 * 为什么必须做：这是一个纯离线应用，没有服务端、没有埋点。
 * 用户手机上一崩，我这边什么线索都拿不到，只能靠猜——
 * v0.3 的闪退就是这么拖出来的（实际是坏日期导致启动即崩，猜了很久）。
 * 有了这份日志，用户点一下「导出故障报告」发过来，就能直接定位。
 *
 * 隐私：只记录崩溃堆栈与设备信息，**不含任何账本金额与账单内容**。
 */
object CrashLogger {

    private const val DIR = "crash"
    private const val KEEP = 20

    private val STAMP = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA)

    @Volatile
    private var installed = false

    /** 在 Application.onCreate 里调用一次。 */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // 写日志本身绝不能再抛：否则原本的崩溃会被日志异常顶掉，更难查
            runCatching { write(app, thread, throwable) }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** 主动记一条「被我拦下来的异常」：不崩，但值得留档。 */
    fun note(context: Context, where: String, t: Throwable) {
        runCatching { write(context.applicationContext, Thread.currentThread(), t, where) }
    }

    private fun write(context: Context, thread: Thread, t: Throwable, where: String = "未捕获异常") {
        val dir = dir(context)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "crash-${STAMP.format(Date())}.txt")
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        file.writeText(
            buildString {
                appendLine("=== XM记账 崩溃记录 ===")
                appendLine("时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())}")
                appendLine("位置：$where")
                appendLine("线程：${thread.name}")
                appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("系统：Android ${Build.VERSION.RELEASE}（SDK ${Build.VERSION.SDK_INT}）")
                appendLine("版本：${versionOf(context)}")
                appendLine("--- 堆栈 ---")
                appendLine(sw.toString())
            }
        )
        trim(dir)
    }

    private fun trim(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?: return
        files.drop(KEEP).forEach { runCatching { it.delete() } }
    }

    fun dir(context: Context): File = File(context.applicationContext.filesDir, DIR)

    /** 最近的崩溃日志，新的在前。 */
    fun logs(context: Context): List<File> =
        dir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun versionOf(context: Context): String = runCatching {
        val p = context.packageManager.getPackageInfo(context.packageName, 0)
        "${p.versionName} (code ${p.longVersionCode})"
    }.getOrDefault("未知")
}
