package com.xm.expense.util.island

import java.util.concurrent.TimeUnit

/**
 * 以 root 执行一条命令（KernelSU / Magisk 的 su）。
 *
 * 为什么需要这条兜底：Shizuku 只能拿到 **shell（uid 2000）** 身份，而
 * `setUidFirewallRule` 这类接口在部分 HyperOS 版本上要 `NETWORK_SETTINGS`（系统级），
 * shell 调不动就只会抛 SecurityException。用户的机器是 KernelSU root，
 * 直接用 iptables 按 uid 掐网更硬、更容易验证。
 *
 * 所有调用都可能弹一次 su 授权（KernelSU 里选「永久允许」后不会再弹）。
 * 失败一律返回 null 并把原因写进 [lastError]，绝不抛异常。
 */
internal object RootShell {

    @Volatile
    var lastError: String = ""
        private set

    private val candidates = arrayOf("su", "/system/bin/su", "/system/xbin/su", "/sbin/su")

    /** root 是否可用（会触发一次 su 授权）。 */
    fun available(): Boolean = run("id -u")?.trim() == "0"

    /**
     * 执行命令，返回 stdout；失败返回 null。
     *
     * [allowNonZero]：非零退出码也算“执行成功”，照样把 stdout 交给调用方。
     * 这一条是给 `grep` 专用的：`grep -c` 数到 0 条时退出码就是 1，但输出 `0` 恰恰是我们
     * 最想知道的情报。v0.13.5 因为把这种情况当失败，整段取证直接中断，白丢了两轮数据。
     */
    fun run(command: String, timeoutSec: Long = 8, allowNonZero: Boolean = false): String? {
        lastError = ""
        var lastThrow = ""
        for (bin in candidates) {
            try {
                val process = ProcessBuilder(bin, "-c", command)
                    .redirectErrorStream(true)
                    .start()
                val out = process.inputStream.bufferedReader().use { it.readText() }
                if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                    runCatching { process.destroyForcibly() }
                    lastError = "执行超时（su 授权弹窗没点？）"
                    return null
                }
                if (process.exitValue() != 0 && !allowNonZero) {
                    lastError = "exit=${process.exitValue()} ${out.trim().take(160)}"
                    return null
                }
                if (process.exitValue() != 0) {
                    lastError = "exit=${process.exitValue()}（已被 allowNonZero 容忍）"
                }
                return out
            } catch (t: Throwable) {
                // 这个路径没有 su，换下一个
                lastThrow = t.message ?: t.javaClass.simpleName
            }
        }
        lastError = "找不到可用的 su：$lastThrow"
        return null
    }
}
