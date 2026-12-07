package com.xm.expense.util.island

import android.content.Context
import com.xm.expense.util.FocusNotification
import com.xm.expense.util.ShizukuGrant

/**
 * 上岛投递链路的「人话状态」。
 *
 * v0.13.1 的问题：`XmsfGate.canAttempt()` 只是**检查** Shizuku 有没有授权，
 * 从没主动去要过——用户把开关打开、以为开了就能上岛，实际一直卡在「未授权」上，
 * 界面也不吭声，看起来就是「岛怎么都没反应」。
 *
 * 这里把链路拆成用户能照做的四步：装 Shizuku → 启动服务 → 授权本应用 → 有岛形态。
 * 哪一步没到位就说哪一步，能一键解决的给按钮（授权），不能的给明确指引。
 */
object IslandStatus {

    enum class Level {
        /** 澎湃 OS 有岛形态，Shizuku 也授权了，只差开关。 */
        READY,

        /** 有 Shizuku，但本应用还没被授权——可以当场弹窗要。 */
        NEED_PERMISSION,

        /** 装了 Shizuku，但服务没在跑。 */
        NEED_SERVICE,

        /** 根本没装 Shizuku。 */
        NEED_INSTALL,

        /** 不是澎湃 OS：这条路走不通，只能发干净通知。 */
        NOT_SUPPORTED
    }

    data class State(
        val level: Level,
        val title: String,
        val detail: String,
        val canRequest: Boolean
    )

    /**
     * 读一遍链路状态。纯读，不产生任何副作用（不会真去掐网）。
     */
    fun read(context: Context): State {
        val app = context.applicationContext

        if (!FocusNotification.hasIsland(app)) {
            return State(
                Level.NOT_SUPPORTED,
                "本机没有超级岛形态",
                FocusNotification.describe(app),
                false
            )
        }
        if (XmsfGate.xmsfUid(app) == null) {
            return State(
                Level.NOT_SUPPORTED,
                "找不到小米服务框架",
                "这台设备没有 com.xiaomi.xmsf，掐网这条路用不上",
                false
            )
        }
        if (XmsfGate.isShizukuReady()) {
            return State(
                Level.READY,
                "已就绪（Shizuku）",
                "记账 / 捕获时会先掐断小米服务框架的网络、挂参数、再恢复；失败自动退回普通通知",
                false
            )
        }
        if (runCatching { com.xm.expense.data.Prefs(app).islandRootGate }.getOrDefault(false)) {
            return State(
                Level.READY,
                "已就绪（root 掐网）",
                "iptables 按 uid 丢包 → 挂参数 → 恢复；失败自动退回普通通知",
                false
            )
        }
        if (!ShizukuGrant.isInstalled(app)) {
            return State(
                Level.NEED_INSTALL,
                "没有 Shizuku，但可以走 root",
                "点下面的「自检上岛链路」会弹一次 su 授权；成功一次之后就一直走 root 掐网",
                false
            )
        }
        if (!ShizukuGrant.isAvailable()) {
            return State(
                Level.NEED_SERVICE,
                "Shizuku 服务没在运行",
                "打开 Shizuku 点「启动服务」；或者直接点「自检上岛链路」用 root 兜底",
                false
            )
        }
        return State(
            Level.NEED_PERMISSION,
            "Shizuku 还没授权本应用",
            "点「授予 Shizuku 权限」在弹窗里选允许；不想用 Shizuku 就直接点「自检上岛链路」走 root",
            true
        )
    }

    /**
     * 走一遍真实的掐网 → 恢复，把每一步结果摊开。
     *
     * 只应该用在「设置 - 自检」这种用户主动点的场景：
     * 过程中小米服务框架会断网约 0.3 秒。
     */
    fun selfTest(context: Context): String {
        val app = context.applicationContext
        val lines = mutableListOf<String>()

        lines += "岛形态：" + if (FocusNotification.hasIsland(app)) "有" else "无"
        lines += "系统属性 persist.sys.feature.island：" +
            (if (FocusNotification.hasIslandFeature()) "true" else "false/读不到")
        val allowed = FocusNotification.canShowFocus(app)
        lines += "系统允许本包发焦点通知：" + if (allowed) "是" else "否"
        lines += "Shizuku：" + when {
            !ShizukuGrant.isInstalled(app) -> "未安装"
            !ShizukuGrant.isAvailable() -> "服务未运行"
            !ShizukuGrant.hasPermission() -> "未授权"
            else -> "已授权"
        }

        val uid = XmsfGate.xmsfUid(app)
        lines += "小米服务框架 UID：" + (uid?.toString() ?: "未找到")
        if (uid == null) return lines.joinToString("\n")

        lines += "Shizuku 掐网权限：" + if (XmsfGate.isShizukuReady()) "有" else "无（只能走 root）"

        val blocked = runCatching { XmsfGate.block(app) }.getOrDefault(false)
        lines += "掐网：" + if (blocked) "成功（后端 ${XmsfGate.lastBackend ?: "?"}）" else "失败"
        if (!blocked) {
            lines += "失败原因：" + XmsfGate.lastError.ifBlank { "未知" }
            lines += "root 探测：" + if (RootShell.available()) {
                "su 可用，但 iptables 规则没落地"
            } else {
                "su 不可用（${RootShell.lastError.ifBlank { "未授权或没有 su" }}）"
            }
        } else {
            val restored = runCatching { XmsfGate.restore(app) }.getOrDefault(false)
            lines += "恢复：" + if (restored) "成功" else "失败（重启手机或开关飞行模式即可复位）"
        }
        if (!blocked) {
            lines += "结论：掐网没走通 → 现在只会发普通通知，岛不会出现"
        }
        if (!allowed) {
            lines += "结论：系统不认本包的焦点通知（canShowFocus=false），" +
                "掐网也救不回来——这条路只能放弃，回到用户自装模块那套"
        }
        return lines.joinToString("\n")
    }
}
