package com.xm.expense.util.island

import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import com.xm.expense.data.Prefs
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * XMSF 掐网闸门：让没有 APP_ID 的个人包也能被 SystemUI 当焦点通知渲染。
 *
 * ## 机制
 *
 * v0.12 的教训：给通知塞 `miui.focus.param`，系统**先鉴权、后渲染**。个人包没有
 * 开放平台的 APP_ID，鉴权失败后通知不会退回普通通知，而是整条被吞成轻提示。
 * HyperBridge（Apache-2.0）的做法是在 notify **之前**把小米服务框架
 * `com.xiaomi.xmsf` 的网络掐断，notify 完再恢复——鉴权请求出不去，
 * SystemUI 退回信任本地参数。它的源码与 `hyperisland_kit` 的 class 里都搜不到 APP_ID。
 *
 * ## 两条后端（v0.13.3 起）
 *
 * 1. **Shizuku（uid 2000）**：反射 `IConnectivityManager` / `INetworkManagementService`
 *    调 `setUidFirewallRule`。很多 HyperOS 版本要求 `NETWORK_SETTINGS`（系统级），
 *    shell 调不动就直接 SecurityException——这就是 v0.13.2 真机上「掐网失败」的原因。
 * 2. **root（KernelSU / Magisk）**：`iptables -I OUTPUT -m owner --uid-owner <xmsf>` 直接按
 *    uid 丢包，再 `iptables -C` 反查确认规则真的进去了。这条更硬，且能用 `-C` 自证。
 *
 * 任何一步失败都只返回 false，绝不抛异常；失败原因写进 [lastError]，自检里摊开给人看。
 *
 * 版权：Shizuku 掐网思路移植自 D4vidDf/HyperBridge 的 `ShizukuHook.kt`（Apache-2.0）。
 */
object XmsfGate {

    private const val XMSF_PACKAGE = "com.xiaomi.xmsf"

    /** OEM 专用 firewall chain，小米上用来做应用级断网。 */
    private const val FIREWALL_CHAIN = 9
    private const val RULE_ALLOW = 0
    private const val RULE_DENY = 2

    private val backends = listOf(
        "connectivity" to "android.net.IConnectivityManager\$Stub",
        "network_management" to "android.os.INetworkManagementService\$Stub"
    )

    private val serviceCache = HashMap<String, Any>()

    /** 最近一次写规则走通的后端名，给自检用（null = 从未成功）。 */
    @Volatile
    var lastBackend: String? = null
        private set

    /** 最近一次失败的原因（分后端拼接），给自检用。 */
    @Volatile
    var lastError: String = ""
        private set

    fun isShizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** xmsf 的 uid；非小米系统返回 null。 */
    fun xmsfUid(context: Context): Int? = runCatching {
        context.applicationContext.packageManager.getPackageUid(XMSF_PACKAGE, 0)
    }.getOrNull()

    /**
     * 是否值得尝试上岛：只要求这台机器有 `com.xiaomi.xmsf`。
     *
     * 为什么不再要求「Shizuku 已授权」：root 兜底要弹 su 授权，没法在每次投递前探测，
     * 若gate 卡在这里，首次真机投递永远走不到 root。交给 [block] 去试即可——
     * 掐网失败也只会退回干净通知，不会丢通知。
     */
    fun canAttempt(context: Context): Boolean = xmsfUid(context) != null

    /** 掐断 xmsf 网络。true = 已成功（此时才允许给通知挂岛参数）。 */
    fun block(context: Context): Boolean = write(context, deny = true)

    /** 恢复 xmsf 网络。无论 block 是否成功都可以安全调用。 */
    fun restore(context: Context): Boolean = write(context, deny = false)

    /** 设置页文案，只读，不产生副作用。 */
    fun describe(context: Context): String {
        val app = context.applicationContext
        return when {
            xmsfUid(app) == null -> "非小米系统：拿不到小米服务框架，用不了这条路"
            isShizukuReady() -> "已就绪（Shizuku 已授权）：记账时会先掐网、挂参数、再恢复"
            runCatching { Prefs(app).islandRootGate }.getOrDefault(false) ->
                "已就绪（走 root 掐网）：记账时会先 iptables 掐网、挂参数、再恢复"
            else -> "还没授权：点上面的按钮给 Shizuku 授权；没有 Shizuku 就走 root（自检会要 su）"
        }
    }

