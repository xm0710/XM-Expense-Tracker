package com.xm.expense.util.island

import com.xm.expense.util.ShizukuGrant
import rikka.shizuku.Shizuku

/**
 * 小米服务框架掐网闸门：让个人签名包也能被 SystemUI 当成岛渲染。
 *
 * ## 为什么必须有这一层
 *
 * `miui.focus.param` 是**先鉴权、后渲染**的：SystemUI 拿着通知里的参数去
 * 开放平台核 APP_ID，个人包没有 APP_ID，核不过就不按岛排版，退回焦点通知的
 * 兜底形态（左边一个遮罩圆 + 通知原文 + 右边大图）。
 *
 * ## 参考 App 怎么绕过去的（反汇编实证，不是猜）
 *
 * 灵动蓝盒 1.7.1（`com.lingdonglanhe.cjd`）的 `classes.dex` 里，
 * `LC2/h` 这个挂起方法按顺序跑两条 shell：
 *
 * ```
 * cmd connectivity set-chain3-enabled true
 * cmd connectivity set-package-networking-enabled false com.xiaomi.xmsf
 * ```
 *
 * 也就是：**notify 之前把 `com.xiaomi.xmsf` 的出网关掉**，鉴权请求发不出去，
 * SystemUI 只能退回信任本地参数；notify 完再 `... true` 打开。
 * 它自己也是个人包，走的是同一条路，用 Shizuku（`sh -c`）执行这些命令。
 *
 * ## 我们的做法
 *
 * 命令一字不改地照抄，只在投递窗口内断网：
 *
 * ```
 * block() → notify() → 700ms 后 restore()
 * ```
 *
 * 任何一步失败都只是「没上岛」，通知仍以普通形态发出，绝不影响记账提醒。
 */
object XmsfGate {

    /** 小米服务框架：鉴权请求由它发出。 */
    const val XMSF_PACKAGE = "com.xiaomi.xmsf"

    /** 断网后等这么久再 notify：给防火墙规则一点生效时间（参考 App 同量级）。 */
    const val SETTLE_MS = 40L

    /** notify 之后隔多久恢复：太短规则没覆盖到 notify，太长用户会发现网断。 */
    const val RESTORE_DELAY_MS = 700L

    /** 最近一次失败原因，给「岛自检」摊开用。 */
    @Volatile
    var lastError: String = ""
        private set

    /** 最近一次 block 是否真的成功（true = 这轮 notify 是在断网窗口里发的）。 */
    @Volatile
    var lastBlocked: Boolean = false
        private set

    /** chain3 只需开一次：它是小米的按包防火墙总闸。 */
    @Volatile
    private var chainReady = false

    fun isReady(): Boolean = runCatching {
        ShizukuGrant.isAvailable() && ShizukuGrant.hasPermission()
    }.getOrDefault(false)

    /** 掐断 xmsf 出网。true = 规则确认写进去了，这时才值得挂岛参数。 */
    fun block(): Boolean {
        if (!isReady()) {
            lastError = "Shizuku 未授权：授权后记账时会先断小米服务框架的网再发卡"
            lastBlocked = false
            return false
        }
        if (!chainReady) {
            if (!runShell("cmd connectivity set-chain3-enabled true")) {
                lastBlocked = false
                return false
            }
            chainReady = true
        }
        val ok = runShell("cmd connectivity set-package-networking-enabled false $XMSF_PACKAGE")
        lastBlocked = ok
        if (ok) lastError = ""
        return ok
    }

    /** 恢复 xmsf 出网。失败也无所谓，下一次 block 会重写规则。 */
    fun restore(): Boolean {
        val ok = runShell("cmd connectivity set-package-networking-enabled true $XMSF_PACKAGE")
        if (ok) lastBlocked = false
        return ok
    }

    /** 设置页/自检用的一句话状态。 */
    fun describe(): String = when {
        !isReady() -> "Shizuku 未授权：上岛前需要它来断小米服务框架的网"
        lastBlocked -> "已就绪（本轮已断网发卡）"
        else -> "已就绪（发卡前会断小米服务框架的网 0.7 秒）"
    }

    private fun runShell(command: String): Boolean = runCatching {
        // Shizuku 13.x 把 newProcess 设成了 private（参考 App 的日志里也写着
        // 「Failed to resolve Shizuku.newProcess method via reflection」），只能反射拿。
        val process = newProcessMethod().invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
            ?: return@runCatching false.also { lastError = "Shizuku 启动进程失败" }
        val code = process.waitFor()
        if (code != 0) lastError = "命令失败（exit $code）：$command"
        code == 0
    }.getOrElse { e ->
        lastError = e.message ?: "Shizuku 执行失败"
        false
    }

    private fun newProcessMethod(): java.lang.reflect.Method =
        Class.forName("rikka.shizuku.Shizuku")
            .getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            .apply { isAccessible = true }
}
