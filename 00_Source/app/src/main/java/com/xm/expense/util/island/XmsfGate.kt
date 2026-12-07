package com.xm.expense.util.island

import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * XMSF 掐网闸门：让没有 APP_ID 的个人包也能被 SystemUI 当焦点通知渲染。
 *
 * ## 为什么需要这一步
 *
 * v0.12 的教训写在 `util/FocusNotification.kt` 里：给通知塞 `miui.focus.param` 后，
 * 系统会**先鉴权、后渲染**。个人包没有小米开放平台的 APP_ID，鉴权失败的结果不是
 * 「退回普通通知」，而是整条通知被吞成一条「轻提示」——用户连提醒都收不到。
 *
 * HyperBridge（Apache-2.0）的做法不是伪造 APP_ID，而是在 notify **之前**用 shell 身份
 * 把 `com.xiaomi.xmsf`（小米服务框架）的网络掐断，notify 完 1 秒再恢复：鉴权请求出不去，
 * SystemUI 退回信任本地参数。我核对过它的源码与 `hyperisland_kit` 的 class，
 * **两边都搜不到 APP_ID 字样**，说明这条路确实不依赖平台审核与签名校验。
 *
 * ## 边界与保底
 *
 * - 只在 HyperOS 真机上可能生效；非小米系统拿不到 xmsf 包，[xmsfUid] 直接 null。
 * - 需要 Shizuku（免 root）授权；没授权一律返回 false，调用方必须退回干净通知。
 * - 掐网窗口 1 秒左右，期间小米推送会短暂延迟，对记账场景无影响。
 * - 用的是灰名单 API（@hide 的 `IConnectivityManager.setUidFirewallRule`），
 *   HyperOS 大版本升级后可能失效——所以**任何一步失败都只返回 false，绝不抛异常**，
 *   由 [IslandPoster] 负责在失败时降级成干净通知。
 *
 * 版权：掐网实现移植自 D4vidDf/HyperBridge 的 `ShizukuHook.kt`（Apache-2.0），
 * 按 Apache-2.0 第 4 条保留来源说明。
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

    fun isShizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** xmsf 的 uid；非小米系统返回 null。 */
    fun xmsfUid(context: Context): Int? = runCatching {
        context.applicationContext.packageManager.getPackageUid(XMSF_PACKAGE, 0)
    }.getOrNull()

    /** 只判断「有没有可能成功」，不产生副作用，可以给设置页用。 */
    fun canAttempt(context: Context): Boolean = isShizukuReady() && xmsfUid(context) != null

    /** 掐断 xmsf 网络。true = 已成功（此时才允许给通知挂岛参数）。 */
    fun block(context: Context): Boolean = write(context, deny = true)

    /** 恢复 xmsf 网络。无论 block 是否成功都可以安全调用。 */
    fun restore(context: Context): Boolean = write(context, deny = false)

    /** 设置页文案，只读，不产生副作用。 */
    fun describe(context: Context): String = when {
        xmsfUid(context) == null -> "非小米系统：拿不到小米服务框架，用不了这条路"
        !isShizukuReady() -> "已在小米系统上：还需要在 Shizuku 里给本应用授权"
        else -> "已就绪：可以尝试真上岛"
    }

    private fun write(context: Context, deny: Boolean): Boolean {
        if (!isShizukuReady()) return false
        val uid = xmsfUid(context) ?: return false
        val rule = if (deny) RULE_DENY else RULE_ALLOW
        for ((serviceName, stubClass) in backends) {
            if (writeRule(serviceName, stubClass, uid, rule, deny)) return true
        }
        return false
    }

    /** 最近一次写规则走通的后端名，给自检用（null = 从未成功）。 */
    @Volatile
    var lastBackend: String? = null
        private set

    private fun writeRule(
        serviceName: String,
        stubClass: String,
        uid: Int,
        rule: Int,
        deny: Boolean
    ): Boolean = runCatching {
        val service = hookedService(serviceName, stubClass) ?: return@runCatching false
        // chain 必须先被显式启用，否则 setUidFirewallRule 会被静默忽略
        if (deny) call(service, "setFirewallChainEnabled", FIREWALL_CHAIN, true)
        // 两个后端的方法名不一样：IConnectivityManager 是 setUidFirewallRule，
        // INetworkManagementService 上叫 setFirewallUidRule。只认一个名字会漏掉整条后端。
        callAny(service, listOf("setUidFirewallRule", "setFirewallUidRule"), FIREWALL_CHAIN, uid, rule)
        lastBackend = serviceName
        true
    }.getOrDefault(false)

    /** 按候选方法名依次尝试，返回实际调通的那个名字。 */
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