    private fun write(context: Context, deny: Boolean): Boolean {
        lastError = ""
        val app = context.applicationContext
        val uid = xmsfUid(app)
        if (uid == null) {
            lastError = "找不到 $XMSF_PACKAGE"
            return false
        }
        val errors = mutableListOf<String>()

        // 1) 先走 Shizuku：不弹任何系统授权，代价最低
        if (isShizukuReady()) {
            val rule = if (deny) RULE_DENY else RULE_ALLOW
            for ((serviceName, stubClass) in backends) {
                val err = tryShizuku(serviceName, stubClass, uid, rule, deny)
                if (err == null) {
                    lastBackend = serviceName
                    return true
                }
                errors += "$serviceName → $err"
            }
        } else {
            errors += "Shizuku 未授权"
        }

        // 2) 再走 root：KernelSU / Magisk 的 su + iptables
        val rootErr = tryRoot(uid, deny)
        if (rootErr == null) {
            lastBackend = "root/iptables"
            if (deny) runCatching { Prefs(app).islandRootGate = true }
            return true
        }
        errors += "root → $rootErr"

        lastError = errors.joinToString("；")
        return false
    }

    /** @return null = 成功；非 null = 失败原因 */
    private fun tryShizuku(
        serviceName: String,
        stubClass: String,
        uid: Int,
        rule: Int,
        deny: Boolean
    ): String? = runCatching {
        val service = hookedService(serviceName, stubClass)
            ?: return "拿不到 $serviceName 服务"
        // chain 必须先被显式启用，否则 setUidFirewallRule 会被静默忽略
        if (deny) call(service, "setFirewallChainEnabled", FIREWALL_CHAIN, true)
        // 两个后端的方法名不一样：IConnectivityManager 是 setUidFirewallRule，
        // INetworkManagementService 上叫 setFirewallUidRule。只认一个名字会漏掉整条后端。
        callAny(service, listOf("setUidFirewallRule", "setFirewallUidRule"), FIREWALL_CHAIN, uid, rule)
        null
    }.getOrElse { t ->
        val raw = (t.message ?: t.javaClass.simpleName).replace("\n", " ").take(90)
        // 把最容易误判的两种情况翻成人话
        when {
            raw.contains("hidden", true) || raw.contains("blocked", true) -> "灰名单 API 被系统拦（$raw）"
            raw.contains("permission", true) || raw.contains("Security", true) -> "shell 权限不足（$raw）"
            else -> raw
        }
    }

    /**
     * root 兜底：按 uid 在 OUTPUT 链丢包，再用 `-C` 反查确认规则真的落地。
     *
     * 用 REJECT 而不是 DROP：DROP 会让鉴权请求一直挂着，SystemUI 迟迟等不到结果；
     * REJECT 立即失败，系统马上退回信任本地参数。
     *
     * @return null = 成功；非 null = 失败原因
     */
    private fun tryRoot(uid: Int, deny: Boolean): String? {
        val cmd = if (deny) {
            "iptables -w -I OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1; " +
                "ip6tables -w -I OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1; " +
                "iptables -w -C OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1 && echo BLOCKED"
        } else {
            "iptables -w -D OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1; " +
                "ip6tables -w -D OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1; " +
                "iptables -w -C OUTPUT -m owner --uid-owner $uid -j REJECT >/dev/null 2>&1 || echo CLEANED"
        }
        val out = RootShell.run(cmd) ?: return "su 执行失败：${RootShell.lastError}"
        val hit = out.contains(if (deny) "BLOCKED" else "CLEANED")
        return if (hit) null else "规则没落进内核（输出：${out.trim().take(80)}）"
    }

    /** 按候选方法名依次尝试，全失败则抛出最后一个异常。 */
    private fun callAny(target: Any, names: List<String>, vararg args: Any): String {
        var lastError: Throwable? = null
        for (name in names) {
            try {
                call(target, name, *args)
                return name
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: NoSuchMethodException("${names.joinToString("/")} 都不可用")
    }

    /** 拿到以 shell 身份包了一层的系统服务（ShizukuBinderWrapper 负责身份切换）。 */
    private fun hookedService(serviceName: String, stubClass: String): Any? {
        serviceCache[stubClass]?.let { return it }
        return runCatching {
            val binder: IBinder = SystemServiceHelper.getSystemService(serviceName)
                ?: return@runCatching null
            val wrapped: IBinder = ShizukuBinderWrapper(binder)
            val stub = Class.forName(stubClass)
            val service = stub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, wrapped) ?: return@runCatching null
            serviceCache[stubClass] = service
            service
        }.getOrNull()
    }

    private fun call(target: Any, name: String, vararg args: Any) {
        val method = target.javaClass.methods
            .firstOrNull { it.name == name && it.parameterCount == args.size }
            ?: throw NoSuchMethodException("$name/${args.size} 不在 ${target.javaClass.name} 上")
        method.isAccessible = true
        val adapted = Array(args.size) { index ->
            val type = method.parameterTypes[index]
            val arg = args[index]
            when {
                type == Int::class.javaPrimitiveType && arg is Int -> arg
                type == Boolean::class.javaPrimitiveType && arg is Boolean -> arg
                type == Boolean::class.javaPrimitiveType && arg is Number -> arg.toInt() != 0
                type == Int::class.javaPrimitiveType && arg is Boolean -> if (arg) 1 else 0
                else -> arg
            }
        }
        try {
            method.invoke(target, *adapted)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }
}
